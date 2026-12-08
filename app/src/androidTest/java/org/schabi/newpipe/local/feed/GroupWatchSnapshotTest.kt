/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.libp2p.core.crypto.KeyType
import io.libp2p.core.crypto.generateKeyPair
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedEntity
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.subscription.FeedGroupIcon
import org.schabi.newpipe.sync.DeviceIdentity
import org.schabi.newpipe.sync.RoomHistorySyncStore

class GroupWatchSnapshotTest {
    private lateinit var db: AppDatabase
    private val profile = SubscriptionEntity.DEFAULT_PROFILE_ID
    private val other = "11111111-1111-1111-1111-111111111111"
    private val scope = FeedScope(0, SubscriptionEntity.YOUTUBE_MODE_REGULAR)

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            AppDatabase::class.java
        ).build()
    }

    @After
    fun cleanup() {
        db.close()
    }

    private fun subscription(id: Long, owner: String = profile, mode: Int = 1) {
        db.subscriptionDAO().insert(
            SubscriptionEntity(
                uid = id,
                serviceId = 0,
                url = "https://example.test/channel/$id",
                profileId = owner,
                youtubeModeMask = mode
            )
        )
    }

    private fun stream(id: Long, duration: Long = 600, type: StreamType = StreamType.VIDEO_STREAM, upcoming: Boolean? = false) {
        db.streamDAO().insert(
            StreamEntity(
                uid = id,
                serviceId = 0,
                url = "https://example.test/watch/$id",
                title = "Video $id",
                streamType = type,
                duration = duration,
                uploader = "Channel",
                uploaderUrl = "",
                thumbnailUrl = "",
                upcomingStatus = upcoming
            )
        )
    }

    private fun group(owner: String, members: List<Long>): Long {
        val id = db.feedGroupDAO().insert(
            FeedGroupEntity(0, "Fixture", FeedGroupIcon.WHATS_NEW, profileId = owner)
        )
        db.feedGroupDAO().updateSubscriptionsForGroupForProfile(owner, id, members)
        return id
    }

    private fun link(id: Long, subscription: Long, discovery: Long = 100, mode: Int = 1) {
        db.feedDAO().insert(FeedEntity(id, subscription, mode, discovery))
    }

    @Test
    fun capturesDistinctUnwatchedVideosOnlyInTheNamedProfileAndScope() {
        subscription(1)
        subscription(2)
        subscription(3, other)
        subscription(4, mode = SubscriptionEntity.YOUTUBE_MODE_MUSIC)
        subscription(5)
        val groupId = group(profile, listOf(1, 2, 4))
        val privateGroup = group(other, listOf(3))
        for (id in 1L..9L) {
            when (id) {
                3L -> stream(id, duration = -1)
                4L -> stream(id, type = StreamType.LIVE_STREAM)
                5L -> stream(id, upcoming = true)
                else -> stream(id)
            }
        }
        link(1, 1)
        link(1, 2)
        link(2, 1)
        link(3, 1)
        link(4, 1)
        link(5, 1)
        link(6, 3)
        link(7, 4, mode = SubscriptionEntity.YOUTUBE_MODE_MUSIC)
        link(8, 5)
        link(9, 1, discovery = 201)
        db.streamStateDAO().upsert(StreamStateEntity(2, 600_000, profile))
        db.streamHistoryDAO().insert(StreamHistoryEntity(2, OffsetDateTime.parse("2026-01-01T00:00:00Z"), 1, profile))
        db.streamStateDAO().upsert(StreamStateEntity(1, 600_000, other))
        db.streamHistoryDAO().insert(StreamHistoryEntity(1, OffsetDateTime.parse("2026-01-01T00:00:00Z"), 1, other))

        val snapshot = GroupWatchSnapshot.capture(db, profile, groupId, scope, 200)
        assertEquals(listOf(1L, 3L), snapshot.candidates.map { it.streamId })
        assertEquals(2, snapshot.count)
        assertEquals(1, snapshot.unresolvedCount)
        assertTrue(GroupWatchSnapshot.capture(db, profile, privateGroup, scope, 200).candidates.isEmpty())
    }

    @Test
    fun revalidationCannotAddLateDiscoveriesOrRemovedGroupMembers() {
        subscription(1)
        subscription(2)
        val groupId = group(profile, listOf(1, 2))
        for (id in 1L..4L) stream(id)
        link(1, 1)
        link(2, 1)
        link(3, 2)
        val snapshot = GroupWatchSnapshot.capture(db, profile, groupId, scope, 200)
        assertEquals(listOf(1L, 2L, 3L), snapshot.candidates.map { it.streamId })

        // Even a later insert with an old timestamp must not expand the frozen selection.
        link(4, 1, discovery = 100)
        db.feedGroupDAO().updateSubscriptionsForGroupForProfile(profile, groupId, listOf(1))
        db.streamStateDAO().upsert(StreamStateEntity(2, 600_000, profile))
        db.streamHistoryDAO().insert(StreamHistoryEntity(2, OffsetDateTime.parse("2026-01-01T00:00:00Z"), 1, profile))
        assertEquals(listOf(1L), snapshot.revalidate(db).map { it.streamId })
    }

    @Test
    fun confirmedSnapshotMarksAndUndoesOnlyItsOriginalVideoIds() {
        subscription(1)
        val groupId = group(profile, listOf(1))
        for (id in 1L..4L) stream(id, duration = if (id == 3L) -1 else 600)
        link(1, 1)
        link(2, 1)
        link(3, 1)
        val snapshot = GroupWatchSnapshot.capture(db, profile, groupId, scope, 200)
        assertEquals(2, snapshot.markableCount)
        assertEquals(1, snapshot.unresolvedCount)
        link(4, 1)
        val store = newStore()
        val writer = GroupWatchedWriter(db, store) { it == profile }
        val tokens = writer.mark(snapshot, 1000)
        assertEquals(listOf(1L, 2L), tokens.map { it.streamId })
        assertTrue(db.streamHistoryDAO().getAllDirectForProfile(profile).isEmpty())
        assertEquals(600_000L, db.streamStateDAO().getStateDirectForProfile(profile, 1)?.progressMillis)
        assertTrue(db.streamStateDAO().getStateDirectForProfile(profile, 3) == null)
        assertTrue(db.streamStateDAO().getStateDirectForProfile(profile, 4) == null)
        assertTrue(writer.undo(tokens, 2000))
        assertTrue(db.streamStateDAO().getAllDirectForProfile(profile).isEmpty())
    }

    @Test
    fun staleBatchUndoRollsBackEveryEarlierCompensation() {
        subscription(1)
        val groupId = group(profile, listOf(1))
        stream(1)
        stream(2)
        link(1, 1)
        link(2, 1)
        val store = newStore()
        val writer = GroupWatchedWriter(db, store) { it == profile }
        val snapshot = GroupWatchSnapshot.capture(db, profile, groupId, scope, 200)
        val tokens = writer.mark(snapshot, 1000)
        store.recordProgress(profile, 2, 20_000, 2000)
        db.streamStateDAO().upsert(StreamStateEntity(2, 20_000, profile))
        assertTrue(!writer.undo(tokens, 3000))
        assertEquals(600_000L, db.streamStateDAO().getStateDirectForProfile(profile, 1)?.progressMillis)
        assertEquals(20_000L, db.streamStateDAO().getStateDirectForProfile(profile, 2)?.progressMillis)
    }

    private fun newStore(): RoomHistorySyncStore {
        val key = generateKeyPair(KeyType.ED25519).first
        return RoomHistorySyncStore(db, DeviceIdentity(key).peerId.toBase58())
    }

    @Test
    fun snapshotIsNotLimitedToTheDisplayedPageAndRevalidationBatchesLargeGroups() {
        subscription(1)
        val groupId = group(profile, listOf(1))
        db.runInTransaction {
            for (id in 1L..501L) {
                stream(id)
                link(id, 1)
            }
        }
        val snapshot = GroupWatchSnapshot.capture(db, profile, groupId, scope, 200)
        assertEquals(501, snapshot.count)
        assertEquals((1L..501L).toList(), snapshot.revalidate(db).map { it.streamId })
    }
}
