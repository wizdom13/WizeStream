/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.plugin

import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.Parcel
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dalvik.system.DexClassLoader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import java.lang.reflect.Field
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.ChannelInfoItemExtractor
import org.schabi.newpipe.extractor.channel.ChannelInfoItemsCollector
import org.schabi.newpipe.extractor.channel.ChannelTabInfo
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.kiosk.KioskBrowseInfo
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItemExtractor
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItemsCollector
import org.schabi.newpipe.extractor.plugin.KioskBrowseRequest
import org.schabi.newpipe.extractor.plugin.KioskFilterKind
import org.schabi.newpipe.extractor.plugin.KioskFilterProvider
import org.schabi.newpipe.extractor.plugin.PluginContext
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginLoader
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.PluginPackage
import org.schabi.newpipe.extractor.plugin.PluginPreferences
import org.schabi.newpipe.extractor.plugin.PluginRepository
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagQueryContext
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginApi
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItemExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.testUtil.TestDatabase
import org.schabi.newpipe.util.PluginObjectInputStream
import org.schabi.newpipe.util.PluginStateClassLoader
import org.schabi.newpipe.util.SerializedCache

/**
 * Executes separately compiled and signed generic packages against the installed Android host.
 * The fixture build creates test-only assets for both plugin contracts; all requests made
 * by these plugins are answered by OfflineDownloader, never the network.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 24)
class PluginPackageCompatibilityTest {
    @get:Rule
    val databaseRule = TestDatabase()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val assets get() = instrumentation.context.assets
    private lateinit var previousDownloader: Downloader
    private lateinit var previousPreferences: Map<String, *>
    private lateinit var previousInstallState: Map<String, *>
    private lateinit var previousRuntime: RuntimeSnapshot
    private var previousFiles = emptySet<String>()
    private var previousCodeCache = emptySet<String>()
    private val pluginPreferences = mutableMapOf<String, Map<String, *>>()
    private var initialized = false
    private val offline = OfflineDownloader()

    @Before
    fun prepareIsolatedRuntime() {
        previousDownloader = NewPipe.getDownloader()
        previousPreferences = PreferenceManager.getDefaultSharedPreferences(context).all.toMap()
        previousInstallState = context.getSharedPreferences("plugins", Context.MODE_PRIVATE).all.toMap()
        previousRuntime = RuntimeSnapshot.capture()
        previousFiles = packageDirectory().listFiles().orEmpty().mapTo(mutableSetOf()) { it.name }
        previousCodeCache = codeCacheDirectory().listFiles().orEmpty().mapTo(mutableSetOf()) { it.name }
        initialized = true
        resetRuntime()
        // Keep existing archives out of manager cleanup while the registry is isolated.
        runtimeSet().addAll(previousFiles)
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        context.getSharedPreferences("plugins", Context.MODE_PRIVATE).edit().clear().commit()
        ProfileManager.getActiveProfileId(context)
        PluginManager.setEnabled(context, true)
        NewPipe.init(offline, NewPipe.getPreferredLocalization(), NewPipe.getPreferredContentCountry())
    }

    @After
    fun restoreRuntime() {
        if (!initialized) return
        resetRuntime()
        packageDirectory().listFiles().orEmpty().filter { it.name !in previousFiles }.forEach { it.delete() }
        codeCacheDirectory().listFiles().orEmpty().filter { it.name !in previousCodeCache }.forEach { it.deleteRecursively() }
        pluginPreferences.forEach { (file, values) ->
            restorePreferences(context.getSharedPreferences(file, Context.MODE_PRIVATE), values)
        }
        restorePreferences(context.getSharedPreferences("plugins", Context.MODE_PRIVATE), previousInstallState)
        restorePreferences(PreferenceManager.getDefaultSharedPreferences(context), previousPreferences)
        previousRuntime.restore()
        NewPipe.init(previousDownloader, NewPipe.getPreferredLocalization(), NewPipe.getPreferredContentCountry())
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun installedPackageSnapshotVerifiesSignedBytesWithoutLoadingHostCode() {
        val catalog = assets.open("native-fixture-index.json").bufferedReader().use { it.readText() }
        val entry = PluginRepository.parse(NATIVE_REPOSITORY, catalog).plugins.single()
        val bytes = assets.open("native-fixture.ppp").use { it.readBytes() }
        PluginManager.installDownloaded(context, NATIVE_REPOSITORY, entry, bytes)
        val installed = PluginManager.getInstalled(context).single()
        val snapshot = PluginSandboxInstalledInput.read(context, installed)
        assertEquals(entry.pluginId, snapshot.manifest.pluginId)
        assertEquals("wizestream", snapshot.manifest.host)
        assertArrayEquals(java.security.MessageDigest.getInstance("SHA-256").digest(snapshot.dex), snapshot.digest)
        assertTrue(snapshot.dex.size >= 112)
        assertFalse(PluginManager.isLoaded(entry.pluginId))
        assertNull(ServiceList.getById(PluginManager.serviceIdFor(snapshot.manifest)))
        assertTrue(offline.requests.isEmpty())
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun isolatedStartupNeverRegistersThePluginInProcessEvenWithoutPermission() {
        val catalog = assets.open("native-fixture-index.json").bufferedReader().use { it.readText() }
        val entry = PluginRepository.parse(NATIVE_REPOSITORY, catalog).plugins.single()
        val bytes = assets.open("native-fixture.ppp").use { it.readBytes() }
        PluginManager.installDownloaded(context, NATIVE_REPOSITORY, entry, bytes)
        val installed = PluginManager.getInstalled(context).single()
        val profile = ProfileManager.getActiveProfileId(context)
        val input = PluginSandboxInstalledInput.read(context, installed)
        val permissions = PluginSandboxPermissions.parse(input.manifest, input.manifestText)
        val grants = PluginSandboxGrantStore(context)
        val previous = grants.read(installed, profile, permissions)
        val serviceId = PluginManager.serviceIdFor(input.manifest)
        try {
            grants.revoke(installed, profile)
            val state = context.getSharedPreferences("plugins", Context.MODE_PRIVATE)
            assertTrue(state.edit().putBoolean("isolated.${entry.pluginId}", true).commit())
            PluginManager.loadInstalledPlugins(context)
            assertEquals(serviceId, requireNotNull(PluginManager.isolatedServiceId(entry.pluginId)))
            assertFalse(PluginManager.isLoaded(entry.pluginId))
            assertNull(ServiceList.getById(serviceId))
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxHostSession.open(context, entry.pluginId).close()
            }
            grants.save(installed, profile, permissions, PluginSandboxPermissions.Grant(emptySet(), emptySet(), false))
            PluginSandboxHostSession.open(context, entry.pluginId).use { session ->
                assertTrue(session.isCurrent())
                val retired = java.util.concurrent.CountDownLatch(1)
                session.onRetirement { retired.countDown() }
                grants.revoke(installed, profile)
                assertTrue(retired.await(5, java.util.concurrent.TimeUnit.SECONDS))
                assertTrue(session.isClosed)
            }
            PluginManager.setIsolation(context, entry.pluginId, false)
            assertTrue(PluginManager.isRestartRequired(context))
            assertNull(ServiceList.getById(serviceId))
        } finally {
            if (previous == null) grants.revoke(installed, profile) else grants.save(installed, profile, permissions, previous)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun installedIsolatedSessionRetiresOnSavedProxySelectionChange() {
        val catalog = assets.open("native-fixture-index.json").bufferedReader().use { it.readText() }
        val entry = PluginRepository.parse(NATIVE_REPOSITORY, catalog).plugins.single()
        val bytes = assets.open("native-fixture.ppp").use { it.readBytes() }
        PluginManager.installDownloaded(context, NATIVE_REPOSITORY, entry, bytes)
        val proxyState = context.getSharedPreferences("saved_proxy_activation", Context.MODE_PRIVATE)
        val previous = proxyState.all.toMap()
        val installed = PluginManager.getInstalled(context).single()
        val profile = ProfileManager.getActiveProfileId(context)
        val input = PluginSandboxInstalledInput.read(context, installed)
        val permissions = PluginSandboxPermissions.parse(input.manifest, input.manifestText)
        val grants = PluginSandboxGrantStore(context)
        val previousGrant = grants.read(installed, profile, permissions)
        try {
            grants.revoke(installed, profile)
            assertThrows(IllegalArgumentException::class.java) {
                PluginSandboxHostSession.open(context, entry.pluginId).close()
            }
            grants.save(installed, profile, permissions, PluginSandboxPermissions.Grant(emptySet(), emptySet(), false))
            PluginSandboxHostSession.open(context, entry.pluginId).use { session ->
                assertTrue(session.isCurrent())
                // Model the persisted selection changing before the proxy selector refreshes.
                assertTrue(proxyState.edit().putString("endpoint_id", java.util.UUID.randomUUID().toString()).commit())
                assertFalse(session.isCurrent())
                instrumentation.waitForIdleSync()
                restorePreferences(proxyState, previous)
                assertFalse(session.isCurrent())
            }
        } finally {
            restorePreferences(proxyState, previous)
            if (previousGrant == null) {
                grants.revoke(installed, profile)
            } else {
                grants.save(installed, profile, permissions, previousGrant)
            }
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun identicalReapprovalCannotRestoreAnIsolatedSession() {
        val catalog = assets.open("native-fixture-index.json").bufferedReader().use { it.readText() }
        val entry = PluginRepository.parse(NATIVE_REPOSITORY, catalog).plugins.single()
        val bytes = assets.open("native-fixture.ppp").use { it.readBytes() }
        PluginManager.installDownloaded(context, NATIVE_REPOSITORY, entry, bytes)
        val installed = PluginManager.getInstalled(context).single()
        val profile = ProfileManager.getActiveProfileId(context)
        val input = PluginSandboxInstalledInput.read(context, installed)
        val permissions = PluginSandboxPermissions.parse(input.manifest, input.manifestText)
        val grants = PluginSandboxGrantStore(context)
        val previous = grants.read(installed, profile, permissions)
        val approved = PluginSandboxPermissions.Grant(emptySet(), emptySet(), false)
        try {
            grants.save(installed, profile, permissions, approved)
            PluginSandboxHostSession.open(context, entry.pluginId).use { session ->
                assertTrue(session.isCurrent())
                // Do not consult the old session between revoke and identical reapproval.
                grants.revoke(installed, profile)
                grants.save(installed, profile, permissions, approved)
                assertFalse(session.isCurrent())
            }
            PluginSandboxHostSession.open(context, entry.pluginId).use { session ->
                assertTrue(session.isCurrent())
                grants.save(installed, profile, permissions, approved)
                assertFalse(session.isCurrent())
            }
        } finally {
            if (previous == null) {
                grants.revoke(installed, profile)
            } else {
                grants.save(installed, profile, permissions, previous)
            }
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun isolatedCredentialsAndBrokerAreRetiredAcrossPrivateSessionTransitions() {
        val catalog = assets.open("native-fixture-index.json").bufferedReader().use { it.readText() }
        val entry = PluginRepository.parse(NATIVE_REPOSITORY, catalog).plugins.single()
        val bytes = assets.open("native-fixture.ppp").use { it.readBytes() }
        PluginManager.installDownloaded(context, NATIVE_REPOSITORY, entry, bytes)
        val installed = PluginManager.getInstalled(context).single()
        val profile = ProfileManager.getActiveProfileId(context)
        val input = PluginSandboxInstalledInput.read(context, installed)
        val permissions = PluginSandboxPermissions.parse(input.manifest, input.manifestText)
        val grants = PluginSandboxGrantStore(context)
        val previous = grants.read(installed, profile, permissions)
        val incognito = org.schabi.newpipe.local.history.IncognitoMode
        try {
            incognito.setEnabled(context, false)
            grants.save(installed, profile, permissions, PluginSandboxPermissions.Grant(emptySet(), emptySet(), false))
            PluginSandboxHostSession.open(context, entry.pluginId).use { session ->
                assertTrue(session.isCurrent())
                incognito.setEnabled(context, true)
                assertFalse(session.isCurrent())
                assertThrows(IllegalArgumentException::class.java) {
                    PluginSandboxHostSession.open(context, entry.pluginId).close()
                }
                incognito.setEnabled(context, false)
                assertFalse(session.isCurrent())
            }
            instrumentation.waitForIdleSync()
            PluginSandboxHostSession.open(context, entry.pluginId).use { session ->
                assertTrue(session.isCurrent())
            }
        } finally {
            incognito.setEnabled(context, false)
            if (previous == null) {
                grants.revoke(installed, profile)
            } else {
                grants.save(installed, profile, permissions, previous)
            }
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun signedPackagesExecuteSearchAndStreamMetadataInsideSeparateIsolatedProcesses() {
        for (native in listOf(false, true)) {
            val contract = if (native) "native" else "legacy"
            val catalog = if (native) "native-fixture-index.json" else "legacy-index.json"
            val repository = if (native) NATIVE_REPOSITORY else LEGACY_REPOSITORY
            val entry = PluginRepository.parse(repository, assets.open(catalog).bufferedReader().use { it.readText() }).plugins.single()
            val file = File.createTempFile("isolated-fixture-", ".ppp", context.cacheDir)
            try {
                assets.open("$contract-fixture.ppp").use { input -> file.outputStream().use { input.copyTo(it) } }
                PluginPackage.verify(file, entry.sha256, entry.signature, entry.publicKey)
                val (manifest, dex) = java.util.zip.ZipFile(file).use { zip ->
                    val metadata = zip.getInputStream(requireNotNull(zip.getEntry(PluginManifest.FILE_NAME))).bufferedReader().use { it.readText() }
                    val executable = zip.getInputStream(requireNotNull(zip.getEntry(PluginPackage.DEX_ENTRY))).use { it.readBytes() }
                    metadata to executable
                }
                val connected = CountDownLatch(1)
                val remote = AtomicReference<android.os.IBinder>()
                val connection = object : android.content.ServiceConnection {
                    override fun onServiceConnected(name: android.content.ComponentName, binder: android.os.IBinder) {
                        remote.set(binder)
                        connected.countDown()
                    }

                    override fun onServiceDisconnected(name: android.content.ComponentName) = Unit
                }
                assertTrue(
                    context.bindIsolatedService(
                        android.content.Intent(context, IsolatedPluginRuntimeService::class.java),
                        Context.BIND_AUTO_CREATE,
                        "fixture" + java.util.UUID.randomUUID().toString().replace("-", ""),
                        context.mainExecutor,
                        connection
                    )
                )
                try {
                    assertTrue(connected.await(10, TimeUnit.SECONDS))
                    val binder = requireNotNull(remote.get())
                    val isolatedUid = sandboxCall(binder, PluginSandboxSessionWire.TRANSACT_IDENTIFY, PluginSandboxSessionWire::writeIdentify) {
                        PluginSandboxSessionWire.readIdentity(it)
                    }
                    assertTrue(isolatedUid != android.os.Process.myUid())
                    val base = if (native) NATIVE_BASE_URL else LEGACY_BASE_URL
                    val requested = java.util.concurrent.ConcurrentLinkedQueue<String>()
                    PluginSandboxNetworkChannel(1, isolatedUid, { method, url ->
                        assertEquals("GET", method)
                        val kind = when (url) {
                            "$base/search?q=fixture+query" -> "search"
                            "$base/watch/lesson" -> "stream"
                            else -> throw IOException("Unexpected fixture endpoint")
                        }
                        requested.add(kind)
                        val bytes = assets.open("plugin-fixtures/$contract-$kind.json").use { it.readBytes() }
                        PluginSandboxNetworkExchange.Result(200, bytes)
                    }, {}).use { broker ->
                        val serviceId = 1_900_000_000
                        sandboxCall(binder, PluginSandboxSessionWire.TRANSACT_PREPARE, {
                            PluginSandboxSessionWire.writePrepare(it, PluginSandboxSessionWire.Prepare(1, serviceId, manifest, broker))
                        }) { Unit }
                        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(dex)
                        PluginSandboxExecutableStaging.stage(context, dex.inputStream(), dex.size, digest).use { descriptor ->
                            sandboxCall(binder, PluginSandboxExecutableWire.TRANSACT_EXECUTABLE, {
                                PluginSandboxExecutableWire.write(it, 1, 1, dex.size, digest, descriptor)
                            }) { Unit }
                        }
                        val search = PluginSandboxWire.Request(1, 1, PluginSandboxWire.SEARCH, "fixture query")
                        val found = sandboxCall(binder, PluginSandboxWire.TRANSACT_QUERY, {
                            PluginSandboxWire.writeRequest(it, search)
                        }) { PluginSandboxWire.readResponse(it, search) }
                        val expected = if (native) "Native fixture lesson" else "Fixture live lesson"
                        assertEquals(expected, found.streams.first().title)
                        val detail = PluginSandboxWire.Request(1, 2, PluginSandboxWire.STREAM, "$base/watch/lesson")
                        val result = sandboxCall(binder, PluginSandboxWire.TRANSACT_QUERY, {
                            PluginSandboxWire.writeRequest(it, detail)
                        }) { PluginSandboxWire.readResponse(it, detail) }
                        assertEquals(expected, result.streams.single().title)
                        assertEquals(if (native) 125L else -1L, result.streams.single().duration)
                        val typedSearch = PluginSandboxExtractorWire.Request(1, 3, PluginSandboxExtractorWire.Operation.SEARCH, "fixture query")
                        val typed = sandboxCall(binder, PluginSandboxExtractorWire.TRANSACT_EXTRACT, {
                            PluginSandboxExtractorWire.writeRequest(it, typedSearch)
                        }) { PluginSandboxExtractorWire.readResult(it, typedSearch) }
                        assertEquals(if (native) 1 else 4, typed.items.size)
                        val typedStream = typed.items.first { it.kind == PluginSandboxExtractorWire.Kind.STREAM }
                        assertEquals(expected, typedStream.title)
                        val hostItem = PluginSandboxListingItems.detach(serviceId, typedStream) as org.schabi.newpipe.extractor.stream.StreamInfoItem
                        assertEquals(expected, hostItem.name)
                        assertEquals(typedStream.membershipRequired, hostItem.requiresMembership())
                        assertNull(hostItem.thumbnailUrl)

                        val typedDetail = PluginSandboxExtractorWire.Request(1, 4, PluginSandboxExtractorWire.Operation.STREAM, "$base/watch/lesson")
                        val playback = sandboxCall(binder, PluginSandboxExtractorWire.TRANSACT_EXTRACT, {
                            PluginSandboxExtractorWire.writeRequest(it, typedDetail)
                        }) { PluginSandboxExtractorWire.readResult(it, typedDetail) }.detail
                        assertEquals(expected, requireNotNull(playback).item.title)
                        if (native) {
                            assertTrue(playback.media.any { it.kind == PluginSandboxExtractorWire.MediaKind.VIDEO })
                            assertTrue(playback.media.any { it.kind == PluginSandboxExtractorWire.MediaKind.SUBTITLE })
                        } else {
                            assertEquals(HLS_URL, playback.hls)
                        }
                        var requestId = 4L
                        val listing = PluginSandboxListingSession(serviceId, { true }) { operation, value ->
                            val request = PluginSandboxExtractorWire.Request(1, ++requestId, operation, value)
                            sandboxCall(binder, PluginSandboxExtractorWire.TRANSACT_EXTRACT, {
                                PluginSandboxExtractorWire.writeRequest(it, request)
                            }) { PluginSandboxExtractorWire.readResult(it, request) }
                        }
                        val hostPage = listing.first(PluginSandboxExtractorWire.Operation.SEARCH, "fixture query")
                        assertEquals(if (native) 1 else 4, hostPage.items.size)
                        assertEquals(expected, hostPage.items.first { it is org.schabi.newpipe.extractor.stream.StreamInfoItem }.name)
                        assertTrue(hostPage.items.all { it.serviceId == serviceId && it.thumbnailUrl == null })
                        assertNull(hostPage.nextPage)
                        assertTrue(requested.containsAll(listOf("search", "stream")))
                        assertNull(ServiceList.getById(serviceId))
                    }
                } finally {
                    context.unbindService(connection)
                }
            } finally {
                file.delete()
            }
        }
    }

    private fun <T> sandboxCall(
        binder: android.os.IBinder,
        code: Int,
        write: (Parcel) -> Unit,
        read: (Parcel) -> T
    ): T {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            write(data)
            assertTrue("Isolated transaction rejected: $code", binder.transact(code, data, reply, 0))
            reply.setDataPosition(0)
            return read(reply)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    @Test
    fun legacyPackageLoadsAndRestoresPluginOwnedSavedState() {
        val fixture = loadLegacy()
        assertEquals(161_026_463, fixture.service.serviceId)
        assertEquals("Legacy fixture", fixture.service.serviceInfo.name)
        assertFalse(fixture.service is KioskFilterProvider)
        assertFalse(fixture.service is TagCatalogProvider)
        assertTrue(fixture.service.javaClass.classLoader is DexClassLoader)
        assertEquals("live", fixture.service.kioskList.defaultKioskId)
        assertTrue(fixture.service.streamLHFactory.acceptUrl(LEGACY_STREAM_URL))
        assertEquals((0..11).toList(), ServiceList.builtIn().map { it.serviceId })
        assertSame(fixture.service, NewPipe.getService(161_026_463))
        assertEquals(13, ServiceList.all().map { it.serviceId }.toSet().size)
        assertNotNull(PluginManager.getIcon(context, fixture.service.serviceId))
        assertFalse(fixture.file.canWrite())

        val enumClass = requireNotNull(PluginManager.findPluginClass("org.example.fixture.FixtureTab"))
        val value = requireNotNull(enumClass.enumConstants).first { it.toString() == "LIVE" } as Serializable
        val bytes = ByteArrayOutputStream().also { output ->
            ObjectOutputStream(output).use { it.writeObject(value) }
        }.toByteArray()
        assertThrows(ClassNotFoundException::class.java) {
            ObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() }
        }
        val restored = PluginObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() }
        assertSame(value, restored)
        val cache = SerializedCache.getInstance()
        val key = requireNotNull(cache.put(value, Serializable::class.java))
        assertSame(value, cache.take(key, Serializable::class.java))
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(Bundle().apply { putSerializable("plugin-tab", value) })
            parcel.setDataPosition(0)
            val bundle = requireNotNull(parcel.readBundle(PluginStateClassLoader.withPlugins(javaClass.classLoader)))
            @Suppress("DEPRECATION")
            assertSame(value, bundle.getSerializable("plugin-tab"))
        } finally {
            parcel.recycle()
        }

        fixture.preferences.sharedPreferences.edit().putString("fixture_saved_setting", "keep").commit()
        PluginManager.uninstall(context, fixture.entry.pluginId)
        assertTrue(PluginManager.getInstalled(context).isEmpty())
        assertEquals(fixture.entry.publicKey, PluginManager.trustedPublisher(context, fixture.entry.pluginId))
        assertEquals("keep", fixture.preferences.getString("fixture_saved_setting"))
        assertTrue("A loaded archive remains until restart for lazy class resolution", fixture.file.isFile)
        assertSame(fixture.service, ServiceList.getById(fixture.service.serviceId))
        assertTrue(offline.requests.isEmpty())
    }

    @Test
    fun pluginRuntimeProvidesPlatformTypedHelpersWithoutRewritingSignedPackage() {
        val fixture = loadLegacy()
        val pluginLoader = requireNotNull(fixture.service.javaClass.classLoader)
        val runtimeLoader = PluginRuntimeLoader.parentForPlugins(context)
        assertSame(runtimeLoader, pluginLoader.parent)

        // Resolve through the platform loader so minSdk23 desugaring cannot replace these types.
        val platformStream = platformClass("java.util.stream.Stream")
        val streamHelper = Class.forName("j$.util.stream.Stream\$-EL", true, pluginLoader)
        assertEquals("java.util.stream.Stream", platformStream.name)
        assertSame(runtimeLoader, streamHelper.classLoader)
        assertEquals("java.util.List", streamHelper.getMethod("toList", platformStream).returnType.name)
        val values = arrayOf<Any?>("First lesson", null, "Last lesson")
        val list = platformStreamToList(pluginLoader, values)
        assertEquals(values.toList(), list)
        @Suppress("UNCHECKED_CAST")
        assertThrows(UnsupportedOperationException::class.java) { (list as MutableList<Any?>).add("Extra lesson") }

        val platformCollection = platformClass("java.util.Collection")
        val platformIntFunction = platformClass("java.util.function.IntFunction")
        val collectionHelper = Class.forName("j$.util.Collection\$-EL", true, pluginLoader)
        assertSame(runtimeLoader, collectionHelper.classLoader)
        val toArray = collectionHelper.getMethod("toArray", platformCollection, platformIntFunction)
        assertEquals(Array<Any>::class.java, toArray.returnType)
        val generator = Proxy.newProxyInstance(
            ClassLoader.getSystemClassLoader(),
            arrayOf(platformIntFunction)
        ) { proxy, method, arguments ->
            when (method.name) {
                "apply" -> arrayOfNulls<String>(requireNotNull(arguments)[0] as Int)
                "equals" -> proxy === arguments?.singleOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "Platform String array generator"
                else -> throw AssertionError("Unexpected IntFunction method: $method")
            }
        }
        val array = toArray.invoke(null, list, generator) as Array<*>
        assertEquals(Array<String>::class.java, array.javaClass)
        assertArrayEquals(values, array)

        val hostDuration = Duration.ofSeconds(42)
        assertFalse(PluginRuntimeLoader.ownsClassName(hostDuration.javaClass.name))
        assertSame(hostDuration.javaClass, Class.forName("j$.time.Duration", false, pluginLoader))
        assertSame(hostDuration.javaClass, Class.forName("j$.time.Duration", false, runtimeLoader))

        // The compatibility runtime is separate: no plugin DEX or signature input is patched.
        assertArrayEquals(assets.open("legacy-fixture.ppp").use { it.readBytes() }, fixture.file.readBytes())
        PluginPackage.verify(fixture.file, fixture.entry.sha256, fixture.entry.signature, fixture.entry.publicKey)
        assertTrue(offline.requests.isEmpty())
    }

    @Test
    fun serializedCollectionsPreserveSharedHostIdentityAcrossSavedStateReaders() {
        val fixture = loadLegacy()
        val pluginLoader = requireNotNull(fixture.service.javaClass.classLoader)
        val runtimeLoader = PluginRuntimeLoader.parentForPlugins(context)
        val hostFactory = Class.forName("j$.util.DesugarCollections", true, PluginManager::class.java.classLoader)
        val pluginFactory = Class.forName("j$.util.DesugarCollections", true, pluginLoader)
        assertSame(hostFactory, pluginFactory)
        assertFalse(PluginRuntimeLoader.ownsClassName(hostFactory.name))
        val unmodifiableList = hostFactory.getMethod("unmodifiableList", platformClass("java.util.List"))
        val hostList = unmodifiableList.invoke(null, arrayListOf("Saved host lesson", null)) as List<*>
        val pluginList = pluginFactory.getMethod("unmodifiableList", platformClass("java.util.List"))
            .invoke(null, arrayListOf("Saved plugin lesson", null)) as List<*>
        assertSame(hostList.javaClass, pluginList.javaClass)
        assertFalse(PluginRuntimeLoader.ownsClassName(hostList.javaClass.name))

        // Stream.toList returns a platform wrapper; DesugarCollections wrappers are shared too.
        val streamList = platformStreamToList(pluginLoader, arrayOf("First lesson", null, "Last lesson"))
        val hostFactoryList = java.util.List.of("Saved host lesson", "Another host lesson")
        for (list in listOf(hostList, pluginList, streamList, hostFactoryList)) {
            assertTrue("The saved list must be serializable", list is Serializable)
            assertFalse(list.javaClass.classLoader === runtimeLoader)
            assertSavedStateRoundTripsPreserveTypeAndContents(list as Serializable)

            // A matching component class is necessary to prevent ArrayStoreException on restore.
            val array = java.lang.reflect.Array.newInstance(list.javaClass, 1)
            java.lang.reflect.Array.set(array, 0, list)
            if (list.javaClass == hostList.javaClass) assertFalse(PluginRuntimeLoader.ownsClassName(array.javaClass.name))
            assertSavedStateRoundTripsPreserveTypeAndContents(array as Serializable)
        }
        assertSavedStateRoundTripsPreserveTypeAndContents(Duration.ofSeconds(42))
        assertTrue(offline.requests.isEmpty())
    }

    @Test
    fun legacyPluginCollectorsUseCompatibleHostDefaults() {
        val fixture = loadLegacy()
        val id = fixture.service.serviceId
        val channels = ChannelInfoItemsCollector(id)
        channels.commit(fixtureItem(fixture, "FixtureChannelItem") as ChannelInfoItemExtractor)
        val streams = StreamInfoItemsCollector(id)
        streams.commit(fixtureItem(fixture, "FixtureStreamItem") as StreamInfoItemExtractor)
        val playlists = PlaylistInfoItemsCollector(id)
        playlists.commit(fixtureItem(fixture, "FixturePlaylistItem") as PlaylistInfoItemExtractor)
        assertTrue(channels.errors.toString(), channels.errors.isEmpty())
        assertTrue(streams.errors.toString(), streams.errors.isEmpty())
        assertTrue(playlists.errors.toString(), playlists.errors.isEmpty())
        assertEquals("Fixture channel", channels.items.single().name)
        assertEquals("Fixture live lesson", streams.items.single().name)
        assertEquals("Fixture category", playlists.items.single().name)
        assertEquals(123L, channels.items.single().subscriberCount)
        assertEquals(456L, streams.items.single().viewCount)
        assertTrue(offline.requests.isEmpty())
    }

    @Test
    fun legacyPluginExtractsSearchItemsWithoutNetwork() {
        val fixture = loadLegacy()
        val query = fixture.service.searchQHFactory.fromQuery("fixture course", emptyList(), emptyList())
        assertTrue(query.url, query.url.contains("q=fixture+course"))
        val info = SearchInfo.getInfo(fixture.service, query)
        assertTrue(info.errors.toString(), info.errors.isEmpty())
        assertEquals(
            listOf("Fixture channel", "Fixture live lesson", "Fixture category", "Fixture recording"),
            info.relatedItems.map { it.name }
        )
        assertEquals(1, info.relatedItems.count { it is ChannelInfoItem })
        assertEquals(2, info.relatedItems.count { it is StreamInfoItem })
        assertEquals(1, info.relatedItems.count { it is PlaylistInfoItem })
        assertTrue(info.relatedItems.all { it.serviceId == fixture.service.serviceId })
        assertEquals(listOf("legacy-search"), offline.requests)
        assertTrue(offline.asynchronousRequests.isEmpty())
    }

    @Test
    fun legacyPluginExtractsDefaultKioskWithoutNetwork() {
        val fixture = loadLegacy()
        val extractor = requireNotNull(fixture.service.kioskList.defaultKioskExtractor)
        extractor.fetchPage()
        val info = KioskInfo.getInfo(extractor)
        assertTrue(info.errors.toString(), info.errors.isEmpty())
        assertEquals("live", info.name)
        val item = info.relatedItems.single()
        assertEquals("Fixture live lesson", item.name)
        assertEquals("Fixture streamer", item.uploaderName)
        assertEquals(456L, item.viewCount)
        assertEquals(StreamType.LIVE_STREAM, item.streamType)
        assertEquals(fixture.service.serviceId, item.serviceId)
        assertEquals(listOf("legacy-kiosk"), offline.requests)
        assertTrue(offline.asynchronousRequests.isEmpty())
    }

    @Test
    fun legacyPluginBuildsPlayableHlsStreamInfoWithoutNetwork() {
        val fixture = loadLegacy()
        val info = StreamInfo.getInfo(fixture.service, LEGACY_STREAM_URL)
        assertTrue(info.errors.toString(), info.errors.isEmpty())
        assertEquals("Fixture live lesson", info.name)
        assertEquals("Fixture streamer", info.uploaderName)
        assertEquals(StreamType.LIVE_STREAM, info.streamType)
        assertEquals(HLS_URL, info.hlsUrl)
        assertEquals(HLS_URL, info.videoStreams.single().content)
        assertEquals(DeliveryMethod.HLS, info.videoStreams.single().deliveryMethod)
        assertEquals(fixture.service.serviceId, info.serviceId)
        assertEquals(listOf("legacy-stream"), offline.requests)
        assertTrue(offline.asynchronousRequests.isEmpty())
    }

    @Test
    fun nativeDexCanCallAllItsApi23InterfaceCompanions() {
        val fixture = loadNative()
        val card = requireNotNull(Jsoup.parse("<article data-name=\"Shared DOM lesson\"></article>").selectFirst("article"))
        val type = Class.forName("org.example.fixture.FixtureStreamItem", true, fixture.service.javaClass.classLoader)
        val extractor = type.getConstructor(Element::class.java).newInstance(card) as StreamInfoItemExtractor
        assertEquals("Shared DOM lesson", extractor.name)
        // These methods are concrete D8 forwarding methods in the unmodified signed
        // package. Call them directly, outside the host's compatibility adapters.
        assertEquals("https://media.example.invalid/native-poster.jpg", extractor.thumbnailUrl)
        assertNull(extractor.albumUrl)
        assertNull(extractor.shortDescription)
        assertNull(extractor.upcomingStatus)
        assertNull(extractor.uploaderAvatarUrl)
        assertNull(extractor.uploaderId)
        assertEquals(ContentAvailability.UNKNOWN, extractor.contentAvailability)
        assertFalse(extractor.isRoundPlayStream)
        assertFalse(extractor.isShortFormContent)
        assertFalse(extractor.isUploaderVerified)
        assertFalse(extractor.requiresMembership())
        assertTrue(offline.requests.isEmpty())
    }

    @Test
    fun nativePackageNegotiatesKioskFiltersAndReturnsScopedFixturePages() {
        val fixture = loadNative()
        assertTrue(WizeStreamPluginApi.KIOSK_FILTERS in fixture.manifest.requiredCapabilities)
        assertTrue(WizeStreamPluginApi.KIOSK_FILTERS in WizeStreamPluginApi.getSupportedCapabilities())
        assertEquals("live", fixture.service.kioskList.defaultKioskId)
        val provider = fixture.service as KioskFilterProvider
        val request = KioskBrowseRequest(
            "live",
            Localization("fr", "FR"),
            ContentCountry("CA"),
            mapOf("sort" to listOf("popular"), "period" to listOf("month"), "tag" to listOf("science"))
        )
        assertEquals(
            setOf(KioskFilterKind.SORT, KioskFilterKind.PERIOD, KioskFilterKind.CATEGORY, KioskFilterKind.TAG),
            provider.describeKiosk(request).map { it.kind }.toSet()
        )
        val options = provider.searchKioskOptions(request, "tag", "", null)
        assertEquals(listOf("music", "science"), options.options.map { it.id })
        val moreOptions = provider.searchKioskOptions(request, "tag", "", requireNotNull(options.nextCursor))
        assertEquals(listOf("nature"), moreOptions.options.map { it.id })
        assertNull(moreOptions.nextCursor)
        val extractor = provider.createFilteredKiosk(request)
        assertEquals("live", extractor.id)
        assertEquals(fixture.service.serviceId, extractor.serviceId)
        extractor.fetchPage()
        val result = KioskBrowseInfo.getInfo(extractor)
        assertEquals(listOf("popular/month/science"), result.relatedItems.map { it.name })
        val continuation = requireNotNull(result.nextPage)
        assertEquals(listOf("Next popular/month/science"), extractor.getPage(continuation).items.map { it.name })
        val different = KioskBrowseRequest("live", request.localization, request.contentCountry, mapOf("sort" to listOf("recent")))
        assertThrows(IllegalArgumentException::class.java) {
            provider.createFilteredKiosk(different).getPage(continuation)
        }
        assertTrue(offline.requests.isEmpty())
        assertTrue(offline.asynchronousRequests.isEmpty())
    }

    @Test
    fun nativePackageNegotiatesTagsAcrossTheMinifiedHostBoundary() {
        val fixture = loadNative()
        assertTrue(WizeStreamPluginApi.TAG_CATALOG in fixture.manifest.requiredCapabilities)
        val provider = fixture.service as TagCatalogProvider
        val query = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)
        val request = TagBrowseRequest(query, "", emptyMap(), pageSize = 2)
        val first = provider.getTags(request, null)
        assertEquals(listOf("music", "science"), first.entries.map { it.id })
        val second = provider.getTags(request, requireNotNull(first.nextCursor))
        assertEquals(listOf("nature"), second.entries.map { it.id })
        assertNull(second.nextCursor)
        assertTrue(provider.getTagCapabilities(query).supportsTagContent)
        val content = TagContentRequest(query, listOf("science"), TagCombination.ALL, emptyList(), emptyMap())
        val item = provider.getTagContent(content, null).items.single()
        assertEquals(fixture.service.serviceId, item.serviceId)
        assertEquals("Science", item.name)
        assertTrue(fixture.service.streamLHFactory.acceptUrl(item.url))
        assertTrue(offline.requests.isEmpty())
    }

    @Test
    fun nativePluginExtractsSearchWithSharedInterfaceDefaults() {
        val fixture = loadNative()
        val query = fixture.service.searchQHFactory.fromQuery("fixture query", emptyList(), emptyList())
        val info = SearchInfo.getInfo(fixture.service, query)
        assertTrue(info.errors.toString(), info.errors.isEmpty())
        val item = info.relatedItems.single() as StreamInfoItem
        assertEquals("Native fixture lesson", item.name)
        assertEquals(NATIVE_STREAM_URL, item.url)
        assertEquals("Fixture uploader", item.uploaderName)
        assertEquals(NATIVE_CHANNEL_URL, item.uploaderUrl)
        assertEquals(125L, item.duration)
        assertEquals(1_250L, item.viewCount)
        assertEquals("https://media.example.invalid/native-poster.jpg", item.thumbnailUrl)
        assertNotNull(item.uploadDate)
        assertFalse(item.isShortFormContent)
        assertFalse(item.requiresMembership())
        assertEquals(listOf("native-search"), offline.requests)
        assertEquals(listOf(query.url), offline.asynchronousRequests)
    }

    @Test
    fun nativePluginExtractsStreamAndPreservesMediaHeaders() {
        val fixture = loadNative()
        val info = StreamInfo.getInfo(fixture.service, NATIVE_STREAM_URL)
        assertTrue(info.errors.toString(), info.errors.isEmpty())
        assertEquals("Native fixture lesson", info.name)
        assertEquals("Fixture uploader", info.uploaderName)
        assertEquals(125L, info.duration)
        assertEquals(StreamType.VIDEO_STREAM, info.streamType)
        assertEquals(fixture.service.serviceId, info.serviceId)
        assertNotNull(info.uploadDate)
        val video = info.videoStreams.single()
        assertEquals(DeliveryMethod.PROGRESSIVE_HTTP, video.deliveryMethod)
        assertEquals("https://media.example.invalid/native-video.mp4?token=fixture", video.content)
        assertEquals("720p", video.resolution)
        assertEquals(false, video.cacheable)
        assertEquals(NATIVE_STREAM_URL, requireNotNull(video.requestHeaders)["Referer"])
        assertEquals(NATIVE_BASE_URL, requireNotNull(video.requestHeaders)["Origin"])
        val caption = info.subtitles.single()
        assertEquals(NATIVE_STREAM_URL, requireNotNull(caption.requestHeaders)["Referer"])
        assertEquals(false, caption.cacheable)
        assertEquals(listOf("native-stream"), offline.requests)
        assertEquals(listOf(NATIVE_STREAM_URL), offline.asynchronousRequests)
    }

    @Test
    fun nativeUndatedChannelUploadsAppearInWhatsNew() {
        assertUndatedChannelUploadsReachFeed(
            loadNative(),
            NATIVE_CHANNEL_URL,
            listOf(
                "$NATIVE_BASE_URL/watch/first",
                "$NATIVE_BASE_URL/watch/second"
            ),
            listOf("native-channel", "native-channel-videos")
        )
    }

    @Test
    fun legacyUndatedChannelUploadsAppearInWhatsNew() {
        assertUndatedChannelUploadsReachFeed(
            loadLegacy(),
            LEGACY_CHANNEL_URL,
            listOf(
                "$LEGACY_BASE_URL/watch/first",
                "$LEGACY_BASE_URL/watch/second"
            ),
            listOf("legacy-channel", "legacy-channel-videos")
        )
    }

    private fun assertUndatedChannelUploadsReachFeed(
        fixture: LoadedFixture,
        channelUrl: String,
        expectedUrls: List<String>,
        expectedRequests: List<String>
    ) {
        assertTrue(fixture.service.javaClass.classLoader is DexClassLoader)
        val channel = ChannelInfo.getInfo(fixture.service, channelUrl)
        assertTrue(channel.errors.toString(), channel.errors.isEmpty())
        val tab = ChannelTabInfo.getInfo(fixture.service, channel.tabs.single())
        assertTrue(tab.errors.toString(), tab.errors.isEmpty())
        val uploads = tab.relatedItems.map { it as StreamInfoItem }
        assertEquals(expectedUrls, uploads.map { it.url })
        assertTrue(uploads.all { it.serviceId == fixture.service.serviceId })
        assertTrue(uploads.all { it.streamType == StreamType.VIDEO_STREAM && it.uploadDate == null })

        val profileId = ProfileManager.getActiveProfileId(context)
        val database = databaseRule.database
        val subscriptionId = database.subscriptionDAO().insert(
            SubscriptionEntity.from(channel).apply { this.profileId = profileId }
        )
        val manager = FeedDatabaseManager(context, profileId)
        assertSame(database, manager.database())
        manager.upsertAll(subscriptionId, uploads, uploaderAvatarUrl = channel.avatarUrl)
        val firstMemberships = database.feedDAO().getMemberships(subscriptionId)
            .associate { it.streamId to it.firstDiscoveredAt }
        assertEquals(expectedUrls.size, firstMemberships.size)
        assertTrue(firstMemberships.values.all { it > 0 })

        fun feed(serviceId: Int) = requireNotNull(
            manager.getStreams(
                FeedGroupEntity.GROUP_ALL_ID,
                includePlayedStreams = true,
                includePartiallyPlayedStreams = true,
                includeFutureStreams = false,
                scope = FeedScope(serviceId, SubscriptionEntity.YOUTUBE_MODE_REGULAR)
            ).blockingGet()
        ).map { it.stream }

        for (scope in listOf(fixture.service.serviceId, FeedScope.ALL_SERVICES)) {
            val restored = feed(scope)
            assertEquals(expectedUrls.toSet(), restored.map { it.url }.toSet())
            assertTrue(restored.all { it.serviceId == fixture.service.serviceId })
            assertTrue("Discovery must not invent a publication date", restored.all { it.uploadDate == null })
            assertTrue(restored.all { it.uploaderUrl == channel.url })
        }
        assertTrue(feed(ServiceList.YouTube.serviceId).isEmpty())

        // Refresh and normal retention processing must neither duplicate these rows nor
        // replace their original discovery timestamps with a fresh publication date.
        manager.upsertAll(subscriptionId, uploads, uploaderAvatarUrl = channel.avatarUrl)
        manager.removeOrphansOrOlderStreams()
        assertEquals(
            firstMemberships,
            database.feedDAO().getMemberships(subscriptionId).associate { it.streamId to it.firstDiscoveredAt }
        )
        assertEquals(expectedUrls.toSet(), feed(fixture.service.serviceId).map { it.url }.toSet())
        assertTrue(uploads.all { it.uploadDate == null })
        assertEquals(expectedRequests, offline.requests)
        assertEquals(
            if (fixture.manifest.host == "wizestream") listOf(channelUrl, "$channelUrl/videos") else emptyList<String>(),
            offline.asynchronousRequests
        )
    }

    @Test
    fun nativePluginUsesProfileContextAndRejectsPipePipeOnlyContext() {
        val nativePresent = assets.list("").orEmpty().contains("native-example.ppp")
        val requireNative = InstrumentationRegistry.getArguments().getString("requireNativePluginFixture") == "true"
        assertTrue("The native compatibility job must generate native-example.ppp", nativePresent || !requireNative)
        assumeTrue("Native example fixture is generated only by compatibility jobs", nativePresent)
        val profile = requireNotNull(ProfileManager.createProfile(context, "Native fixture"))
        val fixture = loadFixture("native-example.ppp", "native-index.json", TEMPLATE_REPOSITORY) { preferences ->
            preferences.sharedPreferences.edit().putString("base_url", "https://example.invalid/profile-fixture").commit()
        }
        assertEquals("wizestream", fixture.manifest.host)
        assertEquals("2.0", fixture.manifest.apiVersion)
        assertEquals("icon.png", fixture.manifest.icon)
        val encodedIcon = requireNotNull(PluginPackage.readIcon(fixture.file, fixture.manifest))
        val expectedIcon = requireNotNull(BitmapFactory.decodeByteArray(encodedIcon, 0, encodedIcon.size))
        val loadedIcon = PluginManager.getIcon(context, fixture.service.serviceId) as BitmapDrawable
        assertEquals(256, loadedIcon.bitmap.width)
        assertEquals(256, loadedIcon.bitmap.height)
        assertTrue("The native service uses its signed package artwork", expectedIcon.sameAs(loadedIcon.bitmap))
        assertEquals(1_772_767_428, fixture.service.serviceId)
        assertEquals("https://example.invalid/profile-fixture", fixture.service.baseUrl)
        assertEquals(profile.id, fixture.service.javaClass.getMethod("getBoundProfileId").invoke(fixture.service))
        val pipePipeContext = object : PluginContext {
            override fun getPluginId(): String = fixture.manifest.pluginId
            override fun getPreferences(): PluginPreferences = fixture.preferences
        }
        assertThrows(PluginException::class.java) {
            PluginLoader.createService(
                requireNotNull(fixture.service.javaClass.classLoader),
                fixture.manifest,
                fixture.service.serviceId,
                pipePipeContext
            )
        }
        assertTrue(offline.requests.isEmpty())
    }

    @Test
    fun legacyInstallationSurvivesRuntimeCacheLossAndSafeMode() {
        assertInstallationSurvivesRuntimeReset(loadLegacy())
    }

    @Test
    fun nativeInstallationSurvivesRuntimeCacheLossAndSafeMode() {
        assertInstallationSurvivesRuntimeReset(loadNative())
    }

    private fun assertInstallationSurvivesRuntimeReset(fixture: LoadedFixture) {
        val installed = PluginManager.getInstalled(context).single()
        val pluginId = fixture.entry.pluginId
        val serviceId = fixture.service.serviceId
        check(fixture.preferences.sharedPreferences.edit().putString("fixture_saved_setting", "keep").commit())

        // Model the runtime state and optimized code cache being discarded while the
        // persistent installation metadata, archive, and profile preferences survive.
        resetRuntime()
        runtimeSet().addAll(previousFiles)
        if (pluginId !in previousCodeCache) {
            assertTrue(File(codeCacheDirectory(), pluginId).deleteRecursively())
        }

        // Safe-mode startup must not silently uninstall an external service.
        PluginManager.loadInstalledPlugins(context, safeMode = true)
        assertFalse(PluginManager.isLoaded(pluginId))
        assertEquals(installed, PluginManager.getInstalled(context).single())
        assertEquals(fixture.entry.publicKey, PluginManager.trustedPublisher(context, pluginId))
        assertTrue(fixture.file.isFile)

        resetRuntime()
        runtimeSet().addAll(previousFiles)
        PluginManager.loadInstalledPlugins(context)
        assertTrue("Plugin failed to reload: ${PluginManager.getLoadError(pluginId)}", PluginManager.isLoaded(pluginId))
        assertEquals(installed, PluginManager.getInstalled(context).single())
        assertEquals(fixture.entry.publicKey, PluginManager.trustedPublisher(context, pluginId))
        assertNotNull(ServiceList.getById(serviceId))
        PluginPackage.verify(fixture.file, fixture.entry.sha256, fixture.entry.signature, fixture.entry.publicKey)
        val restored = AndroidPluginPreferences(
            context,
            pluginId,
            emptyList(),
            ProfileManager.getActiveProfileId(context)
        )
        assertEquals("keep", restored.getString("fixture_saved_setting"))
        assertTrue(offline.requests.isEmpty())
    }

    private fun loadLegacy(): LoadedFixture = loadFixture("legacy-fixture.ppp", "legacy-index.json", LEGACY_REPOSITORY).also {
        assertEquals("org.example.fixture.legacy", it.manifest.pluginId)
        assertEquals("1.1", it.manifest.apiVersion)
    }

    private fun loadNative(): LoadedFixture = loadFixture("native-fixture.ppp", "native-fixture-index.json", NATIVE_REPOSITORY).also {
        assertEquals("org.example.fixture.native", it.manifest.pluginId)
        assertEquals("wizestream", it.manifest.host)
        assertEquals("2.0", it.manifest.apiVersion)
    }

    // Class.forName literals can be rewritten to desugared types in the minified test APK.
    private fun platformClass(name: String): Class<*> = ClassLoader.getSystemClassLoader().loadClass(name)

    private fun platformStreamToList(loader: ClassLoader, values: Array<Any?>): List<*> {
        val streamType = platformClass("java.util.stream.Stream")
        val stream = platformClass("java.util.Arrays").getMethod("stream", Array<Any>::class.java)
            .invoke(null, values as Any)
        val helper = Class.forName("j$.util.stream.Stream\$-EL", true, loader)
        return helper.getMethod("toList", streamType).invoke(null, stream) as List<*>
    }

    private fun serializationRoundTrip(value: Serializable): Any {
        val bytes = ByteArrayOutputStream().also { output ->
            ObjectOutputStream(output).use { it.writeObject(value) }
        }.toByteArray()
        return PluginObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() }
    }

    private fun assertSavedStateRoundTripsPreserveTypeAndContents(value: Serializable) {
        val parcel = Parcel.obtain()
        try {
            // Parcel writes a bare List using its list protocol, even after putSerializable.
            // Enclose it like a field in a saved extractor snapshot to exercise Java serialization.
            parcel.writeBundle(Bundle().apply { putSerializable("saved-value", SavedStateEnvelope(value)) })
            parcel.setDataPosition(0)
            val bundle = requireNotNull(parcel.readBundle(PluginStateClassLoader.withPlugins(javaClass.classLoader)))

            @Suppress("DEPRECATION")
            val parcelValue = (requireNotNull(bundle.getSerializable("saved-value")) as SavedStateEnvelope).value
            for ((reader, restored) in listOf("ObjectInputStream" to serializationRoundTrip(value), "Bundle" to parcelValue)) {
                assertSame("$reader must preserve the serialized field's concrete class", value.javaClass, restored.javaClass)
                if (value is Array<*>) {
                    val restoredArray = restored as Array<*>
                    assertArrayEquals(value, restoredArray)
                    value.indices.forEach { index ->
                        val element = value[index]
                        if (element != null) assertSame(element.javaClass, restoredArray[index]?.javaClass)
                    }
                } else {
                    assertEquals(value, restored)
                }
            }
        } finally {
            parcel.recycle()
        }
    }

    private class SavedStateEnvelope(val value: Serializable) : Serializable

    private fun loadFixture(
        packageAsset: String,
        catalogAsset: String,
        repository: String,
        configure: (AndroidPluginPreferences) -> Unit = {}
    ): LoadedFixture {
        val catalog = assets.open(catalogAsset).bufferedReader().use { it.readText() }
        val entry = PluginRepository.parse(repository, catalog).plugins.single()
        val bytes = try {
            assets.open(packageAsset).use { it.readBytes() }
        } catch (missing: IOException) {
            throw AssertionError("Build :app:pluginSdkJar, then run ./gradlew -p plugin-test-fixtures prepareFixtures before building Android tests", missing)
        }
        val profileId = ProfileManager.getActiveProfileId(context)
        val preferencesFile = AndroidPluginPreferences.fileName(entry.pluginId, profileId)
        val shared = context.getSharedPreferences(preferencesFile, Context.MODE_PRIVATE)
        pluginPreferences.putIfAbsent(preferencesFile, shared.all.toMap())
        shared.edit().clear().commit()
        val preferences = AndroidPluginPreferences(context, entry.pluginId, emptyList(), profileId)
        configure(preferences)
        PluginManager.installDownloaded(context, repository, entry, bytes)
        val installed = PluginManager.getInstalled(context).single()
        val file = File(packageDirectory(), installed.fileName)
        PluginPackage.verify(file, entry.sha256, entry.signature, entry.publicKey)
        val manifest = PluginPackage.readManifest(file)
        PluginManager.loadInstalledPlugins(context)
        assertTrue("Plugin failed to load: ${PluginManager.getLoadError(entry.pluginId)}", PluginManager.isLoaded(entry.pluginId))
        val service = requireNotNull(ServiceList.getById(PluginManager.serviceIdFor(manifest)))
        return LoadedFixture(service, manifest, entry, file, preferences)
    }

    /** Instantiate actual fixture DEX, with no fixture implementation on the host classpath. */
    private fun fixtureItem(fixture: LoadedFixture, name: String): Any = Class.forName(
        "org.example.fixture.$name",
        true,
        fixture.service.javaClass.classLoader
    ).getConstructor().newInstance()

    private data class LoadedFixture(
        val service: StreamingService,
        val manifest: PluginManifest,
        val entry: PluginRepository.Entry,
        val file: File,
        val preferences: AndroidPluginPreferences
    )

    private fun packageDirectory() = File(context.filesDir, "plugins")

    private fun codeCacheDirectory() = File(context.codeCacheDir, "plugins")

    private inner class OfflineDownloader : Downloader() {
        val requests = mutableListOf<String>()
        val asynchronousRequests = mutableListOf<String>()

        override fun execute(request: Request): Response {
            val url = request.url()
            val contract = when {
                url.startsWith("$LEGACY_BASE_URL/") -> "legacy"
                url.startsWith("$NATIVE_BASE_URL/") -> "native"
                else -> throw AssertionError("Unexpected network request in offline plugin test: ${request.httpMethod()} $url")
            }
            val base = if (contract == "legacy") LEGACY_BASE_URL else NATIVE_BASE_URL
            val kind = when (url.removePrefix(base)) {
                "/search?q=fixture+course", "/search?q=fixture+query" -> "search"
                "/kiosk/live" -> "kiosk"
                "/watch/lesson" -> "stream"
                "/channel/fixture" -> "channel"
                "/channel/fixture/videos" -> "channel-videos"
                else -> throw AssertionError("Unexpected offline fixture endpoint: $url")
            }
            assertEquals("GET", request.httpMethod())
            requests += "$contract-$kind"
            val asset = if (kind == "channel" || kind == "channel-videos") "$kind.json" else "$contract-$kind.json"
            return response(request, asset)
        }

        private fun response(request: Request, name: String): Response {
            val bytes = assets.open("plugin-fixtures/$name").use { it.readBytes() }
            return Response(200, "OK", emptyMap(), bytes.toString(Charsets.UTF_8), bytes, request.url())
        }

        override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall {
            assertTrue(
                "Unexpected asynchronous request: ${request.url()}",
                request.url().startsWith("$NATIVE_BASE_URL/") ||
                    request.url().startsWith("$LEGACY_BASE_URL/")
            )
            asynchronousRequests += request.url()
            callback.onSuccess(execute(request))
            // Complete synchronously without constructing a network client. A timeout or
            // cancellation would be a test failure, never a real network operation.
            return object : CancellableCall(null) {
                override fun cancel() = throw AssertionError("A completed fixture request was cancelled")

                override fun isCancelled(): Boolean = false
            }.apply { setFinished() }
        }
    }

    /** Test-only restoration; no production reset/install-verification bypass is exposed. */
    private data class RuntimeSnapshot(
        val startupAttempted: Boolean,
        val profile: Any?,
        val services: List<StreamingService>,
        val maps: Map<String, Map<Any, Any>>,
        val loaders: List<Any>,
        val files: Set<Any>
    ) {
        fun restore() {
            services.forEach(ServiceList::register)
            maps.forEach { (name, values) -> runtimeMap(name).putAll(values) }
            runtimeList().addAll(loaders)
            runtimeSet().addAll(files)
            field("startupAttempted").setBoolean(null, startupAttempted)
            field("loadedProfileId").set(null, profile)
        }

        companion object {
            fun capture() = RuntimeSnapshot(
                field("startupAttempted").getBoolean(null),
                field("loadedProfileId").get(null),
                ServiceList.all().filter { it.serviceId >= ServiceList.FIRST_DYNAMIC_PLUGIN_ID },
                MAP_FIELDS.associateWith { runtimeMap(it).toMap() },
                runtimeList().toList(),
                runtimeSet().toSet()
            )
        }
    }

    companion object {
        private const val LEGACY_REPOSITORY = "https://example.invalid/legacy-fixtures/index.json"
        private const val NATIVE_REPOSITORY = "https://example.invalid/native-fixtures/index.json"
        private const val TEMPLATE_REPOSITORY = "https://example.invalid/template-fixtures/index.json"
        private const val LEGACY_BASE_URL = "https://legacy.example.invalid"
        private const val NATIVE_BASE_URL = "https://native.example.invalid"
        private const val LEGACY_STREAM_URL = "$LEGACY_BASE_URL/watch/lesson"
        private const val NATIVE_STREAM_URL = "$NATIVE_BASE_URL/watch/lesson"
        private const val LEGACY_CHANNEL_URL = "$LEGACY_BASE_URL/channel/fixture"
        private const val NATIVE_CHANNEL_URL = "$NATIVE_BASE_URL/channel/fixture"
        private const val HLS_URL = "https://media.example.invalid/live/720p.m3u8"
        private val MAP_FIELDS = listOf("loaded", "isolated", "loadedPackageHashes", "icons", "loadErrors")

        private fun field(name: String): Field = PluginManager::class.java.getDeclaredField(name).apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        private fun runtimeMap(name: String): MutableMap<Any, Any> = field(name).get(null) as MutableMap<Any, Any>

        @Suppress("UNCHECKED_CAST")
        private fun runtimeList(): MutableList<Any> = field("classLoaders").get(null) as MutableList<Any>

        @Suppress("UNCHECKED_CAST")
        private fun runtimeSet(): MutableSet<Any> = field("loadedFiles").get(null) as MutableSet<Any>

        private fun resetRuntime() {
            ServiceList.all().filter { it.serviceId >= ServiceList.FIRST_DYNAMIC_PLUGIN_ID }
                .forEach { ServiceList.unregister(it.serviceId) }
            MAP_FIELDS.forEach { runtimeMap(it).clear() }
            runtimeList().clear()
            runtimeSet().clear()
            field("startupAttempted").setBoolean(null, false)
            field("loadedProfileId").set(null, null)
        }

        private fun restorePreferences(preferences: SharedPreferences, values: Map<String, *>) {
            val editor = preferences.edit().clear()
            values.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            check(editor.commit())
        }
    }
}
