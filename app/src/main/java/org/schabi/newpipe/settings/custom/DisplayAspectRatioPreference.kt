/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.custom

import android.content.Context
import android.content.SharedPreferences
import android.util.AttributeSet
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.player.ui.DisplayAspectRatio
import org.schabi.newpipe.player.ui.PlayerAspectRatioUi

class DisplayAspectRatioPreference(context: Context, attrs: AttributeSet?) : Preference(context, attrs), SharedPreferences.OnSharedPreferenceChangeListener {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)

    override fun onAttached() {
        super.onAttached()
        preferences.registerOnSharedPreferenceChangeListener(this)
        updateSummary()
    }

    override fun onDetached() {
        preferences.unregisterOnSharedPreferenceChangeListener(this)
        super.onDetached()
    }

    override fun onClick() = PlayerAspectRatioUi.show(context)

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (key == DisplayAspectRatio.KEY) updateSummary()
    }

    private fun updateSummary() {
        summary = context.getString(R.string.player_aspect_ratio_summary, PlayerAspectRatioUi.label(context))
    }
}
