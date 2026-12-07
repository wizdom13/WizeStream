/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.content.Context
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.plugin.KioskFilterProvider
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginApi
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.ServiceVisibility

/** Native, explicitly opted-in browsing only. A scope never follows an active profile change. */
internal class KioskFilterScope private constructor(
    context: Context,
    private val service: StreamingService,
    private val provider: KioskFilterProvider,
    private val manifest: PluginManifest,
    private val kioskId: String
) {
    private val app = context.applicationContext
    private val profile = ProfileManager.getActiveProfileId(app)
    private val locale = Localization.getPreferredLocalization(app)
    private val country = Localization.getPreferredContentCountry(app)
    private val incognito = IncognitoMode.isEnabled(app)

    fun isCurrent(): Boolean = try {
        ProfileManager.getActiveProfileId(app) == profile &&
            ProfileManager.getProfile(app, profile) != null &&
            PluginManager.loadedProfileId == profile &&
            PluginManager.isEnabled(app) &&
            !KidsMode.isEnabled(app) &&
            IncognitoMode.isEnabled(app) == incognito &&
            PluginManager.getLoadedManifest(service.serviceId) === manifest &&
            ServiceList.getById(service.serviceId) === service &&
            Localization.getPreferredLocalization(app) == locale &&
            Localization.getPreferredContentCountry(app) == country &&
            ServiceVisibility.isVisible(app, service.serviceId)
    } catch (_: Exception) {
        false
    }

    fun session(selections: Map<String, List<String>>): KioskFilteredBrowseSession = KioskFilteredBrowseSession(
        service,
        provider,
        KioskBrowseRequest(kioskId, locale, country, selections),
        ::isCurrent
    )

    fun canRemember(): Boolean = !incognito && isCurrent()

    private fun preferences() = KioskBrowsePreferences(app, profile, manifest.pluginId, kioskId)

    /** Worker only. Never read stored selections in incognito or an obsolete scope. */
    fun readRemembered(): Map<String, List<String>>? {
        if (!canRemember()) return null
        return preferences().read()?.takeIf { canRemember() }
    }

    /** Apply is the only writer; a reset or uncheck explicitly forgets a previous selection. */
    fun persistRemembered(action: KioskRememberAction, selections: Map<String, List<String>>): Boolean {
        if (!isCurrent()) return false
        if (action == KioskRememberAction.NONE) return true
        if (!canRemember() || Thread.currentThread().isInterrupted) return false
        return when (action) {
            KioskRememberAction.SAVE -> preferences().save(selections)
            KioskRememberAction.FORGET -> preferences().forget()
            KioskRememberAction.NONE -> true
        }
    }

    companion object {
        @JvmStatic
        fun hasContract(serviceId: Int): Boolean {
            val manifest = PluginManager.getLoadedManifest(serviceId) ?: return false
            return manifest.host == WizeStreamPluginApi.HOST &&
                WizeStreamPluginApi.KIOSK_FILTERS in manifest.requiredCapabilities &&
                ServiceList.getById(serviceId) is KioskFilterProvider
        }

        fun capture(context: Context, serviceId: Int, kioskId: String): KioskFilterScope? {
            if (!hasContract(serviceId) || kioskId.isBlank()) return null
            val service = ServiceList.getById(serviceId) ?: return null
            val provider = service as? KioskFilterProvider ?: return null
            val manifest = PluginManager.getLoadedManifest(serviceId) ?: return null
            return KioskFilterScope(context, service, provider, manifest, kioskId).takeIf { it.isCurrent() }
        }
    }
}
