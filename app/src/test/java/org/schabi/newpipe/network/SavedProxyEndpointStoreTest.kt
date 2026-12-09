/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SavedProxyEndpointStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun storesIndependentEndpointsAndPreservesCredentialIdentityOnRename() {
        val file = temporary.newFolder().resolve("proxies.json")
        val store = SavedProxyEndpointStore(file)
        val first = store.add("Work", SavedProxyEndpoint.Protocol.HTTP, "Proxy.Example.org", 8080, "account")
        val second = store.add("Travel", SavedProxyEndpoint.Protocol.SOCKS5, "::1", 1080)

        assertTrue(store.rename(first.id, "Office"))
        val restored = SavedProxyEndpointStore(file).read()
        assertEquals(listOf(first.id, second.id), restored.map { it.id })
        assertEquals(listOf("Office", "Travel"), restored.map { it.name })
        assertEquals("proxy.example.org", restored[0].host)
        assertEquals("account", restored[0].username)
        assertEquals("::1", restored[1].host)
        assertEquals(1080, restored[1].port)
        assertFalse(file.readText().contains("password", ignoreCase = true))

        assertTrue(store.remove(first.id))
        val replacement = store.add("Office", SavedProxyEndpoint.Protocol.HTTP, first.host, first.port, first.username)
        assertNotEquals(first.id, replacement.id)
        assertEquals(listOf(second.id, replacement.id), SavedProxyEndpointStore(file).read().map { it.id })
    }

    @Test
    fun changedConnectionGetsFreshCredentialIdentityWithoutChangingOrder() {
        val store = SavedProxyEndpointStore(temporary.newFolder().resolve("proxies.json"))
        val first = store.add("Work", SavedProxyEndpoint.Protocol.HTTP, "proxy.example.org", 8080, "account")
        val second = store.add("Travel", SavedProxyEndpoint.Protocol.HTTP, "other.example.org", 8080)
        val same = requireNotNull(store.replaceConnection(first.id, first.protocol, "PROXY.EXAMPLE.ORG", first.port, first.username))
        assertEquals(first.id, same.id)

        val changed = requireNotNull(store.replaceConnection(first.id, SavedProxyEndpoint.Protocol.SOCKS5, "new.example.org", 1080, "new-user"))
        assertNotEquals(first.id, changed.id)
        assertEquals(first.name, changed.name)
        assertEquals(listOf(changed.id, second.id), store.read().map { it.id })
        assertEquals(SavedProxyEndpoint.Protocol.SOCKS5, changed.protocol)
        assertEquals("new.example.org", changed.host)
        assertEquals(1080, changed.port)
        assertEquals("new-user", changed.username)
        assertEquals(null, store.replaceConnection(first.id, first.protocol, first.host, first.port, first.username))
        assertThrows(IllegalArgumentException::class.java) {
            store.replaceConnection(changed.id, changed.protocol, "https://invalid.example.org", changed.port, changed.username)
        }
        assertEquals(listOf(changed.id, second.id), store.read().map { it.id })
    }

    @Test
    fun rejectsInvalidHostsPortsAndLabelsWithoutChangingSavedEntries() {
        val store = SavedProxyEndpointStore(temporary.newFolder().resolve("proxies.json"))
        val saved = store.add("Valid", SavedProxyEndpoint.Protocol.HTTP, "localhost", 3128)
        for (host in listOf("https://proxy.example.org", "user@proxy.example.org", "proxy.example.org/path", "proxy example.org")) {
            assertThrows(IllegalArgumentException::class.java) {
                store.add("Invalid", SavedProxyEndpoint.Protocol.HTTP, host, 8080)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.add("Invalid", SavedProxyEndpoint.Protocol.HTTP, "localhost", 0)
        }
        assertThrows(IllegalArgumentException::class.java) { store.rename(saved.id, " ") }
        assertEquals(listOf(saved.id), store.read().map { it.id })
        assertEquals("Valid", store.read().single().name)
    }

    @Test
    fun refusesToOverwriteMalformedOrOversizedRegistry() {
        val file = temporary.newFile("proxies.json")
        val store = SavedProxyEndpointStore(file)
        for (invalid in listOf("{", "{\"version\":2,\"endpoints\":[]}", "x".repeat(131_073))) {
            file.writeText(invalid)
            assertThrows(IOException::class.java) { store.read() }
            assertThrows(IOException::class.java) {
                store.add("New", SavedProxyEndpoint.Protocol.HTTP, "localhost", 8080)
            }
            assertEquals(invalid, file.readText())
        }
    }

    @Test
    fun registryIsDeviceLocalAndBounded() {
        val context = RuntimeEnvironment.getApplication()
        val file = context.noBackupFilesDir.resolve("saved_proxy_endpoints_v1.json")
        val store = SavedProxyEndpointStore(context)
        try {
            assertTrue(store.read().isEmpty())
            repeat(SavedProxyEndpointStore.MAX_ENDPOINTS) { index ->
                store.add("Proxy $index", SavedProxyEndpoint.Protocol.HTTP, "localhost", 8080 + index)
            }
            assertTrue(file.isFile)
            assertThrows(IllegalStateException::class.java) {
                store.add("Overflow", SavedProxyEndpoint.Protocol.HTTP, "localhost", 9000)
            }
            assertEquals(SavedProxyEndpointStore.MAX_ENDPOINTS, store.read().size)
        } finally {
            store.read().forEach { store.remove(it.id) }
            file.delete()
        }
    }
}
