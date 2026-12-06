/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.playlist

import android.content.Context
import android.os.SystemClock
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.image.ImageStrategy

internal data class LocalPlaylistUploaderKey(
    val serviceId: Int,
    val uploaderUrl: String
)

/**
 * Optional database enrichment. Never retain or mutate a playlist snapshot once it is emitted.
 * Room publishes the repaired rows to any observers that are still active.
 */
object LocalPlaylistUploaderAvatarBackfill {
    private const val MAX_KEYS = 32
    private val executor = ThreadPoolExecutor(
        1,
        1,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(8)
    ) { task -> Thread(task, "playlist-artwork-repair").apply { isDaemon = true } }
        .apply { allowCoreThreadTimeOut(true) }
    private data class Request(
        val database: AppDatabase,
        val profileId: String,
        val keys: List<LocalPlaylistUploaderKey>,
        val completeKeySet: Boolean
    )
    private val queue = PlaylistArtworkRepairQueue<Request>(executor, 9)
    private val cooldown = PlaylistArtworkLookupCooldown(SystemClock::elapsedRealtime)

    @JvmStatic
    fun enqueue(
        context: Context,
        database: AppDatabase,
        profileId: String,
        entries: List<PlaylistStreamEntry>
    ) {
        val appContext = context.applicationContext
        if (!canRepair(appContext, profileId)) return
        val keys = missingUploaderKeys(entries, MAX_KEYS + 1)
        if (keys.isEmpty()) return
        val request = Request(database, profileId, keys.take(MAX_KEYS), keys.size <= MAX_KEYS)
        queue.offer(request) {
            if (!canRepair(appContext, profileId)) return@offer
            // A repair failure must not propagate into the playlist observer.
            try {
                repair(appContext, request)
            } catch (_: Exception) {
                // Existing rows remain usable; a later eligible snapshot can retry.
            }
        }
    }

    private fun canRepair(context: Context, profileId: String): Boolean = ProfileManager.getActiveProfileId(context) == profileId &&
        !IncognitoMode.isEnabled(PreferenceManager.getDefaultSharedPreferences(context))

    private fun repair(context: Context, request: Request) {
        val dao = request.database.streamDAO()
        val unresolved = mutableListOf<LocalPlaylistUploaderKey>()
        for (key in request.keys) {
            if (!canRepair(context, request.profileId)) return
            val avatar = dao.findKnownUploaderAvatar(key.serviceId, key.uploaderUrl)
            if (avatar.isNullOrBlank()) {
                unresolved.add(key)
            } else {
                dao.backfillMissingUploaderAvatar(key.serviceId, key.uploaderUrl, avatar)
            }
        }
        // Keep the former single-unresolved-YouTube-uploader policy. Do not infer that a
        // truncated list contains only one unresolved channel.
        if (!request.completeKeySet || !canRepair(context, request.profileId)) return
        val key = selectYoutubeUploaderLookupCandidate(unresolved) ?: return
        if (!cooldown.tryStart(key)) return
        val avatar = runCatching {
            val channel = ExtractorHelper.getChannelInfo(key.serviceId, key.uploaderUrl, false)
                .subscribeOn(Schedulers.io())
                .timeout(12, TimeUnit.SECONDS)
                .blockingGet()
            ImageStrategy.imageListToDbUrl(channel.avatars)
        }.getOrNull()
        if (!avatar.isNullOrBlank() && canRepair(context, request.profileId)) {
            dao.backfillMissingUploaderAvatar(key.serviceId, key.uploaderUrl, avatar)
        }
    }
}

internal fun missingUploaderKeys(
    entries: List<PlaylistStreamEntry>,
    limit: Int = Int.MAX_VALUE
): List<LocalPlaylistUploaderKey> = entries.asSequence()
    .map(PlaylistStreamEntry::streamEntity)
    .filter { it.sourceType == org.schabi.newpipe.database.stream.model.StreamEntity.SOURCE_TYPE_REMOTE }
    .filter { it.uploaderAvatarUrl.isNullOrBlank() }
    .mapNotNull { stream ->
        stream.uploaderUrl
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let { LocalPlaylistUploaderKey(stream.serviceId, it) }
    }
    .distinct()
    .take(limit)
    .toList()

internal fun selectYoutubeUploaderLookupCandidate(
    unresolved: List<LocalPlaylistUploaderKey>
): LocalPlaylistUploaderKey? = unresolved.singleOrNull()
    ?.takeIf { it.serviceId == ServiceList.YouTube.serviceId }

internal fun applyUploaderAvatar(
    entries: List<PlaylistStreamEntry>,
    key: LocalPlaylistUploaderKey,
    avatarUrl: String
) {
    entries.asSequence()
        .map(PlaylistStreamEntry::streamEntity)
        .filter { stream ->
            stream.serviceId == key.serviceId &&
                stream.uploaderUrl == key.uploaderUrl &&
                stream.uploaderAvatarUrl.isNullOrBlank()
        }
        .forEach { it.uploaderAvatarUrl = avatarUrl }
}
