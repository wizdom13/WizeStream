/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.plugin.PluginManifest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class PluginSandboxPermissionsTest {
    private val manifestText = """
        {"pluginId":"org.example.test","name":"Test","versionCode":1,"apiVersion":"1.1",
        "author":"Test","entryClass":"org.example.Test","settings":[
        {"key":"quality","type":"string","title":"Quality"},
        {"key":"cookies","type":"string","title":"Login"}],
        "login":{"url":"https://media.example.com/login","cookie":"session","key":"cookies"},
        "sandbox":{"networkOrigins":["https://media.example.com"],"preferenceKeys":["quality"],"useLoginCookie":true}}
    """.trimIndent()

    @Test
    fun declarationAndUserGrantMustBothPermitEachScope() {
        val permissions = PluginSandboxPermissions.parse(PluginManifest.parse(manifestText), manifestText)
        assertEquals(setOf("https://media.example.com:443"), permissions.origins)
        assertEquals(setOf("quality"), permissions.preferences)
        assertEquals("https://media.example.com:443", permissions.loginOrigin)
        val restricted = permissions.restrict(
            PluginSandboxPermissions.Grant(
                setOf("https://other.example.com:443"),
                setOf("quality", "cookies", "unknown"),
                true
            )
        )
        assertTrue(restricted.origins.isEmpty())
        assertEquals(setOf("quality"), restricted.preferences)
        assertFalse(restricted.login)
        assertTrue(permissions.restrict(PluginSandboxPermissions.Grant(permissions.origins, permissions.preferences, true)).login)
    }

    @Test
    fun absentDeclarationGrantsNothing() {
        val permissions = PluginSandboxPermissions.parse(PluginManifest.parse(manifestText), "{}")
        assertTrue(permissions.origins.isEmpty())
        assertTrue(permissions.preferences.isEmpty())
        assertNull(permissions.loginOrigin)
    }

    @Test
    fun credentialKeyAndNonOriginDeclarationsAreRejected() {
        val login = manifestText.replace("\"preferenceKeys\":[\"quality\"]", "\"preferenceKeys\":[\"cookies\"]")
        val path = manifestText.replace("\"networkOrigins\":[\"https://media.example.com\"]", "\"networkOrigins\":[\"https://media.example.com/path\"]")
        for (invalid in listOf(login, path)) {
            assertTrue(runCatching { PluginSandboxPermissions.parse(PluginManifest.parse(invalid), invalid) }.isFailure)
        }
    }
}
