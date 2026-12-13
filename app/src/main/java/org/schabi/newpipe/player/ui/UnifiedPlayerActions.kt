package org.schabi.newpipe.player.ui

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R

/** Keep the existing preference keys, and migrate the legacy chapter switch on save. */
internal object UnifiedPlayerActions {
    const val LEGACY_CHAPTER_KEY = "player_overlay_chapter_navigation"
    const val CHAPTER_HIDDEN_KEY = "player_overlay_hidden_chapter_actions"
    val chapterKeys = setOf("previous_chapter", "next_chapter")

    fun chapterHidden(context: Context): Set<String> {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        return if (prefs.contains(CHAPTER_HIDDEN_KEY)) {
            prefs.getStringSet(CHAPTER_HIDDEN_KEY, emptySet()).orEmpty().intersect(chapterKeys)
        } else {
            legacyChapterHidden(prefs.getBoolean(LEGACY_CHAPTER_KEY, false))
        }
    }

    fun legacyChapterHidden(enabled: Boolean): Set<String> = if (enabled) emptySet() else chapterKeys

    fun hidden(context: Context): Set<String> = PlayerActionVisibility.hidden(context) + chapterHidden(context)

    fun canHide(key: String): Boolean = key in chapterKeys || PlayerActionVisibility.actions.any { it.key == key }

    fun save(context: Context, order: List<String>, hidden: Set<String>) {
        val chapters = hidden.intersect(chapterKeys)
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(
                context.getString(R.string.portrait_player_actions_key),
                PortraitPlayerActions.normalize(order.joinToString(",")).joinToString(",")
            )
            .putStringSet(PlayerActionVisibility.preferenceKey(context), PlayerActionVisibility.normalize(hidden))
            .putStringSet(CHAPTER_HIDDEN_KEY, chapters)
            .putBoolean(LEGACY_CHAPTER_KEY, chapters.size < chapterKeys.size)
            .apply()
    }
}
