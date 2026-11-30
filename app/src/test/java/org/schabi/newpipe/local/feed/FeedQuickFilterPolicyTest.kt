/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
import java.time.OffsetDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.database.stream.StreamWithState
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ContentBlockingHelper
import org.schabi.newpipe.util.StreamFilterSelection
import org.schabi.newpipe.util.StreamListFilter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FeedQuickFilterPolicyTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val kidsPreferences get() = context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE)
    private val allCategories = setOf(StreamListFilter.VIDEOS, StreamListFilter.LIVE, StreamListFilter.SHORTS, StreamListFilter.UPCOMING)

    @Before
    fun setup() {
        preferences.edit().clear().commit()
        kidsPreferences.edit().clear().commit()
        KidsMode.lock()
    }

    @After
    fun cleanup() {
        preferences.edit().clear().commit()
        kidsPreferences.edit().clear().commit()
        KidsMode.lock()
    }

    @Test
    fun bypassAndReenableRestoreContentAndWatchSelectionsWithoutChangingFeedItems() {
        val state = FeedQuickFilterState(preferences, "profile", -1)
        val items = listOf(item(1), item(2, progress = 590_000), item(3, short = true), item(4, type = StreamType.LIVE_STREAM))
        val saved = "VIDEOS,UNWATCHED"
        assertEquals(listOf(1L), displayed(items, state, saved))
        state.toggleCollapsed()
        assertEquals(listOf(1L), displayed(items, state, saved))
        state.enabled = false
        assertEquals(listOf(1L, 2L, 3L, 4L), displayed(items, state, saved))
        state.enabled = true
        assertEquals(listOf(1L), displayed(items, state, saved))
        assertEquals(listOf(1L, 2L, 3L, 4L), items.map { it.stream.uid })
    }

    @Test
    fun downloadedRestrictionCanBeTemporarilyBypassedWithoutLosingIt() {
        val state = FeedQuickFilterState(preferences, "profile", 42)
        val items = listOf(item(783581))
        val saved = "VIDEOS,UNWATCHED,DOWNLOADED"
        assertTrue(displayed(items, state, saved).isEmpty())
        state.enabled = false
        assertEquals(listOf(783581L), displayed(items, state, saved))
        state.enabled = true
        assertEquals(StreamFilterSelection.parse(saved).encode(), state.selection(saved).encode())
        assertTrue(displayed(items, state, saved).isEmpty())
    }

    @Test
    fun bypassKeepsDefaultVisibilityMembershipDateBlockingAndKidsModeRestrictions() {
        val profile = ProfileManager.getActiveProfileId(context)
        kidsPreferences.edit().putStringSet("profiles", setOf(profile)).commit()
        assertTrue(KidsMode.requiresParentAccess(context))
        assertFalse(KidsMode.isSearchAllowed(context, 0))
        ContentBlockingHelper.blockChannel(context, "https://example.test/channel/blocked", "Blocked channel")
        val preferencesBefore = preferences.all
        val kidsBefore = kidsPreferences.all
        val state = FeedQuickFilterState(preferences, profile, -1)
        val cutoff = OffsetDateTime.parse("2026-11-01T00:00:00Z")
        val items = listOf(
            item(1),
            item(2, channel = "https://example.test/channel/blocked"),
            item(3, membersOnly = true),
            item(4, uploadDate = cutoff.minusDays(1)),
            item(5, progress = 590_000),
            item(6, progress = 120_000),
            item(7, short = true),
            item(8, type = StreamType.LIVE_STREAM),
            item(9, upcoming = true)
        )
        state.enabled = false
        val rules = ContentBlockingHelper.getRules(context, ContentBlockingHelper.Target.SUBSCRIPTIONS)
        val filter = FeedItemFilter(state.selection("LIVE,SHORTS,UPCOMING,WATCHED,DOWNLOADED"), setOf(StreamListFilter.VIDEOS), false, false, true, cutoff)
        assertEquals(listOf(1L), items.filter { filter.matches(it, rules) }.map { it.stream.uid })
        assertEquals(preferencesBefore, preferences.all)
        assertEquals(kidsBefore, kidsPreferences.all)
        assertTrue(KidsMode.requiresParentAccess(context))
        assertFalse(KidsMode.isSearchAllowed(context, 0))
    }

    private fun displayed(items: List<StreamWithState>, state: FeedQuickFilterState, saved: String): List<Long> {
        val rules = ContentBlockingHelper.getRules(context, ContentBlockingHelper.Target.SUBSCRIPTIONS)
        val filter = FeedItemFilter(state.selection(saved), allCategories, true, true, false, null)
        return items.filter { filter.matches(it, rules) }.map { it.stream.uid }
    }

    private fun item(
        id: Long,
        type: StreamType = StreamType.VIDEO_STREAM,
        progress: Long? = null,
        short: Boolean = false,
        upcoming: Boolean = false,
        membersOnly: Boolean = false,
        uploadDate: OffsetDateTime? = null,
        channel: String = "https://example.test/channel/allowed"
    ) = StreamWithState(
        StreamEntity(
            uid = id,
            serviceId = 0,
            url = "https://example.test/feed-quick-filter/$id",
            title = "Video $id",
            streamType = type,
            duration = 600,
            uploader = "Channel",
            uploaderUrl = channel,
            isShortFormContent = short,
            upcomingStatus = upcoming,
            requiresMembership = membersOnly,
            uploadDate = uploadDate
        ),
        progress
    )
}
