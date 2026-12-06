package org.schabi.newpipe.network

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProxyCredentialStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun savedEndpointPasswordsAreIsolatedFromEachOtherAndTheLegacySlot() {
        val legacy = ProxyCredentialStore(context)
        val previousLegacyPassword = legacy.readPassword()
        val firstId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val secondId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
        val first = ProxyCredentialStore(context, firstId)
        val second = ProxyCredentialStore(context, secondId)
        first.clearPassword()
        second.clearPassword()
        try {
            assertTrue(first.savePassword("first-password"))
            assertTrue(second.savePassword("second-password"))
            assertEquals("first-password", ProxyCredentialStore(context, firstId).readPassword())
            assertEquals("second-password", ProxyCredentialStore(context, secondId).readPassword())
            assertEquals(previousLegacyPassword, legacy.readPassword())
            assertTrue(first.clearPassword())
            assertNull(first.readPassword())
            assertEquals("second-password", second.readPassword())
            assertEquals(previousLegacyPassword, legacy.readPassword())
        } finally {
            first.clearPassword()
            second.clearPassword()
        }
    }

    @Test
    fun passwordRoundTripsThroughKeystoreAndCanBeCleared() {
        val store = ProxyCredentialStore(context)
        store.clearPassword()
        try {
            assertTrue(store.savePassword("pāssword-123"))
            assertTrue(store.hasPassword())
            assertEquals("pāssword-123", store.readPassword())
            assertTrue(store.clearPassword())
            assertFalse(store.hasPassword())
            assertNull(store.readPassword())
        } finally {
            store.clearPassword()
        }
    }
}
