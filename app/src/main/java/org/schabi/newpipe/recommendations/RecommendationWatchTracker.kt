package org.schabi.newpipe.recommendations

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/** Counts elapsed playing time, never seek distance or paused/background idle time. */
class RecommendationWatchTracker(private val context: Context) {
    private var info: StreamInfo? = null
    private var profile: String? = null
    private var privacyTicket = -1L
    private var lastSample: Long? = null
    private var elapsedMillis = 0L
    private var pendingTime = 0L
    private var session = TastePlaybackTime.Session()
    private var timeEpoch = 0L
    private val defaults = PreferenceManager.getDefaultSharedPreferences(context)
    private val local = context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE)
    private val kids = context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE)
    private val kidsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == "profiles" || key == "generation:$profile") {
            elapsedMillis = 0
            resetTime()
        }
    }
    private val timeStore = TastePlaybackTime.preferences(context)
    private val resetListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == "$profile:epoch") resetTime()
    }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == IncognitoMode.KEY || key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY ||
            key == context.getString(R.string.enable_watch_history_key) ||
            key?.endsWith(":enabled") == true || key?.endsWith(":paused") == true || key?.endsWith(":generation") == true
        ) {
            lastSample = null
            elapsedMillis = 0
            resetTime()
        }
    }
    init {
        defaults.registerOnSharedPreferenceChangeListener(listener)
        local.registerOnSharedPreferenceChangeListener(listener)
        kids.registerOnSharedPreferenceChangeListener(kidsListener)
        timeStore.registerOnSharedPreferenceChangeListener(resetListener)
    }
    private var waitingForAutoplay = false
    private var initialToken: RecommendationWorkDispatcher.LearningToken? = null

    @JvmOverloads
    fun start(value: StreamInfo, autoplay: Boolean = false) {
        stop()
        session = TastePlaybackTime.Session()
        resume(value, ProfileManager.getActiveProfileId(context))
        waitingForAutoplay = autoplay
        profile?.let {
            if (autoplay) {
                initialToken = RecommendationWorkDispatcher.captureLearningToken(context, it)
            } else {
                RecommendationWorkDispatcher.watched(context, value, 0, it)
            }
        }
    }

    internal fun startCaptured(value: StreamInfo, profileId: String, token: RecommendationWorkDispatcher.LearningToken?) {
        stop()
        session = TastePlaybackTime.Session()
        resume(value, profileId)
        RecommendationWorkDispatcher.watched(context, value, 0, token)
    }

    /** A decoder rebuild/resume keeps the same playback's initial signal. */
    internal fun resume(value: StreamInfo, profileId: String) {
        info = value
        profile = profileId
        val currentGeneration = KidsMode.generation(context, profileId)
        if (session.kidsGeneration != currentGeneration) resetTime()
        timeEpoch = TastePlaybackTime.epoch(context, profileId)
        privacyTicket = IncognitoMode.capturePublicSession(defaults)
        lastSample = null
        elapsedMillis = 0
    }
    private fun resetTime() {
        pendingTime = 0
        lastSample = null
        session = TastePlaybackTime.Session()
        profile?.let {
            timeEpoch = TastePlaybackTime.epoch(context, it)
            session.kidsGeneration = KidsMode.generation(context, it)
        }
    }

    private fun flushTime() {
        val owner = profile ?: return
        val value = info ?: return
        val millis = pendingTime
        pendingTime = 0
        if (millis > 0 && IncognitoMode.isPublicSessionCurrent(defaults, privacyTicket)) {
            RecommendationWorkDispatcher.playedTime(context, owner, value, millis, session, timeEpoch)
        }
    }

    fun update(playing: Boolean) {
        val value = info ?: return
        val owner = profile ?: return
        if (session.kidsGeneration != KidsMode.generation(context, owner)) resetTime()
        if (KidsMode.isEnabled(context, owner) || !IncognitoMode.isPublicSessionCurrent(defaults, privacyTicket) ||
            profile != ProfileManager.getActiveProfileId(context) || !LocalRecommendations.enabled(context) || LocalRecommendations.setting(context, "paused") ||
            !defaults.getBoolean(context.getString(R.string.enable_watch_history_key), true)
        ) {
            lastSample = null
            elapsedMillis = 0
            pendingTime = 0
            return
        }
        val now = SystemClock.elapsedRealtime()
        // The interval ending at pause/stop was still playing. Consume it exactly once.
        lastSample?.let {
            val delta = (now - it).coerceIn(0, 5000)
            elapsedMillis += delta
            pendingTime += delta
        }
        lastSample = if (playing) now else null
        // Keep partial intervals across pauses. A skip before three seconds must not
        // mark the item watched, train channel/title weights or flush taste statistics.
        if (waitingForAutoplay) {
            if (pendingTime < 3000L) return
            waitingForAutoplay = false
            RecommendationWorkDispatcher.watched(context, value, 0, initialToken)
            initialToken = null
        }
        if (playing) {
            if (pendingTime >= 15000) flushTime()
            if (elapsedMillis >= 15000) {
                val elapsed = elapsedMillis / 1000
                elapsedMillis = 0
                profile?.let { RecommendationWorkDispatcher.watched(context, value, elapsed, it) }
            }
        } else {
            flushTime()
            lastSample = null
        }
    }
    fun stop() {
        update(false)
        waitingForAutoplay = false
        initialToken = null
        pendingTime = 0
        info = null
        privacyTicket = -1L
        lastSample = null
        elapsedMillis = 0
    }
    fun close() {
        stop()
        defaults.unregisterOnSharedPreferenceChangeListener(listener)
        local.unregisterOnSharedPreferenceChangeListener(listener)
        kids.unregisterOnSharedPreferenceChangeListener(kidsListener)
        timeStore.unregisterOnSharedPreferenceChangeListener(resetListener)
    }
}
