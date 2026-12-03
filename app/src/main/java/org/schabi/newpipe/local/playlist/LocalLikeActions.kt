/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import android.content.Context
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.info_list.dialog.InfoItemDialog
import org.schabi.newpipe.info_list.dialog.StreamDialogEntry
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.recommendations.RecommendationWorkDispatcher

/** Accepted writes use their captured source/profile, including when their originating view closes. */
object LocalLikeActions {
    private val writes = Any()

    internal fun setLiked(
        context: Context,
        profileId: String,
        source: LocalLikeSource,
        liked: Boolean,
        expectedPlaylistId: Long? = null
    ): Single<Boolean> {
        val app = context.applicationContext
        val token = RecommendationWorkDispatcher.captureLearningToken(app, profileId)
        return Single.fromCallable {
            synchronized(writes) {
                check(ProfileManager.getActiveProfileId(app) == profileId) { "Profile changed" }
                val preferences = PreferenceManager.getDefaultSharedPreferences(app)
                if (expectedPlaylistId != null) {
                    check((preferences.all[LikedVideosStore.preferenceKey(profileId)] as? Number)?.toLong() == expectedPlaylistId) { "Liked playlist changed" }
                }
                val store = LikedVideosStore(NewPipeDatabase.getInstance(app), preferences, profileId, app.getString(R.string.local_liked_videos))
                val change = store.change(source.stream, liked)
                // Submit while writes are serialized. A later unlike must not overtake this like,
                // and disposal of the UI observer must not suppress a committed write's signal.
                if (change.changed) RecommendationWorkDispatcher.liked(app, source.info(), change.liked, token)
                change.liked
            }
        }.subscribeOn(Schedulers.io())
    }

    /** The retained Room source supplies an explicit unlike even after deleting the download. */
    @JvmStatic
    fun addUnlikeEntry(
        builder: InfoItemDialog.Builder,
        fragment: Fragment,
        profileId: String,
        playlistId: Long,
        stream: StreamEntity,
        tasks: CompositeDisposable
    ) {
        val context = fragment.requireContext()
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        if ((preferences.all[LikedVideosStore.preferenceKey(profileId)] as? Number)?.toLong() != playlistId) return
        val source = LocalLikeSource.from(stream) ?: return
        builder.addEntry(
            StreamDialogEntry(R.string.local_unlike) { _, _ ->
                tasks.add(
                    setLiked(context, profileId, source, false, playlistId)
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe({
                            if (fragment.isAdded && ProfileManager.getActiveProfileId(context) == profileId) {
                                Toast.makeText(context, R.string.local_like_removed, Toast.LENGTH_SHORT).show()
                            }
                        }, {
                            if (fragment.isAdded && ProfileManager.getActiveProfileId(context) == profileId) {
                                Toast.makeText(context, R.string.local_like_failed, Toast.LENGTH_SHORT).show()
                            }
                        })
                )
            }
        )
    }
}
