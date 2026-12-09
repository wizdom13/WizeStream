/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.search

import android.content.Context
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.local.feed.SavedSearchFeedManager
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceHelper

/** Restore once for a fresh screen; back-stack recreation and saved feeds own their exact state. */
class SearchFilterMemorySession(context: Context, fragment: SearchFragment) {
    private val context = context.applicationContext
    private val profileId = fragment.searchFilterProfileId.ifEmpty { ProfileManager.getActiveProfileId(this.context) }.also { fragment.searchFilterProfileId = it }
    private val privacy = SearchScreenPrivacy(context)
    private var considered = false

    fun restore(fragment: SearchFragment, service: StreamingService?, restoredScreen: Boolean) {
        if (considered || service == null) return
        considered = true
        if (!privacy.canPersist() || restoredScreen || fragment.savedSearchFeedId != SavedSearchFeedManager.NO_SAVED_SEARCH_FEED ||
            fragment.sortFilter.isNotEmpty() || fragment.searchAfter.isNotEmpty() || fragment.searchBefore.isNotEmpty() ||
            fragment.durationOrder != 0 || fragment.minimumDuration != 0L || fragment.maximumDuration != 0L || fragment.downloadedOnly
        ) {
            return
        }
        val music = musicMode(service)
        val defaults = if (music) "music_songs" else ""
        if (fragment.contentFilter.isNotEmpty() && !fragment.contentFilter.contentEquals(arrayOf(defaults))) return
        val restored = RememberedSearchFilters(context, profileId, service.serviceId, music).read(service) ?: return
        fragment.contentFilter = restored.content.takeIf(String::isNotEmpty)?.let { arrayOf(it) } ?: emptyArray()
        fragment.sortFilter = restored.sortFilters.toIntArray()
        fragment.searchAfter = restored.after
        fragment.searchBefore = restored.before
        fragment.durationOrder = restored.order
        fragment.minimumDuration = restored.minimum
        fragment.maximumDuration = restored.maximum
        fragment.downloadedOnly = restored.downloadedOnly
    }

    private fun save(fragment: SearchFragment, service: StreamingService) {
        if (!privacy.canPersist() || fragment.savedSearchFeedId != SavedSearchFeedManager.NO_SAVED_SEARCH_FEED) return
        RememberedSearchFilters(context, profileId, service.serviceId, musicMode(service)).save(
            service,
            RememberedSearchFilters.State(fragment.contentFilter.firstOrNull().orEmpty(), fragment.sortFilter.toList(), fragment.searchAfter, fragment.searchBefore, fragment.durationOrder, fragment.minimumDuration, fragment.maximumDuration, fragment.downloadedOnly)
        )
    }

    private fun musicMode(service: StreamingService): Boolean = service.serviceId == ServiceList.YouTube.serviceId && ServiceHelper.isYoutubeMusicMode(context)

    companion object {
        @JvmStatic
        fun remember(session: SearchFilterMemorySession?, fragment: SearchFragment, service: StreamingService?) {
            if (session != null && service != null) session.save(fragment, service)
        }
    }
}
