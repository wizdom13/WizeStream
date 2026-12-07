/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.dialog

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.widget.Toast
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Maybe
import org.schabi.newpipe.R
import org.schabi.newpipe.database.playlist.PlaylistDuplicatesEntry
import org.schabi.newpipe.database.playlist.model.PlaylistEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.local.playlist.LocalPlaylistManager

/** An accepted append belongs to the original profile and outlives the dialog that submitted it. */
object PlaylistAppendAction {
    @JvmStatic
    @SuppressLint("CheckResult")
    fun start(context: Context, manager: LocalPlaylistManager, playlist: PlaylistDuplicatesEntry, streams: List<StreamEntity>) {
        if (!org.schabi.newpipe.local.history.IncognitoSavingPolicy.allowUserSave(context)) return
        val application = context.applicationContext
        val accepted = streams.map { it.copy() }
        val playlistId = playlist.uid
        val needsThumbnail = playlist.thumbnailStreamId == PlaylistEntity.DEFAULT_THUMBNAIL_ID
        val successText = if (playlist.timesStreamIsContained > 0) {
            application.getString(R.string.playlist_add_stream_success_duplicate, playlist.timesStreamIsContained)
        } else {
            application.getString(R.string.playlist_add_stream_success)
        }

        // Do not attach this subscription to a view. It retains only the application context,
        // the profile-owned manager and a snapshot of the accepted streams until completion.
        Maybe.defer { manager.appendToPlaylist(playlistId, accepted) }
            .filter { it.isNotEmpty() }
            .switchIfEmpty(Maybe.error(IllegalStateException("Playlist is no longer available")))
            .flatMapCompletable {
                if (needsThumbnail) {
                    manager.changePlaylistThumbnail(playlistId, accepted.first().uid, false).ignoreElement()
                } else {
                    Completable.complete()
                }
            }
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe(
                { Toast.makeText(application, successText, Toast.LENGTH_SHORT).show() },
                { error ->
                    Log.e("PlaylistAppendAction", "Unable to add stream to playlist", error)
                    Toast.makeText(application, R.string.feed_quick_add_failed, Toast.LENGTH_LONG).show()
                }
            )
    }
}
