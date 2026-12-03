/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.service

import org.schabi.newpipe.network.VpnRequiredException
import us.shandian.giga.get.DownloadMission

/** Treats a retired VPN route as a pause, retaining the user's existing queue intent. */
internal object VpnDownloadPolicy {
    @JvmStatic
    fun requiresNetwork(mission: DownloadMission): Boolean = mission.requiresNetwork() &&
        mission.current < mission.urls.size && !mission.isPsRunning

    @JvmStatic
    fun canStart(mission: DownloadMission, blocked: Boolean): Boolean = !blocked || !requiresNetwork(mission)

    @JvmStatic
    fun isPolicyInterruption(error: Throwable?): Boolean = generateSequence(error) { it.cause }.take(16).any { it is VpnRequiredException }

    @JvmStatic
    fun retryWithCurrentRoute(error: Throwable?): Boolean = generateSequence(error) { it.cause }.take(16)
        .filterIsInstance<VpnRequiredException>().firstOrNull()?.retryWithCurrentRoute == true

    @JvmStatic
    fun pauseForInterruption(mission: DownloadMission, error: Throwable?): Boolean {
        if (!isPolicyInterruption(error) || !requiresNetwork(mission)) return false
        if (!mission.deleted && mission.running) {
            mission.errCode = DownloadMission.ERROR_NOTHING
            mission.errObject = null
            // pause() preserves enqueued. Never re-enqueue an explicitly paused or deleted item.
            mission.pause()
        }
        return true
    }
}
