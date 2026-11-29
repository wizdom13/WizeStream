/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue

/** Navigation follows the visible station list captured when playback starts. */
internal object RadioPlaybackQueue {
    fun create(stations: List<RadioStation>, selected: RadioStation, profileId: String): LocalMediaPlayQueue? {
        val snapshot = stations.distinctBy { it.url }
        val index = snapshot.indexOfFirst { it.url == selected.url }
        if (index < 0) return null
        return LocalMediaPlayQueue(snapshot.map { it.queueItem(profileId) }, index)
    }
}
