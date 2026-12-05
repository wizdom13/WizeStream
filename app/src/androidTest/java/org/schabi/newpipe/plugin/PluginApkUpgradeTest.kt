/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.plugin

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.plugin.PluginPackage
import org.schabi.newpipe.extractor.plugin.PluginRepository
import org.schabi.newpipe.profiles.ProfileManager

/**
 * Runs only in the dedicated disposable-emulator APK replacement workflow.
 * The seed phase intentionally persists data across process and APK replacements.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 24)
class PluginApkUpgradeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val assets get() = instrumentation.context.assets

    @Test
    fun preserveSignedPluginInstallationsAcrossApkReplacement() {
        val arguments = InstrumentationRegistry.getArguments()
        val phase = arguments.getString("pluginUpgradePhase")
        assumeTrue("Requires the dedicated APK upgrade workflow", phase != null)
        assertEquals(
            "Unexpected host version",
            arguments.getString("pluginUpgradeVersion")?.toInt(),
            BuildConfig.VERSION_CODE
        )
        assertEquals("org.wisso.newpipematerial.debug", context.packageName)
        val marker = File(context.filesDir, "plugin-upgrade-test-profile")
        val profile = ProfileManager.getActiveProfileId(context)
        val fixtures = listOf(
            Fixture("legacy-fixture.ppp", "legacy-index.json", "https://example.invalid/legacy-fixtures/index.json"),
            Fixture("native-fixture.ppp", "native-fixture-index.json", "https://example.invalid/native-fixtures/index.json")
        )
        val entries = fixtures.map { fixture ->
            val catalog = assets.open(fixture.catalog).bufferedReader().use { it.readText() }
            PluginRepository.parse(fixture.repository, catalog).plugins.single()
        }

        if (phase == "seed") {
            assertTrue("Seed must start on a fresh host", PluginManager.getInstalled(context).isEmpty())
            assertTrue("Seed must not replace a previous test", !marker.exists())
            PluginManager.setEnabled(context, true)
            fixtures.zip(entries).forEach { (fixture, entry) ->
                val bytes = assets.open(fixture.archive).use { it.readBytes() }
                PluginManager.installDownloaded(context, fixture.repository, entry, bytes)
                val preferences = AndroidPluginPreferences(context, entry.pluginId, emptyList(), profile)
                assertTrue(preferences.sharedPreferences.edit().putString("fixture_saved_setting", "keep").commit())
            }
            marker.writeText(profile)
            assertEquals(entries.size, PluginManager.getInstalled(context).size)
            return
        }

        assertEquals("verify", phase)
        assertTrue("Host data was lost between installations", marker.isFile)
        assertEquals("Active profile changed", marker.readText(), profile)
        assertTrue("Plugin support was disabled", PluginManager.isEnabled(context))
        val installed = PluginManager.getInstalled(context)
        assertEquals(
            "Installation records changed",
            entries.map { it.pluginId }.toSet(),
            installed.map { it.pluginId }.toSet()
        )
        for (entry in entries) {
            val record = installed.single { it.pluginId == entry.pluginId }
            assertEquals(entry.versionCode, record.versionCode)
            assertEquals(entry.publicKey, record.publicKey)
            assertEquals(entry.sha256, record.sha256)
            assertEquals(entry.signature, record.signature)
            assertEquals(entry.publicKey, PluginManager.trustedPublisher(context, entry.pluginId))
            val file = File(File(context.filesDir, "plugins"), record.fileName)
            assertTrue("Signed package missing: ${entry.pluginId}", file.isFile)
            PluginPackage.verify(file, entry.sha256, entry.signature, entry.publicKey)
            // App.onCreate must register the plugin; do not reinstall or call a runtime reset.
            assertTrue(
                "Startup load failed: ${PluginManager.getLoadError(entry.pluginId)}",
                PluginManager.isLoaded(entry.pluginId)
            )
            val manifest = PluginPackage.readManifest(file)
            assertNotNull(ServiceList.getById(PluginManager.serviceIdFor(manifest)))
            val preferences = AndroidPluginPreferences(context, entry.pluginId, emptyList(), profile)
            assertEquals("keep", preferences.getString("fixture_saved_setting"))
        }
    }

    private data class Fixture(val archive: String, val catalog: String, val repository: String)
}
