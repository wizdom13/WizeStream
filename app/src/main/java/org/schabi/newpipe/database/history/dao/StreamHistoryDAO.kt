/*
 * SPDX-FileCopyrightText: 2018-2022 NewPipe contributors <https://newpipe.net>
 * SPDX-FileCopyrightText: 2025 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.database.history.dao

import android.database.Cursor
import androidx.room.Dao
import androidx.room.Query
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Transaction
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.core.Single
import java.time.OffsetDateTime
import org.schabi.newpipe.database.BasicDAO
import org.schabi.newpipe.database.Converters
import org.schabi.newpipe.database.history.model.HistoryChronologicalRow
import org.schabi.newpipe.database.history.model.HistoryIndexRow
import org.schabi.newpipe.database.history.model.HistoryQueueRow
import org.schabi.newpipe.database.history.model.LocalMediaAffinityRow
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.history.model.StreamHistoryEntry
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.extractor.stream.StreamType

private const val HISTORY_INDEX_SQL = """
    SELECT history.stream_id AS streamId, history.latestAccess AS latestAccessDate,
        history.watchCount AS watchCount, COALESCE(state.progress_time, 0) AS progressMillis,
        streams.title, streams.uploader, streams.service_id AS serviceId, streams.url,
        streams.stream_type AS streamType, streams.duration, streams.upload_date AS uploadDate,
        streams.is_short_form_content AS shortFormContent,
        streams.upcoming_status AS upcomingStatus, streams.content_category AS contentCategory
    FROM (
        SELECT stream_id, MAX(access_date) AS latestAccess, SUM(repeat_count) AS watchCount
        FROM stream_history
        WHERE profile_id = :profileId
        GROUP BY stream_id
    ) AS history
    INNER JOIN streams ON streams.uid = history.stream_id
    LEFT JOIN stream_state AS state
        ON state.stream_id = streams.uid AND state.profile_id = :profileId
    WHERE (CASE WHEN history.latestAccess < 0
        THEN (history.latestAccess + 1) / 86400000 - 1
        ELSE history.latestAccess / 86400000 END) BETWEEN :dateFrom AND :dateTo
    ORDER BY history.latestAccess DESC, history.stream_id ASC
    """

private const val HISTORY_CHRONOLOGICAL_SQL = """
        SELECT stream_history.stream_id AS streamId, MAX(access_date) AS latestAccessMillis
        FROM stream_history
        INNER JOIN streams ON streams.uid = stream_history.stream_id
        WHERE stream_history.profile_id = :profileId
        GROUP BY stream_history.stream_id
        ORDER BY CASE WHEN :earliest THEN latestAccessMillis END ASC,
            latestAccessMillis DESC, streamId ASC
        """

private const val HISTORY_COMPACT_SELECTION_SQL = """
        SELECT history.streamId, history.latestAccessMillis
        FROM (
            SELECT stream_history.stream_id AS streamId,
                MAX(access_date) AS latestAccessMillis, SUM(repeat_count) AS watchCount
            FROM stream_history
            INNER JOIN streams ON streams.uid = stream_history.stream_id
            WHERE stream_history.profile_id = :profileId
            GROUP BY stream_history.stream_id
        ) AS history
        WHERE (CASE WHEN latestAccessMillis < 0
            THEN (latestAccessMillis + 1) / 86400000 - 1
            ELSE latestAccessMillis / 86400000 END) BETWEEN :dateFrom AND :dateTo
        ORDER BY CASE WHEN :sortMode = 'EARLIEST_PLAYED' THEN latestAccessMillis END ASC,
            CASE WHEN :sortMode = 'MOST_PLAYED' THEN watchCount END DESC,
            CASE WHEN :sortMode = 'LEAST_PLAYED' THEN watchCount END ASC,
            latestAccessMillis DESC, streamId ASC
        """

/**
 * Joined history readers use transactions so concurrent writes cannot change the rows while
 * Room hydrates stream metadata across multiple CursorWindows.
 */
@Dao
abstract class StreamHistoryDAO : BasicDAO<StreamHistoryEntity> {

    @Query(
        "SELECT DISTINCT service_id || ':' || url FROM streams " +
            "INNER JOIN stream_history ON uid = stream_id"
    )
    abstract fun discoveryWatchedKeys(): List<String>

    @Query(
        """
        SELECT DISTINCT service_id || ':' || url
        FROM streams
        INNER JOIN stream_history ON uid = stream_id
        WHERE profile_id = :profileId
        """
    )
    abstract fun discoveryWatchedKeysForProfile(profileId: String): List<String>

    @Query(
        """
        SELECT DISTINCT streams.url FROM streams
        INNER JOIN stream_history ON streams.uid = stream_history.stream_id
        WHERE stream_history.profile_id = :profileId AND streams.service_id = :serviceId
        AND streams.url IN (:urls)
        """
    )
    abstract fun matchingWatchedUrls(profileId: String, serviceId: Int, urls: List<String>): List<String>

    @Query("SELECT * FROM stream_history")
    abstract override fun getAll(): Flowable<List<StreamHistoryEntity>>

    @Query("SELECT * FROM stream_history WHERE profile_id = :profileId")
    abstract fun getAllForProfile(profileId: String): Flowable<List<StreamHistoryEntity>>

    @Query("SELECT DISTINCT profile_id FROM stream_history")
    abstract fun getProfileIds(): List<String>

    @Query("SELECT * FROM stream_history ORDER BY access_date ASC")
    abstract fun getAllDirect(): List<StreamHistoryEntity>

    @Query(
        """
        SELECT * FROM stream_history
        WHERE profile_id = :profileId
        ORDER BY access_date ASC
        """
    )
    abstract fun getAllDirectForProfile(profileId: String): List<StreamHistoryEntity>

    @Query("DELETE FROM stream_history")
    abstract override fun deleteAll(): Int

    @Query("DELETE FROM stream_history WHERE profile_id = :profileId")
    abstract fun deleteAllForProfile(profileId: String): Int

    override fun listByService(serviceId: Int): Flowable<List<StreamHistoryEntity>> {
        throw UnsupportedOperationException()
    }

    @Transaction
    @Query(
        """
        SELECT streams.*, stream_id, access_date, repeat_count FROM streams
        INNER JOIN stream_history ON uid = stream_id
        ORDER BY access_date DESC
        """
    )
    abstract fun getHistory(): Flowable<MutableList<StreamHistoryEntry>>

    @Transaction
    @Query(
        """
        SELECT streams.*, stream_id, access_date, repeat_count FROM streams
        INNER JOIN stream_history ON uid = stream_id
        WHERE profile_id = :profileId
        ORDER BY access_date DESC
        """
    )
    abstract fun getHistoryForProfile(profileId: String): Flowable<MutableList<StreamHistoryEntry>>

    /**
     * Observe both history and stream metadata without hydrating history entries. Repeated values
     * still signal changes: an existing history item's title or latest visit may have changed.
     */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM streams
            INNER JOIN stream_history ON uid = stream_id
            WHERE profile_id = :profileId
        )
        """
    )
    abstract fun observeHistoryChangesForProfile(profileId: String): Flowable<Boolean>

    /** Bound joined rows in SQLite before Room hydrates stream metadata. Keep separate visits. */
    @Transaction
    @Query(
        """
        SELECT streams.*, stream_id, access_date, repeat_count FROM streams
        INNER JOIN stream_history ON uid = stream_id
        WHERE profile_id = :profileId
        ORDER BY access_date DESC
        LIMIT :limit
        """
    )
    abstract fun getRecentHistoryForProfile(
        profileId: String,
        limit: Int
    ): Single<List<StreamHistoryEntry>>

    @Transaction
    @Query(
        """
        SELECT streams.*, stream_id, access_date, repeat_count FROM streams
        INNER JOIN stream_history ON uid = stream_id
        WHERE profile_id = :profileId AND stream_id = :streamId
        ORDER BY access_date DESC
        LIMIT 1
        """
    )
    abstract fun getHistoryItemForProfile(
        profileId: String,
        streamId: Long
    ): Maybe<StreamHistoryEntry>

    @Transaction
    @Query(
        """
        SELECT streams.*, stream_id, access_date, repeat_count FROM streams
        INNER JOIN stream_history ON uid = stream_id
        ORDER BY uid ASC
        """
    )
    abstract fun getHistorySortedById(): Flowable<MutableList<StreamHistoryEntry>>

    @Transaction
    @Query(
        """
        SELECT streams.*, stream_id, access_date, repeat_count FROM streams
        INNER JOIN stream_history ON uid = stream_id
        WHERE profile_id = :profileId
        ORDER BY uid ASC
        """
    )
    abstract fun getHistorySortedByIdForProfile(
        profileId: String
    ): Flowable<MutableList<StreamHistoryEntry>>

    @Query(
        """
        SELECT * FROM stream_history
        WHERE profile_id = :profileId AND stream_id = :streamId
        ORDER BY access_date DESC
        LIMIT 1
        """
    )
    abstract fun getLatestEntryForProfile(
        profileId: String,
        streamId: Long
    ): StreamHistoryEntity?

    @Query(
        """
        SELECT * FROM stream_history
        WHERE stream_id = :streamId
        ORDER BY access_date DESC
        LIMIT 1
        """
    )
    abstract fun getLatestEntry(streamId: Long): StreamHistoryEntity?

    @Query("DELETE FROM stream_history WHERE stream_id = :streamId")
    abstract fun deleteStreamHistory(streamId: Long): Int

    @Query(
        """
        DELETE FROM stream_history
        WHERE profile_id = :profileId AND stream_id = :streamId
        """
    )
    abstract fun deleteStreamHistoryForProfile(profileId: String, streamId: Long): Int

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT * FROM streams
        INNER JOIN (
            SELECT stream_id, MAX(access_date) AS latestAccess, SUM(repeat_count) AS watchCount
            FROM stream_history
            GROUP BY stream_id
        )
        ON uid = stream_id
        LEFT JOIN (
            SELECT stream_id AS stream_id_alias, progress_time FROM stream_state
        )
        ON uid = stream_id_alias
        ORDER BY latestAccess DESC
        """
    )
    abstract fun getStatistics(): Flowable<MutableList<StreamStatisticsEntry>>

    /** Keep the state index usable on older SQLite versions that cannot flatten LEFT JOIN subqueries. */
    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT streams.*, history.stream_id, history.latestAccess, history.watchCount,
            COALESCE(state.progress_time, 0) AS progress_time
        FROM (
            SELECT stream_id, MAX(access_date) AS latestAccess, SUM(repeat_count) AS watchCount
            FROM stream_history
            WHERE profile_id = :profileId
            GROUP BY stream_id
        ) AS history
        INNER JOIN streams ON streams.uid = history.stream_id
        LEFT JOIN stream_state AS state
            ON state.stream_id = streams.uid AND state.profile_id = :profileId
        ORDER BY latestAccess DESC, history.stream_id ASC
        """
    )
    abstract fun getStatisticsForProfile(
        profileId: String
    ): Flowable<MutableList<StreamStatisticsEntry>>

    /** Bound the aggregate before hydrating stream metadata and playback positions. */
    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT streams.*, recent.stream_id, recent.latestAccess, recent.watchCount,
            COALESCE(state.progress_time, 0) AS progress_time
        FROM (
            SELECT stream_id, MAX(access_date) AS latestAccess, SUM(repeat_count) AS watchCount
            FROM stream_history
            WHERE profile_id = :profileId
            GROUP BY stream_id
            ORDER BY latestAccess DESC, stream_id ASC
            LIMIT :limit
        ) AS recent
        INNER JOIN streams ON streams.uid = recent.stream_id
        LEFT JOIN stream_state AS state
            ON state.stream_id = streams.uid AND state.profile_id = :profileId
        ORDER BY latestAccess DESC, recent.stream_id ASC
        """
    )
    abstract fun getRecentStatisticsForProfile(
        profileId: String,
        limit: Int
    ): Single<List<StreamStatisticsEntry>>

    /** Chronological page: aggregate visits before applying the stable cursor and row limit. */
    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT streams.*, page.stream_id, page.latestAccess, page.watchCount,
            COALESCE(state.progress_time, 0) AS progress_time
        FROM (
            SELECT stream_id, MAX(access_date) AS latestAccess, SUM(repeat_count) AS watchCount
            FROM stream_history
            WHERE profile_id = :profileId
            GROUP BY stream_id
            HAVING :hasCursor = 0 OR MAX(access_date) < :afterMillis OR
                (MAX(access_date) = :afterMillis AND stream_id > :afterStreamId)
            ORDER BY latestAccess DESC, stream_id ASC
            LIMIT :limit
        ) AS page
        INNER JOIN streams ON streams.uid = page.stream_id
        LEFT JOIN stream_state AS state
            ON state.stream_id = streams.uid AND state.profile_id = :profileId
        ORDER BY latestAccess DESC, page.stream_id ASC
        """
    )
    abstract fun getStatisticsPageForProfile(
        profileId: String,
        hasCursor: Boolean,
        afterMillis: Long,
        afterStreamId: Long,
        limit: Int
    ): Single<List<StreamStatisticsEntry>>

    @Query(
        """
        SELECT COUNT(DISTINCT stream_history.stream_id)
        FROM stream_history
        INNER JOIN streams ON streams.uid = stream_history.stream_id
        WHERE profile_id = :profileId
        """
    )
    abstract fun countStatisticsForProfile(profileId: String): Single<Long>

    /** Only IDs and timestamps are needed for an unfiltered chronological selection. */
    @Transaction
    @Query(HISTORY_CHRONOLOGICAL_SQL)
    abstract fun getChronologicalIndexForProfile(
        profileId: String,
        earliest: Boolean
    ): Single<List<HistoryChronologicalRow>>

    /**
     * Date-only and watch-count selections need only ordered IDs and timestamps. Filter the
     * latest visit, not individual visits, and use floor division for pre-1970 UTC dates.
     */
    @Transaction
    @Query(HISTORY_COMPACT_SELECTION_SQL)
    abstract fun getCompactSelectionIndexForProfile(
        profileId: String,
        sortMode: String,
        dateFrom: Long,
        dateTo: Long
    ): Single<List<HistoryChronologicalRow>>

    @Query(HISTORY_CHRONOLOGICAL_SQL)
    abstract fun getChronologicalIndexCursorForProfile(
        profileId: String,
        earliest: Boolean
    ): Cursor

    @Query(HISTORY_COMPACT_SELECTION_SQL)
    abstract fun getCompactSelectionIndexCursorForProfile(
        profileId: String,
        sortMode: String,
        dateFrom: Long,
        dateTo: Long
    ): Cursor

    /** Consume ordered primitive values inside the transaction, without hydrating row objects. */
    @Transaction
    open fun visitChronologicalIndexForProfile(
        profileId: String,
        earliest: Boolean,
        visitor: (Long, Long) -> Unit
    ) {
        getChronologicalIndexCursorForProfile(profileId, earliest).use { cursor ->
            while (cursor.moveToNext()) visitor(cursor.getLong(0), cursor.getLong(1))
        }
    }

    @Transaction
    open fun visitCompactSelectionIndexForProfile(
        profileId: String,
        sortMode: String,
        dateFrom: Long,
        dateTo: Long,
        visitor: (Long, Long) -> Unit
    ) {
        getCompactSelectionIndexCursorForProfile(profileId, sortMode, dateFrom, dateTo).use { cursor ->
            while (cursor.moveToNext()) visitor(cursor.getLong(0), cursor.getLong(1))
        }
    }

    /** A compact selection projection: no artwork, media metadata or UI items are hydrated. */
    @Transaction
    @Query(HISTORY_INDEX_SQL)
    abstract fun getStatisticsIndexForProfile(
        profileId: String,
        dateFrom: Long = Long.MIN_VALUE,
        dateTo: Long = Long.MAX_VALUE
    ): Single<List<HistoryIndexRow>>

    @Query(HISTORY_INDEX_SQL)
    abstract fun getStatisticsIndexCursorForProfile(
        profileId: String,
        dateFrom: Long,
        dateTo: Long
    ): Cursor

    /**
     * Consume the cursor inside the transaction, rather than returning a full list of metadata.
     * A single SQLite statement preserves the stable ordering across CursorWindow refills.
     * The visitor must not retain the cursor or perform other database work.
     */
    @Transaction
    open fun visitStatisticsIndexForProfile(
        profileId: String,
        dateFrom: Long,
        dateTo: Long,
        visitor: (HistoryIndexRow) -> Unit
    ) {
        val converters = Converters()
        getStatisticsIndexCursorForProfile(profileId, dateFrom, dateTo).use { cursor ->
            while (cursor.moveToNext()) {
                visitor(
                    HistoryIndexRow(
                        streamId = cursor.getLong(0),
                        latestAccessDate = requireNotNull(converters.offsetDateTimeFromTimestamp(cursor.getLong(1))),
                        watchCount = cursor.getLong(2),
                        progressMillis = cursor.getLong(3),
                        title = cursor.getString(4),
                        uploader = cursor.getString(5),
                        serviceId = cursor.getInt(6),
                        url = cursor.getString(7),
                        streamType = StreamType.valueOf(cursor.getString(8)),
                        duration = cursor.getLong(9),
                        uploadDate = if (cursor.isNull(10)) null else converters.offsetDateTimeFromTimestamp(cursor.getLong(10)),
                        shortFormContent = cursor.getInt(11) != 0,
                        upcomingStatus = if (cursor.isNull(12)) null else cursor.getInt(12) != 0,
                        contentCategory = cursor.getString(13)
                    )
                )
            }
        }
    }

    /** Hydrate only the bounded IDs requested by a selection-index window. */
    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT streams.*, history.stream_id, history.latestAccess, history.watchCount,
            COALESCE(state.progress_time, 0) AS progress_time
        FROM (
            SELECT stream_id, MAX(access_date) AS latestAccess, SUM(repeat_count) AS watchCount
            FROM stream_history
            WHERE profile_id = :profileId AND stream_id IN (:streamIds)
            GROUP BY stream_id
        ) AS history
        INNER JOIN streams ON streams.uid = history.stream_id
        LEFT JOIN stream_state AS state
            ON state.stream_id = streams.uid AND state.profile_id = :profileId
        """
    )
    abstract fun getStatisticsWindowForProfile(
        profileId: String,
        streamIds: List<Long>
    ): Single<List<StreamStatisticsEntry>>

    /** Queue construction needs only playback metadata, not visit aggregates or progress. */
    @Transaction
    @Query(
        """
        SELECT streams.uid AS streamId, streams.service_id AS serviceId, streams.url, streams.title,
            streams.stream_type AS streamType, streams.duration, streams.uploader,
            streams.uploader_url AS uploaderUrl, streams.thumbnail_url AS thumbnailUrl,
            streams.source_type AS sourceType, streams.mime_type AS mimeType,
            streams.local_media_id AS localMediaId, streams.local_album AS localAlbum,
            streams.local_folder AS localFolder, streams.is_short_form_content AS shortFormContent
        FROM streams
        WHERE streams.uid IN (:streamIds) AND EXISTS (
            SELECT 1 FROM stream_history
            WHERE stream_history.stream_id = streams.uid AND stream_history.profile_id = :profileId
        )
        """
    )
    abstract fun getQueueWindowForProfile(
        profileId: String,
        streamIds: List<Long>
    ): Single<List<HistoryQueueRow>>

    /** Recent local-only history for explicit library ordering, with no thumbnails or provider objects. */
    @Query(
        """
        SELECT streams.url, streams.uploader AS artist, streams.local_album AS album,
            streams.stream_type AS streamType, MAX(stream_history.access_date) AS latestAccessMillis,
            SUM(stream_history.repeat_count) AS watchCount
        FROM streams
        INNER JOIN stream_history ON streams.uid = stream_history.stream_id
        WHERE stream_history.profile_id = :profileId AND streams.source_type = 'LOCAL'
        GROUP BY streams.uid
        ORDER BY latestAccessMillis DESC, streams.uid ASC
        LIMIT 200
        """
    )
    abstract fun getRecentLocalMediaAffinity(profileId: String): List<LocalMediaAffinityRow>

    /** Deliberately do not distinctUntilChanged: equal results still invalidate a page. */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM stream_history
            INNER JOIN streams ON streams.uid = stream_history.stream_id
            LEFT JOIN stream_state AS state
                ON state.stream_id = streams.uid AND state.profile_id = :profileId
            WHERE stream_history.profile_id = :profileId
        )
        """
    )
    abstract fun observeStatisticsPageChanges(profileId: String): Flowable<Boolean>

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM stream_history
            WHERE stream_id = :streamId AND access_date = :date
        )
        """
    )
    abstract fun hasTakeoutEvent(streamId: Long, date: OffsetDateTime): Boolean

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM stream_history
            WHERE profile_id = :profileId
            AND stream_id = :streamId
            AND access_date = :date
        )
        """
    )
    abstract fun hasTakeoutEventForProfile(
        profileId: String,
        streamId: Long,
        date: OffsetDateTime
    ): Boolean
}
