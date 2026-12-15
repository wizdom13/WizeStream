package org.schabi.newpipe.local.history

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import java.util.concurrent.atomic.AtomicLong

/** Device-wide history suppression; deliberately independent of service and profile. */
object IncognitoMode {
    const val KEY = "incognito_mode"
    private val generation = AtomicLong()
    private const val PRIVATE_SESSION = -1L

    @JvmStatic
    fun isEnabled(context: Context): Boolean = isEnabled(PreferenceManager.getDefaultSharedPreferences(context))

    @JvmStatic
    fun isEnabled(preferences: SharedPreferences): Boolean = preferences.getBoolean(KEY, false)

    /** In-process admission ticket for automatic work that must not survive a privacy transition. */
    @JvmStatic
    fun capturePublicSession(preferences: SharedPreferences): Long = captureSession(preferences, false)

    private fun captureSession(preferences: SharedPreferences, privateSession: Boolean): Long {
        val ticket = generation.get()
        return if (isSessionCurrent(preferences, ticket, privateSession)) ticket else PRIVATE_SESSION
    }

    /** Runtime-only admission for work that may run in either privacy mode. */
    internal fun captureSession(context: Context, privateSession: Boolean): Long = captureSession(PreferenceManager.getDefaultSharedPreferences(context), privateSession)

    @JvmStatic
    fun capturePublicSession(context: Context): Long = capturePublicSession(PreferenceManager.getDefaultSharedPreferences(context))

    @JvmStatic
    fun isPublicSessionCurrent(preferences: SharedPreferences, ticket: Long): Boolean = isSessionCurrent(preferences, ticket, false)

    private fun isSessionCurrent(preferences: SharedPreferences, ticket: Long, privateSession: Boolean): Boolean = ticket >= 0L &&
        ticket % 2L == 0L && generation.get() == ticket &&
        isEnabled(preferences) == privateSession && generation.get() == ticket

    internal fun isSessionCurrent(context: Context, ticket: Long, privateSession: Boolean): Boolean = isSessionCurrent(PreferenceManager.getDefaultSharedPreferences(context), ticket, privateSession)

    @JvmStatic
    fun isPublicSessionCurrent(context: Context, ticket: Long): Boolean = isPublicSessionCurrent(PreferenceManager.getDefaultSharedPreferences(context), ticket)

    @JvmStatic
    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        if (isEnabled(preferences) == enabled) return
        // Odd generations are transitions. Readers must never block a preference callback
        // while holding a playback or database lock.
        generation.incrementAndGet()
        try {
            ScreenStateSession.clearRotations()
            preferences.edit().putBoolean(KEY, enabled).apply()
        } finally {
            generation.incrementAndGet()
        }
    }
}
