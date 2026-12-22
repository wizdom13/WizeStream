/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.preference.PreferenceManager

/** Bounded streaming buffers; source preparation is a separate queue policy, not a disk cache. */
object PlaybackBufferSettings {
    const val MODE = "playback_buffer_preset"
    const val MIN = "playback_buffer_min_ms"
    const val MAX = "playback_buffer_max_ms"
    const val START = "playback_buffer_start_ms"
    const val REBUFFER = "playback_buffer_rebuffer_ms"
    const val MEMORY = "playback_buffer_memory_mib"
    const val AHEAD = "playback_prepare_ahead"
    const val UNMETERED = "playback_prepare_unmetered"
    const val ORIGINAL = "original"
    const val DATA_SAVER = "data_saver"
    const val RESILIENT = "resilient"
    const val CUSTOM = "custom"

    data class Configuration(
        val minMs: Int,
        val maxMs: Int,
        val startMs: Int,
        val rebufferMs: Int,
        val memoryMiB: Int,
        val prepareAhead: Int,
        val unmeteredOnly: Boolean
    ) {
        fun isValid() = minMs in 1_000..60_000 && maxMs in minMs..120_000 &&
            startMs in 100..10_000 && rebufferMs in 100..20_000 &&
            minMs >= startMs && minMs >= rebufferMs && memoryMiB in 8..128 && prepareAhead in 0..2
    }

    val customDefaults = Configuration(50_000, 50_000, 1_000, 2_000, 64, 1, true)
    val saver = Configuration(5_000, 15_000, 1_000, 3_000, 16, 0, true)
    val resilient = Configuration(30_000, 90_000, 2_000, 5_000, 64, 1, true)

    fun selected(preferences: SharedPreferences): String = preferences.getString(MODE, ORIGINAL)
        ?.takeIf { it in listOf(ORIGINAL, DATA_SAVER, RESILIENT, CUSTOM) } ?: ORIGINAL

    /** null intentionally means the complete, unmodified Media3 defaults. */
    fun configuration(preferences: SharedPreferences): Configuration? = configuration(preferences, selected(preferences))

    private fun configuration(preferences: SharedPreferences, mode: String): Configuration? = when (mode) {
        DATA_SAVER -> saver

        RESILIENT -> resilient

        CUSTOM -> Configuration(
            preferences.getInt(MIN, customDefaults.minMs),
            preferences.getInt(MAX, customDefaults.maxMs),
            preferences.getInt(START, customDefaults.startMs),
            preferences.getInt(REBUFFER, customDefaults.rebufferMs),
            preferences.getInt(MEMORY, customDefaults.memoryMiB),
            preferences.getInt(AHEAD, customDefaults.prepareAhead),
            preferences.getBoolean(UNMETERED, true)
        ).takeIf(Configuration::isValid) ?: customDefaults

        else -> null
    }

    fun createLoadControl(context: Context): DefaultLoadControl = createLoadControl(configuration(PreferenceManager.getDefaultSharedPreferences(context)))

    internal fun controller(context: Context): LoadController {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val mode = selected(preferences)
        val configuration = configuration(preferences, mode)
        val rebufferMs = when (mode) {
            RESILIENT, CUSTOM -> configuration?.rebufferMs
            else -> null
        }
        return LoadController(createLoadControl(configuration), rebufferMs ?: 0)
    }

    internal fun createLoadControl(configuration: Configuration?): DefaultLoadControl {
        if (configuration == null || !configuration.isValid()) return DefaultLoadControl()
        return DefaultLoadControl.Builder()
            .setBufferDurationsMsForStreaming(configuration.minMs, configuration.maxMs, configuration.startMs, configuration.rebufferMs)
            .setTargetBufferBytes(configuration.memoryMiB * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholdsForStreaming(false)
            .build()
    }

    /** Rechecked before new queue work so moving onto a metered network stops new lookahead. */
    @JvmStatic
    fun preparationWindow(context: Context): Int {
        val configuration = configuration(PreferenceManager.getDefaultSharedPreferences(context)) ?: return 1
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val metered = runCatching {
            if (connectivity?.activeNetwork == null) null else connectivity.isActiveNetworkMetered
        }.getOrNull()
        return preparationWindow(configuration, metered)
    }

    internal fun preparationWindow(configuration: Configuration, metered: Boolean?): Int = if (configuration.unmeteredOnly && metered != false) 0 else configuration.prepareAhead.coerceIn(0, 2)

    fun saveCustom(preferences: SharedPreferences, configuration: Configuration): Boolean {
        if (!configuration.isValid()) return false
        preferences.edit().putString(MODE, CUSTOM)
            .putInt(MIN, configuration.minMs).putInt(MAX, configuration.maxMs)
            .putInt(START, configuration.startMs).putInt(REBUFFER, configuration.rebufferMs)
            .putInt(MEMORY, configuration.memoryMiB).putInt(AHEAD, configuration.prepareAhead)
            .putBoolean(UNMETERED, configuration.unmeteredOnly).apply()
        return true
    }
}
