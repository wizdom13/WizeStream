/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.list.playlist

import android.content.SharedPreferences
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.local.dialog.PlaylistCreationDialog
import org.schabi.newpipe.local.dialog.PlaylistDialog
import org.schabi.newpipe.local.history.IncognitoSavingPolicy
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ExtractorHelper

/** Owns one cancellable source collection before handing a complete snapshot to the save dialog. */
class RemotePlaylistSaveController @JvmOverloads constructor(
    private val fragment: Fragment,
    private val fetchPage: (Int, String, Page) -> Single<InfoItemsPage<StreamInfoItem>> = ExtractorHelper::getMorePlaylistItems,
    private val scheduler: Scheduler = Schedulers.io()
) : DefaultLifecycleObserver, AutoCloseable {
    private val context = fragment.requireContext()
    private val sourceView = fragment.requireView()
    private val lifecycle = fragment.viewLifecycleOwner.lifecycle

    // Match BaseFragment.getFM(): front-page playlists can be nested inside MainFragment.
    private val dialogManager = generateSequence(fragment) { it.parentFragment }.last().parentFragmentManager
    private val profileId = ProfileManager.getActiveProfileId(context)
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private var request: Request? = null
    private var closed = false
    private val profileListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if ((key == null || key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY) &&
            ProfileManager.getActiveProfileId(context) != profileId
        ) {
            cancel()
        }
    }

    init {
        lifecycle.addObserver(this)
        preferences.registerOnSharedPreferenceChangeListener(profileListener)
    }

    fun start(info: PlaylistInfo, loaded: List<StreamInfoItem>) = collectForSave(info, loaded, clone = false)

    fun clonePlaylist(info: PlaylistInfo, loaded: List<StreamInfoItem>) = collectForSave(info, loaded, clone = true)

    private fun collectForSave(info: PlaylistInfo, loaded: List<StreamInfoItem>, clone: Boolean) {
        if (request != null || !canShowDialog() || clone && !IncognitoSavingPolicy.allowUserSave(context)) return
        val pending = Request()
        request = pending
        val finite = info.playlistType == PlaylistInfo.PlaylistType.NORMAL
        // The restored screen cursor can be ahead of its rebuilt unfilteredItems. Use the
        // matching initial items/cursor pair for complete saves, independently of view state.
        val source = if (finite) info.relatedItems else loaded
        val nextPage = if (finite) info.nextPage else null
        if (Page.isValid(nextPage)) {
            pending.dialog = MaterialAlertDialogBuilder(context)
                .setTitle(if (clone) R.string.clone_playlist else R.string.add_to_playlist)
                .setMessage(R.string.remote_playlist_loading_for_save)
                .setNegativeButton(R.string.cancel) { _, _ -> cancel() }
                .setOnCancelListener { cancel() }
                .show()
        }
        pending.disposables.add(
            RemotePlaylistCollector.collect(info.playlistType, source, nextPage) { page ->
                fetchPage(info.serviceId, info.url, page)
            }.map { streams -> streams.map(::StreamEntity) }
                .subscribeOn(scheduler)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ streams ->
                    if (!current(pending)) return@subscribe
                    if (streams.isEmpty()) {
                        cancel()
                        Toast.makeText(context, R.string.empty_list_message, Toast.LENGTH_SHORT).show()
                    } else if (clone) {
                        cancel()
                        if (IncognitoSavingPolicy.allowUserSave(context)) {
                            PlaylistCreationDialog.newCloneInstance(streams, info.name, profileId, finite)
                                .show(dialogManager, SAVE_DIALOG_TAG)
                        }
                    } else {
                        pending.disposables.add(
                            PlaylistDialog.createCorrespondingDialog(context, streams) { dialog ->
                                if (current(pending)) {
                                    // PlaylistDialog owns this independent snapshot from here,
                                    // including its existing StateSaver recreation/storage path.
                                    cancel()
                                    dialog.show(dialogManager, SAVE_DIALOG_TAG)
                                }
                            }
                        )
                    }
                }, { error ->
                    if (current(pending)) {
                        cancel()
                        ErrorUtil.showSnackbar(fragment, ErrorInfo(error, UserAction.REQUESTED_PLAYLIST, "Saving playlist: ${info.url}", info.serviceId, info.url))
                    }
                })
        )
    }

    private fun canShowDialog(): Boolean = !closed && fragment.isAdded && fragment.view === sourceView &&
        lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
        !dialogManager.isStateSaved && ProfileManager.getActiveProfileId(context) == profileId

    private fun current(pending: Request): Boolean {
        if (request !== pending) return false
        if (canShowDialog()) return true
        cancel()
        return false
    }

    fun cancel() {
        val pending = request ?: return
        request = null
        pending.disposables.dispose()
        pending.dialog?.dismiss()
    }

    override fun onStop(owner: LifecycleOwner) = cancel()

    override fun onDestroy(owner: LifecycleOwner) = close()

    override fun close() {
        if (closed) return
        closed = true
        cancel()
        lifecycle.removeObserver(this)
        preferences.unregisterOnSharedPreferenceChangeListener(profileListener)
    }

    private class Request {
        val disposables = CompositeDisposable()
        var dialog: AlertDialog? = null
    }

    companion object {
        internal const val SAVE_DIALOG_TAG = "RemotePlaylistSaveDialog"
    }
}
