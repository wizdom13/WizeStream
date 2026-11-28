/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.util.encoders.Base64
import org.bouncycastle.util.encoders.Hex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginRepository
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PluginUpdateSourcesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val state get() = context.getSharedPreferences("plugins", Context.MODE_PRIVATE)
    private val key = Ed25519PrivateKeyParameters(ByteArray(32) { it.toByte() }, 0)

    @Before
    fun prepare() {
        clear()
        PluginManager.setEnabled(context, true)
    }

    @After
    fun clear() {
        state.edit().clear().commit()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        KidsMode.lock()
        File(context.filesDir, "plugins").deleteRecursively()
        File(context.filesDir, "plugin-repositories").deleteRecursively()
        File(context.cacheDir, "plugin-imports").deleteRecursively()
    }

    @Test
    fun existingInstallationReceiptsAndLocalCatalogsDoNotSubscribeToRemoteSources() {
        val installed = install(fixture())
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
        assertEquals(
            listOf(PluginManager.BUILTIN_REPOSITORY),
            PluginManager.getApprovedUpdateSources(context, installed).map { it.source.catalogUrl }
        )
        val catalog = fixture(id = "org.example.updates.local").index.byteInputStream().use { PluginManager.prepareLocalCatalog(it) }
        PluginManager.addLocalRepository(context, catalog)
        PluginManager.addRepository(context, OTHER)
        assertEquals(
            listOf(PluginManager.BUILTIN_REPOSITORY, OTHER),
            PluginManager.getApprovedUpdateSources(context, installed).map { it.source.catalogUrl }
        )
        assertThrows(PluginException::class.java) {
            PluginManager.approveUpdateSource(context, installed, PluginUpdateSource(catalog.source))
        }
        assertThrows(PluginException::class.java) {
            PluginManager.approveUpdateSource(context, installed, PluginUpdateSource(catalog.entries.single().packageUrl))
        }
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
    }

    @Test
    fun sourceConsentIsSavedWithSuccessfulInstallationAndVerificationFailureChangesNeither() {
        val initial = fixture()
        val provenance = PluginUpdateSource(REMOTE)
        val before = state.all
        assertThrows(PluginException::class.java) {
            PluginManager.installDownloaded(context, REMOTE, initial.entry, initial.bytes + byteArrayOf(42), provenance)
        }
        assertEquals(before, state.all)
        val installed = install(initial, provenance)
        val source = PluginManager.getDirectUpdateSources(context).single()
        assertEquals(provenance, source.source)
        assertEquals(installed.publicKey, source.publicKey)
        assertTrue(PluginManager.isUpdateSourceApproved(context, installed, source))

        val update = fixture(version = 2).also { it.metadata["signature"] = "invalid signature" }
        val approvedState = state.all
        assertThrows(PluginException::class.java) {
            PluginManager.installUpdate(context, installed, source, REMOTE, update.entry) { update.bytes }
        }
        assertEquals(approvedState, state.all)
        assertEquals(installed, PluginManager.getInstalled(context).single())
    }

    @Test
    fun failedPreferenceCommitCannotSaveConsentWithoutTheInstalledPackageReceipt() {
        val preferences = state
        val failing = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                if (name != "plugins") return super.getSharedPreferences(name, mode)
                return object : SharedPreferences by preferences {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = preferences.edit()
                        return object : SharedPreferences.Editor by editor {
                            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                                editor.putString(key, value)
                                return this
                            }

                            override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
                                editor.putLong(key, value)
                                return this
                            }

                            override fun commit(): Boolean = false
                        }
                    }
                }
            }
        }
        val signed = fixture()
        val before = state.all
        assertThrows(IOException::class.java) {
            PluginManager.installDownloaded(failing, REMOTE, signed.entry, signed.bytes, PluginUpdateSource(REMOTE))
        }
        assertEquals(before, state.all)
        assertTrue(PluginManager.getInstalled(context).isEmpty())
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
    }

    @Test
    fun removingAndReAddingARepositoryCannotRestoreAnOldOfferOrHiddenDirectSource() {
        val signed = fixture()
        val installed = install(signed, PluginUpdateSource(REMOTE))
        PluginManager.addRepository(context, REMOTE)
        val old = PluginManager.getApprovedUpdateSources(context, installed).first { it.direct }
        PluginManager.removeRepository(context, REMOTE)
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
        assertFalse(PluginManager.isUpdateSourceApproved(context, installed, old))
        assertFalse(PluginManager.getApprovedUpdateSources(context, installed).any { it.source.catalogUrl == REMOTE })
        PluginManager.addRepository(context, REMOTE)
        val reAdded = PluginManager.getApprovedUpdateSources(context, installed).single { it.source.catalogUrl == REMOTE }
        assertTrue(reAdded.revision > old.revision)
        assertFalse(PluginManager.isUpdateSourceApproved(context, installed, old))

        PluginManager.uninstall(context, installed.pluginId)
        install(signed)
        assertFalse(PluginManager.isUpdateSourceApproved(context, installed, reAdded))
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
    }

    @Test
    fun removingAProjectCatalogAlsoRevokesItsPreviouslyApprovedVersionedAlias() {
        val project = "https://github.com/owner/plugin"
        val pinned = "$project/releases/download/v1/index.json"
        val rolling = "$project/releases/download/repo/index.json"
        val installed = install(fixture(), PluginUpdateSource(pinned, project))
        PluginManager.addRepository(context, rolling)
        val old = PluginManager.getApprovedUpdateSources(context, installed).single { it.direct }
        PluginManager.removeRepository(context, rolling)
        assertTrue(PluginManager.getDirectUpdateSources(context).isEmpty())
        assertFalse(PluginManager.isUpdateSourceApproved(context, installed, old))
        assertEquals(listOf(PluginManager.BUILTIN_REPOSITORY), PluginManager.getApprovedUpdateSources(context, installed).map { it.source.catalogUrl })
    }

    @Test
    fun discoveryStopsBeforeAnotherRequestWhenItsSourceIsRevoked() {
        val installed = install(fixture(), PluginUpdateSource(REMOTE, "https://github.com/owner/plugin"))
        val source = PluginManager.getDirectUpdateSources(context).single()
        var requests = 0
        assertThrows(CancellationException::class.java) {
            PluginManager.resolveUpdateSource(context, source) {
                requests++
                PluginManager.revokeUpdateSource(context, installed.pluginId)
                "{}"
            }
        }
        assertEquals(1, requests)
        assertThrows(PluginException::class.java) {
            PluginManager.resolveUpdateSource(context, source) {
                requests++
                error("A revoked source must not reach the transport")
            }
        }
        assertEquals(1, requests)
    }

    @Test
    fun successfulUpdatesPreserveOtherApprovedOffersInTheSameBatch() {
        val first = install(fixture(id = FIRST), PluginUpdateSource(REMOTE))
        val second = install(fixture(id = SECOND), PluginUpdateSource(REMOTE))
        val sources = PluginManager.getDirectUpdateSources(context).associateBy { it.pluginId }
        for (baseline in listOf(first, second)) {
            val source = sources.getValue(baseline.pluginId)
            assertTrue(PluginManager.isUpdateSourceApproved(context, baseline, source))
            val update = fixture(version = 2, id = baseline.pluginId)
            PluginManager.installUpdate(context, baseline, source, REMOTE, update.entry) { update.bytes }
            assertFalse(PluginManager.isUpdateSourceApproved(context, baseline, source))
        }
        assertEquals(listOf(2, 2), PluginManager.getInstalled(context).map { it.versionCode })
        assertEquals(sources.values.toSet(), PluginManager.getDirectUpdateSources(context).toSet())
    }

    @Test
    fun changedBaselinePublisherVersionCompatibilityOrCatalogIsRejectedBeforeDownload() {
        val installed = install(fixture(), PluginUpdateSource(REMOTE))
        val source = PluginManager.getDirectUpdateSources(context).single()
        val update = fixture(version = 2)
        var downloads = 0
        fun reject(baseline: PluginManager.InstalledPlugin = installed, candidate: Fixture = update, catalog: String = REMOTE) {
            assertThrows(PluginException::class.java) {
                PluginManager.installUpdate(context, baseline, source, catalog, candidate.entry) {
                    downloads++
                    candidate.bytes
                }
            }
        }
        reject(baseline = installed.copy(sha256 = "0".repeat(64)))
        reject(candidate = fixture(version = 1))
        reject(candidate = fixture(version = 2, id = SECOND))
        reject(candidate = fixture(version = 2, signingKey = Ed25519PrivateKeyParameters(ByteArray(32) { 42 }, 0)))
        reject(candidate = fixture(version = 2, values = mapOf("minAndroidSdk" to 35)))
        reject(catalog = OTHER)
        assertEquals(0, downloads)
        assertEquals(installed, PluginManager.getInstalled(context).single())
    }

    @Test
    fun sourceRemovalUninstallDisableAndConcurrentReplacementDuringDownloadPreventStaleCommit() {
        for (change in listOf("revoke", "uninstall", "disable", "replace")) {
            prepare()
            val installed = install(fixture(), PluginUpdateSource(REMOTE))
            val source = PluginManager.getDirectUpdateSources(context).single()
            val update = fixture(version = 2)
            var downloads = 0
            assertThrows(PluginException::class.java) {
                PluginManager.installUpdate(context, installed, source, REMOTE, update.entry) {
                    downloads++
                    when (change) {
                        "revoke" -> PluginManager.revokeUpdateSource(context, installed.pluginId)
                        "uninstall" -> PluginManager.uninstall(context, installed.pluginId)
                        "disable" -> PluginManager.setEnabled(context, false)
                        "replace" -> install(fixture(version = 3))
                    }
                    update.bytes
                }
            }
            assertEquals(change, 1, downloads)
            val versions = PluginManager.getInstalled(context).map { it.versionCode }
            val expected = when (change) {
                "uninstall" -> emptyList()
                "replace" -> listOf(3)
                else -> listOf(1)
            }
            assertEquals(change, expected, versions)
        }
    }

    @Test
    fun parentLockAfterReviewBlocksSourceResolutionAndUpdateDownloads() {
        val installed = install(fixture(), PluginUpdateSource(REMOTE))
        val source = PluginManager.getDirectUpdateSources(context).single()
        assertTrue(KidsMode.setPin(context, "1234"))
        KidsMode.grantParentAccess()
        assertTrue(KidsMode.setEnabled(context, ProfileManager.getActiveProfileId(context), true))
        KidsMode.lock()
        var requests = 0
        assertThrows(PluginException::class.java) {
            PluginManager.resolveUpdateSource(context, source) {
                requests++
                "{}"
            }
        }
        val update = fixture(version = 2)
        assertThrows(PluginException::class.java) {
            PluginManager.installUpdate(context, installed, source, REMOTE, update.entry) {
                requests++
                update.bytes
            }
        }
        assertEquals(0, requests)
        assertEquals(installed, PluginManager.getInstalled(context).single())
    }

    private fun install(signed: Fixture, source: PluginUpdateSource? = null): PluginManager.InstalledPlugin {
        PluginManager.installDownloaded(context, REMOTE, signed.entry, signed.bytes, source)
        return PluginManager.getInstalled(context).single { it.pluginId == signed.entry.pluginId }
    }

    private fun fixture(
        version: Int = 1,
        id: String = FIRST,
        signingKey: Ed25519PrivateKeyParameters = key,
        values: Map<String, Any> = emptyMap()
    ): Fixture {
        val manifest = JsonObject().apply {
            put("pluginId", id)
            put("name", "Update fixture ${id.substringAfterLast('.')}")
            put("versionCode", version)
            put("versionName", "$version.0")
            put("host", "wizestream")
            put("apiVersion", "2.0")
            put("author", "Fixture author")
            put("entryClass", "org.example.updates.MustNotBeLoaded")
            putAll(values)
        }
        val bytes = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                for ((name, content) in mapOf("plugin.json" to JsonWriter.string(manifest).toByteArray(), "classes.dex" to byteArrayOf(1, 2, 3))) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content)
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val signature = Ed25519Signer().run {
            init(true, signingKey)
            update(digest, 0, digest.size)
            generateSignature()
        }
        return Fixture(
            bytes,
            JsonObject(manifest).apply {
                remove("entryClass")
                put("package", "fixture-$version.ppp")
                put("sha256", Hex.toHexString(digest))
                put("signature", Base64.toBase64String(signature))
                put("publicKey", Base64.toBase64String(signingKey.generatePublicKey().encoded))
            }
        )
    }

    private class Fixture(val bytes: ByteArray, val metadata: JsonObject) {
        val index: String get() = JsonWriter.string(
            JsonObject().apply {
                put("formatVersion", 1)
                put("name", "Update fixture catalog")
                put("plugins", JsonArray(listOf(metadata)))
            }
        )
        val entry: PluginRepository.Entry get() = PluginRepository.parse(REMOTE, index).plugins.single()
    }

    companion object {
        private const val REMOTE = "https://publisher.example/releases/index.json"
        private const val OTHER = "https://other.example/index.json"
        private const val FIRST = "org.example.updates.first"
        private const val SECOND = "org.example.updates.second"
    }
}
