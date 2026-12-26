package org.schabi.newpipe.player.helper

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R

/** Shared playback-parameter preference values used by the dialog and player gestures. */
object PlaybackParameterPreferences {
    const val STEP_1_PERCENT = 0.01f
    const val STEP_5_PERCENT = 0.05f
    const val STEP_10_PERCENT = 0.10f
    const val STEP_25_PERCENT = 0.25f
    const val DEFAULT_ADJUSTMENT_STEP = STEP_25_PERCENT

    private val supportedAdjustmentSteps = floatArrayOf(
        STEP_1_PERCENT,
        STEP_5_PERCENT,
        STEP_10_PERCENT,
        STEP_25_PERCENT
    )

    internal fun parseSteps(input: String?): FloatArray? {
        if (input.isNullOrBlank()) return supportedAdjustmentSteps.copyOf()
        val values = input.trim().split(Regex("[,،;；，\\s]+")).map {
            it.toIntOrNull()?.takeIf { percent -> percent in 1..100 } ?: return null
        }
        if (values.size != 4 || values.distinct().size != 4) return null
        return values.map { it / 100f }.toFloatArray()
    }

    @JvmStatic
    fun steps(context: Context): FloatArray {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val entered = runCatching { preferences.getString(context.getString(R.string.playback_step_choices_key), null) }.getOrNull()
        return parseSteps(entered) ?: supportedAdjustmentSteps.copyOf()
    }

    /** Returns the selected adjustment step, falling back when stored data is unsupported. */
    @JvmStatic
    fun getAdjustmentStep(context: Context): Float {
        val choices = steps(context)
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val stored = runCatching {
            preferences.getFloat(context.getString(R.string.adjustment_step_key), choices.last())
        }.getOrDefault(choices.last())
        if (choices.any { it == stored }) return stored
        if (choices.contentEquals(supportedAdjustmentSteps)) return sanitizeAdjustmentStep(stored)
        return choices.last()
    }

    /** Restricts an adjustment step to the values exposed by the playback-parameter dialog. */
    @JvmStatic
    fun sanitizeAdjustmentStep(adjustmentStep: Float): Float {
        // Older builds offered a 100% step; use a smaller visible choice for that selection.
        if (java.lang.Float.compare(adjustmentStep, 1.00f) == 0) return STEP_10_PERCENT
        return supportedAdjustmentSteps.firstOrNull {
            java.lang.Float.compare(adjustmentStep, it) == 0
        } ?: DEFAULT_ADJUSTMENT_STEP
    }
}
