/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.podcasts

import android.content.Context
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

object PodcastCountries {
    private val markets by lazy { Locale.getISOCountries().toSet() }
    internal const val MAX = 5

    private fun key(context: Context) = "podcast_countries." + ProfileManager.getActiveProfileId(context)

    internal fun allowed(context: Context) = !KidsMode.isEnabled(context) && !IncognitoMode.isEnabled(context)

    internal fun valid(codes: Set<String>) = codes.intersect(markets).sorted().take(MAX)

    internal fun selected(context: Context): List<String> {
        if (!allowed(context)) return emptyList()
        return valid(PreferenceManager.getDefaultSharedPreferences(context).getStringSet(key(context), emptySet()).orEmpty())
    }

    internal fun label(country: String) = Locale.Builder().setRegion(country).build().displayCountry.ifEmpty { country }

    @JvmStatic
    fun bind(preference: Preference?) {
        if (preference == null) return
        val context = preference.context
        preference.isEnabled = allowed(context)
        fun update() {
            val names = selected(context).joinToString { label(it) }
            preference.summary = names.ifEmpty { context.getString(R.string.podcast_countries_summary) }
        }
        update()
        preference.setOnPreferenceClickListener {
            choose(context) { update() }
            true
        }
    }

    internal fun choose(context: Context, changed: () -> Unit) {
        if (!allowed(context)) return
        val storageKey = key(context)
        val choices = markets.sortedBy { label(it) }
        val current = selected(context).toMutableSet()
        val checks = BooleanArray(choices.size) { choices[it] in current }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.podcast_country_prompt, MAX))
            .setMultiChoiceItems(choices.map(::label).toTypedArray(), checks) { dialog, index, checked ->
                val code = choices[index]
                if (!checked) {
                    current.remove(code)
                } else if (current.size < MAX) {
                    current.add(code)
                } else {
                    (dialog as androidx.appcompat.app.AlertDialog).listView.setItemChecked(index, false)
                    checks[index] = false
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                if (allowed(context) && storageKey == key(context)) {
                    PreferenceManager.getDefaultSharedPreferences(context).edit().putStringSet(storageKey, current).apply()
                    changed()
                }
            }.show()
    }
}
