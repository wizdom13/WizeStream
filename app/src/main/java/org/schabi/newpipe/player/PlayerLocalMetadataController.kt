/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import java.util.concurrent.Future
import org.schabi.newpipe.local.media.LocalMediaMetadataLoader
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

/** Owns cancellable local-media tag loading and rejects results for stale queue items. */
internal class PlayerLocalMetadataController(private val player: Player) {
    private var load: Future<*>? = null
    private var generation = 0L

    fun load(item: PlayQueueItem) {
        cancel()
        val requestGeneration = generation
        val profileId = ProfileManager.getActiveProfileId(player.context)
        load = LocalMediaMetadataLoader.load(
            player.context,
            item
        ) metadataLoaded@{ metadata ->
            val currentMetadata = player.currentMetadata
            if (requestGeneration != generation ||
                currentMetadata !is LocalMediaItemTag ||
                currentMetadata.item !== item ||
                player.playQueue?.item !== item ||
                ProfileManager.getActiveProfileId(player.context) != profileId
            ) {
                return@metadataLoaded
            }
            if (!item.applyLocalMetadata(
                    metadata.title,
                    metadata.artist,
                    metadata.album,
                    metadata.durationSeconds
                )
            ) {
                return@metadataLoaded
            }
            player.playQueue?.notifyChange()
            player.notifyMetadataUpdateToListeners()
            player.notifyAudioTrackUpdateToListeners()
            player.UIs().call { ui -> ui.onMetadataChanged(currentMetadata) }
        }
    }

    fun cancel() {
        generation++
        load?.cancel(true)
        load = null
    }
}
