/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.database.feed.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.OffsetDateTime
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.database.stream.model.StreamEntity

@Entity(
    tableName = "feed_remote_playlist_stream",
    primaryKeys = ["playlist_id", "stream_id"],
    indices = [Index("stream_id")],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistRemoteEntity::class,
            parentColumns = ["uid"],
            childColumns = ["playlist_id"],
            onDelete = ForeignKey.CASCADE,
            onUpdate = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = StreamEntity::class,
            parentColumns = ["uid"],
            childColumns = ["stream_id"],
            onDelete = ForeignKey.CASCADE,
            onUpdate = ForeignKey.CASCADE
        )
    ]
)
data class RemotePlaylistFeedEntity(
    @ColumnInfo(name = "playlist_id") val playlistId: Long,
    @ColumnInfo(name = "stream_id") val streamId: Long,
    @ColumnInfo(name = "first_discovered_at") val firstDiscoveredAt: Long
)

@Entity(
    tableName = "feed_remote_playlist_updated",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistRemoteEntity::class,
            parentColumns = ["uid"],
            childColumns = ["playlist_id"],
            onDelete = ForeignKey.CASCADE,
            onUpdate = ForeignKey.CASCADE
        )
    ]
)
data class RemotePlaylistFeedUpdatedEntity(
    @PrimaryKey @ColumnInfo(name = "playlist_id") val playlistId: Long,
    @ColumnInfo(name = "last_updated") val lastUpdated: OffsetDateTime
)
