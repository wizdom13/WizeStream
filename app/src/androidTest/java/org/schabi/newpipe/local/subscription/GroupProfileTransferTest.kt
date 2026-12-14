/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.testUtil.TestDatabase

@RunWith(AndroidJUnit4::class)
class GroupProfileTransferTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var database: AppDatabase
    private lateinit var source: String
    private lateinit var target: String
    private lateinit var manager: SubscriptionManager
    private val groups get() = database.feedGroupDAO()
    private val subscriptions get() = database.subscriptionDAO()

    @Before
    fun setUp() {
        database = TestDatabase.createReplacingNewPipeDatabase()
        source = requireNotNull(ProfileManager.createProfile(context, "Source ${UUID.randomUUID().toString().take(8)}")).id
        target = requireNotNull(ProfileManager.createProfile(context, "Target ${UUID.randomUUID().toString().take(8)}")).id
        assertTrue(ProfileManager.setActiveProfile(context, source))
        manager = SubscriptionManager(context, source)
    }

    @After
    fun tearDown() {
        try {
            ProfileManager.setDefaultProfile(context, ProfileManager.DEFAULT_PROFILE_ID)
            if (::source.isInitialized) ProfileManager.deleteProfile(context, source)
            if (::target.isInitialized) ProfileManager.deleteProfile(context, target)
        } finally {
            if (::database.isInitialized) TestDatabase.closeReplacingNewPipeDatabase(database)
        }
    }

    @Test
    fun unsubscribeRemovesOnlyExclusiveSubscriptionsInSelectedProfile() {
        val sourceChannel = channel(source, "shared")
        val sourceGroup = group(source, "Music", sourceChannel)
        val exclusive = channel(target, "exclusive")
        val shared = channel(target, "shared")
        val unrelated = channel(target, "unrelated")
        val targetGroup = group(target, "Music", exclusive, shared)
        val otherGroup = group(target, "Other", shared)
        val plan = manager.previewGroupTransfer(sourceGroup, target, false)

        assertEquals(setOf(exclusive), plan.exclusiveIds)
        manager.applyGroupTransfer(plan)

        assertNull(groups.getGroupDirectForProfile(target, targetGroup))
        assertNull(subscriptions.getSubscriptionForProfile(target, exclusive))
        assertNotNull(subscriptions.getSubscriptionForProfile(target, shared))
        assertNotNull(subscriptions.getSubscriptionForProfile(target, unrelated))
        assertEquals(listOf(shared), groups.getSubscriptionIdsForDirectForProfile(target, otherGroup))
        assertNotNull(groups.getGroupDirectForProfile(source, sourceGroup))
        assertNotNull(subscriptions.getSubscriptionForProfile(source, sourceChannel))
    }

    @Test
    fun moveMergesDestinationAndKeepsSharedSourceSubscriptions() {
        val shared = channel(source, "shared")
        val exclusive = channel(source, "exclusive")
        val sourceGroup = group(source, "Music", shared, exclusive)
        val otherGroup = group(source, "Other", shared)
        val existing = channel(target, "shared", muted = true)
        val unrelated = channel(target, "unrelated")
        val targetGroup = group(target, "Music", existing, unrelated)
        val plan = manager.previewGroupTransfer(sourceGroup, target, true)

        assertEquals(setOf(exclusive), plan.newSubscriptionIds)
        assertEquals(setOf(exclusive), plan.exclusiveIds)
        manager.applyGroupTransfer(plan)

        assertNull(groups.getGroupDirectForProfile(source, sourceGroup))
        assertNull(subscriptions.getSubscriptionForProfile(source, exclusive))
        assertEquals(listOf(shared), groups.getSubscriptionIdsForDirectForProfile(source, otherGroup))
        val copied = subscriptions.getSubscriptionDirectForProfile(target, 0, "https://example.com/exclusive")
        assertNotNull(copied)
        assertEquals(
            setOf(existing, unrelated, requireNotNull(copied).uid),
            groups.getSubscriptionIdsForDirectForProfile(target, targetGroup).toSet()
        )
        assertTrue(requireNotNull(subscriptions.getSubscriptionForProfile(target, existing)).feedMuted)
    }

    @Test
    fun changedMembershipRejectsMoveWithoutCopyingOrRemovingAnything() {
        val first = channel(source, "first")
        val sourceGroup = group(source, "Music", first)
        val plan = manager.previewGroupTransfer(sourceGroup, target, true)
        val second = channel(source, "second")
        groups.updateSubscriptionsForGroupForProfile(source, sourceGroup, listOf(first, second))

        assertThrows(GroupProfileTransfer.Rejected::class.java) { manager.applyGroupTransfer(plan) }
        assertTrue(groups.getAllDirectForProfile(target).isEmpty())
        assertTrue(subscriptions.getAllDirectForProfile(target).isEmpty())
        assertEquals(
            setOf(first, second),
            groups.getSubscriptionIdsForDirectForProfile(source, sourceGroup).toSet()
        )
    }

    @Test
    fun duplicateTargetGroupAndForeignSourceAreRejected() {
        val sourceGroup = group(source, "Music", channel(source, "first"))
        val targetGroup = group(target, "Music", channel(target, "first"))
        group(target, "Music", channel(target, "second"))

        assertThrows(GroupProfileTransfer.Rejected::class.java) { manager.previewGroupTransfer(sourceGroup, target, false) }
        assertThrows(GroupProfileTransfer.Rejected::class.java) { manager.previewGroupTransfer(sourceGroup, target, true) }
        assertThrows(GroupProfileTransfer.Rejected::class.java) { manager.previewGroupTransfer(targetGroup, source, false) }
        assertEquals(2, groups.getAllDirectForProfile(target).size)
    }

    @Test
    fun deletedTargetCannotBeRecreatedByConfirmedMove() {
        val sourceGroup = group(source, "Music", channel(source, "first"))
        val plan = manager.previewGroupTransfer(sourceGroup, target, true)
        assertTrue(ProfileManager.deleteProfile(context, target))

        assertThrows(GroupProfileTransfer.Rejected::class.java) { manager.applyGroupTransfer(plan) }
        assertNotNull(groups.getGroupDirectForProfile(source, sourceGroup))
        assertTrue(groups.getAllDirectForProfile(target).isEmpty())
    }

    @Test
    fun activeProfileChangeInvalidatesConfirmedRemoval() {
        val sourceGroup = group(source, "Music", channel(source, "first"))
        val plan = manager.previewGroupTransfer(sourceGroup, source, false)
        assertTrue(ProfileManager.setActiveProfile(context, target))

        assertThrows(GroupProfileTransfer.Rejected::class.java) { manager.applyGroupTransfer(plan) }
        assertNotNull(groups.getGroupDirectForProfile(source, sourceGroup))
    }

    @Test
    fun moveToNewGroupCopiesNameIconAndMemberships() {
        val channel = channel(source, "first")
        val sourceGroup = group(source, "Music", channel)
        val plan = manager.previewGroupTransfer(sourceGroup, target, true)
        manager.applyGroupTransfer(plan)

        val destination = groups.getAllDirectForProfile(target).single()
        assertEquals("Music", destination.name)
        assertEquals(FeedGroupIcon.MUSIC, destination.icon)
        val copied = subscriptions.getAllDirectForProfile(target).single()
        assertEquals("https://example.com/first", copied.url)
        assertEquals(listOf(copied.uid), groups.getSubscriptionIdsForDirectForProfile(target, destination.uid))
        assertNull(groups.getGroupDirectForProfile(source, sourceGroup))
        assertNull(subscriptions.getSubscriptionForProfile(source, channel))
    }

    @Test
    fun deletionFailureRollsBackDestinationGroupAndSubscriptions() {
        val first = channel(source, "first")
        val sourceGroup = group(source, "Music", first)
        val plan = manager.previewGroupTransfer(sourceGroup, target, true)
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_group_delete BEFORE DELETE ON feed_group " +
                "BEGIN SELECT RAISE(ABORT, 'test rollback'); END"
        )

        assertThrows(RuntimeException::class.java) { manager.applyGroupTransfer(plan) }
        assertTrue(groups.getAllDirectForProfile(target).isEmpty())
        assertTrue(subscriptions.getAllDirectForProfile(target).isEmpty())
        assertNotNull(groups.getGroupDirectForProfile(source, sourceGroup))
        assertNotNull(subscriptions.getSubscriptionForProfile(source, first))
    }

    @Test
    fun missingTargetAndChangedExclusiveMembershipAreRejected() {
        val first = channel(source, "first")
        val sourceGroup = group(source, "Music", first)
        assertThrows(GroupProfileTransfer.Rejected::class.java) { manager.previewGroupTransfer(sourceGroup, target, false) }
        val plan = manager.previewGroupTransfer(sourceGroup, source, false)
        val other = group(source, "Other", first)

        assertThrows(GroupProfileTransfer.Rejected::class.java) { manager.applyGroupTransfer(plan) }
        assertNotNull(groups.getGroupDirectForProfile(source, sourceGroup))
        assertEquals(listOf(first), groups.getSubscriptionIdsForDirectForProfile(source, other))
        assertNotNull(subscriptions.getSubscriptionForProfile(source, first))
    }

    @Test
    fun copyAndMoveRetainPlaylistMembershipsAndDestinationBookmarks() {
        val sourceGroup = group(source, "Music")
        val first = bookmark(source, "first")
        val second = bookmark(source, "second")
        assertTrue(groups.updateRemotePlaylistsForGroupForProfile(source, sourceGroup, listOf(first, second)))
        val targetGroup = group(target, "Music")
        val existing = bookmark(target, "first", "Destination title")
        val unrelated = bookmark(target, "unrelated")
        assertTrue(groups.updateRemotePlaylistsForGroupForProfile(target, targetGroup, listOf(existing, unrelated)))

        assertEquals(targetGroup, manager.copyGroupToProfile(sourceGroup, target))
        val playlists = database.playlistRemoteDAO()
        val copied = requireNotNull(playlists.getPlaylistIdForProfile(target, 0L, "https://example.com/second"))
        assertEquals(
            setOf(existing, unrelated, copied),
            groups.getRemotePlaylistIdsForGroupForProfile(target, targetGroup).toSet()
        )
        assertEquals("Destination title", playlists.getAllDirectForProfile(target).first { it.uid == existing }.orderingName)
        assertEquals(setOf(first, second), groups.getRemotePlaylistIdsForGroupForProfile(source, sourceGroup).toSet())

        manager.applyGroupTransfer(manager.previewGroupTransfer(sourceGroup, target, true))
        assertNull(groups.getGroupDirectForProfile(source, sourceGroup))
        assertEquals(setOf(first, second), playlists.getAllDirectForProfile(source).map { it.uid }.toSet())
        assertEquals(
            setOf(existing, unrelated, copied),
            groups.getRemotePlaylistIdsForGroupForProfile(target, targetGroup).toSet()
        )
    }

    @Test
    fun playlistMembershipChangeInvalidatesConfirmedMove() {
        val sourceGroup = group(source, "Music")
        val plan = manager.previewGroupTransfer(sourceGroup, target, true)
        val added = bookmark(source, "added")
        assertTrue(groups.updateRemotePlaylistsForGroupForProfile(source, sourceGroup, listOf(added)))

        assertThrows(GroupProfileTransfer.Rejected::class.java) { manager.applyGroupTransfer(plan) }
        assertNotNull(groups.getGroupDirectForProfile(source, sourceGroup))
        assertEquals(listOf(added), groups.getRemotePlaylistIdsForGroupForProfile(source, sourceGroup))
        assertTrue(groups.getAllDirectForProfile(target).isEmpty())
        assertTrue(database.playlistRemoteDAO().getAllDirectForProfile(target).isEmpty())
    }

    @Test
    fun transferConfirmationCountsPlaylistsWithoutPromisingBookmarkDeletion() {
        val sourceGroup = group(source, "Music")
        val targetGroup = group(target, "Music")
        assertNull(manager.previewGroupTransfer(sourceGroup, target, true).playlistConfirmation(context))

        val first = bookmark(source, "first")
        val second = bookmark(source, "second")
        val existing = bookmark(target, "first")
        assertTrue(groups.updateRemotePlaylistsForGroupForProfile(source, sourceGroup, listOf(first, second)))
        assertTrue(groups.updateRemotePlaylistsForGroupForProfile(target, targetGroup, listOf(existing)))

        val move = manager.previewGroupTransfer(sourceGroup, target, true)
        assertEquals(context.getString(R.string.group_move_playlist_memberships_confirm, 2), move.playlistConfirmation(context))
        val removal = manager.previewGroupTransfer(sourceGroup, target, false)
        assertEquals(context.getString(R.string.group_remove_playlist_memberships_confirm, 1), removal.playlistConfirmation(context))
        manager.applyGroupTransfer(removal)
        assertNull(groups.getGroupDirectForProfile(target, targetGroup))
        assertEquals(listOf(existing), database.playlistRemoteDAO().getAllDirectForProfile(target).map { it.uid })
        assertEquals(setOf(first, second), groups.getRemotePlaylistIdsForGroupForProfile(source, sourceGroup).toSet())
    }

    private fun bookmark(profileId: String, name: String, title: String = name): Long = database.playlistRemoteDAO().insert(
        PlaylistRemoteEntity(
            serviceId = 0,
            orderingName = title,
            url = "https://example.com/$name",
            thumbnailUrl = null,
            uploader = null,
            streamCount = 1,
            profileId = profileId
        )
    )

    private fun channel(profileId: String, name: String, muted: Boolean = false): Long = subscriptions.insert(
        SubscriptionEntity(serviceId = 0, url = "https://example.com/$name", name = name, profileId = profileId, feedMuted = muted)
    )

    private fun group(profileId: String, name: String, vararg members: Long): Long = groups.insert(
        FeedGroupEntity(0, name, FeedGroupIcon.MUSIC, profileId = profileId)
    ).also { groups.updateSubscriptionsForGroupForProfile(profileId, it, members.toList()) }
}
