/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.google.android.material.color.MaterialColors
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.preferencesearch.PreferenceSearchItem

/** Stable preference identities, never localized labels or Android resource ID numbers. */
internal data class NewSettingState(val version: Int, val known: Set<String>, val unseen: Set<String>) {
    fun update(version: Int, available: Set<String>): NewSettingState {
        if (version < this.version) return this
        val additions = if (version > this.version) available - known else emptySet()
        return NewSettingState(version, known + available, unseen + additions)
    }

    fun acknowledge(id: String): NewSettingState = copy(unseen = unseen - id)
}

class NewSettingsTracker(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("new_settings_indicators", Context.MODE_PRIVATE)
    private val entries = SettingsIndicatorIndex.entries(context)
    private val entryIds = entries.associateWith(::identity)
    private var indicatorSnapshot: IndicatorSnapshot? = null

    private data class IndicatorSnapshot(
        val ids: Set<String>,
        val items: List<PreferenceSearchItem>,
        val keys: Map<String, Int>,
        val fragments: Map<String, Int>,
        val groups: Map<String, Int>
    )

    init {
        synchronized(LOCK) {
            val available = entryIds.values.toSet()
            val previousVersion = prefs.getInt("version", 0)
            val previous = NewSettingState(
                previousVersion,
                prefs.getStringSet("known", emptySet()).orEmpty().toSet(),
                prefs.getStringSet("unseen", emptySet()).orEmpty().toSet()
            )
            val next = if (previousVersion == 0) {
                // Existing installations predate this tracker. Seed only known recent additions.
                val updated = runCatching {
                    val info = app.packageManager.getPackageInfo(app.packageName, 0)
                    info.lastUpdateTime > info.firstInstallTime
                }.getOrDefault(false)
                val initial = if (updated) entries.filter { it.key in recentKeys(context) }.map(::identity).toSet() else emptySet()
                NewSettingState(BuildConfig.VERSION_CODE, available, initial)
            } else {
                previous.update(BuildConfig.VERSION_CODE, available)
            }
            if (next != previous) {
                prefs.edit().putInt("version", next.version)
                    .putStringSet("known", next.known).putStringSet("unseen", next.unseen).apply()
            }
        }
    }

    private fun identity(item: PreferenceSearchItem): String = app.resources.getResourceEntryName(item.searchIndexItemResId) + ":" + item.key

    private fun unseenIds(): Set<String> = prefs.getStringSet("unseen", emptySet()).orEmpty()

    fun unseen(): List<PreferenceSearchItem> = indicators().items

    private fun indicators(): IndicatorSnapshot {
        val ids = unseenIds()
        indicatorSnapshot?.let { if (it.ids == ids) return it }
        val items = entries.filter { entryIds.getValue(it) in ids }.sortedWith(compareBy({ it.breadcrumbs }, { it.title }))
        val keys = mutableMapOf<String, Int>()
        val fragments = mutableMapOf<String, Int>()
        val groups = mutableMapOf<String, Int>()
        fun increment(counts: MutableMap<String, Int>, key: String) {
            counts[key] = (counts[key] ?: 0) + 1
        }
        for (item in items) {
            increment(keys, item.key)
            val destination = destination(item) ?: continue
            increment(fragments, destination)
            nestedParent(destination)?.let { increment(fragments, it) }
            ExpandableSettingsGroups.groupFor(destination)?.let { increment(groups, it) }
        }
        return IndicatorSnapshot(ids.toSet(), items, keys, fragments, groups).also { indicatorSnapshot = it }
    }

    fun acknowledge(item: PreferenceSearchItem): Boolean = synchronized(LOCK) {
        val id = identity(item)
        val old = unseenIds()
        if (id !in old) return@synchronized false
        prefs.edit().putStringSet("unseen", old - id).apply()
        true
    }

    fun acknowledgeAll() = synchronized(LOCK) {
        prefs.edit().putStringSet("unseen", emptySet()).apply()
    }

    private fun destination(item: PreferenceSearchItem): String? = SettingsResourceRegistry.getInstance()
        .getFragmentClass(item.searchIndexItemResId)?.name

    fun decorate(preference: Preference, title: TextView?) {
        if (title == null) return
        val indicators = indicators()
        val key = preference.key
        val fragment = preference.fragment
        val count = when {
            key?.startsWith("settings_group_") == true -> indicators.groups[key.removePrefix("settings_group_")]
            fragment != null -> indicators.fragments[fragment]
            else -> key?.let { indicators.keys[it] }
        } ?: 0
        if (count == 0) return
        val suffix = if (fragment != null || key?.startsWith("settings_group_") == true) {
            "  " + app.getString(R.string.settings_new_count, count)
        } else {
            "  •"
        }
        val original = title.text
        val color = MaterialColors.getColor(title, com.google.android.material.R.attr.colorPrimary, title.currentTextColor)
        title.text = SpannableStringBuilder(original).append(suffix).apply {
            setSpan(ForegroundColorSpan(color), original.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    companion object {
        private val LOCK = Any()

        private fun recentKeys(context: Context): Set<String> = listOf(
            R.string.local_media_tap_queue_key,
            R.string.danmaku_realtime_translation_key,
            R.string.blocked_keywords_preview_key
        ).map(context::getString).toSet() + "prefer_original_video_titles"

        private fun nestedParent(destination: String): String? = when (destination) {
            ThemePackSettingsFragment::class.java.name -> AppearanceSettingsFragment::class.java.name

            ManageServicesFragment::class.java.name, VimeoSettingsFragment::class.java.name,
            ContentBlockingSettingsFragment::class.java.name -> ContentSettingsFragment::class.java.name

            HistoryPortabilitySettingsFragment::class.java.name -> HistorySettingsFragment::class.java.name

            PlayerNotificationSettingsFragment::class.java.name -> NotificationsSettingsFragment::class.java.name

            ExoPlayerSettingsFragment::class.java.name -> VideoAudioSettingsFragment::class.java.name

            SponsorBlockCategoriesSettingsFragment::class.java.name -> SponsorBlockSettingsFragment::class.java.name

            else -> null
        }

        @JvmStatic
        fun acknowledge(fragment: BasePreferenceFragment, preference: Preference): Boolean {
            val key = preference.key ?: return false
            val xml = SettingsResourceRegistry.getInstance().getPreferencesResId(fragment.javaClass)
            val tracker = NewSettingsTracker(fragment.requireContext())
            val item = tracker.entries.firstOrNull { it.key == key && it.searchIndexItemResId == xml } ?: return false
            return tracker.acknowledge(item)
        }

        @JvmStatic
        fun addOverview(screen: PreferenceScreen): Preference = Preference(screen.context).apply {
            key = "settings_new_overview"
            isPersistent = false
            order = -1
            fragment = NewSettingsFragment::class.java.name
            setTitle(R.string.settings_new_title)
            setIcon(R.drawable.ic_settings)
            screen.addPreference(this)
            updateOverview(this)
        }

        @JvmStatic
        fun updateOverview(preference: Preference?) {
            if (preference == null) return
            val count = NewSettingsTracker(preference.context).unseen().size
            preference.summary = if (count == 0) {
                preference.context.getString(R.string.settings_new_empty)
            } else {
                preference.context.getString(R.string.settings_new_count, count)
            }
        }
    }
}
