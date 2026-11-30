/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.plugin.PluginPreferences
import org.schabi.newpipe.extractor.plugin.PluginSetting

class LegacyPluginCredentialsTest {

    @Test
    fun resolvesSingleNamespacedTokenUsedByLegacyTwitchPlugin() {
        val preferences = FakePreferences(mapOf("twitch_token" to "  helix-token  "))

        assertEquals(
            "helix-token",
            LegacyPluginCredentials.resolveToken(
                listOf(stringSetting("twitch_token"), booleanSetting("twitch_use_token_vods")),
                preferences
            )
        )
    }

    @Test
    fun exactTokenKeyWinsOverNamespacedCandidates() {
        val preferences = FakePreferences(
            mapOf("token" to "preferred", "primary_token" to "other")
        )

        assertEquals(
            "preferred",
            LegacyPluginCredentials.resolveToken(
                listOf(stringSetting("primary_token"), stringSetting("token")),
                preferences
            )
        )
    }

    @Test
    fun blankOrMissingTokensAreNotInjected() {
        val settings = listOf(stringSetting("twitch_token"))

        assertNull(
            LegacyPluginCredentials.resolveToken(
                settings,
                FakePreferences(mapOf("twitch_token" to "   "))
            )
        )
        assertNull(LegacyPluginCredentials.resolveToken(settings, FakePreferences(emptyMap())))
    }

    @Test
    fun ambiguousNamespacedTokensAreNotGuessed() {
        assertNull(
            LegacyPluginCredentials.resolveToken(
                listOf(stringSetting("primary_token"), stringSetting("secondary_token")),
                FakePreferences(
                    mapOf("primary_token" to "first", "secondary_token" to "second")
                )
            )
        )
    }

    private fun stringSetting(key: String) = PluginSetting(
        key,
        PluginSetting.Type.STRING,
        key,
        null,
        null
    )

    private fun booleanSetting(key: String) = PluginSetting(
        key,
        PluginSetting.Type.BOOLEAN,
        key,
        null,
        "false"
    )

    private class FakePreferences(
        private val strings: Map<String, String>
    ) : PluginPreferences {
        override fun getString(key: String): String? = strings[key]
        override fun getBoolean(key: String): Boolean = false
        override fun putString(key: String, value: String?) = Unit
        override fun putBoolean(key: String, value: Boolean) = Unit
        override fun addChangeListener(listener: PluginPreferences.ChangeListener) = Unit
    }
}
