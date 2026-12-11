/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import androidx.annotation.WorkerThread
import java.io.IOException
import java.util.UUID
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Operation
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Result

/** Host-owned listing adapter. A Page carries a local handle, never a provider URL or cookie. */
internal class PluginSandboxListingSession(
    private val serviceId: Int,
    private val isCurrent: () -> Boolean,
    private val extract: (Operation, String) -> Result
) {
    private data class Scope(val operation: Operation, val value: String)
    private data class Lease(val scope: Scope, val remoteToken: String)

    private val leases = linkedMapOf<String, Lease>()

    @Synchronized
    @WorkerThread
    fun first(operation: Operation, value: String): InfoItemsPage<InfoItem> {
        val scope = scope(operation, value)
        checkCurrent()
        // Reserve room before requesting a new provider continuation. An abandoned screen
        // must not exhaust the isolated runtime's cursor limit or strand other listings.
        if (leases.size >= MAX_LEASES) {
            val eldest = leases.entries.first()
            val retired = leases.remove(eldest.key)!!
            discard(retired)
        }
        return detach(scope, extract(operation, value))
    }

    @Synchronized
    @WorkerThread
    fun next(operation: Operation, value: String, page: Page): InfoItemsPage<InfoItem> {
        val scope = scope(operation, value)
        checkCurrent()
        val handle = handle(page)
        val lease = leases[handle]?.takeIf { it.scope == scope } ?: throw IOException("Isolated listing expired")
        leases.remove(handle)
        return detach(scope, extract(Operation.NEXT, lease.remoteToken))
    }

    @Synchronized
    @WorkerThread
    fun discard(operation: Operation, value: String, page: Page) {
        val scope = scope(operation, value)
        checkCurrent()
        val handle = handle(page)
        val lease = leases[handle]?.takeIf { it.scope == scope } ?: throw IOException("Isolated listing expired")
        leases.remove(handle)
        discard(lease)
    }

    private fun discard(lease: Lease) {
        val result = extract(Operation.DISCARD, lease.remoteToken)
        checkCurrent()
        check(result.items.isEmpty() && result.continuation == null && result.detail == null)
    }

    private fun detach(scope: Scope, result: Result): InfoItemsPage<InfoItem> {
        checkCurrent()
        require(result.detail == null)
        val items = try {
            result.items.map { PluginSandboxListingItems.detach(serviceId, it) }
        } catch (error: Exception) {
            // A rejected item must not strand the provider's continuation.
            result.continuation?.let { token ->
                try {
                    discard(Lease(scope, token))
                } catch (cleanup: Exception) {
                    error.addSuppressed(cleanup)
                }
            }
            throw error
        }
        val next = result.continuation?.let { token ->
            val handle = UUID.randomUUID().toString()
            leases[handle] = Lease(scope, token)
            Page(listOf(PAGE_MARKER, handle))
        }
        return InfoItemsPage(items, next, emptyList())
    }

    private fun checkCurrent() {
        if (!isCurrent()) {
            leases.clear()
            throw IOException("Isolated plugin session retired")
        }
    }

    private fun scope(operation: Operation, value: String): Scope {
        require(operation in LIST_OPERATIONS)
        return Scope(operation, value)
    }

    private fun handle(page: Page): String {
        val ids = page.ids
        if (page.url != null || page.id != null || page.cookies != null || page.body != null ||
            ids == null || ids.size != 2 || ids[0] != PAGE_MARKER
        ) {
            throw IOException("Not an isolated listing continuation")
        }
        return ids[1]
    }

    companion object {
        private const val PAGE_MARKER = "wizestream-isolated-listing"
        internal const val MAX_LEASES = 8
        private val LIST_OPERATIONS = setOf(Operation.SEARCH, Operation.CHANNEL, Operation.PLAYLIST, Operation.KIOSK)
    }
}
