/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.core.BackpressureStrategy
import io.reactivex.rxjava3.core.Flowable
import java.text.Collator
import java.util.Locale
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.SubscriptionEntity

/** A display projection: alphabetical modes never rewrite the saved manual layout. */
class SubscriptionOrderPreferences(context: Context, profileId: String) {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
    private val key = preferenceKey(profileId)

    enum class Mode(@StringRes val label: Int) {
        MANUAL(R.string.subscription_order_manual),
        ASCENDING(R.string.subscription_order_ascending),
        DESCENDING(R.string.subscription_order_descending)
    }

    fun get(): Mode = Mode.entries.firstOrNull { it.name == preferences.getString(key, null) } ?: Mode.MANUAL

    fun set(mode: Mode) {
        preferences.edit().putString(key, mode.name).apply()
    }

    fun observe(): Flowable<Mode> = Flowable.create<Mode>({ emitter ->
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == null || changed == key) emitter.onNext(get())
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        emitter.setCancellable { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
        emitter.onNext(get())
    }, BackpressureStrategy.LATEST).distinctUntilChanged()

    companion object {
        private fun preferenceKey(profileId: String) = "subscription_display_order_$profileId"

        fun clearProfile(context: Context, profileId: String) {
            PreferenceManager.getDefaultSharedPreferences(context.applicationContext).edit().remove(preferenceKey(profileId)).apply()
        }

        fun arrange(entries: List<SubscriptionLayout.Entry>, channels: List<SubscriptionEntity>, mode: Mode, locale: Locale = Locale.getDefault()): List<SubscriptionLayout.Entry> {
            if (mode == Mode.MANUAL) return entries
            val names = channels.associate { SubscriptionLayout.key(it) to (it.name?.takeIf(String::isNotBlank) ?: it.url.orEmpty()) }
            val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
            val comparator = Comparator<SubscriptionLayout.Entry> { left, right ->
                val compared = collator.compare(names[left.key].orEmpty(), names[right.key].orEmpty())
                (if (mode == Mode.DESCENDING) -compared else compared).takeIf { it != 0 } ?: left.key.compareTo(right.key)
            }
            val result = ArrayList<SubscriptionLayout.Entry>(entries.size)
            val section = mutableListOf<SubscriptionLayout.Entry>()
            fun flush() {
                result.addAll(section.sortedWith(comparator))
                section.clear()
            }
            entries.forEach { entry ->
                if (entry.separator == null) {
                    section.add(entry)
                } else {
                    flush()
                    result.add(entry)
                }
            }
            flush()
            return result
        }
    }
}
