/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.content.Context
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import androidx.core.widget.doAfterTextChanged
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.function.Consumer
import org.schabi.newpipe.R
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.preferencesearch.PreferenceSearchItem

/** Shortcuts into the current settings index. Never duplicate preference values or widgets. */
class PinnedSettings(private val screen: PreferenceScreen, private val open: Consumer<PreferenceSearchItem>) {
    private val context = screen.context
    private val state = context.getSharedPreferences("settings_navigation_groups", Context.MODE_PRIVATE)
    private val owner = ProfileManager.getActiveProfileId(context)
    private val storageKey = "pins:$owner"
    private val expandedKey = "expanded:$storageKey"
    private val choices = SettingsIndicatorIndex.entries(context).filter { it.hasData() }.sortedBy { it.title }
    private val shortcuts = mutableListOf<Preference>()
    private val header = Preference(context).apply {
        key = "settings_pinned_header"
        isPersistent = false
        order = -3
        setTitle(R.string.settings_pins)
        setOnPreferenceClickListener {
            state.edit().putBoolean(expandedKey, !expanded()).apply()
            render()
            true
        }
    }
    private val manage = Preference(context).apply {
        key = "settings_manage_pins"
        isPersistent = false
        order = -1
        setTitle(R.string.settings_manage_pins)
        setOnPreferenceClickListener {
            choose()
            true
        }
    }

    init {
        screen.addPreference(header)
        screen.addPreference(manage)
        render()
    }

    private fun expanded() = state.getBoolean(expandedKey, false)

    private fun id(item: PreferenceSearchItem) = context.resources.getResourceEntryName(item.searchIndexItemResId) + ":" + item.key

    private fun selected() = state.getStringSet(storageKey, emptySet()).orEmpty()

    private fun render() {
        shortcuts.forEach { screen.removePreference(it) }
        shortcuts.clear()
        val expanded = expanded()
        val ids = selected()
        val rows = choices.filter { id(it) in ids }
        header.setIcon(if (expanded) R.drawable.ic_arrow_drop_up else R.drawable.ic_arrow_drop_down)
        header.summary = context.getString(if (expanded) R.string.settings_group_expanded else R.string.settings_group_collapsed, rows.size)
        manage.isVisible = expanded
        if (!expanded) return
        for (item in rows) {
            val link = Preference(context).apply {
                isPersistent = false
                order = -2
                title = item.title
                summary = item.breadcrumbs
                setOnPreferenceClickListener {
                    if (owner == ProfileManager.getActiveProfileId(context)) open.accept(item)
                    true
                }
            }
            shortcuts.add(link)
            screen.addPreference(link)
        }
    }

    private fun choose() {
        val pending = selected().toMutableSet()
        val filter = EditText(context).apply {
            setHint(R.string.search)
            setSingleLine()
        }
        val list = ListView(context).apply { choiceMode = ListView.CHOICE_MODE_MULTIPLE }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val margin = (16 * resources.displayMetrics.density).toInt()
            setPadding(margin, 0, margin, 0)
            addView(filter)
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        fun populate(query: String) {
            val visible = choices.filter { it.title.contains(query, true) || it.breadcrumbs.contains(query, true) }
            list.clearChoices()
            val labels = visible.map {
                listOf(it.title, it.breadcrumbs).filter(String::isNotBlank).joinToString(" · ")
            }
            list.adapter = ArrayAdapter(context, android.R.layout.simple_list_item_multiple_choice, labels)
            visible.forEachIndexed { i, item -> list.setItemChecked(i, id(item) in pending) }
            list.setOnItemClickListener { _, _, i, _ ->
                val key = id(visible[i])
                if (list.isItemChecked(i)) pending.add(key) else pending.remove(key)
            }
        }
        populate("")
        filter.doAfterTextChanged { populate(it.toString().trim()) }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.settings_manage_pins)
            .setView(content)
            .setPositiveButton(R.string.save) { _, _ ->
                if (owner == ProfileManager.getActiveProfileId(context)) {
                    state.edit().putStringSet(storageKey, pending.toSet()).apply()
                    render()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
