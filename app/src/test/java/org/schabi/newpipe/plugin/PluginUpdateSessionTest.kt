/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import java.io.IOException
import java.util.concurrent.CancellationException
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.util.encoders.Base64
import org.bouncycastle.util.encoders.Hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginRepository

class PluginUpdateSessionTest {
    @Test
    fun highestCompatibleNewerVersionWithThePinnedPublisherAndValidDigestSignatureWins() {
        val fixture = Fixture()
        fixture.backend.catalogs[source] = listOf(
            repository(
                entry(FIRST, 2),
                entry(FIRST, 8, key = otherKey),
                entry(FIRST, 7, signature = "invalid"),
                entry(FIRST, 6, minAndroidSdk = 35),
                entry(FIRST, 5, apiVersion = "9.0"),
                entry(FIRST, 4, minHostVersionCode = 99999999),
                entry(FIRST, 3)
            )
        )

        assertTrue(fixture.session.check(true))
        assertEquals(3, fixture.session.state().offers.single().entry.versionCode)
        assertTrue(fixture.backend.installs.isEmpty())

        fixture.backend.catalogs[source] = listOf(repository(entry(FIRST, 1), entry(FIRST, 0)))
        fixture.session.check(true)
        assertTrue(fixture.session.state().offers.isEmpty())
    }

    @Test
    fun signatureOverAnotherHashCannotProduceAnOffer() {
        val fixture = Fixture()
        fixture.backend.catalogs[source] = listOf(repository(entry(FIRST, 2, signature = signature(hash(3), key))))
        fixture.session.check(true)
        assertTrue(fixture.session.state().offers.isEmpty())
        assertTrue(fixture.session.state().checkFailures.getValue(FIRST).contains("signature"))
    }

    @Test
    fun sharedCatalogIsFetchedOnceButEveryInstalledPluginKeepsItsOwnApprovalSnapshot() {
        val fixture = Fixture(FIRST, SECOND)
        fixture.session.check(true)
        val offers = fixture.session.state().offers
        assertEquals(1, fixture.backend.resolved.size)
        assertEquals(listOf(FIRST, SECOND), offers.map { it.source.pluginId })
        assertEquals(2, offers.size)

        fixture.backend.revoked += SECOND
        assertEquals(listOf(FIRST), fixture.session.state().offers.map { it.installed.pluginId })
        fixture.backend.managementAllowed = false
        assertTrue(fixture.session.state().offers.isEmpty())
        assertTrue(fixture.session.state().promptOffers.isEmpty())
    }

    @Test
    fun oneUnavailableSourceDoesNotHideAnotherPluginsUpdate() {
        val fixture = Fixture(FIRST, SECOND)
        val missing = PluginUpdateSource("https://unavailable.example/index.json")
        fixture.backend.sourcesByPlugin[FIRST] = listOf(approved(FIRST, missing))
        fixture.session.check(true)
        assertEquals(listOf(SECOND), fixture.session.state().offers.map { it.installed.pluginId })
        assertTrue(fixture.session.state().checkFailures.containsKey(FIRST))
        assertTrue(fixture.backend.installs.isEmpty())
    }

    @Test
    fun automaticChecksDefaultOffAndShareADurableDueTimeAndInFlightGuardWithManualChecks() {
        val fixture = Fixture()
        assertFalse(fixture.session.automaticChecksEnabled())
        assertFalse(fixture.session.check(false))
        assertTrue(fixture.backend.resolved.isEmpty())
        fixture.session.setAutomaticChecks(true)
        assertTrue(fixture.session.due())
        fixture.backend.onResolve = {
            assertTrue(fixture.session.state().checking)
            assertFalse(fixture.session.check(false))
            assertFalse(fixture.session.check(true))
        }
        fixture.session.check(false)
        assertFalse(fixture.session.due())
        assertFalse(fixture.reopen().check(false))
        assertEquals(1, fixture.backend.resolved.size)
        fixture.backend.onResolve = null
        fixture.now += PluginUpdateSession.CHECK_INTERVAL_MILLIS
        assertTrue(fixture.session.check(false))
        assertEquals(2, fixture.backend.resolved.size)
        assertTrue(fixture.session.check(true))
        assertEquals(3, fixture.backend.resolved.size)
    }

    @Test
    fun queuedManualChecksKeepOneRealRequestIdentityAcrossRestartsAndClearOnCancellation() {
        val fixture = Fixture()
        val request = fixture.session.requestManualCheck()
        assertTrue(fixture.session.state().checking)
        assertEquals(request, fixture.session.requestManualCheck())
        val reopened = fixture.reopen()
        assertEquals(request.toString(), reopened.pendingManualCheck())
        assertEquals(request, reopened.requestManualCheck())
        reopened.completeManualCheck("another-request")
        assertTrue(reopened.state().checking)
        reopened.completeManualCheck(request.toString())
        assertFalse(reopened.state().checking)
        assertNotEquals(request, reopened.requestManualCheck())
    }

    @Test
    fun completeSourceFailureHasBoundedRetriesBeforeReturningToTheDailyInterval() {
        val fixture = Fixture()
        fixture.backend.catalogs.clear()
        fixture.session.setAutomaticChecks(true)
        repeat(3) { attempt ->
            assertTrue(fixture.session.check(false))
            assertTrue(fixture.session.checkFailed())
            assertEquals(attempt < 2, fixture.session.shouldRetryCheck())
            assertFalse(fixture.session.check(false))
            fixture.now += PluginUpdateSession.RETRY_INTERVAL_MILLIS
        }
        assertFalse(fixture.session.due())
        assertFalse(fixture.reopen().check(false))
        assertEquals(3, fixture.backend.resolved.size)
        // An explicit retry is still allowed and a successful check clears the retry state.
        fixture.backend.catalogs[source] = listOf(repository(entry(FIRST, 2)))
        assertTrue(fixture.session.check(true))
        assertFalse(fixture.session.checkFailed())
        assertFalse(fixture.session.shouldRetryCheck())
    }

    @Test
    fun disablingAutomaticChecksDuringDiscoveryPreventsAnotherRequestAndDiscardsItsResult() {
        val fixture = Fixture()
        fixture.session.setAutomaticChecks(true)
        fixture.backend.onResolve = { fixture.session.setAutomaticChecks(false) }
        assertThrows(CancellationException::class.java) { fixture.session.check(false) }
        assertEquals(1, fixture.backend.resolved.size)
        assertTrue(fixture.session.state().offers.isEmpty())
        assertFalse(fixture.session.state().checking)
    }

    @Test
    fun laterPersistsTheOfferSnoozeAcrossChecksAndRestartsWhileManualReviewRemainsAvailable() {
        val fixture = Fixture()
        fixture.session.setAutomaticChecks(true)
        fixture.session.check(true)
        val offer = fixture.session.state().offers.single()
        assertEquals(1, fixture.session.state().promptOffers.size)
        fixture.session.remindLater(listOf(offer))
        assertEquals(1, fixture.session.state().offers.size)
        assertTrue(fixture.session.state().promptOffers.isEmpty())
        val reopened = fixture.reopen()
        reopened.check(true)
        assertTrue(reopened.state().promptOffers.isEmpty())
        fixture.now += PluginUpdateSession.CHECK_INTERVAL_MILLIS
        assertEquals(1, reopened.state().promptOffers.size)
    }

    @Test
    fun anAcceptedBatchKeepsTheExactReviewedEntriesAcrossMetadataChangesAndProcessRestart() {
        val fixture = Fixture(FIRST, SECOND)
        fixture.session.check(true)
        val offers = fixture.session.state().offers
        val batchId = fixture.session.accept(offers)
        fixture.backend.catalogs[source] = listOf(repository(entry(FIRST, 9), entry(SECOND, 10)))
        val reopened = fixture.reopen()
        assertEquals(offers.map { it.id }, reopened.state().batch!!.items.map { it.offer.id })
        assertTrue(reopened.runBatch(batchId))
        assertEquals(listOf(2, 2), fixture.backend.installs.map { it.entry.versionCode })
        assertEquals(1, fixture.backend.resolved.size)
        assertTrue(reopened.state().batch!!.finished)
        assertEquals(2, reopened.state().batch!!.successCount)
        assertTrue(reopened.state().batch!!.restartRequired)
        fixture.backend.needsRestart = false
        assertFalse(reopened.state().batch!!.restartRequired)
    }

    @Test
    fun aChangedOfferCannotReuseAnEarlierReviewOrExpandAnAlreadyAcceptedBatch() {
        val fixture = Fixture()
        fixture.session.check(true)
        val old = fixture.session.state().offers.single()
        val changed = old.copy(entry = repository(entry(FIRST, 7)).plugins.single())
        assertNotEquals(old.id, changed.id)
        assertThrows(PluginException::class.java) { fixture.session.accept(listOf(changed)) }
        fixture.backend.catalogs[source] = listOf(repository(entry(FIRST, 3)))
        fixture.session.check(true)
        assertThrows(PluginException::class.java) { fixture.session.accept(listOf(old)) }
        val current = fixture.session.state().offers.single()
        fixture.session.accept(listOf(current))
        assertThrows(PluginException::class.java) { fixture.session.accept(listOf(current)) }
    }

    @Test
    fun batchFailuresAreIndependentAndDownloadsRunSequentiallyInTheAcceptedOrder() {
        val fixture = Fixture(FIRST, SECOND)
        fixture.session.check(true)
        val batchId = fixture.session.accept(fixture.session.state().offers)
        fixture.backend.onInstall = { offer ->
            assertEquals(PluginUpdateStatus.INSTALLING, fixture.session.state().batch!!.items.first { it.offer.id == offer.id }.status)
            if (offer.installed.pluginId == FIRST) throw IOException("Package unavailable")
        }
        assertTrue(fixture.session.runBatch(batchId))
        val batch = fixture.session.state().batch!!
        assertEquals(listOf(FIRST, SECOND), fixture.backend.installs.map { it.installed.pluginId })
        assertEquals(listOf(PluginUpdateStatus.FAILED, PluginUpdateStatus.UPDATED), batch.items.map { it.status })
        assertEquals("Package unavailable", batch.items.first().error)
        assertEquals(1, batch.successCount)
        assertTrue(batch.finished)
    }

    @Test
    fun sourceRevocationUninstallAndPermissionChangesCannotResurrectAnAcceptedPlugin() {
        val fixture = Fixture(FIRST, SECOND)
        fixture.session.check(true)
        val batchId = fixture.session.accept(fixture.session.state().offers)
        fixture.backend.installedPlugins.remove(FIRST)
        fixture.backend.revoked += SECOND
        assertTrue(fixture.session.runBatch(batchId))
        assertTrue(fixture.backend.installs.isEmpty())
        assertTrue(fixture.session.state().batch!!.items.all { it.status == PluginUpdateStatus.SKIPPED })

        val disabled = Fixture()
        disabled.session.check(true)
        val disabledBatch = disabled.session.accept(disabled.session.state().offers)
        disabled.backend.enabled = false
        assertTrue(disabled.session.runBatch(disabledBatch))
        assertTrue(disabled.backend.installs.isEmpty())
        assertTrue(disabled.session.state().offers.isEmpty())
    }

    @Test
    fun revocationBetweenBatchItemsIsObservedBeforeTheNextDownload() {
        val fixture = Fixture(FIRST, SECOND)
        fixture.session.check(true)
        val batchId = fixture.session.accept(fixture.session.state().offers)
        fixture.backend.onInstall = { fixture.backend.revoked += SECOND }
        fixture.session.runBatch(batchId)
        assertEquals(listOf(FIRST), fixture.backend.installs.map { it.installed.pluginId })
        assertEquals(listOf(PluginUpdateStatus.UPDATED, PluginUpdateStatus.SKIPPED), fixture.session.state().batch!!.items.map { it.status })
    }

    @Test
    fun stopRemainingAllowsTheActivePackageToFinishAndNeverStartsTheRest() {
        val fixture = Fixture(FIRST, SECOND)
        fixture.session.check(true)
        val batchId = fixture.session.accept(fixture.session.state().offers)
        fixture.backend.onInstall = { fixture.session.stopRemaining(batchId) }
        fixture.session.runBatch(batchId)
        assertEquals(listOf(FIRST), fixture.backend.installs.map { it.installed.pluginId })
        assertEquals(listOf(PluginUpdateStatus.UPDATED, PluginUpdateStatus.SKIPPED), fixture.session.state().batch!!.items.map { it.status })
        assertTrue(fixture.session.state().batch!!.finished)
    }

    @Test
    fun aCommittedPackageIsRecoveredWhenTheProcessStopsBeforeSavingItsCompletionReceipt() {
        val fixture = Fixture()
        fixture.session.check(true)
        val batchId = fixture.session.accept(fixture.session.state().offers)
        fixture.storage.failNextCompletion = true
        assertThrows(IOException::class.java) { fixture.session.runBatch(batchId) }
        assertEquals(PluginUpdateStatus.INSTALLING, fixture.storage.read().batch!!.items.single().status)
        assertEquals(2, fixture.backend.installedPlugins.getValue(FIRST).versionCode)
        val reopened = fixture.reopen()
        assertTrue(reopened.runBatch(batchId))
        assertEquals(1, fixture.backend.installs.size)
        assertEquals(PluginUpdateStatus.UPDATED, reopened.state().batch!!.items.single().status)
    }

    @Test
    fun aStoppedWorkerResumesOnlyItsOriginalUnfinishedBatch() {
        val fixture = Fixture(FIRST, SECOND)
        fixture.session.check(true)
        val batchId = fixture.session.accept(fixture.session.state().offers)
        var stopped = false
        fixture.backend.onInstall = { stopped = true }
        assertFalse(fixture.session.runBatch(batchId, { stopped }))
        assertEquals(1, fixture.backend.installs.size)
        assertEquals(PluginUpdateStatus.PENDING, fixture.storage.read().batch!!.items.last().status)
        fixture.backend.onInstall = null
        assertTrue(fixture.reopen().runBatch(batchId))
        assertEquals(listOf(FIRST, SECOND), fixture.backend.installs.map { it.installed.pluginId })
        assertTrue(fixture.session.runBatch("unrelated-batch"))
        assertEquals(2, fixture.backend.installs.size)
    }

    @Test
    fun durableStateRoundTripPreservesAllConsentFieldsAndRejectsCorruptAcceptedEntries() {
        val fixture = Fixture()
        fixture.backend.sourcesByPlugin[FIRST] = listOf(approved(FIRST, source.copy(projectUrl = "https://github.com/publisher/plugins")))
        fixture.backend.catalogs[fixture.backend.sourcesByPlugin.getValue(FIRST).single().source] = fixture.backend.catalogs.getValue(source)
        fixture.session.setAutomaticChecks(true)
        fixture.session.check(true)
        val offer = fixture.session.state().offers.single()
        val batch = fixture.session.accept(listOf(offer))
        val decoded = PluginUpdateCodec.decode(fixture.storage.json)
        assertTrue(decoded.automaticChecks)
        assertEquals(batch, decoded.batch!!.id)
        assertEquals(offer.id, decoded.batch.items.single().offer.id)
        assertEquals(offer.source, decoded.batch.items.single().offer.source)
        assertEquals(offer.installed, decoded.batch.items.single().offer.installed)
        assertNotNull(decoded.snoozedUntil[offer.id])
        assertThrows(PluginException::class.java) {
            PluginUpdateCodec.decode(fixture.storage.json.replace("\"status\":\"PENDING\"", "\"status\":\"UNKNOWN\""))
        }
    }

    private class Fixture(vararg ids: String = arrayOf(FIRST)) {
        var now = 1_800_000_000_000L
        val storage = MemoryStorage()
        val backend = FakeBackend(ids.toList())
        val session = reopen()
        fun reopen(): PluginUpdateSession = PluginUpdateSession(storage, backend, { now })
    }

    private class MemoryStorage : PluginUpdateStorage {
        var json = PluginUpdateCodec.encode(PluginUpdateRecord())
        var failNextCompletion = false
        override fun read(): PluginUpdateRecord = PluginUpdateCodec.decode(json)
        override fun write(record: PluginUpdateRecord) {
            if (failNextCompletion && record.batch?.items?.any { it.status == PluginUpdateStatus.UPDATED } == true) {
                failNextCompletion = false
                throw IOException("Process stopped before completion receipt")
            }
            json = PluginUpdateCodec.encode(record)
        }
    }

    private class FakeBackend(ids: List<String>) : PluginUpdateBackend {
        override val hostVersionCode = 1054000
        override val androidSdk = 24
        var managementAllowed = true
        var enabled = true
        var needsRestart = false
        val installedPlugins = ids.associateWithTo(linkedMapOf()) { installed(it) }
        val sourcesByPlugin = ids.associateWithTo(mutableMapOf()) { listOf(approved(it)) }
        val catalogs = mutableMapOf(source to listOf(repository(*ids.map { entry(it, 2) }.toTypedArray())))
        val revoked = mutableSetOf<String>()
        val resolved = mutableListOf<ApprovedPluginUpdateSource>()
        val installs = mutableListOf<PluginUpdateOffer>()
        var onResolve: (() -> Unit)? = null
        var onInstall: ((PluginUpdateOffer) -> Unit)? = null

        override fun canManage(): Boolean = managementAllowed
        override fun pluginsEnabled(): Boolean = enabled
        override fun installed(): List<PluginManager.InstalledPlugin> = installedPlugins.values.toList()
        override fun sources(installed: PluginManager.InstalledPlugin): List<ApprovedPluginUpdateSource> = sourcesByPlugin[installed.pluginId].orEmpty()
        override fun approved(installed: PluginManager.InstalledPlugin, source: ApprovedPluginUpdateSource): Boolean = managementAllowed && enabled && installed.pluginId !in revoked &&
            PluginUpdatePolicy.matchesBaseline(installedPlugins[installed.pluginId], installed) && source in sources(installed)
        override fun resolve(source: ApprovedPluginUpdateSource, beforeRequest: () -> Unit): List<PluginRepository> {
            beforeRequest()
            resolved += source
            onResolve?.invoke()
            beforeRequest()
            return catalogs[source.source] ?: throw IOException("Catalog unavailable")
        }
        override fun install(offer: PluginUpdateOffer) {
            installs += offer
            onInstall?.invoke(offer)
            installedPlugins[offer.installed.pluginId] = offer.installed.copy(
                versionCode = offer.entry.versionCode,
                versionName = offer.entry.versionName,
                sha256 = offer.entry.sha256,
                signature = offer.entry.signature
            )
            needsRestart = true
        }
        override fun restartRequired(): Boolean = needsRestart
    }

    companion object {
        private const val FIRST = "example.first"
        private const val SECOND = "example.second"
        private val key = Ed25519PrivateKeyParameters(ByteArray(32) { 1 }, 0)
        private val otherKey = Ed25519PrivateKeyParameters(ByteArray(32) { 2 }, 0)
        private val source = PluginUpdateSource("https://publisher.example/index.json")
        private fun hash(version: Int) = ByteArray(32) { version.toByte() }
        private fun publicKey(key: Ed25519PrivateKeyParameters): String = Base64.toBase64String(key.generatePublicKey().encoded)
        private fun signature(hash: ByteArray, key: Ed25519PrivateKeyParameters): String = Ed25519Signer().run {
            init(true, key)
            update(hash, 0, hash.size)
            Base64.toBase64String(generateSignature())
        }

        private fun installed(id: String) = PluginManager.InstalledPlugin(
            id, id, 1, "1.0", publicKey(key), source.catalogUrl, "$id-1.ppp", "Publisher",
            Hex.toHexString(hash(1)), signature(hash(1), key), "wizestream"
        )

        private fun approved(id: String, source: PluginUpdateSource = this.source) = ApprovedPluginUpdateSource(id, publicKey(key), source, 7L, true)

        private fun entry(
            id: String,
            version: Int,
            key: Ed25519PrivateKeyParameters = this.key,
            signature: String = signature(hash(version), key),
            minAndroidSdk: Int = 24,
            minHostVersionCode: Int = 1,
            apiVersion: String = "2.0"
        ) = JsonObject().apply {
            put("pluginId", id)
            put("name", id)
            put("versionCode", version)
            put("versionName", "$version.0")
            put("host", "wizestream")
            put("apiVersion", apiVersion)
            put("minHostVersionCode", minHostVersionCode)
            put("minAndroidSdk", minAndroidSdk)
            put("author", "Publisher")
            put("package", "$id-$version.ppp")
            put("sha256", Hex.toHexString(hash(version)))
            put("signature", signature)
            put("publicKey", publicKey(key))
            put("description", "A signed update")
            put("nsfw", false)
        }

        private fun repository(vararg entries: JsonObject): PluginRepository = PluginRepository.parse(
            source.catalogUrl,
            JsonWriter.string(
                JsonObject().apply {
                    put("formatVersion", 1)
                    put("plugins", JsonArray(entries.toList()))
                }
            )
        )
    }
}
