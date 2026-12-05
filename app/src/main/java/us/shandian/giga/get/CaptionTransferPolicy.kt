/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.get

import java.io.IOException

/** Remote captions use a whole document transfer; media downloads retain their range path. */
internal object CaptionTransferPolicy {
    @JvmStatic
    fun usesWholeResponse(mission: DownloadMission): Boolean = mission.kind == 's' && mission.urls.size == 1

    @JvmStatic
    @Throws(DownloadMission.HttpError::class)
    fun requireCompleteResponse(code: Int) {
        if (code != 200) throw DownloadMission.HttpError(code)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun requireNonEmpty(bytes: Long) {
        if (bytes <= 0) throw IOException("Caption response is empty")
    }

    @JvmStatic
    fun resetProgress(mission: DownloadMission) {
        synchronized(mission) {
            mission.done = 0
            mission.length = 0
            mission.nearLength = 0
            mission.fallbackResumeOffset = 0
            mission.unknownLength = true
            mission.recoveryInfo?.firstOrNull()?.validateCondition = null
        }
    }
}
