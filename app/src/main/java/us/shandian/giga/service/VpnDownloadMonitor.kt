/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.service

import org.schabi.newpipe.network.VpnNetworkPolicy

/** Pause only network missions; local post-processing and inline captions remain usable. */
internal class VpnDownloadMonitor(private val manager: DownloadManager) : AutoCloseable {
    private val observer = VpnNetworkPolicy.observe(::refresh)

    init {
        refresh()
    }

    private fun refresh() {
        if (VpnNetworkPolicy.isBlocked()) {
            manager.pendingMissionsSnapshot.filter { VpnDownloadPolicy.requiresNetwork(it) && it.running && !it.isFinished }.forEach { it.pause() }
        } else {
            manager.runMissions()
        }
    }

    override fun close() = observer.close()
}
