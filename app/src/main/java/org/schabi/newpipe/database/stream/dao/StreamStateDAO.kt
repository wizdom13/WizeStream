/*
 * SPDX-FileCopyrightText: 2018-2021 NewPipe contributors <https://newpipe.net>
 * SPDX-FileCopyrightText: 2025 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.database.stream.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import io.reactivex.rxjava3.core.Flowable
import org.schabi.newpipe.database.BasicDAO
import org.schabi.newpipe.database.stream.model.StreamStateEntity

@Dao
interface StreamStateDAO : BasicDAO<StreamStateEntity> {

    @Query("SELECT * FROM " + StreamStateEntity.STREAM_STATE_TABLE)
    override fun getAll(): Flowable<List<StreamStateEntity>>

    @Query(
        "SELECT * FROM " + StreamStateEntity.STREAM_STATE_TABLE +
            " WHERE " + StreamStateEntity.PROFILE_ID + " = :profileId"
    )
    fun getAllForProfile(profileId: String): Flowable<List<StreamStateEntity>>

    @Query("SELECT DISTINCT profile_id FROM stream_state")
    fun getProfileIds(): List<String>

    @Query("SELECT * FROM " + StreamStateEntity.STREAM_STATE_TABLE)
    fun getAllDirect(): List<StreamStateEntity>

    @Query(
        "SELECT * FROM " + StreamStateEntity.STREAM_STATE_TABLE +
            " WHERE " + StreamStateEntity.PROFILE_ID + " = :profileId"
    )
    fun getAllDirectForProfile(profileId: String): List<StreamStateEntity>

    @Query("DELETE FROM " + StreamStateEntity.STREAM_STATE_TABLE)
    override fun deleteAll(): Int

    @Query(
        "DELETE FROM " + StreamStateEntity.STREAM_STATE_TABLE +
            " WHERE " + StreamStateEntity.PROFILE_ID + " = :profileId"
    )
    fun deleteAllForProfile(profileId: String): Int

    override fun listByService(serviceId: Int): Flowable<List<StreamStateEntity>> {
        throw UnsupportedOperationException()
    }

    @Query(
        "SELECT * FROM " + StreamStateEntity.STREAM_STATE_TABLE +
            " WHERE " + StreamStateEntity.JOIN_STREAM_ID + " = :streamId"
    )
    fun getState(streamId: Long): Flowable<MutableList<StreamStateEntity>>

    @Query(
        "SELECT * FROM " + StreamStateEntity.STREAM_STATE_TABLE +
            " WHERE " + StreamStateEntity.PROFILE_ID + " = :profileId" +
            " AND " + StreamStateEntity.JOIN_STREAM_ID + " = :streamId"
    )
    fun getStateForProfile(
        profileId: String,
        streamId: Long
    ): Flowable<MutableList<StreamStateEntity>>

    @Query(
        "SELECT * FROM " + StreamStateEntity.STREAM_STATE_TABLE +
            " WHERE " + StreamStateEntity.PROFILE_ID + " = :profileId" +
            " AND " + StreamStateEntity.JOIN_STREAM_ID + " = :streamId"
    )
    fun getStateDirectForProfile(profileId: String, streamId: Long): StreamStateEntity?

    @Query("SELECT * FROM stream_state WHERE profile_id = :profileId AND stream_id IN (:streamIds)")
    fun getStatesDirectForProfile(profileId: String, streamIds: List<Long>): List<StreamStateEntity>

    @Query(
        "DELETE FROM " + StreamStateEntity.STREAM_STATE_TABLE +
            " WHERE " + StreamStateEntity.JOIN_STREAM_ID + " = :streamId"
    )
    fun deleteState(streamId: Long): Int

    @Query(
        "DELETE FROM " + StreamStateEntity.STREAM_STATE_TABLE +
            " WHERE " + StreamStateEntity.PROFILE_ID + " = :profileId" +
            " AND " + StreamStateEntity.JOIN_STREAM_ID + " = :streamId"
    )
    fun deleteStateForProfile(profileId: String, streamId: Long): Int

    @Insert(onConflict = OnConflictStrategy.Companion.IGNORE)
    fun silentInsertInternal(streamState: StreamStateEntity)

    @Transaction
    fun upsert(stream: StreamStateEntity): Long {
        silentInsertInternal(stream)
        return update(stream).toLong()
    }
}
