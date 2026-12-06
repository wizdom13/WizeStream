/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.util.InfoCache
import org.schabi.newpipe.util.Localization

/** Apply committed content locale preferences without depending on a settings view lifecycle. */
object ContentCountryPreferences {
    fun observe(context: Context): SharedPreferences.OnSharedPreferenceChangeListener {
        val app = context.applicationContext
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changedKey ->
            if (affectsContentLocale(app, changedKey)) applyCurrent(app)
        }
        PreferenceManager.getDefaultSharedPreferences(app).registerOnSharedPreferenceChangeListener(listener)
        applyCurrent(app)
        return listener
    }

    @JvmStatic
    fun affectsContentLocale(context: Context, key: String?): Boolean = key == null ||
        key == context.getString(R.string.content_country_key) ||
        key == context.getString(R.string.content_language_key)

    @JvmStatic
    fun applyCurrent(context: Context) {
        InfoCache.getInstance().updateContentLocale(
            Localization.getPreferredLocalization(context),
            Localization.getPreferredContentCountry(context)
        )
    }
}
