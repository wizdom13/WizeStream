/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.RadioBrowseOrigin

/** Navigation follows the visible station list captured when playback starts. */
internal object RadioPlaybackQueue {
    fun create(
        stations: List<RadioStation>,
        selected: RadioStation,
        profileId: String,
        origin: RadioBrowseOrigin? = null
    ): LocalMediaPlayQueue? {
        val snapshot = stations.distinctBy { it.url }
        val index = snapshot.indexOfFirst { it.url == selected.url }
        if (index < 0) return null
        return LocalMediaPlayQueue(
            snapshot.map { station ->
                station.queueItem(profileId).apply {
                    directStreamDescriptor = directStreamDescriptor?.copy(radioBrowseOrigin = origin)
                }
            },
            index
        )
    }
}
