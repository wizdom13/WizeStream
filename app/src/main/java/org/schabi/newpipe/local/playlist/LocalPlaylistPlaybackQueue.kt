/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist

import org.schabi.newpipe.database.LocalItem
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.player.playqueue.LazyQueueItems
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.QueueItemSeed

/** Keep the complete selected playlist order without creating every playback item on the UI thread. */
object LocalPlaylistPlaybackQueue {
    @JvmStatic
    fun create(items: List<LocalItem>, index: Int): PlayQueue {
        val seeds = ArrayList<QueueItemSeed>(items.size)
        for (item in items) {
            if (item is PlaylistStreamEntry) seeds.add(QueueItemSeed.from(item.streamEntity, item.audioOnly))
        }
        return LocalMediaPlayQueue(LazyQueueItems.fromSeeds(seeds), index)
    }
}
