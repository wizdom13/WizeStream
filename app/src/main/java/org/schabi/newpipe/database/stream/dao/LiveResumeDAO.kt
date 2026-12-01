/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.database.stream.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import org.schabi.newpipe.database.stream.model.LiveResumeEntity

@Dao
interface LiveResumeDAO {
    @Query("SELECT * FROM live_resume_states WHERE profile_id = :profileId AND stream_id = :streamId")
    fun get(profileId: String, streamId: Long): LiveResumeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(checkpoint: LiveResumeEntity)

    @Query("DELETE FROM live_resume_states WHERE profile_id = :profileId AND stream_id = :streamId")
    fun delete(profileId: String, streamId: Long)

    @Query("DELETE FROM live_resume_states WHERE profile_id = :profileId")
    fun deleteAllForProfile(profileId: String)
}
