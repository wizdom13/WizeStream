/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.search

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.PreferenceManager
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.security.MessageDigest
import java.util.Locale
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.profiles.ProfileManager

/** Track metadata comes from the loaded search pages. Never fetch individual tracks. */
internal class SoundcloudTagFilter(context: Context, private val profile: String, private val privacy: SearchScreenPrivacy) {
    private val app = context.applicationContext
    private val preferences = PreferenceManager.getDefaultSharedPreferences(app)
    private val defaultKey = "remembered_search_filters_${profile}_soundcloud_default"
    private var queryOnly = false
    private var queryKey: String? = null
    private val selected = linkedSetOf<String>()
    val active: Boolean get() = selected.isNotEmpty()

    private fun canRemember() = privacy.canPersist() && ProfileManager.getActiveProfileId(app) == profile &&
        RememberedSearchFilters.isEnabled(app, profile)

    fun search(query: String?) {
        val normalized = query.orEmpty().trim().lowercase(Locale.ROOT)
        val key = if (normalized.isEmpty()) {
            null
        } else {
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
            "remembered_search_filters_${profile}_soundcloud_" + digest.joinToString("") { "%02x".format(it) }
        }
        if (queryKey == key) return
        queryKey = key
        selected.clear()
        queryOnly = false
        if (key != null && canRemember()) {
            // Older versions stored a separate set for each query. Keep those overrides.
            queryOnly = preferences.contains(key)
            val stored = preferences.getStringSet(if (queryOnly) key else defaultKey, emptySet())
            selected.addAll(stored.orEmpty().filter { it.length in 1..80 }.take(80))
        }
    }

    fun select(tags: Collection<String>, onlyThisQuery: Boolean = queryOnly) {
        queryOnly = onlyThisQuery
        selected.clear()
        selected.addAll(tags.filter { it.length in 1..80 }.take(80))
        val key = queryKey ?: return
        if (!canRemember()) return
        val editor = preferences.edit()
        if (queryOnly) {
            // An empty override allows this artist to show all tracks despite a default.
            editor.putStringSet(key, selected.toSet())
        } else {
            editor.remove(key)
            if (active) editor.putStringSet(defaultKey, selected.toSet()) else editor.remove(defaultKey)
        }
        editor.apply()
    }

    fun filter(items: List<InfoItem>): List<InfoItem> {
        if (!active) return items
        val wanted = selected.mapTo(hashSetOf()) { it.lowercase(Locale.ROOT) }
        return items.filter { item ->
            item is StreamInfoItem && item.searchTags.any { it.lowercase(Locale.ROOT) in wanted }
        }
    }

    fun bind(group: ChipGroup, changed: Runnable) {
        group.removeAllViews()
        group.visibility = if (active) View.VISIBLE else View.GONE
        selected.forEach { tag ->
            group.addView(
                Chip(group.context).apply {
                    text = tag
                    isCloseIconVisible = true
                    setOnCloseIconClickListener {
                        select(selected - tag)
                        changed.run()
                    }
                }
            )
        }
    }

    fun picker(items: List<InfoItem>, changed: Runnable): Picker {
        val available = items.asSequence().filterIsInstance<StreamInfoItem>().flatMap { it.searchTags }
        val options = (selected.asSequence() + available).distinctBy { it.lowercase(Locale.ROOT) }.take(80).toList()
        return Picker(options, changed)
    }

    inner class Picker(private val options: List<String>, private val changed: Runnable) {
        private val pending = selected.toMutableSet()
        private var onlyThisQuery = queryOnly
        private var chips: ChipGroup? = null

        fun attach(content: LinearLayout) {
            if (options.isEmpty() && !queryOnly) return
            val context = content.context
            content.addView(TextView(context).apply { setText(R.string.soundcloud_loaded_tags) })
            val group = ChipGroup(context)
            chips = group
            options.forEach { tag ->
                group.addView(
                    Chip(context).apply {
                        text = tag
                        isCheckable = true
                        isChecked = tag in pending
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) pending.add(tag) else pending.remove(tag)
                        }
                    }
                )
            }
            content.addView(group)
            if (queryKey != null && canRemember()) {
                val remember = MaterialCheckBox(context).apply {
                    setText(R.string.soundcloud_remember_tags)
                    isChecked = !onlyThisQuery
                    setOnCheckedChangeListener { _, checked -> onlyThisQuery = !checked }
                }
                content.addView(remember)
            }
        }

        fun reset() {
            chips?.clearCheck()
            pending.clear()
        }

        fun commit() {
            if (pending != selected || onlyThisQuery != queryOnly) {
                select(pending, onlyThisQuery)
                changed.run()
            }
        }
    }
}
