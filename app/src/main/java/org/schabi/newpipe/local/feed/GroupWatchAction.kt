/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.content.Context
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.local.actions.RecentUndoActions
import org.schabi.newpipe.local.history.HistoryWriteScope
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.recommendations.RecommendationWorkDispatcher
import org.schabi.newpipe.sync.RoomHistorySyncStore

/** Owns the preview and confirmation only for the currently displayed named group. */
internal class GroupWatchAction(
    private val fragment: Fragment,
    private val groupId: () -> Long,
    private val groupName: () -> String
) : AutoCloseable {
    private val app = fragment.requireContext().applicationContext
    private val owner = Owner(app, ProfileManager.getActiveProfileId(app), NewPipeDatabase.getInstance(app))
    private val disposables = CompositeDisposable()
    private var dialog: AlertDialog? = null
    private var busy = false
    private var closed = false

    fun available(): Boolean = !closed && groupId() > 0 && owner.allowed(owner.profile)

    private fun current(snapshot: GroupWatchSnapshot): Boolean = fragment.isAdded && fragment.view != null &&
        available() && groupId() == snapshot.groupId && FeedScope.forFeeds(app) == snapshot.scope

    fun show() {
        if (busy || dialog != null || !fragment.isAdded || !available()) return
        val id = groupId()
        val scope = FeedScope.forFeeds(app)
        val name = groupName()
        val cutoff = System.currentTimeMillis()
        val capturedOwner = owner
        busy = true
        disposables.add(
            Single.fromCallable {
                check(capturedOwner.allowed(capturedOwner.profile))
                GroupWatchSnapshot.capture(capturedOwner.database, capturedOwner.profile, id, scope, cutoff)
            }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ snapshot ->
                    busy = false
                    if (current(snapshot)) confirm(snapshot, name)
                }, ::failed)
        )
    }

    private fun confirm(snapshot: GroupWatchSnapshot, name: String) {
        val context = fragment.requireContext()
        if (snapshot.markableCount == 0) {
            Toast.makeText(context, R.string.group_watch_none, Toast.LENGTH_LONG).show()
            return
        }
        if (snapshot.markableCount > RecentUndoActions.MAX_WEIGHT) {
            Toast.makeText(context, context.getString(R.string.group_watch_limit, RecentUndoActions.MAX_WEIGHT), Toast.LENGTH_LONG).show()
            return
        }
        val message = buildString {
            append(context.getString(R.string.group_watch_confirmation, snapshot.markableCount, name))
            if (snapshot.unresolvedCount > 0) {
                append("\n\n")
                append(context.getString(R.string.group_watch_unknown, snapshot.unresolvedCount))
            }
            append("\n\n")
            append(context.getString(R.string.group_watch_undo_hint))
        }
        val confirmation = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.group_watch_action)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                if (current(snapshot)) apply(snapshot, name)
            }
            .create()
        dialog = confirmation
        confirmation.setOnDismissListener { if (dialog === confirmation) dialog = null }
        confirmation.show()
    }

    private fun apply(snapshot: GroupWatchSnapshot, name: String) {
        if (busy || !current(snapshot)) return
        busy = true
        val capturedOwner = owner
        val title = app.getString(R.string.group_watch_action) + ": " + name
        disposables.add(
            Single.fromCallable {
                val database = capturedOwner.database
                check(capturedOwner.allowed(snapshot.profileId))
                val store = RoomHistorySyncStore.get(capturedOwner.app, database)
                val writer = GroupWatchedWriter(database, store, capturedOwner::allowed)
                check(FeedScope.forFeeds(capturedOwner.app) == snapshot.scope)
                val tokens = writer.mark(snapshot, System.currentTimeMillis())
                if (tokens.isNotEmpty()) {
                    val batch = java.util.UUID.randomUUID().toString()
                    RecommendationWorkDispatcher.groupWatched(capturedOwner.app, database, tokens, batch)
                    // Only application context and immutable undo data survive the fragment.
                    RecentUndoActions.recordBatch(snapshot.profileId, title, tokens.size) {
                        writer.undo(tokens, System.currentTimeMillis()).also { restored ->
                            if (restored) RecommendationWorkDispatcher.undoGroupWatched(capturedOwner.app, capturedOwner.profile, batch)
                        }
                    }
                }
                tokens.size
            }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ count ->
                    busy = false
                    if (current(snapshot)) {
                        Toast.makeText(
                            fragment.requireContext(),
                            fragment.getString(R.string.group_watch_result, count, snapshot.count - count),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }, ::failed)
        )
    }

    private fun failed(error: Throwable) {
        busy = false
        if (!closed && fragment.view != null) {
            ErrorUtil.showUiErrorSnackbar(fragment, "Marking cached group videos watched", error)
        }
    }

    override fun close() {
        closed = true
        dialog?.dismiss()
        dialog = null
        disposables.dispose()
    }

    private class Owner(val app: Context, val profile: String, val database: AppDatabase) {
        fun allowed(expected: String): Boolean = expected == profile &&
            ProfileManager.getActiveProfileId(app) == profile &&
            ProfileManager.getProfile(app, profile) != null &&
            HistoryWriteScope.canWrite(app, profile) &&
            !KidsMode.requiresParentAccess(app) &&
            !IncognitoMode.isEnabled(app) &&
            PreferenceManager.getDefaultSharedPreferences(app).getBoolean(app.getString(R.string.enable_watch_history_key), false) &&
            NewPipeDatabase.getInstance(app) === database
    }
}
