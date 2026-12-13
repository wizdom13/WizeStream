package org.schabi.newpipe.local.subscription.dialog

import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.processors.BehaviorProcessor
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.subscription.FeedGroupIcon
import org.schabi.newpipe.local.subscription.GroupColorPreferences
import org.schabi.newpipe.local.subscription.SubscriptionManager
import org.schabi.newpipe.local.subscription.item.PickerSubscriptionItem
import org.schabi.newpipe.profiles.ProfileManager

class FeedGroupDialogViewModel(
    applicationContext: Context,
    private val groupId: Long = FeedGroupEntity.GROUP_ALL_ID,
    initialQuery: String = "",
    initialShowOnlyUngrouped: Boolean = false
) : ViewModel() {

    private val profileId = ProfileManager.getActiveProfileId(applicationContext)
    private val groupColors = GroupColorPreferences(applicationContext, profileId)
    private val appContext = applicationContext.applicationContext
    private val database = NewPipeDatabase.getInstance(appContext)
    private val groupDao = database.feedGroupDAO()
    private var feedDatabaseManager: FeedDatabaseManager = FeedDatabaseManager(applicationContext, profileId)
    private var subscriptionManager = SubscriptionManager(applicationContext, profileId)

    private var filterSubscriptions = BehaviorProcessor.create<String>()
    private var toggleShowOnlyUngrouped = BehaviorProcessor.create<Boolean>()

    private var subscriptionsFlowable = Flowable
        .combineLatest(
            FeedScope.feedChanges(applicationContext),
            filterSubscriptions.startWithItem(initialQuery),
            toggleShowOnlyUngrouped.startWithItem(initialShowOnlyUngrouped)
        ) { scope, query, ungrouped -> Triple(scope, query, ungrouped) }
        .distinctUntilChanged()
        .switchMap { (scope, query, showOnlyUngrouped) ->
            subscriptionManager.getSubscriptionsForScope(scope, groupId, query, showOnlyUngrouped)
        }.map { list -> list.map { PickerSubscriptionItem(it) } }

    data class PlaylistSelection(
        val available: List<PlaylistRemoteEntity>,
        val selected: Set<Long>
    )

    private val mutablePlaylistSelection = MutableLiveData<PlaylistSelection>()
    val playlistSelection: LiveData<PlaylistSelection> = mutablePlaylistSelection

    private val mutableGroupLiveData = MutableLiveData<FeedGroupEntity>()
    private val mutableSubscriptionsLiveData = MutableLiveData<Pair<List<PickerSubscriptionItem>, Set<Long>>>()
    private val mutableDialogEventLiveData = MutableLiveData<DialogEvent>()
    val groupLiveData: LiveData<FeedGroupEntity> = mutableGroupLiveData
    val subscriptionsLiveData: LiveData<Pair<List<PickerSubscriptionItem>, Set<Long>>> = mutableSubscriptionsLiveData
    val dialogEventLiveData: LiveData<DialogEvent> = mutableDialogEventLiveData

    private var actionProcessingDisposable: Disposable? = null

    private val playlistDisposable = Flowable.combineLatest(
        database.playlistRemoteDAO().getAllForProfile(profileId),
        groupDao.getRemotePlaylistsForGroupForProfile(profileId, groupId)
    ) { available, selected ->
        PlaylistSelection(available.filter { !it.url.isNullOrBlank() }, selected.map { it.uid }.toSet())
    }.subscribeOn(Schedulers.io())
        .subscribe(mutablePlaylistSelection::postValue, {
            mutableDialogEventLiveData.postValue(DialogEvent.FailureEvent)
        })

    private var feedGroupDisposable = feedDatabaseManager.getGroup(groupId)
        .subscribeOn(Schedulers.io())
        .subscribe(mutableGroupLiveData::postValue)

    private var subscriptionsDisposable = Flowable
        .combineLatest(
            subscriptionsFlowable,
            feedDatabaseManager.subscriptionIdsForGroup(groupId)
        ) { t1: List<PickerSubscriptionItem>, t2: List<Long> -> t1 to t2.toSet() }
        .subscribeOn(Schedulers.io())
        .subscribe(mutableSubscriptionsLiveData::postValue)

    override fun onCleared() {
        super.onCleared()
        actionProcessingDisposable?.dispose()
        subscriptionsDisposable.dispose()
        playlistDisposable.dispose()
        feedGroupDisposable.dispose()
    }

    fun groupColor(): Int? = groupColors.get(groupId)

    @JvmOverloads
    fun createGroup(
        name: String,
        selectedIcon: FeedGroupIcon,
        selectedSubscriptions: Set<Long>,
        color: Int? = null,
        selectedPlaylists: Set<Long> = emptySet()
    ) {
        doAction(
            Completable.fromAction {
                check(ProfileManager.getActiveProfileId(appContext) == profileId)
                val id = database.runInTransaction<Long> {
                    val newId = groupDao.insert(FeedGroupEntity(0, name, selectedIcon, profileId = profileId))
                    groupDao.updateSubscriptionsForGroupForProfile(profileId, newId, selectedSubscriptions.toList())
                    check(groupDao.updateRemotePlaylistsForGroupForProfile(profileId, newId, selectedPlaylists.toList()))
                    newId
                }
                if (color != null) groupColors.set(id, color)
            }
        )
    }

    @JvmOverloads
    fun updateGroup(
        name: String,
        selectedIcon: FeedGroupIcon,
        selectedSubscriptions: Set<Long>,
        sortOrder: Long,
        colorEdited: Boolean = false,
        color: Int? = null,
        selectedPlaylists: Set<Long>? = null
    ) {
        doAction(
            Completable.fromAction {
                check(ProfileManager.getActiveProfileId(appContext) == profileId)
                database.runInTransaction {
                    check(
                        groupDao.updateForProfile(
                            profileId,
                            FeedGroupEntity(groupId, name, selectedIcon, sortOrder, profileId)
                        ) > 0
                    )
                    groupDao.updateSubscriptionsForGroupForProfile(profileId, groupId, selectedSubscriptions.toList())
                    // An unchanged playlist selection must not overwrite concurrent membership changes.
                    selectedPlaylists?.let {
                        check(groupDao.updateRemotePlaylistsForGroupForProfile(profileId, groupId, it.toList()))
                    }
                }
                if (colorEdited) groupColors.set(groupId, color)
            }
        )
    }

    fun deleteGroup() {
        doAction(feedDatabaseManager.deleteGroup(groupId))
    }

    private fun doAction(completable: Completable) {
        if (actionProcessingDisposable?.isDisposed != false) {
            mutableDialogEventLiveData.value = DialogEvent.ProcessingEvent

            actionProcessingDisposable = completable
                .subscribeOn(Schedulers.io())
                .subscribe(
                    { mutableDialogEventLiveData.postValue(DialogEvent.SuccessEvent) },
                    { mutableDialogEventLiveData.postValue(DialogEvent.FailureEvent) }
                )
        }
    }

    fun filterSubscriptionsBy(query: String) {
        filterSubscriptions.onNext(query)
    }

    fun clearSubscriptionsFilter() {
        filterSubscriptions.onNext("")
    }

    fun toggleShowOnlyUngrouped(showOnlyUngrouped: Boolean) {
        toggleShowOnlyUngrouped.onNext(showOnlyUngrouped)
    }

    sealed class DialogEvent {
        data object ProcessingEvent : DialogEvent()
        data object SuccessEvent : DialogEvent()
        data object FailureEvent : DialogEvent()
    }

    data class Filter(val query: String, val showOnlyUngrouped: Boolean)

    companion object {
        fun getFactory(
            context: Context,
            groupId: Long,
            initialQuery: String,
            initialShowOnlyUngrouped: Boolean
        ) = viewModelFactory {
            initializer {
                FeedGroupDialogViewModel(
                    context.applicationContext,
                    groupId,
                    initialQuery,
                    initialShowOnlyUngrouped
                )
            }
        }
    }
}
