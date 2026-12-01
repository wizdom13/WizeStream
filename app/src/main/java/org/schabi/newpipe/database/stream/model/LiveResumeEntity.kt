/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.database.stream.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/** Device-local live checkpoints; these are not VOD progress or synchronization records. */
@Entity(
    tableName = "live_resume_states",
    primaryKeys = ["profile_id", "stream_id"],
    indices = [Index(value = ["stream_id"])],
    foreignKeys = [
        ForeignKey(
            entity = StreamEntity::class,
            parentColumns = ["uid"],
            childColumns = ["stream_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class LiveResumeEntity(
    @ColumnInfo(name = "profile_id") val profileId: String,
    @ColumnInfo(name = "stream_id") val streamId: Long,
    @ColumnInfo(name = "presentation_start_ms") val presentationStartMs: Long,
    @ColumnInfo(name = "position_time_ms") val positionTimeMs: Long,
    @ColumnInfo(name = "saved_at_ms") val savedAtMs: Long
)
