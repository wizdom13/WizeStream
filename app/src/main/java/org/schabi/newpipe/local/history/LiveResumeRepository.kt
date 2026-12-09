/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.stream.model.LiveResumeEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.player.LiveResumePosition
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

/** Persist only anchored remote live playback, with ownership checked inside each transaction. */
class LiveResumeRepository(
    private val context: Context,
    private val database: () -> AppDatabase = { NewPipeDatabase.getInstance(context) }
) {
    fun load(profileId: String, item: PlayQueueItem): Maybe<LiveResumeEntity> {
        val ticket = IncognitoMode.capturePublicSession(context)
        return Maybe.fromCallable {
            if (!eligible(item) || !canAccess(profileId, ticket)) return@fromCallable null
            val db = database()
            db.runInTransaction<LiveResumeEntity?> {
                if (!canAccess(profileId, ticket)) return@runInTransaction null
                val stream = db.streamDAO().getStreamDirect(item.serviceId, item.url) ?: return@runInTransaction null
                db.liveResumeDAO().get(profileId, stream.uid)
            }
        }.filter { canAccess(profileId, ticket) }.subscribeOn(Schedulers.io())
    }

    internal fun record(profileId: String, item: PlayQueueItem, position: LiveResumePosition?): Completable = write(profileId, item, position, clearLegacyProgress = true)

    fun clear(profileId: String, item: PlayQueueItem): Completable = write(profileId, item, null, clearLegacyProgress = false)

    private fun write(profileId: String, item: PlayQueueItem, position: LiveResumePosition?, clearLegacyProgress: Boolean): Completable {
        val epoch = epoch(profileId).get()
        val ticket = IncognitoMode.capturePublicSession(context)
        if (!eligible(item) || !canAccess(profileId, ticket)) return Completable.complete()
        return Completable.fromAction {
            val db = database()
            db.runInTransaction {
                if (epoch != epoch(profileId).get() || !canAccess(profileId, ticket)) return@runInTransaction
                val existing = db.streamDAO().getStreamDirect(item.serviceId, item.url)
                val streamId = existing?.uid ?: if (position != null) {
                    db.streamDAO().upsert(StreamEntity(item))
                } else {
                    return@runInTransaction
                }
                if (clearLegacyProgress) db.streamStateDAO().deleteStateForProfile(profileId, streamId)
                if (position == null) {
                    db.liveResumeDAO().delete(profileId, streamId)
                } else {
                    db.liveResumeDAO().upsert(LiveResumeEntity(profileId, streamId, position.presentationStartMs, position.positionTimeMs, position.savedAtMs))
                }
            }
            // A finite DB write survives player teardown; one worker preserves checkpoint order.
        }.subscribeOn(Schedulers.single())
    }

    private fun canAccess(profileId: String, ticket: Long): Boolean = IncognitoMode.isPublicSessionCurrent(context, ticket) &&
        PreferenceManager.getDefaultSharedPreferences(context).getBoolean(context.getString(R.string.enable_watch_history_key), true) &&
        ProfileManager.getActiveProfileId(context) == profileId && ProfileManager.getProfile(context, profileId) != null &&
        HistoryWriteScope.canWrite(context, profileId)

    companion object {
        private val epochs = ConcurrentHashMap<String, AtomicLong>()
        private fun epoch(profileId: String) = epochs.computeIfAbsent(profileId) { AtomicLong() }

        /** Call within the same Room transaction as a history/profile deletion. */
        @JvmStatic
        fun invalidate(profileId: String) {
            epoch(profileId).incrementAndGet()
        }

        internal fun generation(profileId: String): Long = epoch(profileId).get()

        internal fun eligible(item: PlayQueueItem): Boolean = !item.isLocalMedia && !item.isRadio && !item.isLiveTv
    }
}
