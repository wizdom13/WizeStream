/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.database.feed.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Transaction
import java.time.OffsetDateTime
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.stream.StreamType

/** Read-only activity from this profile's retained feed, never watch history or archive save times. */
@Dao
abstract class ChannelActivityDAO {
    // A retained publication, a failed fetch and a successful refresh are independent facts.
    // Aggregate here so a large library never materializes every observed stream in the UI.
    @Query(
        """
        SELECT sub.*,
            MAX(CASE WHEN s.uid IS NOT NULL AND NOT (
                s.service_id = 0 AND COALESCE(s.is_upload_date_approximation, 0) = 1
                AND TRIM(COALESCE(s.textual_upload_date, ''), CHAR(9, 10, 11, 12, 13, 32)) = ''
            ) THEN s.upload_date END) AS latest,
            MAX(CASE WHEN s.is_upload_date_approximation = 1 AND (s.service_id <> 0 OR
                TRIM(COALESCE(s.textual_upload_date, ''), CHAR(9, 10, 11, 12, 13, 32)) <> '')
                THEN s.upload_date END) AS latestApproximate,
            MAX(CASE WHEN s.uid IS NOT NULL AND (s.upload_date IS NULL OR (
                s.service_id = 0 AND s.is_upload_date_approximation = 1
                AND TRIM(COALESCE(s.textual_upload_date, ''), CHAR(9, 10, 11, 12, 13, 32)) = ''
            )) THEN 1 ELSE 0 END) AS undated,
            MAX(CASE WHEN lu.last_updated IS NULL THEN COALESCE(lu.youtube_mode_mask, 0) & 1 ELSE 0 END) |
            MAX(CASE WHEN lu.last_updated IS NULL THEN COALESCE(lu.youtube_mode_mask, 0) & 2 ELSE 0 END) AS failedModes,
            MIN(lu.last_updated) AS refreshed,
            COUNT(DISTINCT lu.youtube_mode_mask) AS refreshModes
        FROM subscriptions sub
        LEFT JOIN feed f ON f.subscription_id = sub.uid AND (sub.service_id <> 0
            OR (f.youtube_mode_mask & sub.youtube_mode_mask & :modes) <> 0)
        LEFT JOIN streams s ON s.uid = f.stream_id AND s.service_id = sub.service_id
            AND COALESCE(s.upcoming_status, 0) = 0
            AND s.stream_type IN ('VIDEO_STREAM', 'AUDIO_STREAM', 'POST_LIVE_STREAM', 'POST_LIVE_AUDIO_STREAM')
            AND (s.upload_date IS NULL OR s.upload_date <= :now)
        LEFT JOIN feed_last_updated lu ON lu.subscription_id = sub.uid AND (sub.service_id <> 0
            OR (lu.youtube_mode_mask & sub.youtube_mode_mask & :modes) <> 0)
        WHERE sub.profile_id = :profileId AND (:serviceId = -1 OR sub.service_id = :serviceId)
            AND (sub.service_id <> 0 OR (sub.youtube_mode_mask & :modes) <> 0)
        GROUP BY sub.uid
        """
    )
    abstract fun activity(profileId: String, serviceId: Int, modes: Int, now: Long): List<SubscriptionActivity>

    @Query(
        """
        SELECT DISTINCT s.uid AS streamId, s.service_id AS serviceId,
            s.upload_date AS publishedAt, s.is_upload_date_approximation AS approximate,
            s.textual_upload_date AS dateText, s.stream_type AS streamType,
            s.upcoming_status AS upcoming
        FROM streams s
        INNER JOIN feed f ON f.stream_id = s.uid
        INNER JOIN subscriptions sub ON sub.uid = f.subscription_id
        WHERE sub.profile_id = :profileId AND sub.service_id = :serviceId
            AND sub.url = :channelUrl AND s.service_id = :serviceId
            AND (sub.service_id <> 0 OR (f.youtube_mode_mask & sub.youtube_mode_mask) <> 0)
        """
    )
    protected abstract fun samples(profileId: String, serviceId: Int, channelUrl: String): List<ChannelActivityRecord>

    @Query(
        """
        SELECT MAX(lu.last_updated)
        FROM feed_last_updated lu
        INNER JOIN subscriptions sub ON sub.uid = lu.subscription_id
        WHERE sub.profile_id = :profileId AND sub.service_id = :serviceId AND sub.url = :channelUrl
            AND (sub.service_id <> 0 OR (lu.youtube_mode_mask & sub.youtube_mode_mask) <> 0)
        """
    )
    protected abstract fun lastUpdated(profileId: String, serviceId: Int, channelUrl: String): OffsetDateTime?

    @Transaction
    open fun snapshot(profileId: String, serviceId: Int, channelUrl: String): ChannelActivitySnapshot = ChannelActivitySnapshot(
        samples(profileId, serviceId, channelUrl),
        lastUpdated(profileId, serviceId, channelUrl)
    )
}

data class ChannelActivityRecord(
    val streamId: Long,
    val serviceId: Int,
    val publishedAt: OffsetDateTime?,
    val approximate: Boolean?,
    val dateText: String?,
    val streamType: StreamType,
    val upcoming: Boolean?
)

data class ChannelActivitySnapshot(val records: List<ChannelActivityRecord>, val lastUpdated: OffsetDateTime?)

data class SubscriptionActivity(
    @Embedded val channel: SubscriptionEntity,
    val latest: Long?,
    val latestApproximate: Long?,
    val undated: Boolean,
    val failedModes: Int,
    val refreshed: Long?,
    val refreshModes: Int
) {
    val failed: Boolean get() = failedModes != 0
}
