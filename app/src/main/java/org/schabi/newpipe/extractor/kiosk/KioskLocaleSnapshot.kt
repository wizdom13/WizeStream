/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.kiosk

import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

/** Freeze each plugin extraction's supported region and language, not the next request's settings. */
internal object KioskLocaleSnapshot {
    @JvmStatic
    fun apply(extractor: KioskExtractor<*>, forcedLocalization: Localization?, forcedCountry: ContentCountry?) {
        val plugin = extractor.serviceId >= ServiceList.FIRST_DYNAMIC_PLUGIN_ID
        if (forcedLocalization != null) {
            extractor.forceLocalization(forcedLocalization)
        } else if (plugin) {
            extractor.forceLocalization(extractor.extractorLocalization)
        }
        if (forcedCountry != null) {
            extractor.forceContentCountry(forcedCountry)
        } else if (plugin) {
            extractor.forceContentCountry(extractor.extractorContentCountry)
        }
    }
}
