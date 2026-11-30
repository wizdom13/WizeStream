/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.plugin

import org.schabi.newpipe.extractor.plugin.PluginPreferences
import org.schabi.newpipe.extractor.plugin.PluginSetting

/**
 * Bridges token settings from profile-bound preferences to legacy PipePipe services.
 *
 * Legacy services read credentials from `StreamingService.getTokens()`, while the current plugin
 * host exposes manifest settings through [PluginPreferences]. A single conventional token setting
 * can be copied safely; ambiguous manifests are left untouched.
 */
internal object LegacyPluginCredentials {
    @JvmStatic
    fun resolveToken(
        settings: List<PluginSetting>,
        preferences: PluginPreferences
    ): String? {
        val stringSettings = settings.filter { it.type == PluginSetting.Type.STRING }
        val exact = stringSettings.firstOrNull {
            it.key.equals("token", ignoreCase = true) ||
                it.key.equals("tokens", ignoreCase = true)
        }
        val namespaced = stringSettings.filter { it.key.endsWith("_token", ignoreCase = true) }
        val selected = exact ?: namespaced.singleOrNull() ?: return null
        return preferences.getString(selected.key)?.trim()?.takeIf { it.isNotEmpty() }
    }
}
