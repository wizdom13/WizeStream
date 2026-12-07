/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import androidx.appcompat.app.AppCompatActivity
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper

/** Open a station's list without replacing its queue or writing filter preferences. */
internal object RadioStationFinder {
    data class Target(
        val profileId: String,
        val url: String,
        val name: String,
        val directoryId: String,
        val publicDirectory: Boolean,
        val category: RadioFilters
    ) {
        fun indexIn(stations: List<RadioStation>): Int {
            val exact = stations.indexOfFirst { it.url == url }
            if (exact >= 0 || directoryId.isBlank()) return exact
            return stations.indexOfFirst {
                it.source == DirectStreamDescriptor.Source.RADIO_BROWSER && it.stationId == directoryId
            }
        }
    }

    data class Result(
        val stations: List<RadioStation>,
        val saved: Boolean,
        val order: RadioSavedSortOrder? = null,
        val query: RadioFilters? = null
    )

    fun target(item: PlayQueueItem, profileId: String): Target? {
        if (!item.isRadio) return null
        val descriptor = item.directStreamDescriptor
        if (descriptor != null && descriptor.profileId != profileId) return null
        val url = secureRadioUrl(item.url) ?: return null
        val publicDirectory = descriptor?.source == DirectStreamDescriptor.Source.RADIO_BROWSER
        val origin = descriptor?.radioBrowseOrigin
        val category = if (origin != null) {
            RadioFilters(country = origin.country, language = origin.language, genre = origin.genre)
        } else {
            RadioFilters(
                country = descriptor?.country.orEmpty(),
                genre = descriptor?.genres.orEmpty().substringBefore(',').trim()
            )
        }
        return Target(profileId, url, item.title, descriptor?.channelId.orEmpty().takeIf { publicDirectory }.orEmpty(), publicDirectory, category)
    }

    fun locate(
        target: Target,
        saved: List<RadioStation>,
        order: RadioSavedSortOrder,
        search: (RadioFilters) -> List<RadioStation>
    ): Result {
        // Never submit custom or legacy station names to the remote directory.
        if (target.indexIn(saved) >= 0 || !target.publicDirectory) return Result(saved, true, order)
        val nameQuery = RadioFilters(name = target.name)
        val firstQuery = target.category.takeUnless { it == RadioFilters() } ?: nameQuery
        val first = search(firstQuery)
        if (target.indexIn(first) >= 0 || firstQuery == nameQuery || target.name.isBlank()) {
            return Result(first, false, query = firstQuery)
        }
        return Result(search(nameQuery), false, query = nameQuery)
    }

    fun open(activity: AppCompatActivity, item: PlayQueueItem) {
        if (activity !is MainActivity || activity.isFinishing || activity.isDestroyed) return
        val profile = ProfileManager.getActiveProfileId(activity)
        val target = target(item, profile) ?: return
        val manager = activity.supportFragmentManager
        if (manager.isStateSaved || ProfileManager.getActiveProfileId(activity) != profile) return
        NavigationHelper.openRadioFragment(manager, RadioFragment.forStation(target))
    }
}
