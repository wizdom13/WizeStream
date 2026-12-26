/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.os.ConfigurationCompat
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.disposables.Disposable
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.CommentTranslationProvider.Callback
import org.schabi.newpipe.util.CommentTranslationProvider.Failure

/**
 * Main-thread-owned, best-effort translation for one visible playback surface.
 * Rendering always has the original text available. A reset retires the source,
 * its pending work, and its cache together; results never carry row/view callbacks.
 */
internal class RealtimeTranslationSession(
    private val request: (String, (String?) -> Unit) -> Disposable,
    private val now: () -> Long,
    private val scheduleTimeout: (Long, Runnable) -> Disposable,
    private val targetKey: () -> String?,
    private val onChanged: Runnable
) : AutoCloseable {
    private class Work(val text: String, var deadline: Long, val hardDeadline: Long) {
        var request: Disposable? = null
        var timeout: Disposable? = null
        var timeoutVersion = 0L
        val cutoff: Long get() = minOf(deadline, hardDeadline)
    }

    private data class CacheEntry(val translation: String?, val failedAt: Long)

    private val pending = LinkedHashMap<String, Long>()
    private val cache = LinkedHashMap<String, CacheEntry>(MAX_CACHE, 0.75f, true)
    private var active: Work? = null
    private var target = targetKey()
    private var closed = false

    internal val pendingCount: Int get() = pending.size
    internal val cacheCount: Int get() = cache.size
    internal val hasActiveRequest: Boolean get() = active != null

    /** Cache-only lookup for rendering; never schedules work. */
    fun displayText(text: String): String {
        refreshTarget()
        return if (closed) text else cache[text]?.translation ?: text
    }

    /**
     * Offer an original text value only while it is useful. The caller supplies
     * elapsed-realtime deadlines and can always render [displayText] immediately.
     */
    fun offer(text: String, deadline: Long) {
        refreshTarget()
        val currentTime = now()
        if (closed || target == null || text.isBlank() || text.length > MAX_INPUT || deadline <= currentTime) return
        // Apply the same failure cooldown as a delivered timeout if the timer is delayed.
        active?.takeIf { it.cutoff <= currentTime }?.let { expired ->
            retireActive()
            if (currentTime < expired.deadline) rememberResult(expired.text, null, currentTime)
        }
        cache[text]?.let { cached ->
            if (cached.translation != null || currentTime - cached.failedAt < FAILURE_CACHE_MS) {
                startNext()
                return
            }
            cache.remove(text)
        }
        val running = active
        if (running?.text == text) {
            val previousCutoff = running.cutoff
            running.deadline = maxOf(running.deadline, deadline)
            if (running.cutoff > previousCutoff) scheduleWorkTimeout(running, currentTime)
            return
        }
        val previousDeadline = pending.remove(text)
        pending[text] = maxOf(previousDeadline ?: deadline, deadline)
        while (pending.size > MAX_PENDING) pending.remove(pending.keys.first())
        startNext()
    }

    /** Keep cached translations, but stop work that is no longer visible on any caption track. */
    fun retainPendingTexts(texts: Set<String>) {
        refreshTarget()
        if (closed) return
        pending.keys.retainAll(texts)
        if (active?.text?.let { it !in texts } == true) retireActive()
        startNext()
    }

    private fun refreshTarget() {
        val current = targetKey()
        if (current != target) {
            target = current
            reset()
        }
    }

    private fun startNext() {
        if (closed || active != null) return
        refreshTarget()
        if (target == null) return
        while (pending.isNotEmpty()) {
            val entry = pending.entries.last()
            val text = entry.key
            val deadline = entry.value
            pending.remove(text)
            val currentTime = now()
            if (deadline <= currentTime) continue
            val work = Work(text, deadline, currentTime + MAX_REQUEST_MS)
            active = work
            scheduleWorkTimeout(work, currentTime)
            val submitted = try {
                request(text) { translated -> complete(work, translated) }
            } catch (_: RuntimeException) {
                complete(work, null)
                null
            }
            // A backend may report unsupported input synchronously.
            if (active === work) work.request = submitted else submitted?.dispose()
            return
        }
    }

    /** Release the slot when a cue expires, without extending the backend's fixed time budget. */
    private fun scheduleWorkTimeout(work: Work, currentTime: Long) {
        val version = ++work.timeoutVersion
        work.timeout?.dispose()
        work.timeout = scheduleTimeout(
            (work.cutoff - currentTime).coerceAtLeast(0L),
            Runnable {
                if (work.timeoutVersion == version) complete(work, null)
            }
        )
    }

    private fun complete(work: Work, translation: String?) {
        if (closed || active !== work) return
        retireActive()
        if (targetKey() != target) {
            refreshTarget()
            return
        }
        val completedAt = now()
        if (completedAt < work.deadline) {
            val translated = translation?.takeIf {
                completedAt < work.hardDeadline && it.isNotBlank() && it.length <= MAX_OUTPUT && it != work.text
            }
            rememberResult(work.text, translated, completedAt)
            if (translated != null) onChanged.run()
        }
        startNext()
    }

    private fun rememberResult(text: String, translation: String?, completedAt: Long) {
        cache[text] = CacheEntry(translation, completedAt)
        while (cache.size > MAX_CACHE) cache.remove(cache.keys.first())
    }

    private fun retireActive() {
        val retired = active
        active = null
        retired?.timeout?.dispose()
        retired?.request?.dispose()
    }

    /** Use on source, profile, seek-generation, or enablement changes. */
    fun reset() {
        retireActive()
        pending.clear()
        cache.clear()
    }

    override fun close() {
        closed = true
        reset()
    }

    companion object {
        const val MAX_PENDING = 16
        const val MAX_CACHE = 128
        const val MAX_INPUT = 1024
        const val MAX_OUTPUT = 2048
        const val MAX_REQUEST_MS = 2000L
        const val FAILURE_CACHE_MS = 30_000L

        fun create(context: Context, onChanged: Runnable): RealtimeTranslationSession {
            val appContext = context.applicationContext
            val handler = Handler(Looper.getMainLooper())
            val preferences = PreferenceManager.getDefaultSharedPreferences(appContext)
            return RealtimeTranslationSession(
                { text, callback ->
                    CommentTranslationProvider.requestPlatformTranslation(
                        appContext,
                        text,
                        object : Callback {
                            override fun onSuccess(translatedText: String) = callback(translatedText)

                            override fun onFailure(failure: Failure) = callback(null)
                        }
                    )
                },
                SystemClock::elapsedRealtime,
                { delay, timeout ->
                    handler.postDelayed(timeout, delay)
                    Disposable.fromAction { handler.removeCallbacks(timeout) }
                },
                {
                    // A private interval also invalidates older work if both switches occur
                    // between two render calls. Never submit automatic private text.
                    val ticket = IncognitoMode.capturePublicSession(preferences)
                    if (ticket < 0) {
                        null
                    } else {
                        val profile = preferences.getString(ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY, null)
                        val locale = ConfigurationCompat.getLocales(appContext.resources.configuration)[0]?.toLanguageTag().orEmpty()
                        "$ticket:$profile:$locale"
                    }
                },
                onChanged
            )
        }
    }
}
