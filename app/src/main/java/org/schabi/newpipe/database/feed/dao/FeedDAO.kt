package org.schabi.newpipe.database.feed.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Maybe
import java.time.OffsetDateTime
import org.schabi.newpipe.database.feed.model.FeedEntity
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.feed.model.FeedLastUpdatedEntity
import org.schabi.newpipe.database.feed.model.GroupWatchCandidate
import org.schabi.newpipe.database.stream.StreamWithState
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity

@Dao
abstract class FeedDAO {
    // A missing row means the subscription has never been checked. Only explicit
    // failures belong here, including partial updates marked for another refresh.
    @Query(
        """
        SELECT lu.* FROM feed_last_updated lu
        INNER JOIN subscriptions s ON s.uid = lu.subscription_id
        WHERE s.profile_id = :profileId AND s.feed_muted = 0 AND lu.last_updated IS NULL
          AND (s.service_id <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
               OR (s.youtube_mode_mask & lu.youtube_mode_mask) <> 0)
        ORDER BY lu.subscription_id, lu.youtube_mode_mask
        """
    )
    abstract fun failedUpdates(profileId: String): Flowable<List<FeedLastUpdatedEntity>>

    @Query("DELETE FROM feed")
    abstract fun deleteAll(): Int

    @Query(
        """
        DELETE FROM feed
        WHERE subscription_id IN (
            SELECT uid FROM subscriptions WHERE profile_id = :profileId
        )
        """
    )
    abstract fun deleteAllForProfile(profileId: String): Int

    @Query("DELETE FROM feed_last_updated")
    abstract fun deleteAllLastUpdated(): Int

    @Query(
        """
        DELETE FROM feed_last_updated
        WHERE subscription_id IN (
            SELECT uid FROM subscriptions WHERE profile_id = :profileId
        )
        """
    )
    abstract fun deleteAllLastUpdatedForProfile(profileId: String): Int

    /**
     * Observe cached feed invalidations without reading stream metadata. Do not deduplicate
     * equal values: feed membership, metadata and playback state may change independently.
     */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM feed f
            INNER JOIN subscriptions sub ON sub.uid = f.subscription_id
            INNER JOIN streams s ON s.uid = f.stream_id
            LEFT JOIN stream_state sst ON s.uid = sst.stream_id AND sst.profile_id = :profileId
            LEFT JOIN stream_history sh ON s.uid = sh.stream_id AND sh.profile_id = :profileId
            WHERE sub.profile_id = :profileId
        )
        """
    )
    abstract fun observeCarFeedChanges(profileId: String): Flowable<Boolean>

    /**
     * Publication ordering prioritizes source-dated items before applying the 500-item limit.
     * Undated uploads and synthetic first-seen timestamps must not displace published videos.
     * Undated live/upcoming entries retain their existing priority. Ordinary undated uploads
     * use membership discovery order without assigning a publication date to the stream.
     * View-count ordering also runs before pagination and treats every missing/negative count
     * as unknown, after real counts (including zero), with the existing order breaking ties.
     *
     * @param groupId          the group id to get feed streams of; use
     *                         [FeedGroupEntity.GROUP_ALL_ID] to not filter by group, or
     *                         [FeedGroupEntity.GROUP_UNGROUPED_ID] for subscriptions without a group
     * @param includePlayed    if false, only return all of the live, never-played or non-finished
     *                         feed streams (see `@see` items); if true no filter is applied
     * @param uploadDateBefore get only streams uploaded before this date (useful to filter out
     *                         future streams); use null to not filter by upload date
     * @return the feed streams filtered according to the conditions provided in the parameters
     * @see StreamStateEntity.isFinished()
     * @see StreamStateEntity.PLAYBACK_FINISHED_END_MILLISECONDS
     * @see StreamStateEntity.PLAYBACK_SAVE_THRESHOLD_START_MILLISECONDS
     */
    @Query(
        """
        WITH memberships AS (
        SELECT f.stream_id, f.first_discovered_at
        FROM feed f

        INNER JOIN subscriptions sub
        ON sub.uid = f.subscription_id

        LEFT JOIN feed_group_subscription_join fgs
        ON (
            :groupId NOT IN (${FeedGroupEntity.GROUP_ALL_ID}, ${FeedGroupEntity.GROUP_UNGROUPED_ID})
            AND fgs.subscription_id = f.subscription_id
        )

        WHERE (
            :groupId = ${FeedGroupEntity.GROUP_ALL_ID}
            OR fgs.group_id = :groupId
            OR (
                :groupId = ${FeedGroupEntity.GROUP_UNGROUPED_ID}
                AND NOT EXISTS (
                    SELECT 1 FROM feed_group_subscription_join membership
                    INNER JOIN feed_group g ON g.uid = membership.group_id
                    WHERE membership.subscription_id = sub.uid AND g.profile_id = :profileId
                )
            )
        )
        AND sub.profile_id = :profileId
        -- Exclude by subscription before LIMIT/OFFSET, only in the All feed.
        AND (:groupId <> ${FeedGroupEntity.GROUP_ALL_ID}
            OR sub.uid NOT IN (:excludedSubscriptions))
        AND (:serviceId = -1 OR sub.service_id = :serviceId)
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (sub.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (f.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        UNION ALL
        SELECT pfs.stream_id, pfs.first_discovered_at
        FROM feed_remote_playlist_stream pfs
        JOIN remote_playlists p ON p.uid = pfs.playlist_id
        JOIN feed_group_remote_playlist_join pg ON pg.playlist_id = p.uid
        JOIN feed_group g ON g.uid = pg.group_id
        WHERE :groupId > 0 AND g.uid = :groupId
        AND g.profile_id = :profileId AND p.profile_id = :profileId
        AND (:serviceId = -1 OR p.service_id = :serviceId)
        )
        SELECT s.*, sst.progress_time
        FROM streams s
        JOIN memberships f ON f.stream_id = s.uid
        LEFT JOIN stream_state sst ON s.uid = sst.stream_id AND sst.profile_id = :profileId
        LEFT JOIN stream_history sh ON s.uid = sh.stream_id AND sh.profile_id = :profileId
        WHERE 1 = 1
        AND (
            :includePlayed
            -- A synchronized completion can exist without a synthetic History visit.
            OR s.duration <= 0
            OR sst.stream_id IS NULL
            OR sst.progress_time < s.duration * 1000 - ${StreamStateEntity.PLAYBACK_FINISHED_END_MILLISECONDS}
            OR sst.progress_time < s.duration * 1000 * 3 / 4
            OR s.stream_type = 'LIVE_STREAM'
            OR s.stream_type = 'AUDIO_LIVE_STREAM'
        )
        AND (
            :includePartiallyPlayed
            OR sh.stream_id IS NULL
            OR sst.stream_id IS NULL
            OR (sst.progress_time <= ${StreamStateEntity.PLAYBACK_SAVE_THRESHOLD_START_MILLISECONDS}
            AND sst.progress_time <= s.duration * 1000 / 4)
            OR (sst.progress_time >= s.duration * 1000 - ${StreamStateEntity.PLAYBACK_FINISHED_END_MILLISECONDS}
            AND sst.progress_time >= s.duration * 1000 * 3 / 4)
        )
        AND (
            :uploadDateBefore IS NULL
            OR s.upcoming_status = 0
            OR (s.upcoming_status IS NULL AND (
                s.upload_date IS NULL
                OR s.upload_date <= CASE WHEN :useCurrentTime
                    THEN (julianday('now') - 2440587.5) * 86400000
                    ELSE :uploadDateBefore END
            ))
        )

        GROUP BY s.uid
        ORDER BY CASE WHEN :sortByViews AND (s.view_count IS NULL OR s.view_count < 0)
                THEN 1 ELSE 0 END ASC,
            CASE WHEN :sortByViews AND s.view_count >= 0 THEN s.view_count ELSE 0 END DESC,
            CASE WHEN :sortByDiscovery THEN MIN(f.first_discovered_at) ELSE 0 END DESC,
            CASE WHEN NOT :sortByDiscovery
                AND (
                    (s.service_id = ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
                        AND s.is_upload_date_approximation = 1
                        AND TRIM(COALESCE(s.textual_upload_date, ''), CHAR(9, 10, 11, 12, 13, 32)) = '')
                    OR (s.upload_date IS NULL
                        AND s.stream_type IN ('VIDEO_STREAM', 'AUDIO_STREAM')
                        AND COALESCE(s.upcoming_status, 0) = 0)
                )
                THEN 1 ELSE 0 END ASC,
            CASE WHEN NOT :sortByDiscovery AND s.upload_date IS NULL
                AND s.stream_type IN ('VIDEO_STREAM', 'AUDIO_STREAM')
                AND COALESCE(s.upcoming_status, 0) = 0
                THEN MIN(f.first_discovered_at) ELSE 0 END DESC,
            s.upload_date IS NULL DESC, s.upload_date DESC, s.uploader ASC, s.uid DESC
        LIMIT :limit OFFSET :offset
        """
    )
    abstract fun observeStreams(
        profileId: String,
        groupId: Long,
        includePlayed: Boolean,
        includePartiallyPlayed: Boolean,
        uploadDateBefore: OffsetDateTime?,
        serviceId: Int,
        youtubeModeMask: Int,
        sortByDiscovery: Boolean = false,
        useCurrentTime: Boolean = false,
        limit: Int = 500,
        offset: Int = 0,
        excludedSubscriptions: List<Long> = listOf(-1L),
        sortByViews: Boolean = false
    ): Flowable<List<StreamWithState>>

    /**
     * Capture only distinct, cached video identities, independently of the visible feed page.
     * A real group and every channel or playlist membership must belong to the requested profile. Unknown
     * durations remain candidates for later resolution, but live and upcoming items do not.
     */
    @Query(
        """
        WITH memberships AS (
        SELECT f.stream_id
        FROM feed f
        INNER JOIN subscriptions sub ON sub.uid = f.subscription_id
        INNER JOIN feed_group_subscription_join membership ON membership.subscription_id = sub.uid
        INNER JOIN feed_group g ON g.uid = membership.group_id
        WHERE g.uid = :groupId AND g.profile_id = :profileId AND sub.profile_id = :profileId
        AND f.first_discovered_at <= :cutoffMillis
        AND (:serviceId = -1 OR sub.service_id = :serviceId)
        AND (:serviceId <> 0 OR (sub.youtube_mode_mask & :youtubeModeMask) <> 0)
        AND (:serviceId <> 0 OR (f.youtube_mode_mask & :youtubeModeMask) <> 0)
        UNION ALL
        SELECT pfs.stream_id
        FROM feed_remote_playlist_stream pfs
        JOIN remote_playlists p ON p.uid = pfs.playlist_id
        JOIN feed_group_remote_playlist_join pg ON pg.playlist_id = p.uid
        JOIN feed_group g ON g.uid = pg.group_id
        WHERE g.uid = :groupId AND g.profile_id = :profileId AND p.profile_id = :profileId
        AND pfs.first_discovered_at <= :cutoffMillis
        AND (:serviceId = -1 OR p.service_id = :serviceId)
        )
        SELECT DISTINCT s.uid AS streamId, s.duration AS durationSeconds
        FROM streams s
        INNER JOIN memberships m ON s.uid = m.stream_id
        LEFT JOIN stream_state state ON state.stream_id = s.uid AND state.profile_id = :profileId
        WHERE s.source_type = 'REMOTE' AND s.service_id >= 0
        AND s.stream_type IN ('VIDEO_STREAM', 'POST_LIVE_STREAM')
        AND (s.upcoming_status = 0 OR (s.upcoming_status IS NULL
            AND (s.upload_date IS NULL OR s.upload_date <= :cutoffMillis)))
        AND (
            s.duration <= 0
            OR state.progress_time IS NULL
            OR state.progress_time < s.duration * 1000 - ${StreamStateEntity.PLAYBACK_FINISHED_END_MILLISECONDS}
            OR state.progress_time < s.duration * 1000 * 3 / 4
        )
        AND (:restrictIds = 0 OR s.uid IN (:streamIds))
        ORDER BY s.uid
        """
    )
    abstract fun getGroupWatchCandidates(
        profileId: String,
        groupId: Long,
        cutoffMillis: Long,
        serviceId: Int,
        youtubeModeMask: Int,
        restrictIds: Boolean = false,
        streamIds: List<Long> = listOf(-1L)
    ): List<GroupWatchCandidate>

    fun getStreams(
        profileId: String,
        groupId: Long,
        includePlayed: Boolean,
        includePartiallyPlayed: Boolean,
        uploadDateBefore: OffsetDateTime?,
        serviceId: Int,
        youtubeModeMask: Int,
        sortByDiscovery: Boolean = false,
        limit: Int = 500,
        offset: Int = 0,
        excludedSubscriptions: List<Long> = listOf(-1L),
        sortByViews: Boolean = false
    ): Maybe<List<StreamWithState>> = observeStreams(
        profileId,
        groupId,
        includePlayed,
        includePartiallyPlayed,
        uploadDateBefore,
        serviceId,
        youtubeModeMask,
        sortByDiscovery,
        limit = limit,
        offset = offset,
        excludedSubscriptions = excludedSubscriptions,
        sortByViews = sortByViews
    ).firstElement()

    /**
     * Remove expired memberships, keeping the latest known timestamp per subscription.
     *
     * Undated ordinary uploads expire by their membership's first discovery time. Their source
     * date stays unknown; undated live/upcoming entries do not expire through this query.
     * The latest timestamp (including ties) remains as the channel's refresh reference.
     * Correlating the outer membership prevents a shared stream's older subscription from
     * removing its membership in another subscription or profile.
     * @param offsetDateTime the newest date to keep, older streams are removed
     */
    @Query(
        """
        DELETE FROM feed
        WHERE EXISTS (
            SELECT 1 FROM streams s
            WHERE s.uid = feed.stream_id
            AND COALESCE(s.upload_date, CASE
                WHEN s.stream_type IN ('VIDEO_STREAM', 'AUDIO_STREAM')
                    AND COALESCE(s.upcoming_status, 0) = 0
                THEN feed.first_discovered_at END) < :offsetDateTime
            AND EXISTS (
                SELECT 1 FROM streams s1
                INNER JOIN feed f1 ON s1.uid = f1.stream_id
                WHERE f1.subscription_id = feed.subscription_id
                AND COALESCE(s1.upload_date, CASE
                    WHEN s1.stream_type IN ('VIDEO_STREAM', 'AUDIO_STREAM')
                        AND COALESCE(s1.upcoming_status, 0) = 0
                    THEN f1.first_discovered_at END) >
                    COALESCE(s.upload_date, CASE
                        WHEN s.stream_type IN ('VIDEO_STREAM', 'AUDIO_STREAM')
                            AND COALESCE(s.upcoming_status, 0) = 0
                        THEN feed.first_discovered_at END)
            )
        )
        """
    )
    abstract fun unlinkStreamsOlderThan(offsetDateTime: OffsetDateTime)

    @Query(
        """
        DELETE FROM feed
        WHERE feed.subscription_id IN (
            SELECT uid FROM subscriptions WHERE profile_id = :profileId
        )
        AND EXISTS (
            SELECT 1 FROM streams s
            WHERE s.uid = feed.stream_id
            AND COALESCE(s.upload_date, CASE
                WHEN s.stream_type IN ('VIDEO_STREAM', 'AUDIO_STREAM')
                    AND COALESCE(s.upcoming_status, 0) = 0
                THEN feed.first_discovered_at END) < :offsetDateTime
            AND EXISTS (
                SELECT 1 FROM streams s1
                INNER JOIN feed f1 ON s1.uid = f1.stream_id
                WHERE f1.subscription_id = feed.subscription_id
                AND COALESCE(s1.upload_date, CASE
                    WHEN s1.stream_type IN ('VIDEO_STREAM', 'AUDIO_STREAM')
                        AND COALESCE(s1.upcoming_status, 0) = 0
                    THEN f1.first_discovered_at END) >
                    COALESCE(s.upload_date, CASE
                        WHEN s.stream_type IN ('VIDEO_STREAM', 'AUDIO_STREAM')
                            AND COALESCE(s.upcoming_status, 0) = 0
                        THEN feed.first_discovered_at END)
            )
        )
        """
    )
    abstract fun unlinkStreamsOlderThanForProfile(
        profileId: String,
        offsetDateTime: OffsetDateTime
    )

    @Query(
        """
        DELETE FROM feed
        
        WHERE feed.subscription_id = :subscriptionId
        AND (feed.youtube_mode_mask & :youtubeModeMask) <> 0

        AND feed.stream_id IN (
            SELECT s.uid FROM streams s

            INNER JOIN feed f
            ON s.uid = f.stream_id

            WHERE s.stream_type = "LIVE_STREAM" OR s.stream_type = "AUDIO_LIVE_STREAM"
        )
        """
    )
    abstract fun unlinkOldLivestreams(subscriptionId: Long, youtubeModeMask: Int)

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM feed f
            JOIN subscriptions sub ON sub.uid = f.subscription_id
            JOIN streams s ON s.uid = f.stream_id
            WHERE sub.profile_id = :profileId AND f.subscription_id = :subscriptionId
            AND (f.youtube_mode_mask & :modeMask) <> 0
            AND s.stream_type IN ('LIVE_STREAM', 'AUDIO_LIVE_STREAM')
        )
        """
    )
    abstract fun hasLiveMembership(profileId: String, subscriptionId: Long, modeMask: Int): Boolean

    @Query("SELECT * FROM feed WHERE subscription_id = :subscriptionId")
    abstract fun getMemberships(subscriptionId: Long): List<FeedEntity>

    @Query(
        """
        SELECT f.* FROM feed f INNER JOIN subscriptions sub ON sub.uid = f.subscription_id
        WHERE sub.profile_id = :profileId AND f.subscription_id = :subscriptionId
          AND (f.youtube_mode_mask & :modeMask) <> 0
        ORDER BY f.stream_id, f.youtube_mode_mask LIMIT :limit
    """
    )
    abstract fun getRefreshMemberships(profileId: String, subscriptionId: Long, modeMask: Int, limit: Int): List<FeedEntity>

    @Query(
        """
        SELECT lu.* FROM feed_last_updated lu INNER JOIN subscriptions sub ON sub.uid = lu.subscription_id
        WHERE sub.profile_id = :profileId AND lu.subscription_id = :subscriptionId
          AND (lu.youtube_mode_mask & :modeMask) <> 0 ORDER BY lu.youtube_mode_mask
    """
    )
    abstract fun getRefreshUpdates(profileId: String, subscriptionId: Long, modeMask: Int): List<FeedLastUpdatedEntity>

    @Query(
        """
        SELECT DISTINCT s.* FROM streams s INNER JOIN feed f ON f.stream_id = s.uid
        INNER JOIN subscriptions sub ON sub.uid = f.subscription_id
        WHERE sub.profile_id = :profileId AND f.subscription_id = :subscriptionId
          AND (f.youtube_mode_mask & :modeMask) <> 0 ORDER BY s.uid LIMIT :limit
    """
    )
    abstract fun getRefreshStreams(profileId: String, subscriptionId: Long, modeMask: Int, limit: Int): List<StreamEntity>

    @Query(
        """
        DELETE FROM feed WHERE subscription_id = :subscriptionId
          AND subscription_id IN (SELECT uid FROM subscriptions WHERE profile_id = :profileId)
          AND (youtube_mode_mask & :modeMask) <> 0
          AND (youtube_mode_mask & :modeMask) = youtube_mode_mask AND stream_id IN (:streamIds)
    """
    )
    abstract fun unlinkRefreshStreams(profileId: String, subscriptionId: Long, modeMask: Int, streamIds: List<Long>): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun insert(feedEntity: FeedEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun insertAll(entities: List<FeedEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    internal abstract fun insertLastUpdated(lastUpdatedEntity: FeedLastUpdatedEntity): Long

    @Update(onConflict = OnConflictStrategy.IGNORE)
    internal abstract fun updateLastUpdated(lastUpdatedEntity: FeedLastUpdatedEntity)

    @Transaction
    open fun setLastUpdatedForSubscription(lastUpdatedEntity: FeedLastUpdatedEntity) {
        val id = insertLastUpdated(lastUpdatedEntity)

        if (id == -1L) {
            updateLastUpdated(lastUpdatedEntity)
        }
    }

    @Query(
        """
        SELECT MIN(lu.last_updated) FROM feed_last_updated lu

        LEFT JOIN feed_group_subscription_join fgs
        ON fgs.subscription_id = lu.subscription_id AND fgs.group_id = :groupId

        INNER JOIN subscriptions s
        ON s.uid = lu.subscription_id

        WHERE s.profile_id = :profileId
        AND s.feed_muted = 0
        AND (
            fgs.group_id = :groupId
            OR (
                :groupId = ${FeedGroupEntity.GROUP_UNGROUPED_ID}
                AND NOT EXISTS (
                    SELECT 1 FROM feed_group_subscription_join membership
                    INNER JOIN feed_group g ON g.uid = membership.group_id
                    WHERE membership.subscription_id = s.uid AND g.profile_id = :profileId
                )
            )
        )
        AND (:serviceId = -1 OR s.service_id = :serviceId)
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (s.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (lu.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        """
    )
    abstract fun oldestSubscriptionUpdate(
        profileId: String,
        groupId: Long,
        serviceId: Int,
        youtubeModeMask: Int
    ): Flowable<List<OffsetDateTime?>>

    @Query(
        """
        SELECT MIN(lu.last_updated)
        FROM feed_last_updated lu
        INNER JOIN subscriptions s ON s.uid = lu.subscription_id
        WHERE s.profile_id = :profileId
        AND s.feed_muted = 0
        AND (:serviceId = -1 OR s.service_id = :serviceId)
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (s.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (lu.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        """
    )
    abstract fun oldestSubscriptionUpdateFromAll(
        profileId: String,
        serviceId: Int,
        youtubeModeMask: Int
    ): Flowable<List<OffsetDateTime?>>

    @Query(
        """
        SELECT COUNT(DISTINCT s.uid)
        FROM subscriptions s
        LEFT JOIN feed_last_updated lu
        ON s.uid = lu.subscription_id
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (lu.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        WHERE s.profile_id = :profileId
        AND s.feed_muted = 0
        AND (:serviceId = -1 OR s.service_id = :serviceId)
        AND lu.last_updated IS NULL
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (s.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        """
    )
    abstract fun notLoadedCount(
        profileId: String,
        serviceId: Int,
        youtubeModeMask: Int
    ): Flowable<Long>

    @Query(
        """
        SELECT COUNT(DISTINCT s.uid) FROM subscriptions s
        
        LEFT JOIN feed_group_subscription_join fgs
        ON s.uid = fgs.subscription_id AND fgs.group_id = :groupId

        LEFT JOIN feed_last_updated lu
        ON s.uid = lu.subscription_id
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (lu.youtube_mode_mask & :youtubeModeMask) <> 0
        )

        WHERE lu.last_updated IS NULL
        AND s.profile_id = :profileId
        AND s.feed_muted = 0
        AND (
            fgs.group_id = :groupId
            OR (
                :groupId = ${FeedGroupEntity.GROUP_UNGROUPED_ID}
                AND NOT EXISTS (
                    SELECT 1 FROM feed_group_subscription_join membership
                    INNER JOIN feed_group g ON g.uid = membership.group_id
                    WHERE membership.subscription_id = s.uid AND g.profile_id = :profileId
                )
            )
        )
        AND (:serviceId = -1 OR s.service_id = :serviceId)
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (s.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        """
    )
    abstract fun notLoadedCountForGroup(
        profileId: String,
        groupId: Long,
        serviceId: Int,
        youtubeModeMask: Int
    ): Flowable<Long>

    @Query(
        """
        SELECT DISTINCT s.* FROM subscriptions s

        LEFT JOIN feed_last_updated lu
        ON s.uid = lu.subscription_id 

        WHERE s.profile_id = :profileId
        AND s.feed_muted = 0
        AND (lu.last_updated IS NULL OR lu.last_updated < :outdatedThreshold)
        """
    )
    abstract fun getAllOutdated(
        profileId: String,
        outdatedThreshold: OffsetDateTime
    ): Flowable<List<SubscriptionEntity>>

    @Query(
        """
        SELECT DISTINCT s.* FROM subscriptions s

        LEFT JOIN feed_last_updated lu
        ON s.uid = lu.subscription_id
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (lu.youtube_mode_mask & :youtubeModeMask) <> 0
        )

        WHERE s.profile_id = :profileId
        AND s.feed_muted = 0
        AND (lu.last_updated IS NULL OR lu.last_updated < :outdatedThreshold)
        AND (:serviceId = -1 OR s.service_id = :serviceId)
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (s.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        """
    )
    abstract fun getAllOutdatedForScope(
        profileId: String,
        serviceId: Int,
        youtubeModeMask: Int,
        outdatedThreshold: OffsetDateTime
    ): Flowable<List<SubscriptionEntity>>

    @Query(
        """
        SELECT DISTINCT s.* FROM subscriptions s

        LEFT JOIN feed_group_subscription_join fgs
        ON s.uid = fgs.subscription_id AND fgs.group_id = :groupId

        LEFT JOIN feed_last_updated lu
        ON s.uid = lu.subscription_id

        WHERE s.profile_id = :profileId
        AND s.feed_muted = 0
        AND (
            fgs.group_id = :groupId
            OR (
                :groupId = ${FeedGroupEntity.GROUP_UNGROUPED_ID}
                AND NOT EXISTS (
                    SELECT 1 FROM feed_group_subscription_join membership
                    INNER JOIN feed_group g ON g.uid = membership.group_id
                    WHERE membership.subscription_id = s.uid AND g.profile_id = :profileId
                )
            )
        )
        AND (lu.last_updated IS NULL OR lu.last_updated < :outdatedThreshold)
        """
    )
    abstract fun getAllOutdatedForGroup(
        profileId: String,
        groupId: Long,
        outdatedThreshold: OffsetDateTime
    ): Flowable<List<SubscriptionEntity>>

    @Query(
        """
        SELECT DISTINCT s.* FROM subscriptions s

        LEFT JOIN feed_group_subscription_join fgs
        ON s.uid = fgs.subscription_id AND fgs.group_id = :groupId

        LEFT JOIN feed_last_updated lu
        ON s.uid = lu.subscription_id
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (lu.youtube_mode_mask & :youtubeModeMask) <> 0
        )

        WHERE s.profile_id = :profileId
        AND s.feed_muted = 0
        AND (
            fgs.group_id = :groupId
            OR (
                :groupId = ${FeedGroupEntity.GROUP_UNGROUPED_ID}
                AND NOT EXISTS (
                    SELECT 1 FROM feed_group_subscription_join membership
                    INNER JOIN feed_group g ON g.uid = membership.group_id
                    WHERE membership.subscription_id = s.uid AND g.profile_id = :profileId
                )
            )
        )
        AND (lu.last_updated IS NULL OR lu.last_updated < :outdatedThreshold)
        AND (:serviceId = -1 OR s.service_id = :serviceId)
        AND (
            :serviceId <> ${SubscriptionEntity.YOUTUBE_SERVICE_ID}
            OR (s.youtube_mode_mask & :youtubeModeMask) <> 0
        )
        """
    )
    abstract fun getAllOutdatedForGroupAndScope(
        profileId: String,
        groupId: Long,
        serviceId: Int,
        youtubeModeMask: Int,
        outdatedThreshold: OffsetDateTime
    ): Flowable<List<SubscriptionEntity>>

    @Query(
        """
        SELECT DISTINCT s.* FROM subscriptions s

        LEFT JOIN feed_last_updated lu
        ON s.uid = lu.subscription_id

        WHERE s.profile_id = :profileId
        AND s.feed_muted = 0
            AND (lu.last_updated IS NULL OR lu.last_updated < :outdatedThreshold)
            AND s.notification_mode IN (:notificationModes)
        """
    )
    abstract fun getOutdatedWithNotificationModes(
        profileId: String,
        outdatedThreshold: OffsetDateTime,
        notificationModes: List<Int>
    ): Flowable<List<SubscriptionEntity>>
}
