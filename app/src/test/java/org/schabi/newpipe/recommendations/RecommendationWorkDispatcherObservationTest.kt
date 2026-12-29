/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.recommendations

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecommendationWorkDispatcherObservationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun largeExtractorListIsNotMaterializedBeforeSelectingTheBoundedPrefix() {
        var reads = 0
        val item = StreamInfoItem(0, "https://example.org/large", "Large list item", StreamType.VIDEO_STREAM)
        val items = object : AbstractList<InfoItem>() {
            override val size: Int = 100_000
            override fun get(index: Int): InfoItem {
                check(index < 200) { "Observation read beyond the bounded prefix" }
                reads++
                return item
            }
        }

        val selected = RecommendationWorkDispatcher.selectObservations(items)

        assertEquals(200, selected.size)
        assertEquals(200, reads)
        assertTrue(selected.all { it === item })
    }

    @Test
    fun aCapturedLearningTokenCannotBecomePublicAgainAfterIncognito() {
        LocalRecommendations.configure(context, mapOf("enabled" to true), "")
        val owner = ProfileManager.getActiveProfileId(context)
        val oldToken = requireNotNull(RecommendationWorkDispatcher.captureLearningToken(context, owner))
        val info = StreamInfo(0, "fixture", "https://example.org/private", "Private interest").apply {
            streamType = StreamType.VIDEO_STREAM
            duration = 120
            uploaderName = "Channel"
        }
        IncognitoMode.setEnabled(context, true)
        IncognitoMode.setEnabled(context, false)
        RecommendationWorkDispatcher.watched(context, info, 30L, oldToken)
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE).contains("$owner:model"))
        val fresh = requireNotNull(RecommendationWorkDispatcher.captureLearningToken(context, owner))
        RecommendationWorkDispatcher.watched(context, info, 30L, fresh)
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertTrue(context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE).contains("$owner:model"))
    }

    @Test
    fun privateAndDelayedLearningLeaveTheExistingModelIntact() {
        LocalRecommendations.configure(context, mapOf("enabled" to true), "")
        val owner = ProfileManager.getActiveProfileId(context)
        val preferences = context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE)
        fun info(id: String) = StreamInfo(0, id, "https://example.org/$id", id).apply {
            streamType = StreamType.VIDEO_STREAM
            duration = 120
            uploaderName = id
        }
        val token = requireNotNull(RecommendationWorkDispatcher.captureLearningToken(context, owner))
        RecommendationWorkDispatcher.watched(context, info("public"), 45L, token)
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        val before = requireNotNull(preferences.all["$owner:model"])
        try {
            IncognitoMode.setEnabled(context, true)
            assertTrue(RecommendationWorkDispatcher.captureLearningToken(context, owner) == null)
            RecommendationWorkDispatcher.watched(context, info("private"), 45L, owner)
            IncognitoMode.setEnabled(context, false)
            RecommendationWorkDispatcher.watched(context, info("late"), 45L, token)
            assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
            assertEquals(before, preferences.all["$owner:model"])
        } finally {
            IncognitoMode.setEnabled(context, false)
        }
    }

    @Test
    fun relatedVideoObservationEventuallyAppearsInLocalRecommendations() {
        LocalRecommendations.configure(context, mapOf("enabled" to true), "")
        val related = StreamInfoItem(
            0,
            "https://example.org/async-related",
            "Async related video",
            StreamType.VIDEO_STREAM
        ).apply {
            uploaderName = "Test channel"
            duration = 120
        }

        RecommendationWorkDispatcher.observe(context, listOf(related))

        // A scheduled worker batches observations for 100 ms; wait for the actual model update,
        // rather than assuming a synchronous SharedPreferences write on the caller thread.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        var observed = false
        while (System.nanoTime() < deadline) {
            observed = LocalRecommendations.feed(context, 0).any { it.url == related.url }
            if (observed) break
            Thread.sleep(20)
        }
        assertTrue("Related item should be persisted by the background worker", observed)
    }
}
