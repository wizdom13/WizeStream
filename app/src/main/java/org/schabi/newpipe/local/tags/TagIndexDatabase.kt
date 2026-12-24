/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery

/** Rebuildable observations only. Favorites, follows and user presets must not live here. */
@Entity(
    tableName = "tag_observations",
    primaryKeys = ["profileId", "serviceKey", "instanceKey", "tagKey", "contentKey"],
    indices = [
        Index(value = ["profileId", "lastSeen"]),
        Index(value = ["profileId", "serviceKey", "instanceKey", "tagKey"]),
        Index(value = ["profileId", "serviceKey", "instanceKey", "contentKey"])
    ]
)
data class TagObservation(
    val profileId: String,
    val serviceKey: String,
    val instanceKey: String,
    val tagKey: String,
    val contentKey: String,
    val label: String,
    val title: String,
    val contentUrl: String,
    val tagLanguage: String?,
    val contentLanguage: String?,
    val catalogCountry: String?,
    val contentCountry: String?,
    val category: String?,
    val publicationMillis: Long?,
    val firstSeen: Long,
    val lastSeen: Long,
    val contentType: String? = null,
    val durationSeconds: Long? = null
)

data class CollectedTag(
    val tagKey: String,
    val label: String,
    val occurrences: Long,
    val firstSeen: Long,
    val lastSeen: Long
)

internal data class VideoTag(val contentUrl: String, val tagKey: String, val label: String)

@Dao
abstract class TagObservationDao {
    @Query(
        """
        SELECT contentUrl, tagKey, label FROM tag_observations
        WHERE profileId = :profile AND serviceKey = :service AND instanceKey = :instance
        AND contentKey IN (:videos) AND lastSeen >= :cutoff
        ORDER BY lastSeen DESC, tagKey
        """
    )
    internal abstract fun videoTags(profile: String, service: String, instance: String, videos: List<String>, cutoff: Long): List<VideoTag>

    @Query("DELETE FROM tag_observations WHERE profileId = :profile AND serviceKey = :service AND instanceKey = :instance AND tagKey = :tag")
    abstract fun removeTag(profile: String, service: String, instance: String, tag: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun insert(rows: List<TagObservation>)

    @Query(
        """
        UPDATE tag_observations SET
          label = :label, title = :title, contentUrl = :url,
          tagLanguage = COALESCE(:tagLanguage, tagLanguage),
          contentLanguage = COALESCE(:contentLanguage, contentLanguage),
          catalogCountry = COALESCE(:catalogCountry, catalogCountry),
          contentCountry = COALESCE(:contentCountry, contentCountry),
          category = COALESCE(:category, category),
          publicationMillis = COALESCE(:publication, publicationMillis),
          contentType = COALESCE(:contentType, contentType),
          durationSeconds = COALESCE(:durationSeconds, durationSeconds),
          lastSeen = MAX(lastSeen, :seen)
        WHERE profileId = :profile AND serviceKey = :service AND instanceKey = :instance
          AND tagKey = :tag AND contentKey = :content
        """
    )
    abstract fun touch(
        profile: String,
        service: String,
        instance: String,
        tag: String,
        content: String,
        label: String,
        title: String,
        url: String,
        tagLanguage: String?,
        contentLanguage: String?,
        catalogCountry: String?,
        contentCountry: String?,
        category: String?,
        publication: Long?,
        seen: Long,
        contentType: String?,
        durationSeconds: Long?
    )

    @Query(
        """
        DELETE FROM tag_observations WHERE profileId = :profile AND lastSeen < :cutoff
        """
    )
    abstract fun expire(profile: String, cutoff: Long)

    @Query("SELECT COUNT(*) FROM tag_observations WHERE profileId = :profile")
    abstract fun observationCount(profile: String): Long

    @Query(
        """
        DELETE FROM tag_observations WHERE rowid IN (
          SELECT rowid FROM tag_observations WHERE profileId = :profile
          ORDER BY lastSeen ASC, rowid ASC LIMIT :excess
        )
        """
    )
    abstract fun trim(profile: String, excess: Long)

    @Query("DELETE FROM tag_observations WHERE profileId = :profile")
    abstract fun deleteProfile(profile: String)

    /** Cursor is the final normalized tag key, not a numeric OFFSET. */
    @Query(
        """
        SELECT tagKey, MIN(label) AS label, COUNT(*) AS occurrences,
          MIN(firstSeen) AS firstSeen, MAX(lastSeen) AS lastSeen
        FROM tag_observations
        WHERE profileId = :profile AND serviceKey = :service AND instanceKey = :instance
          AND (:after IS NULL OR tagKey > :after)
          AND instr(tagKey, :query) > 0
        GROUP BY tagKey ORDER BY tagKey ASC LIMIT :limit
        """
    )
    abstract fun readPage(
        profile: String,
        service: String,
        instance: String,
        query: String,
        after: String?,
        limit: Int
    ): List<CollectedTag>

    @RawQuery
    internal abstract fun filteredPage(query: SupportSQLiteQuery): List<CollectedTag>

    @RawQuery
    internal abstract fun facetValues(query: SupportSQLiteQuery): List<TagFacetValue>

    @RawQuery
    internal abstract fun contentPage(query: SupportSQLiteQuery): List<TagContentRow>

    @Transaction
    open fun observe(rows: List<TagObservation>, cutoff: Long, budget: Int) {
        require(rows.size <= 100 && budget in 1..MAX_OBSERVATIONS)
        if (rows.isEmpty()) return
        val profile = rows.first().profileId
        require(rows.all { it.profileId == profile })
        insert(rows)
        for (row in rows) {
            touch(
                row.profileId,
                row.serviceKey,
                row.instanceKey,
                row.tagKey,
                row.contentKey,
                row.label,
                row.title,
                row.contentUrl,
                row.tagLanguage,
                row.contentLanguage,
                row.catalogCountry,
                row.contentCountry,
                row.category,
                row.publicationMillis,
                row.lastSeen,
                row.contentType,
                row.durationSeconds
            )
        }
        expire(profile, cutoff)
        val excess = observationCount(profile) - budget
        if (excess > 0) trim(profile, excess)
    }

    companion object {
        const val MAX_OBSERVATIONS = 50_000
        const val PAGE_SIZE = 100
    }
}

/** Separate disposable, local-only Room database. Never import/export with profile backups. */
@Database(entities = [TagObservation::class], version = 2, exportSchema = false)
abstract class TagIndexDatabase : RoomDatabase() {
    abstract fun observations(): TagObservationDao

    companion object {
        private const val FILE_NAME = "collected-tags.db"
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tag_observations ADD COLUMN contentType TEXT")
                db.execSQL("ALTER TABLE tag_observations ADD COLUMN durationSeconds INTEGER")
            }
        }

        @Volatile private var instance: TagIndexDatabase? = null

        private fun path(context: Context) = context.applicationContext.noBackupFilesDir.resolve(FILE_NAME)

        @JvmStatic
        fun get(context: Context): TagIndexDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                TagIndexDatabase::class.java,
                path(context).absolutePath
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }

        /** Called by the existing retryable profile deletion flow on its worker. */
        @JvmStatic
        fun forgetProfile(context: Context, profileId: String) {
            if (instance != null || path(context).exists()) get(context).observations().deleteProfile(profileId)
        }
    }
}
