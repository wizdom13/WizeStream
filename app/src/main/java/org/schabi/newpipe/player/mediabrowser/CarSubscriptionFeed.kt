/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediabrowser

import android.content.Context
import android.net.Uri
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.stream.StreamWithState
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.feed.FeedFragment
import org.schabi.newpipe.local.feed.FeedItemFilter
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ContentBlockingHelper
import org.schabi.newpipe.util.ServiceVisibility
import org.schabi.newpipe.util.StreamFilterSelection
import org.schabi.newpipe.util.StreamListFilter

/** A bounded, read-only view of the existing All subscription feed, never a provider refresh. */
internal class CarSubscriptionFeed(context: Context) {
    private val app = context.applicationContext
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val allGroup = FeedGroupEntity.GROUP_ALL_ID

    fun load(profileId: String): Single<List<StreamEntity>> = Single.defer {
        if (!current(profileId)) return@defer Single.just(emptyList())
        val scope = FeedScope.forFeeds(app)
        FeedDatabaseManager(app, profileId).getStreams(
            allGroup,
            includePlayedStreams = true,
            includePartiallyPlayedStreams = true,
            includeFutureStreams = false,
            scope = scope,
            limit = MAX_CANDIDATES
        ).defaultIfEmpty(emptyList()).map { rows ->
            if (!current(profileId) || scope != FeedScope.forFeeds(app)) {
                return@map emptyList()
            }
            val visible = ServiceVisibility.getEntries(app, profileId).asSequence()
                .filter { it.isVisible && it.isAvailable }
                .filter { !KidsMode.isEnabled(app, profileId) || !it.isPlugin }
                .map { it.serviceId }.toSet()
            val categories = buildSet {
                if (enabled(R.string.feed_show_live_items_key)) add(StreamListFilter.LIVE)
                if (enabled(R.string.feed_show_video_items_key)) add(StreamListFilter.VIDEOS)
                if (enabled(R.string.feed_show_shorts_items_key)) add(StreamListFilter.SHORTS)
            }
            val cutoffKey = app.getString(R.string.feed_date_filter_epoch_day_key)
            val cutoff = if (prefs.contains(cutoffKey)) {
                LocalDate.ofEpochDay(prefs.getLong(cutoffKey, 0L)).atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime()
            } else {
                null
            }
            val filter = FeedItemFilter(
                StreamFilterSelection.parse(prefs.getString(FeedFragment.streamFilterPreferenceKey(allGroup), "")),
                categories,
                enabled(R.string.feed_show_watched_items_key),
                enabled(R.string.feed_show_partially_watched_items_key),
                true, // Membership-only streams are not playable by this anonymous client.
                cutoff
            )
            val rules = ContentBlockingHelper.getRules(app, ContentBlockingHelper.Target.SUBSCRIPTIONS)
            selectCarFeedRows(rows, visible, OffsetDateTime.now()) { filter.matches(it, rules) }
        }
    }.subscribeOn(Schedulers.io())

    /** Observe scalar invalidations; hydrate feed rows only on demand. */
    fun observeChanges(profileId: String): Flowable<Boolean> = FeedScope.feedChanges(app).switchMap {
        NewPipeDatabase.getInstance(app).feedDAO().observeCarFeedChanges(profileId)
    }.throttleLatest(1, TimeUnit.SECONDS, true).subscribeOn(Schedulers.io())

    fun resolve(profileId: String, uri: Uri): Single<StreamEntity> {
        val streamId = streamIdForProfile(profileId, uri)
            ?: return Single.error(ContentNotAvailableException("Invalid subscription feed item"))
        return load(profileId).flatMap { rows ->
            val stream = rows.firstOrNull { it.uid == streamId }
            if (stream != null && current(profileId)) {
                Single.just(stream)
            } else {
                Single.error(ContentNotAvailableException("Subscription feed item is no longer available"))
            }
        }
    }

    private fun current(profileId: String): Boolean = ProfileManager.getActiveProfileId(app) == profileId

    private fun enabled(key: Int): Boolean = prefs.getBoolean(app.getString(key), true)

    fun affectsVisibility(key: String?): Boolean = key == null ||
        key == FeedFragment.streamFilterPreferenceKey(allGroup) ||
        key.startsWith("service_visibility_") ||
        key.startsWith("feed_all_exclusions_") ||
        key in listOf(
            R.string.feed_show_watched_items_key,
            R.string.feed_show_partially_watched_items_key,
            R.string.feed_show_video_items_key,
            R.string.feed_show_shorts_items_key,
            R.string.feed_show_live_items_key,
            R.string.feed_date_filter_epoch_day_key,
            R.string.plugins_enabled_key
        ).map(app::getString) || ContentBlockingHelper.isPreferenceKey(app, key)

    companion object {
        internal const val MAX_CANDIDATES = 500

        fun mediaId(profileId: String, streamId: Long): String = Uri.Builder()
            .authority(ID_AUTHORITY)
            .appendPath(ID_WHATS_NEW)
            .appendPath(profileId)
            .appendPath(streamId.toString())
            .build().toString()

        fun streamIdForProfile(profileId: String, uri: Uri): Long? {
            val path = uri.pathSegments
            if (uri.authority != ID_AUTHORITY || uri.scheme != null ||
                uri.encodedQuery != null || uri.encodedFragment != null ||
                path.size != 3 || path[0] != ID_WHATS_NEW || path[1] != profileId
            ) {
                return null
            }
            return path[2].toLongOrNull()?.takeIf { it > 0 }
        }
    }
}

internal fun selectCarFeedRows(
    rows: List<StreamWithState>,
    visibleServiceIds: Set<Int>,
    now: OffsetDateTime,
    matches: (StreamWithState) -> Boolean
): List<StreamEntity> = rows.asSequence()
    .take(CarSubscriptionFeed.MAX_CANDIDATES)
    .filter {
        val stream = it.stream
        stream.uid > 0 && stream.serviceId in visibleServiceIds &&
            stream.sourceType == StreamEntity.SOURCE_TYPE_REMOTE &&
            !stream.requiresMembership && stream.streamType != StreamType.NONE &&
            !(stream.upcomingStatus ?: (stream.uploadDate?.isAfter(now) == true)) &&
            matches(it)
    }
    .map { it.stream }
    .distinctBy { it.uid }
    .take(CarBrowsePolicy.MAX_BROWSE_ITEMS)
    .toList()
