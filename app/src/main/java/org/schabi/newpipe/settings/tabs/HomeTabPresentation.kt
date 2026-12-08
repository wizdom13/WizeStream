/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.tabs

import android.content.Context
import android.text.InputFilter
import android.widget.FrameLayout
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONArray
import org.schabi.newpipe.R
import org.schabi.newpipe.database.LocalItem.LocalItemType
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.views.AccentColorPicker

/** Presentation only: never rename the underlying channel, playlist or group. */
object HomeTabPresentation {
    private const val PREFIX = "home_tab_presentation_"
    private const val MAX_LABEL_LENGTH = 60

    enum class DisplayMode {
        DEFAULT,
        ICON_ONLY,
        TEXT_ONLY,
        ICON_AND_TEXT
    }

    data class Snapshot(val mode: DisplayMode, val labels: List<String?>, val colors: List<Int?>)

    /** The activity can keep its navigation views after a Home fragment is recreated. */
    @JvmStatic
    fun originalIconSize(navigation: NavigationBarView): Int {
        val cached = navigation.getTag(R.id.home_tab_original_icon_size) as? Int
        if (cached != null) return cached
        return navigation.itemIconSize.also { navigation.setTag(R.id.home_tab_original_icon_size, it) }
    }

    @JvmStatic
    fun capture(context: Context, tabs: List<Tab>): Snapshot {
        val owner = ProfileManager.getActiveProfileId(context)
        return Snapshot(mode(context, owner), tabs.map { label(context, owner, it) }, tabs.map { color(context, owner, it) })
    }

    @JvmStatic
    fun customLabel(context: Context, tab: Tab): String? = label(context, ProfileManager.getActiveProfileId(context), tab)

    @JvmStatic
    fun customColor(context: Context, tab: Tab): Int? = color(context, ProfileManager.getActiveProfileId(context), tab)

    // Use actual content identities, not positions, translated names or chosen icons.
    internal fun identity(tab: Tab): String {
        val key = JSONArray().put(tab.tabId)
        when (tab) {
            is Tab.KioskTab -> key.put(tab.kioskServiceId).put(tab.kioskId)

            is Tab.ChannelTab -> key.put(tab.channelServiceId).put(tab.channelUrl)

            is Tab.PlaylistTab -> if (tab.playlistType == LocalItemType.PLAYLIST_LOCAL_ITEM) {
                key.put("local").put(tab.playlistId)
            } else {
                key.put("remote").put(tab.playlistServiceId).put(tab.playlistUrl)
            }

            is Tab.FeedGroupTab -> key.put(tab.feedGroupId)
        }
        return key.toString()
    }

    private fun prefix(owner: String) = "$PREFIX$owner:"
    private fun labelKey(owner: String, tab: Tab) = prefix(owner) + "label:" + identity(tab)
    private fun modeKey(owner: String) = prefix(owner) + "mode"
    private fun colorKey(owner: String, tab: Tab) = prefix(owner) + "color:" + identity(tab)
    private fun prefs(context: Context) = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)

    private fun label(context: Context, owner: String, tab: Tab): String? = runCatching { prefs(context).getString(labelKey(owner, tab), null) }
        .getOrNull()?.takeIf(::validLabel)

    private fun mode(context: Context, owner: String): DisplayMode = runCatching { DisplayMode.valueOf(prefs(context).getString(modeKey(owner), null).orEmpty()) }
        .getOrDefault(DisplayMode.DEFAULT)

    private fun color(context: Context, owner: String, tab: Tab): Int? = runCatching { prefs(context).getInt(colorKey(owner, tab), 0) }.getOrNull()?.takeIf { it ushr 24 == 255 }

    private fun validLabel(label: String) = label.isNotBlank() && label.length <= MAX_LABEL_LENGTH && label.none(Char::isISOControl)

    private fun canEdit(context: Context, owner: String): Boolean = ProfileManager.getActiveProfileId(context) == owner &&
        ProfileManager.getProfile(context, owner) != null &&
        !KidsMode.requiresParentAccess(context)

    internal fun saveLabel(context: Context, owner: String, tab: Tab, text: String): Boolean {
        val normalized = text.trim()
        if (!canEdit(context, owner) || (normalized.isNotEmpty() && !validLabel(normalized))) return false
        prefs(context).edit().apply {
            if (normalized.isEmpty()) {
                remove(labelKey(owner, tab))
            } else {
                putString(labelKey(owner, tab), normalized)
            }
        }.apply()
        return true
    }

    internal fun saveMode(context: Context, owner: String, mode: DisplayMode): Boolean {
        if (!canEdit(context, owner)) return false
        prefs(context).edit().apply {
            if (mode == DisplayMode.DEFAULT) {
                remove(modeKey(owner))
            } else {
                putString(modeKey(owner), mode.name)
            }
        }.apply()
        return true
    }

    internal fun saveColor(context: Context, owner: String, tab: Tab, color: Int?): Boolean {
        if (!canEdit(context, owner) || (color != null && color ushr 24 != 255)) return false
        prefs(context).edit().apply {
            if (color == null) {
                remove(colorKey(owner, tab))
            } else {
                putInt(colorKey(owner, tab), color)
            }
        }.apply()
        return true
    }

    @JvmStatic
    fun showColorDialog(context: Context, tab: Tab, onChanged: Runnable): Runnable? {
        val owner = ProfileManager.getActiveProfileId(context)
        if (!canEdit(context, owner)) return null
        val picker = AccentColorPicker(context)
        picker.show(color(context, owner, tab)) { selected ->
            if (saveColor(context, owner, tab, selected)) onChanged.run()
        }
        return Runnable { picker.close() }
    }

    @JvmStatic
    fun resetActiveProfile(context: Context) {
        val owner = ProfileManager.getActiveProfileId(context)
        if (canEdit(context, owner)) clearProfile(context, owner)
    }

    @JvmStatic
    fun clearProfile(context: Context, owner: String) {
        val preferences = prefs(context)
        val editor = preferences.edit()
        preferences.all.keys.filter { it.startsWith(prefix(owner)) }.forEach(editor::remove)
        editor.apply()
    }

    @JvmStatic
    fun showLabelDialog(context: Context, tab: Tab, onChanged: Runnable) {
        val owner = ProfileManager.getActiveProfileId(context)
        if (!canEdit(context, owner)) return
        val input = TextInputEditText(context).apply {
            setSingleLine(true)
            filters = arrayOf(InputFilter.LengthFilter(MAX_LABEL_LENGTH))
            setText(label(context, owner, tab).orEmpty())
            setSelection(length())
        }
        val field = TextInputLayout(context).apply {
            hint = context.getString(R.string.home_tab_label_hint)
            addView(input)
        }
        val container = FrameLayout(context).apply {
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding / 2, padding, 0)
            addView(
                field,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.home_tab_rename_title)
            .setMessage(context.getString(R.string.home_tab_original_name, tab.getTabName(context)))
            .setView(container)
            .setNeutralButton(R.string.home_tab_use_default_name) { _, _ ->
                if (saveLabel(context, owner, tab, "")) onChanged.run()
            }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                if (saveLabel(context, owner, tab, input.text.toString())) onChanged.run()
            }
            .show()
    }

    @JvmStatic
    fun showDisplayDialog(context: Context) {
        val owner = ProfileManager.getActiveProfileId(context)
        if (!canEdit(context, owner)) return
        val choices = DisplayMode.entries
        val labels = listOf(
            R.string.home_tab_display_default,
            R.string.home_tab_display_icons,
            R.string.home_tab_display_text,
            R.string.home_tab_display_icons_text
        ).map(context::getString).toTypedArray()
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.home_tab_display_title)
            .setSingleChoiceItems(labels, choices.indexOf(mode(context, owner))) { dialog, which ->
                saveMode(context, owner, choices[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
