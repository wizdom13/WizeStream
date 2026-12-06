/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.content.Context
import android.content.res.Configuration
import org.schabi.newpipe.settings.preferencesearch.PreferenceSearchItem
import org.schabi.newpipe.settings.preferencesearch.SettingsSearchIndex
import org.schabi.newpipe.util.DeviceUtils

/** Retains one configuration's immutable indicator entries, never an Activity or preference values. */
internal object SettingsIndicatorIndex {
    private data class Snapshot(
        val application: Context,
        val configuration: Configuration,
        val tablet: Boolean,
        val entries: List<PreferenceSearchItem>
    )

    private var cached: Snapshot? = null

    @Synchronized
    fun entries(context: Context): List<PreferenceSearchItem> {
        val application = context.applicationContext
        val configuration = Configuration(context.resources.configuration)
        val tablet = DeviceUtils.isTablet(context)
        cached?.let { previous ->
            if (previous.application === application && previous.configuration == configuration && previous.tablet == tablet) {
                return previous.entries
            }
        }
        val entries = SettingsSearchIndex.buildForIndicators(context).entries.distinctBy {
            it.searchIndexItemResId to it.key
        }
        cached = Snapshot(application, configuration, tablet, entries)
        return entries
    }
}
