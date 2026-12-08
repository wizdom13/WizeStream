/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSandboxBrokerPolicyTest {
    private val identity = PluginSandboxBrokerPolicy.Identity("fixture", "digest", "profile", 1)
    private var active: PluginSandboxBrokerPolicy.Identity? = identity

    private fun policy() = PluginSandboxBrokerPolicy(
        identity,
        setOf("quality", "unapproved"),
        setOf("quality", "undeclared"),
        setOf("https://media.example.com", "https://api.example.com:443/", "https://127.0.0.1", "https://device.local")
    ) { active }

    @Test
    fun onlyDeclaredAndApprovedKeysAreAllowed() {
        val gate = policy()
        assertTrue(gate.allowsPreference("quality"))
        assertFalse(gate.allowsPreference("unapproved"))
        assertFalse(gate.allowsPreference("undeclared"))
    }

    @Test
    fun exactHttpsOriginsAndReadOnlyMethodsAreRequired() {
        val gate = policy()
        assertTrue(gate.allowsNetwork("GET", "https://media.example.com/path?q=1"))
        assertTrue(gate.allowsNetwork("HEAD", "https://API.EXAMPLE.COM:443/file"))
        listOf(
            "http://media.example.com/path",
            "https://media.example.com:8443/path",
            "https://media.example.com.evil.example/path",
            "https://media.example.com@evil.example/",
            "https://user@media.example.com/",
            "https://127.0.0.1/",
            "https://device.local/",
            "https://media.example.com/#fragment",
            "https://other.example.com/"
        ).forEach { assertFalse(it, gate.allowsNetwork("GET", it)) }
        assertFalse(gate.allowsNetwork("POST", "https://media.example.com/"))
    }

    @Test
    fun changedProfilePermanentlyRetiresTheSession() {
        val gate = policy()
        active = identity.copy(profileId = "another")
        assertFalse(gate.allowsPreference("quality"))
        active = identity
        assertFalse(gate.allowsNetwork("GET", "https://media.example.com/"))
        assertFalse(gate.allowsResponse(1))
    }

    @Test
    fun packageChangeGenerationMismatchAndExplicitRevocationDenyAccess() {
        val gate = policy()
        assertTrue(gate.allowsResponse(1))
        assertFalse(gate.allowsResponse(2))
        active = identity.copy(packageDigest = "replacement", generation = 2)
        assertFalse(gate.allowsResponse(1))
        active = identity
        val replacement = policy()
        replacement.revoke()
        assertFalse(replacement.allowsPreference("quality"))
        assertFalse(replacement.allowsResponse(1))
    }
}
