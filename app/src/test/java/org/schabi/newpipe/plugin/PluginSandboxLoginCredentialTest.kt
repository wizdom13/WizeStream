/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSandboxLoginCredentialTest {
    private val origin = "https://media.example.com:443"

    @Test
    fun onlyNamedCookieIsSentToExactHttpsOrigin() {
        val credential = requireNotNull(PluginSandboxLoginCredential.parse(origin, "session", "other=fixture; session=abc123"))
        assertEquals("session=abc123", credential.headerFor("https://media.example.com/watch"))
        assertEquals("session=abc123", credential.headerFor("https://MEDIA.EXAMPLE.COM:443/watch"))
        listOf(
            "https://other.example.com/watch",
            "https://media.example.com.evil.example/watch",
            "http://media.example.com/watch",
            "https://media.example.com:444/watch",
            "https://user@media.example.com/watch",
            "https://media.example.com/watch#fragment"
        ).forEach { assertNull(credential.headerFor(it)) }
        assertFalse(credential.toString().contains("abc123"))
    }

    @Test
    fun ambiguousOrMalformedCookieCannotReachTransport() {
        listOf("session=a; session=b", "session=", "session=a b", "session=a,b", "session=a\r\nother=b", "unrelated=a").forEach {
            assertNull(PluginSandboxLoginCredential.parse(origin, "session", it))
        }
        assertNull(PluginSandboxLoginCredential.parse(origin, "bad name", "bad name=a"))
    }

    @Test
    fun credentialChangesInvalidateSnapshot() {
        val first = requireNotNull(PluginSandboxLoginCredential.parse(origin, "session", "session=first"))
        val same = PluginSandboxLoginCredential.parse(origin, "session", "unrelated=second; session=first")
        val changed = PluginSandboxLoginCredential.parse(origin, "session", "session=second")
        assertTrue(first.sameAs(same))
        assertFalse(first.sameAs(changed))
        assertFalse(first.sameAs(null))
    }
}
