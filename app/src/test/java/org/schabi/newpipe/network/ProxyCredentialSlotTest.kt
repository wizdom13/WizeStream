/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProxyCredentialSlotTest {
    @Test
    fun existingCredentialNamesRemainUnchanged() {
        val slot = ProxyCredentialSlot.forEndpoint(null)
        assertEquals("proxy_password_v1", slot.fileName)
        assertEquals("wizestream_proxy_password_v1", slot.keyAlias)
    }

    @Test
    fun savedEndpointsHaveDistinctStableCredentialNames() {
        val first = ProxyCredentialSlot.forEndpoint("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val second = ProxyCredentialSlot.forEndpoint("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        assertNotEquals(first.fileName, second.fileName)
        assertNotEquals(first.keyAlias, second.keyAlias)
        assertNotEquals(first.fileName, ProxyCredentialSlot.forEndpoint(null).fileName)
        assertEquals(first.fileName, ProxyCredentialSlot.forEndpoint("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa").fileName)
    }

    @Test
    fun rejectsPathTraversalLabelsAndNonCanonicalIdentifiers() {
        for (invalid in listOf("", "../proxy_password_v1", "My proxy", "1-1-1-1-1", "AAAAAAAA-AAAA-4AAA-8AAA-AAAAAAAAAAAA")) {
            assertThrows(IllegalArgumentException::class.java) { ProxyCredentialSlot.forEndpoint(invalid) }
        }
    }
}
