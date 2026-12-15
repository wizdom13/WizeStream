/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.recovery

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.core.content.IntentCompat
import androidx.preference.PreferenceManager
import java.util.UUID
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerIntentType
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.SerializedCache

/** A short-lived, process-local authorization from a tile tap to the playback service. */
object QuickPlaybackRequests {
    internal const val ACTIVITY_TOKEN = "quick_playback_request"
    private const val PLAYER_TOKEN = "quick_playback_dispatch"
    private const val MAX_AGE_MS = 30_000L

    internal data class Request(
        val token: String,
        val profileId: String,
        val revision: Long,
        val recoveryGeneration: Long,
        val publicSession: Long,
        val createdAt: Long
    )

    private data class Dispatch(val request: Request, val cacheKey: String)
    private var revision = 0L
    private var pending: Request? = null
    private var dispatch: Dispatch? = null
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var kidsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private fun observe(context: Context) {
        if (listener != null) return
        val app = context.applicationContext
        val historyKey = app.getString(R.string.enable_watch_history_key)
        listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY ||
                key == IncognitoMode.KEY || key == QueueRecovery.ENABLED_KEY || key == historyKey
            ) {
                invalidate()
            }
        }.also(PreferenceManager.getDefaultSharedPreferences(app)::registerOnSharedPreferenceChangeListener)
        kidsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "profiles") invalidate()
        }.also(app.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE)::registerOnSharedPreferenceChangeListener)
    }

    private fun allowed(context: Context, profile: String): Boolean = QueueRecovery.enabled(context) && !IncognitoMode.isEnabled(context) &&
        !KidsMode.isEnabled(context) && ProfileManager.getActiveProfileId(context) == profile &&
        ProfileManager.getProfile(context, profile) != null

    internal fun unlocked(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false

    @Synchronized
    internal fun begin(context: Context): Request? {
        observe(context)
        invalidate()
        val session = IncognitoMode.capturePublicSession(context)
        val profile = ProfileManager.getActiveProfileId(context)
        if (!allowed(context, profile) || !IncognitoMode.isPublicSessionCurrent(context, session)) return null
        return Request(
            UUID.randomUUID().toString(),
            profile,
            revision,
            QueueRecovery.generation.get(),
            session,
            SystemClock.elapsedRealtime()
        ).also { pending = it }
    }

    @Synchronized
    internal fun current(context: Context, request: Request): Boolean = request.revision == revision && request.recoveryGeneration == QueueRecovery.generation.get() &&
        SystemClock.elapsedRealtime() - request.createdAt in 0..MAX_AGE_MS &&
        allowed(context, request.profileId) && IncognitoMode.isPublicSessionCurrent(context, request.publicSession)

    @Synchronized
    internal fun claim(context: Context, token: String?): Request? {
        val request = pending?.takeIf { it.token == token } ?: return null
        pending = null
        return request.takeIf { current(context, it) && unlocked(context) }
    }

    @Synchronized
    internal fun attach(context: Context, request: Request, intent: Intent): Boolean {
        val cacheKey = intent.getStringExtra(Player.PLAY_QUEUE_KEY) ?: return false
        if (!current(context, request) || !unlocked(context)) {
            SerializedCache.getInstance().take(cacheKey, PlayQueue::class.java)
            return false
        }
        dispatch?.let { SerializedCache.getInstance().take(it.cacheKey, PlayQueue::class.java) }
        dispatch = Dispatch(request, cacheKey)
        intent.putExtra(PLAYER_TOKEN, request.token)
        return true
    }

    /** Only this one exact in-memory dispatch can use the tile's private playback request. */
    @JvmStatic
    @Synchronized
    fun acceptPlayerIntent(context: Context, intent: Intent): Boolean {
        if (!intent.hasExtra(PLAYER_TOKEN)) return true
        val expected = dispatch ?: return false
        if (intent.getStringExtra(PLAYER_TOKEN) != expected.request.token ||
            intent.getStringExtra(Player.PLAY_QUEUE_KEY) != expected.cacheKey
        ) {
            return false
        }
        dispatch = null
        val accepted = current(context, expected.request) && unlocked(context) &&
            intent.getBooleanExtra(QueueRecovery.RESTORE_EXTRA, false) &&
            IntentCompat.getSerializableExtra(intent, Player.PLAYER_TYPE, PlayerType::class.java) == PlayerType.AUDIO &&
            IntentCompat.getSerializableExtra(intent, Player.PLAYER_INTENT_TYPE, PlayerIntentType::class.java) == PlayerIntentType.AllOthers
        if (!accepted) SerializedCache.getInstance().take(expected.cacheKey, PlayQueue::class.java)
        return accepted
    }

    @Synchronized
    internal fun cancel(request: Request) {
        if (request.revision == revision) invalidate()
    }

    @Synchronized
    private fun invalidate() {
        revision++
        pending = null
        dispatch?.let { SerializedCache.getInstance().take(it.cacheKey, PlayQueue::class.java) }
        dispatch = null
    }
}
