/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.recommendations

import android.content.Context
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.sync.RoomHistorySyncStore

/**
 * Keeps recommendation model serialization off the main thread.
 * Events share one worker so an older write cannot overwrite a newer one.
 */
object RecommendationWorkDispatcher {
    private const val MAX_PENDING_ITEMS = 200
    private const val OBSERVATION_DELAY_MILLIS = 100L
    private const val TAG = "RecommendationWorker"

    private val worker = Executors.newSingleThreadScheduledExecutor { action ->
        Thread(action, "recommendations-worker").apply { priority = Thread.MIN_PRIORITY }
    }
    private val pendingLock = Any()
    private val pending = linkedMapOf<String, PendingObservations>()
    private var flushScheduled = false

    internal data class LearningToken(val profileId: String, val generation: Long, val privacyTicket: Long)

    /** Capture before asynchronous file/database work so a later reset cannot admit an old tap. */
    internal fun captureLearningToken(context: Context, profileId: String): LearningToken? = synchronized(LocalRecommendations) {
        val ticket = IncognitoMode.capturePublicSession(context)
        if (!IncognitoMode.isPublicSessionCurrent(context, ticket) || ProfileManager.getActiveProfileId(context) != profileId ||
            !LocalRecommendations.enabled(context) || LocalRecommendations.setting(context, "paused")
        ) {
            null
        } else {
            LearningToken(profileId, generation(context, profileId), ticket)
        }
    }

    private data class PendingObservations(
        val context: Context,
        val profileId: String,
        val generation: Long,
        val privacyTicket: Long,
        val items: LinkedHashMap<String, StreamInfoItem> = linkedMapOf()
    )

    internal fun selectObservations(items: List<InfoItem>): List<StreamInfoItem> {
        return items.asSequence().filterIsInstance<StreamInfoItem>().take(MAX_PENDING_ITEMS).toList()
    }

    @JvmStatic
    fun observe(context: Context, items: List<InfoItem>) {
        val app = context.applicationContext
        val ticket = IncognitoMode.capturePublicSession(app)
        if (!IncognitoMode.isPublicSessionCurrent(app, ticket)) return
        val profileId = ProfileManager.getActiveProfileId(app)
        val generation = generation(app, profileId)
        if (!LocalRecommendations.enabled(app) || LocalRecommendations.setting(app, "paused")) return
        val selected = selectObservations(items)
        if (selected.isEmpty()) return
        synchronized(pendingLock) {
            val batch = pending[profileId]?.takeIf { it.generation == generation && it.privacyTicket == ticket }
                ?: PendingObservations(app, profileId, generation, ticket).also { pending[profileId] = it }
            selected.forEach { item ->
                val key = "${item.serviceId}:${item.url}"
                batch.items.remove(key)
                batch.items[key] = item
                if (batch.items.size > MAX_PENDING_ITEMS) {
                    batch.items.remove(batch.items.keys.first())
                }
            }
            if (!flushScheduled) {
                flushScheduled = true
                worker.schedule(::flushObservations, OBSERVATION_DELAY_MILLIS, TimeUnit.MILLISECONDS)
            }
        }
    }

    @JvmStatic
    fun watched(context: Context, info: StreamInfo, seconds: Long, profileId: String) {
        dispatch(context, profileId) { LocalRecommendations.watched(it, info, seconds, profileId) }
    }

    @JvmStatic
    fun manuallySetWatched(context: Context, info: StreamInfoItem, watched: Boolean, profileId: String) {
        dispatch(context, profileId) { LocalRecommendations.manuallySetWatched(it, info, watched, profileId) }
    }

    @JvmStatic
    fun liked(context: Context, info: StreamInfo, liked: Boolean, profileId: String) {
        liked(context, info, liked, captureLearningToken(context, profileId))
    }

    internal fun liked(context: Context, info: StreamInfo, liked: Boolean, token: LearningToken?) {
        dispatch(context, token) { LocalRecommendations.liked(it, info, liked, requireNotNull(token).profileId) }
    }

    internal fun watched(context: Context, info: StreamInfo, seconds: Long, token: LearningToken?) {
        dispatch(context, token) { LocalRecommendations.watched(it, info, seconds, requireNotNull(token).profileId) }
    }

    @JvmStatic
    fun searched(context: Context, serviceId: Int, query: String, profileId: String) {
        dispatch(context, profileId) { LocalRecommendations.searched(it, serviceId, query, profileId) }
    }

    internal fun playedTime(context: Context, profileId: String, info: StreamInfo, millis: Long, session: TastePlaybackTime.Session, epoch: Long) {
        val day = java.time.LocalDate.now().toEpochDay()
        dispatch(context, profileId) { TastePlaybackTime.record(it, profileId, info, millis, session, epoch, day) }
    }

    private fun flushObservations() {
        val batches = synchronized(pendingLock) {
            val result = pending.values.toList()
            pending.clear()
            flushScheduled = false
            result
        }
        batches.forEach { batch ->
            safeRun(batch.context, batch.profileId, batch.generation, batch.privacyTicket) {
                LocalRecommendations.observe(it, batch.items.values.toList(), batch.profileId)
            }
        }
    }

    internal fun groupWatched(context: Context, database: AppDatabase, tokens: List<RoomHistorySyncStore.ProgressUndo>, batch: String) {
        val profile = tokens.firstOrNull()?.profileId ?: return
        val identities = tokens.take(MAX_PENDING_ITEMS).map { it.identity }
        dispatch(context, profile) { app ->
            if (!LocalRecommendations.enabled(app)) return@dispatch
            val items = identities.groupBy { it.serviceId }.flatMap { (service, ids) ->
                database.streamDAO().getStreamsByUrls(service, ids.map { it.url }).map { it.toStreamInfoItem() }
            }
            LocalRecommendations.markManual(app, profile, items, batch)
        }
    }

    internal fun undoGroupWatched(context: Context, profile: String, batch: String) {
        dispatch(context, profile) { LocalRecommendations.undoManualBatch(it, profile, batch) }
    }

    private fun dispatch(context: Context, profileId: String, action: (Context) -> Unit) {
        val app = context.applicationContext
        val ticket = IncognitoMode.capturePublicSession(app)
        if (!IncognitoMode.isPublicSessionCurrent(app, ticket) || ProfileManager.getActiveProfileId(app) != profileId) return
        val generation = generation(app, profileId)
        worker.execute { safeRun(app, profileId, generation, ticket, action) }
    }

    private fun dispatch(context: Context, token: LearningToken?, action: (Context) -> Unit) {
        if (token == null) return
        val app = context.applicationContext
        worker.execute { safeRun(app, token.profileId, token.generation, token.privacyTicket, action) }
    }

    private fun safeRun(context: Context, profileId: String, generation: Long, privacyTicket: Long, action: (Context) -> Unit) {
        try {
            synchronized(LocalRecommendations) {
                if (isCurrent(
                        profileId,
                        ProfileManager.getActiveProfileId(context),
                        generation,
                        generation(context, profileId),
                        IncognitoMode.isEnabled(context)
                    ) && IncognitoMode.isPublicSessionCurrent(context, privacyTicket)
                ) {
                    action(context)
                }
            }
        } catch (error: Exception) {
            Log.e(TAG, "Unable to update local recommendation model", error)
        }
    }

    private fun generation(context: Context, profileId: String): Long = context
        .getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE)
        .getLong("$profileId:generation", 0L)

    /** Test-only barrier for queued watch/like writes. Do not call from the main thread in the app. */
    internal fun awaitIdleForTesting(): Boolean {
        val latch = CountDownLatch(1)
        worker.execute { latch.countDown() }
        return latch.await(10, TimeUnit.SECONDS)
    }

    internal fun isCurrent(
        originalProfile: String,
        activeProfile: String,
        originalGeneration: Long,
        currentGeneration: Long,
        incognito: Boolean
    ): Boolean = originalProfile == activeProfile &&
        originalGeneration == currentGeneration && !incognito
}
