/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.database.feed.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import io.reactivex.rxjava3.core.Flowable
import java.time.OffsetDateTime
import org.schabi.newpipe.database.feed.model.RemotePlaylistFeedEntity
import org.schabi.newpipe.database.feed.model.RemotePlaylistFeedUpdatedEntity
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity

data class GroupPlaylistStatus(val pending: Int = 0, val hidden: Int = 0)

@Dao
interface RemotePlaylistFeedDAO {
    @Query(
        """
        SELECT
            COUNT(CASE WHEN (:serviceId = -1 OR p.service_id = :serviceId)
                AND u.last_updated IS NULL THEN 1 END) AS pending,
            COUNT(CASE WHEN :serviceId <> -1 AND p.service_id <> :serviceId THEN 1 END) AS hidden
        FROM remote_playlists p
        JOIN feed_group_remote_playlist_join m ON m.playlist_id = p.uid
        JOIN feed_group g ON g.uid = m.group_id
        LEFT JOIN feed_remote_playlist_updated u ON u.playlist_id = p.uid
        WHERE g.uid = :groupId AND g.profile_id = :profileId AND p.profile_id = :profileId
        AND p.url IS NOT NULL AND p.url <> ''
        """
    )
    fun status(profileId: String, groupId: Long, serviceId: Int): Flowable<GroupPlaylistStatus>

    @Query(
        """
        SELECT p.* FROM remote_playlists p
        JOIN feed_group_remote_playlist_join m ON m.playlist_id = p.uid
        JOIN feed_group g ON g.uid = m.group_id
        LEFT JOIN feed_remote_playlist_updated u ON u.playlist_id = p.uid
        WHERE g.uid = :groupId AND g.profile_id = :profileId AND p.profile_id = :profileId
        AND (:serviceId = -1 OR p.service_id = :serviceId)
        AND p.url IS NOT NULL AND p.url <> ''
        AND (u.last_updated IS NULL OR u.last_updated < :threshold)
        ORDER BY p.uid
        """
    )
    fun outdated(profileId: String, groupId: Long, serviceId: Int, threshold: OffsetDateTime): List<PlaylistRemoteEntity>

    @Query(
        """
        SELECT EXISTS(SELECT 1 FROM remote_playlists p
        JOIN feed_group_remote_playlist_join m ON m.playlist_id = p.uid
        JOIN feed_group g ON g.uid = m.group_id
        WHERE g.uid = :groupId AND g.profile_id = :profileId AND p.profile_id = :profileId
        AND p.uid = :playlistId AND p.service_id = :serviceId AND p.url = :url)
        """
    )
    fun belongsToGroup(profileId: String, groupId: Long, playlistId: Long, serviceId: Int, url: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertItems(items: List<RemotePlaylistFeedEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun setUpdated(updated: RemotePlaylistFeedUpdatedEntity)

    @Query("DELETE FROM feed_remote_playlist_stream WHERE playlist_id = :playlistId")
    fun deleteItems(playlistId: Long): Int

    @Query("DELETE FROM feed_remote_playlist_stream WHERE playlist_id = :playlistId AND stream_id NOT IN (:ids)")
    fun removeMissing(playlistId: Long, ids: List<Long>): Int

    @Query(
        """
        DELETE FROM feed_remote_playlist_stream WHERE playlist_id = :playlistId AND stream_id NOT IN (
            SELECT m.stream_id FROM feed_remote_playlist_stream m
            JOIN streams s ON s.uid = m.stream_id WHERE m.playlist_id = :playlistId
            ORDER BY CASE WHEN s.upload_date IS NULL OR
                (s.service_id = 0 AND s.is_upload_date_approximation = 1
                AND TRIM(COALESCE(s.textual_upload_date, '')) = '') THEN 1 ELSE 0 END,
                s.upload_date DESC, m.first_discovered_at DESC, m.stream_id DESC
            LIMIT :limit
        )
        """
    )
    fun trim(playlistId: Long, limit: Int): Int

    @Query(
        """
        SELECT CASE WHEN COUNT(*) = COUNT(u.last_updated) THEN MIN(u.last_updated) ELSE NULL END
        FROM remote_playlists p
        JOIN feed_group_remote_playlist_join m ON m.playlist_id = p.uid
        JOIN feed_group g ON g.uid = m.group_id
        LEFT JOIN feed_remote_playlist_updated u ON u.playlist_id = p.uid
        WHERE g.uid = :groupId AND g.profile_id = :profileId AND p.profile_id = :profileId
        AND (:serviceId = -1 OR p.service_id = :serviceId)
        AND p.url IS NOT NULL AND p.url <> ''
        GROUP BY g.uid
        """
    )
    fun oldestUpdate(profileId: String, groupId: Long, serviceId: Int): Flowable<List<OffsetDateTime?>>

    @Query("DELETE FROM feed_remote_playlist_stream WHERE playlist_id IN (SELECT uid FROM remote_playlists WHERE profile_id = :profileId)")
    fun clearItems(profileId: String): Int

    @Query("DELETE FROM feed_remote_playlist_updated WHERE playlist_id IN (SELECT uid FROM remote_playlists WHERE profile_id = :profileId)")
    fun clearUpdates(profileId: String): Int
}
