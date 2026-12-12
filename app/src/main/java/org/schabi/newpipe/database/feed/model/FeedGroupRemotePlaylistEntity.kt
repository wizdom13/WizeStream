/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.database.feed.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity

/** Membership of a bookmarked remote playlist in an existing subscription group. */
@Entity(
    tableName = "feed_group_remote_playlist_join",
    primaryKeys = ["group_id", "playlist_id"],
    indices = [Index("playlist_id")],
    foreignKeys = [
        ForeignKey(
            entity = FeedGroupEntity::class,
            parentColumns = [FeedGroupEntity.ID],
            childColumns = ["group_id"],
            onDelete = ForeignKey.CASCADE,
            onUpdate = ForeignKey.CASCADE,
            deferred = true
        ),
        ForeignKey(
            entity = PlaylistRemoteEntity::class,
            parentColumns = [PlaylistRemoteEntity.REMOTE_PLAYLIST_ID],
            childColumns = ["playlist_id"],
            onDelete = ForeignKey.CASCADE,
            onUpdate = ForeignKey.CASCADE,
            deferred = true
        )
    ]
)
data class FeedGroupRemotePlaylistEntity(
    @ColumnInfo(name = "group_id")
    val groupId: Long,
    @ColumnInfo(name = "playlist_id")
    val playlistId: Long
)
