/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.schabi.newpipe.extractor.plugin.PluginContext
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginLoader
import org.schabi.newpipe.extractor.plugin.PluginManifest

class PluginLoadDiagnosticsTest {
    private val plugin = PluginManager.InstalledPlugin(
        "example.service", "Example", 7, "1.2.3", "publisher-key", "https://example.com/catalog?token=catalog-secret",
        "/private/package.wsp", "Author", "hash", "signature", "wizestream"
    )

    @Test
    fun loaderWrappedLinkageFailuresRetainTheirUnderlyingCause() {
        val manifest = PluginManifest.parse(
            """{"pluginId":"example.service","name":"Example","versionCode":7,"apiVersion":"1.0","entryClass":"org.example.Entry","author":"Fixture"}"""
        )
        for (cause in listOf(NoClassDefFoundError("org/example/Missing"), NoSuchMethodError("void org.example.Api.open()"))) {
            val loader = object : ClassLoader(javaClass.classLoader) {
                override fun loadClass(name: String, resolve: Boolean): Class<*> {
                    if (name == manifest.entryClass) throw cause
                    return super.loadClass(name, resolve)
                }
            }
            val error = assertThrows(PluginException::class.java) {
                PluginLoader.createService(loader, manifest, 12345, mock(PluginContext::class.java))
            }
            assertTrue(error.message.orEmpty().contains("Cannot load plugin"))
            val failure = describe(error)
            assertTrue(failure.summary.startsWith(cause.javaClass.simpleName))
            assertTrue(requireNotNull(failure.report).contains(cause.message!!))
        }
    }

    @Test
    fun retainsNestedMissingClassAndRuntimeVersions() {
        val failure = describe(PluginException("Cannot load plugin example.service", InvocationTargetException(NoClassDefFoundError("org/example/RuntimeApi"))))
        assertEquals("NoClassDefFoundError: org/example/RuntimeApi", failure.summary)
        val report = requireNotNull(failure.report)
        assertTrue(report.contains("1. org.schabi.newpipe.extractor.plugin.PluginException"))
        assertTrue(report.contains("2. java.lang.reflect.InvocationTargetException"))
        assertTrue(report.contains("3. java.lang.NoClassDefFoundError: org/example/RuntimeApi"))
        assertTrue(report.contains("Plugin version: 1.2.3 (7)"))
        assertTrue(report.contains("Plugin host: wizestream"))
        assertTrue(report.contains("Requested API: 2.0"))
        assertTrue(report.contains("App: 1.56.0 (1056000)"))
        assertTrue(report.contains("Android SDK: 34"))
        assertFalse(report.contains("catalog-secret"))
        assertFalse(report.contains("publisher-key"))
        assertFalse(report.contains("/private/"))
    }

    @Test
    fun showsJvmAndAndroidMissingMethodsWithoutDexPaths() {
        val jvm = describe(PluginException("wrapper", NoSuchMethodError("'void org.example.Api.open(java.lang.String)'")))
        assertEquals("NoSuchMethodError: void org.example.Api.open(java.lang.String)", jvm.summary)
        val android = describe(NoSuchMethodError("No virtual method open(Ljava/lang/String;)V in class Lorg/example/Api; or its super classes (declaration appears in /data/user/0/private/classes.dex)"))
        assertEquals("NoSuchMethodError: org/example/Api.open(Ljava/lang/String;)V", android.summary)
        assertFalse(requireNotNull(android.report).contains("/data/user"))
    }

    @Test
    fun extractsAndroidMissingClassesWithoutPackagePaths() {
        assertEquals("NoClassDefFoundError: org/example/Api", describe(NoClassDefFoundError("Failed resolution of: Lorg/example/Api;")).summary)
        val failure = describe(ClassNotFoundException("Didn't find class \"org.example.Api\" on path: DexPathList[/data/private/classes.dex]"))
        assertEquals("ClassNotFoundException: org.example.Api", failure.summary)
        assertFalse(requireNotNull(failure.report).contains("/data/private"))
    }

    @Test
    fun omitsArbitraryMessagesHeadersCookiesCredentialsAndUrlParameters() {
        val secret = "Authorization: Bearer abc Cookie: session=xyz https://user:pass@example.com/file?token=sensitive"
        val cases = listOf(IllegalStateException(secret), NoSuchMethodError(secret), NoClassDefFoundError(secret), PluginException(secret))
        cases.forEach { error ->
            val report = requireNotNull(describe(error).report)
            for (value in listOf("Bearer", "session=", "user:pass", "sensitive", "abc")) assertFalse(report.contains(value))
        }
        assertEquals("PluginException: Package file missing", describe(PluginException("Package file missing")).summary)
    }

    @Test
    fun preservesActionableHostCompatibilityAndPublisherReasonsWithoutArbitrarySuffixes() {
        for (reason in listOf(
            "This plugin version requires Android API 33 or newer",
            "Plugin requires WizeStream version code 1060000 or newer",
            "Plugin requires wizestream API 3.0",
            "The publisher key differs from the key trusted on first installation"
        )) {
            assertEquals("PluginException: $reason", describe(PluginException(reason)).summary)
        }
        assertEquals("PluginException", describe(PluginException("This plugin version requires Android API 33 or newer secret-value")).summary)
        assertEquals(
            "PluginException: Plugin requires unsupported WizeStream capabilities",
            describe(PluginException("Plugin requires unsupported WizeStream capabilities: private-value")).summary
        )
    }

    @Test
    fun boundsDepthCyclesMessagesAndMetadata() {
        val first = RuntimeException("first")
        val second = RuntimeException("second")
        first.initCause(second)
        second.initCause(first)
        val cycle = requireNotNull(describe(first).report)
        assertTrue(cycle.contains("cycle or depth limit"))
        assertEquals(2, cycle.lineSequence().count { it.matches(Regex("\\d+\\..*")) })

        val deep = (1..20).fold<Int, Throwable>(NoClassDefFoundError("secret".repeat(2000))) { cause, _ -> RuntimeException(cause) }
        val bounded = PluginLoadDiagnostics.describe(plugin.copy(versionName = "x".repeat(20_000)), null, deep, "test", 1, 24)
        assertTrue(requireNotNull(bounded.report).length < 5000)
        assertEquals(8, bounded.report.lineSequence().count { it.matches(Regex("\\d+\\..*")) })
        assertTrue(bounded.report.contains("Requested API: unavailable"))
        val oversized = describe(NoClassDefFoundError("org.example." + "X".repeat(10_000)))
        assertEquals("NoClassDefFoundError", oversized.summary)
        assertTrue(requireNotNull(oversized.report).length < 1000)
    }

    @Test
    fun hostileExceptionAccessorsCannotAbortStartupReporting() {
        val error = object : LinkageError() {
            override val message: String get() = throw IllegalStateException("message failed")
            override val cause: Throwable get() = throw IllegalStateException("cause failed")
        }
        assertTrue(requireNotNull(describe(error).report).contains("PluginLoadDiagnosticsTest"))
    }

    @Test
    fun deeplyQualifiedSymbolsCannotOverflowTheStartupReporter() {
        val failure = describe(NoClassDefFoundError("a.".repeat(1500) + "B"))
        assertTrue(failure.summary.startsWith("NoClassDefFoundError"))
        assertTrue(requireNotNull(failure.report).length < 1500)
    }

    private fun describe(error: Throwable) = PluginLoadDiagnostics.describe(plugin, "2.0", error, "1.56.0", 1056000, 34)
}
