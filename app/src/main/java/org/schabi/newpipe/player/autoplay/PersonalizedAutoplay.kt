/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.autoplay

import android.content.Context
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.local.tags.TagSavedStore
import org.schabi.newpipe.local.tags.TagScope
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.recommendations.LocalRecommendations

/** Opt-in, profile-owned ranking over the already eligible contextual candidates only. */
internal object PersonalizedAutoplay {
    data class Admission(val profile: String, val service: Int, val ticket: Long, val configuration: String) {
        fun current(context: Context): Boolean = profile == ProfileManager.getActiveProfileId(context) &&
            IncognitoMode.isPublicSessionCurrent(context, ticket) && LocalRecommendations.enabled(context) &&
            LocalRecommendations.setting(context, "autoplay") && configuration == LocalRecommendations.configurationToken(context)
    }

    fun capture(context: Context, service: Int, sourceUrl: String): Admission? {
        // Podcast autoplay must retain publisher order even when personalization is enabled.
        if (RssLinks.isEpisodeUrl(sourceUrl)) return null
        val ticket = IncognitoMode.capturePublicSession(context)
        if (ticket < 0 || !LocalRecommendations.enabled(context) ||
            !LocalRecommendations.setting(context, "autoplay")
        ) {
            return null
        }
        return Admission(ProfileManager.getActiveProfileId(context), service, ticket, LocalRecommendations.configurationToken(context))
    }

    /** Invoked on IO; never fetch remote recommendations or inspect another profile. */
    fun rank(context: Context, admission: Admission, contextual: List<StreamInfoItem>, avoidWatched: Boolean): List<StreamInfoItem> {
        if (!admission.current(context)) return emptyList()
        val local = LocalRecommendations.autoplayRank(context, contextual, avoidWatched)
        if (local.isEmpty() || !admission.current(context)) return emptyList()
        val urls = local.mapNotNull { it.uploaderUrl?.takeIf(String::isNotBlank) }.distinct().take(100)
        val subscribed = if (urls.isEmpty()) {
            emptySet()
        } else {
            NewPipeDatabase.getInstance(context).subscriptionDAO()
                .matchingSubscribedUrls(admission.profile, admission.service, urls).toSet()
        }
        val followed = TagScope.capture(context, admission.service)?.takeIf { it.profileId == admission.profile }
            ?.let { scope -> TagSavedStore.read(context, scope).filter { it.followed }.map { it.label } }.orEmpty()
        if (!admission.current(context)) return emptyList()
        return combine(local, contextual, subscribed, followed)
    }

    internal fun combine(
        local: List<StreamInfoItem>,
        contextual: List<StreamInfoItem>,
        subscribed: Set<String>,
        followed: List<String>
    ): List<StreamInfoItem> {
        val positions = contextual.mapIndexed { index, item -> item.url to index }.toMap()
        val topics = followed.take(200).map(AutoplayCandidates::tokens).filter { it.isNotEmpty() }
        return local.mapIndexed { index, item ->
            val words = AutoplayCandidates.tokens("${item.name} ${item.uploaderName}")
            val followedBoost = if (topics.any { words.containsAll(it) }) 0.35 else 0.0
            val subscribedBoost = if (item.uploaderUrl in subscribed) 0.25 else 0.0
            val contextRank = positions[item.url] ?: contextual.size
            val score = 1.0 / (index + 1) + 0.6 / (contextRank + 1) + followedBoost + subscribedBoost
            item to score
        }.sortedByDescending { it.second }.map { it.first }
    }
}
