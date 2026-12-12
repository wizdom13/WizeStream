/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasource

import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.source.ForwardingTimeline
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag

/**
 * Keep the exact queue-owned tag on matching direct-local source timelines.
 *
 * Media3 uses the child's Window.mediaItem after source preparation, not the wrapper's
 * getMediaItem(). Without this adapter, source synchronization and off-window retention
 * cannot reliably identify the active queue item. Preserve every other window and period
 * property, including live window geometry and child playback configuration.
 */
internal class ManagedSourceTimeline(
    child: Timeline,
    ownerItem: MediaItem
) : ForwardingTimeline(child) {
    private val ownerTag = checkNotNull(ownerItem.localConfiguration?.tag as? LocalMediaItemTag)

    // Build once per published timeline rather than allocating MediaItems on every window read.
    private val ownedItems = Array(child.windowCount) { index ->
        val item = child.getWindow(index, Timeline.Window()).mediaItem
        val childTag = item.localConfiguration?.tag as? LocalMediaItemTag
        if (childTag?.item === ownerTag.item) {
            item.buildUpon().setTag(ownerTag).build()
        } else {
            // Never replace unrelated or unresolved window metadata with local provenance.
            item
        }
    }

    @Suppress("DEPRECATION")
    override fun getWindow(
        windowIndex: Int,
        window: Timeline.Window,
        defaultPositionProjectionUs: Long
    ): Timeline.Window = super.getWindow(windowIndex, window, defaultPositionProjectionUs).apply {
        val ownedItem = ownedItems[windowIndex]
        if (ownedItem.localConfiguration?.tag === ownerTag) {
            mediaItem = ownedItem
            tag = ownerTag
        }
    }
}
