/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.content.Context
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import org.schabi.newpipe.R

/** Presentation-only state: the real preferences, navigation and search index stay intact. */
class ExpandableSettingsGroups(private val screen: PreferenceScreen) {
    private val context = screen.context
    private val state = context.getSharedPreferences("settings_navigation_groups", Context.MODE_PRIVATE)
    private val headers = mutableMapOf<String, Preference>()
    private val children = mutableMapOf<String, List<Preference>>()

    init {
        val original = (0 until screen.preferenceCount).map(screen::getPreference)
        var order = 0
        for (group in groups) {
            val rows = group.destinations.mapNotNull { destination ->
                original.firstOrNull { it.fragment == destination.name }
            }.toMutableList()
            if (group.key == "advanced") {
                rows += original.filter { row -> groups.none { entry -> entry.destinations.any { it.name == row.fragment } } }
            }
            if (rows.isEmpty()) continue
            val header = Preference(context).apply {
                key = "settings_group_" + group.key
                isPersistent = false
                setTitle(group.title)
                setIcon(R.drawable.ic_arrow_drop_down)
                isIconSpaceReserved = true
                this.order = order++
                setOnPreferenceClickListener {
                    setExpanded(group.key, !isExpanded(group.key))
                    true
                }
            }
            screen.addPreference(header)
            headers[group.key] = header
            children[group.key] = rows
            rows.forEach { it.order = order++ }
            render(group.key)
        }
    }

    private fun isExpanded(key: String): Boolean = state.getBoolean(key, key == "essential")

    fun setExpanded(key: String, expanded: Boolean) {
        if (key !in headers) return
        state.edit().putBoolean(key, expanded).apply()
        render(key)
    }

    fun expandFor(destination: String) {
        val group = groups.firstOrNull { entry -> entry.destinations.any { it.name == destination } }
            ?: groups.firstOrNull { it.key == nestedDestinations[destination] }
        group?.let { setExpanded(it.key, true) }
    }

    private fun render(key: String) {
        val expanded = isExpanded(key)
        val header = headers.getValue(key)
        val rows = children.getValue(key)
        header.setIcon(if (expanded) R.drawable.ic_arrow_drop_up else R.drawable.ic_arrow_drop_down)
        header.summary = context.getString(
            if (expanded) R.string.settings_group_expanded else R.string.settings_group_collapsed,
            rows.size
        )
        rows.forEach { it.isVisible = expanded }
    }

    private data class Group(val key: String, val title: Int, val destinations: List<Class<*>>)

    companion object {
        private val groups = listOf(
            Group(
                "essential",
                R.string.settings_group_essential,
                listOf(
                    ProfilesSettingsFragment::class.java,
                    BackupRestoreSettingsFragment::class.java,
                    TvRemoteSettingsFragment::class.java,
                    UpdateSettingsFragment::class.java,
                    DeviceSyncSettingsFragment::class.java
                )
            ),
            Group(
                "playback",
                R.string.settings_group_playback,
                listOf(
                    VideoAudioSettingsFragment::class.java,
                    DownloadSettingsFragment::class.java,
                    LocalMediaSettingsFragment::class.java,
                    SponsorBlockSettingsFragment::class.java,
                    NotificationsSettingsFragment::class.java
                )
            ),
            Group("appearance", R.string.settings_group_appearance, listOf(AppearanceSettingsFragment::class.java)),
            Group(
                "content",
                R.string.settings_group_content,
                listOf(
                    ContentSettingsFragment::class.java,
                    PluginSettingsFragment::class.java
                )
            ),
            Group(
                "advanced",
                R.string.settings_group_advanced,
                listOf(
                    HistorySettingsFragment::class.java,
                    ProxySettingsFragment::class.java,
                    LearningSettingsFragment::class.java,
                    DebugSettingsFragment::class.java
                )
            )
        )

        internal fun groupFor(destination: String): String? = groups.firstOrNull { group ->
            group.destinations.any { it.name == destination }
        }?.key ?: nestedDestinations[destination]

        private val nestedDestinations = mapOf(
            ThemePackSettingsFragment::class.java.name to "appearance",
            ManageServicesFragment::class.java.name to "content",
            VimeoSettingsFragment::class.java.name to "content",
            ContentBlockingSettingsFragment::class.java.name to "content",
            HistoryPortabilitySettingsFragment::class.java.name to "advanced",
            PlayerNotificationSettingsFragment::class.java.name to "playback",
            ExoPlayerSettingsFragment::class.java.name to "playback",
            SponsorBlockCategoriesSettingsFragment::class.java.name to "playback"
        )
    }
}
