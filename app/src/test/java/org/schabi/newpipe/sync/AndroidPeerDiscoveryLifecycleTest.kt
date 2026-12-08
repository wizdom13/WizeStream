/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.sync

import android.app.Application
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@Suppress("DEPRECATION")
class AndroidPeerDiscoveryLifecycleTest {
    private val nsdManager = mock(NsdManager::class.java)
    private val connectivityManager = mock(ConnectivityManager::class.java)
    private val registrations = CopyOnWriteArrayList<Registration>()
    private val discoveries = CopyOnWriteArrayList<NsdManager.DiscoveryListener>()
    private val resolutions = LinkedBlockingQueue<Resolution>()
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var discovery: AndroidPeerDiscovery

    @Before
    fun setUp() {
        `when`(connectivityManager.allNetworks).thenReturn(emptyArray())
        doAnswer { call ->
            registrations.add(Registration(call.getArgument(0), call.getArgument(2)))
            null
        }.`when`(nsdManager).registerService(any(NsdServiceInfo::class.java), anyInt(), any(NsdManager.RegistrationListener::class.java))
        doAnswer { call ->
            discoveries.add(call.getArgument(2))
            null
        }.`when`(nsdManager).discoverServices(anyString(), anyInt(), any(NsdManager.DiscoveryListener::class.java))
        doAnswer { call ->
            resolutions.add(Resolution(call.getArgument(0), call.getArgument(1)))
            null
        }.`when`(nsdManager).resolveService(any(NsdServiceInfo::class.java), any(NsdManager.ResolveListener::class.java))
        discovery = AndroidPeerDiscovery(connectivityManager, nsdManager)
    }

    @After
    fun tearDown() {
        discovery.stop()
        executor.shutdownNow()
    }

    @Test
    fun `stopping removes both advertisement and discovery exactly once`() {
        discovery.start(LOCAL_PEER, 12345)
        val registration = registrations.single()
        val listener = discoveries.single()

        discovery.stop()
        discovery.stop()

        verify(nsdManager, times(1)).unregisterService(registration.listener)
        verify(nsdManager, times(1)).stopServiceDiscovery(listener)
    }

    @Test
    fun `port replacement advertises only the new listener and repeated start is idempotent`() {
        discovery.start(LOCAL_PEER, 12345)
        val previous = registrations.single()
        val previousDiscovery = discoveries.single()

        discovery.start(LOCAL_PEER, 23456)
        discovery.start(LOCAL_PEER, 23456)

        assertEquals(listOf(12345, 23456), registrations.map { it.service.port })
        assertEquals(2, discoveries.size)
        verify(nsdManager).unregisterService(previous.listener)
        verify(nsdManager).stopServiceDiscovery(previousDiscovery)
        assertNotSame(previous.listener, registrations.last().listener)
    }

    @Test
    fun `repeated start repairs failed advertisement and discovery without changing port`() {
        discovery.start(LOCAL_PEER, 12345)
        val registration = registrations.single()
        registration.listener.onRegistrationFailed(registration.service, NsdManager.FAILURE_INTERNAL_ERROR)
        discoveries.single().onStartDiscoveryFailed(SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)

        discovery.start(LOCAL_PEER, 12345)
        discovery.start(LOCAL_PEER, 12345)

        assertEquals(listOf(12345, 12345), registrations.map { it.service.port })
        assertEquals(2, discoveries.size)
        assertNotSame(registration.listener, registrations.last().listener)
    }

    @Test
    fun `late stop and failure callbacks do not detach a restarted listener`() {
        discovery.start(LOCAL_PEER, 12345)
        val previous = registrations.single()
        val previousDiscovery = discoveries.single()
        discovery.stop()
        discovery.start(LOCAL_PEER, 12345)

        previous.listener.onRegistrationFailed(previous.service, NsdManager.FAILURE_INTERNAL_ERROR)
        previous.listener.onServiceUnregistered(previous.service)
        previousDiscovery.onStartDiscoveryFailed(SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)
        previousDiscovery.onDiscoveryStopped(SERVICE_TYPE)
        previousDiscovery.onServiceFound(remoteService("192.168.1.10", 11111))
        discovery.start(LOCAL_PEER, 12345)

        assertEquals(2, registrations.size)
        assertEquals(2, discoveries.size)
        assertTrue(resolutions.isEmpty())
    }

    @Test
    fun `discovery still stops when the framework cannot unregister the advertisement`() {
        discovery.start(LOCAL_PEER, 12345)
        val registration = registrations.single()
        val listener = discoveries.single()
        doThrow(IllegalArgumentException("Listener already removed"))
            .`when`(nsdManager).unregisterService(registration.listener)

        discovery.stop()
        discovery.start(LOCAL_PEER, 23456)

        verify(nsdManager).stopServiceDiscovery(listener)
        assertEquals(listOf(12345, 23456), registrations.map { it.service.port })
    }

    @Test
    fun `stale resolution cannot populate new discovery or release another pending resolution`() {
        discovery.start(LOCAL_PEER, 12345)
        val oldService = remoteService("192.168.1.10", 11111)
        discoveries.last().onServiceFound(oldService)
        val oldResolution = nextResolution()
        discovery.stop()
        discovery.start(LOCAL_PEER, 23456)

        val currentService = remoteService("192.168.1.20", 22222)
        discoveries.last().onServiceFound(currentService)
        // The legacy Android resolver only supports one outstanding request.
        assertTrue(resolutions.isEmpty())
        oldResolution.listener.onServiceResolved(oldService)
        val currentResolution = nextResolution()
        assertEquals(currentService, currentResolution.service)

        val result = executor.submit<List<String>> { discovery.addressesFor(remotePeer()) }
        assertThrows(TimeoutException::class.java) { result.get(100, TimeUnit.MILLISECONDS) }
        discoveries.last().onServiceFound(remoteService("192.168.1.30", 33333))
        oldResolution.listener.onResolveFailed(oldService, NsdManager.FAILURE_INTERNAL_ERROR)
        assertTrue(resolutions.isEmpty())

        currentResolution.listener.onServiceResolved(currentService)

        assertEquals(listOf("/ip4/192.168.1.20/tcp/22222/p2p/$REMOTE_PEER"), result.get(2, TimeUnit.SECONDS))
        assertEquals(33333, nextResolution().service.port)
    }

    @Test
    fun `stopping wakes a pending discovery lookup without returning stale addresses`() {
        discovery.start(LOCAL_PEER, 12345)
        val lookupStarted = CountDownLatch(1)
        val result = executor.submit<List<String>> {
            lookupStarted.countDown()
            discovery.addressesFor(remotePeer())
        }
        assertTrue(lookupStarted.await(2, TimeUnit.SECONDS))
        assertThrows(TimeoutException::class.java) { result.get(100, TimeUnit.MILLISECONDS) }

        discovery.stop()

        assertTrue(result.get(2, TimeUnit.SECONDS).isEmpty())
    }

    @Test
    fun `a failed discovery may restart without accepting its pending old resolution`() {
        discovery.start(LOCAL_PEER, 12345)
        val oldService = remoteService("192.168.1.10", 11111)
        discoveries.last().onServiceFound(oldService)
        val oldResolution = nextResolution()
        discoveries.last().onStartDiscoveryFailed(SERVICE_TYPE, NsdManager.FAILURE_INTERNAL_ERROR)

        discovery.start(LOCAL_PEER, 12345)
        val currentService = remoteService("192.168.1.20", 22222)
        discoveries.last().onServiceFound(currentService)
        oldResolution.listener.onServiceResolved(oldService)
        val currentResolution = nextResolution()
        val result = executor.submit<List<String>> { discovery.addressesFor(remotePeer()) }
        assertThrows(TimeoutException::class.java) { result.get(100, TimeUnit.MILLISECONDS) }
        currentResolution.listener.onServiceResolved(currentService)

        assertEquals(1, registrations.size)
        assertEquals(2, discoveries.size)
        assertEquals(listOf("/ip4/192.168.1.20/tcp/22222/p2p/$REMOTE_PEER"), result.get(2, TimeUnit.SECONDS))
    }

    private fun nextResolution(): Resolution = requireNotNull(resolutions.poll(2, TimeUnit.SECONDS))

    private fun remotePeer() = TrustedPeer(REMOTE_PEER, "key", "Remote", emptyList(), 0)

    private fun remoteService(address: String, port: Int) = NsdServiceInfo().apply {
        serviceName = "WizeStream-remote"
        serviceType = SERVICE_TYPE
        host = InetAddress.getByName(address)
        setPort(port)
        setAttribute("peer", REMOTE_PEER)
    }

    private data class Registration(val service: NsdServiceInfo, val listener: NsdManager.RegistrationListener)
    private data class Resolution(val service: NsdServiceInfo, val listener: NsdManager.ResolveListener)

    companion object {
        private const val LOCAL_PEER = "local-peer"
        private const val REMOTE_PEER = "remote-peer"
        private const val SERVICE_TYPE = "_wizestream-sync._tcp."
    }
}
