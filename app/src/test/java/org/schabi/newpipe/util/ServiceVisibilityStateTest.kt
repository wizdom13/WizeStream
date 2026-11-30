/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceVisibilityStateTest {
    @Test
    fun untouchedProfilesFollowDefaultsButCustomizedProfilesDoNotGainNewProviders() {
        val original = listOf("service:0", "mode:youtube_music", "service:1")
        val expanded = original + "service:12"
        val defaults = ServiceVisibilityState()
        assertEquals(expanded.toSet(), defaults.selectedKeys(expanded, expanded.toSet()))

        val customized = defaults.change("service:1", false, original, original.toSet())!!
        assertEquals(setOf("service:0", "mode:youtube_music"), customized.selectedKeys(expanded, expanded.toSet()))
        assertFalse("service:12" in customized.known)
        assertTrue("service:1" in customized.known)
    }

    @Test
    fun aMissingOnlyProviderGetsATemporaryFallbackWithoutForgettingItsSavedChoice() {
        val plugin = "plugin:org.example.audio"
        val saved = ServiceVisibilityState(setOf(plugin), setOf("service:0", plugin))
        val withoutPlugin = listOf("service:0", "service:1")
        assertEquals(setOf(plugin, "service:0"), saved.selectedKeys(withoutPlugin, withoutPlugin.toSet()))
        assertNull(saved.change("service:0", false, withoutPlugin, withoutPlugin.toSet()))

        val withPlugin = withoutPlugin + plugin
        assertEquals(setOf(plugin), saved.selectedKeys(withPlugin, withPlugin.toSet()))
    }

    @Test
    fun installationShowsOnlyPreviouslyUnknownPluginsAndNeverResetsHiddenDecisions() {
        val first = "plugin:org.example.first"
        val second = "plugin:org.example.second"
        val saved = ServiceVisibilityState(setOf("service:0"), setOf("service:0", first))
        assertEquals(saved, saved.installedPlugin(first))
        val installed = saved.installedPlugin(second)
        assertEquals(setOf("service:0", second), installed.enabled)
        assertEquals(installed, installed.installedPlugin(second))
        assertFalse(first in installed.enabled.orEmpty())
    }

    @Test
    fun showAllIncludesCurrentProvidersAndRetainsAbsentProvidersForLaterReinstallation() {
        val saved = ServiceVisibilityState(setOf("plugin:org.example.absent"), setOf("plugin:org.example.absent"))
        val shown = saved.showAll(listOf("service:0", "mode:youtube_music"))
        assertEquals(setOf("plugin:org.example.absent", "service:0", "mode:youtube_music"), shown.enabled)
        assertEquals(shown.enabled, shown.known)
    }
}
