/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.recommendations

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.schedulers.TestScheduler
import org.json.JSONObject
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
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.local.playlist.LocalLikeSource
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DownloadedWatchSessionTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE)
    private val profile get() = ProfileManager.getActiveProfileId(context)
    private val worker = TestScheduler()
    private val main = TestScheduler()
    private lateinit var tracker: RecommendationWatchTracker
    private lateinit var session: DownloadedWatchSession
    private var current: PlayQueueItem? = null
    private var valid = true
    private var resolutions = 0
    private val source = LocalLikeSource(StreamEntity(serviceId = 1, url = "https://example.org/lesson", title = "Astronomy", streamType = StreamType.AUDIO_STREAM, duration = 60, uploader = "Teacher"))

    @Before
    fun setUp() {
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        preferences.edit().clear().commit()
        LocalRecommendations.configure(context, mapOf("enabled" to true), "")
        tracker = RecommendationWatchTracker(context)
        session = DownloadedWatchSession(context, tracker, { it === current }, { _, _ ->
            resolutions++
            source.takeIf { valid }
        }, worker, main)
    }

    @After
    fun tearDown() {
        session.clear()
        tracker.close()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
    }

    @Test
    fun metadataRepeatsAndDecoderResumeDoNotDuplicateInitialLearningButActualPlaysAccumulateTime() {
        val item = item()
        current = item
        session.start(item)
        session.start(item)
        finishResolution()
        assertEquals(1, resolutions)
        assertEquals(1.0, weight(), 0.0)
        session.start(item)
        finishResolution()
        assertEquals(1, resolutions)
        assertEquals(1.0, weight(), 0.0)

        session.suspend()
        session.start(item)
        finishResolution()
        assertEquals(2, resolutions)
        assertEquals(1.0, weight(), 0.0)
        tracker.update(true)
        repeat(3) {
            SystemClock.sleep(5000)
            tracker.update(true)
        }
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        val watched = weight()
        assertTrue(watched > 1.0)
        tracker.update(false)
        repeat(3) {
            SystemClock.sleep(5000)
            tracker.update(false)
        }
        assertEquals(watched, weight(), 0.0)

        current = item()
        session.start(requireNotNull(current))
        finishResolution()
        assertTrue(weight() > watched)
        assertFalse(model().getJSONObject("weights").has("0:astronomy"))
    }

    @Test
    fun replacedOrUnverifiedFilesAndLateResultsNeverTeachTheWrongSelection() {
        valid = false
        current = item()
        session.start(requireNotNull(current))
        finishResolution()
        assertFalse(preferences.contains("$profile:model"))

        valid = true
        current = item()
        session.start(requireNotNull(current))
        worker.triggerActions()
        current = item("other")
        main.triggerActions()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(preferences.contains("$profile:model"))
    }

    @Test
    fun resetDuringResolutionRejectsTheInitialEventAndCloseCancelsQueuedWork() {
        current = item()
        session.start(requireNotNull(current))
        worker.triggerActions()
        LocalRecommendations.reset(context)
        main.triggerActions()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(preferences.contains("$profile:model"))

        tracker.update(true)
        repeat(2) {
            SystemClock.sleep(5000)
            tracker.update(true)
        }
        // Reset must discard the ten seconds accumulated before it; only fresh time may learn.
        LocalRecommendations.reset(context)
        tracker.update(true)
        repeat(2) {
            SystemClock.sleep(5000)
            tracker.update(true)
        }
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(preferences.contains("$profile:model"))
        SystemClock.sleep(5000)
        tracker.update(true)
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertEquals(0.5, weight(), 0.0)

        LocalRecommendations.reset(context)
        current = item("next")
        session.start(requireNotNull(current))
        session.clear()
        finishResolution()
        assertEquals(1, resolutions)
        assertFalse(preferences.contains("$profile:model"))
    }

    @Test
    fun pausingAndResumingLearningRetiresAnUnresolvedDownloadedWatch() {
        current = item()
        session.start(requireNotNull(current))
        worker.triggerActions()
        LocalRecommendations.configure(context, mapOf("paused" to true), "")
        LocalRecommendations.configure(context, mapOf("paused" to false), "")
        main.triggerActions()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(preferences.contains("$profile:model"))

        // Fresh active playback may still contribute after learning resumes.
        tracker.update(true)
        repeat(3) {
            SystemClock.sleep(5000)
            tracker.update(true)
        }
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertEquals(0.5, weight(), 0.0)
    }

    @Test
    fun disablingAndEnablingLearningRetiresAnUnresolvedDownloadedWatch() {
        current = item()
        session.start(requireNotNull(current))
        worker.triggerActions()
        LocalRecommendations.configure(context, mapOf("enabled" to false), "")
        LocalRecommendations.configure(context, mapOf("enabled" to true), "")
        main.triggerActions()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(preferences.contains("$profile:model"))
    }

    @Test
    fun aPrivateTransitionPermanentlyRetiresUnresolvedDownloadedPlaybackLearning() {
        current = item()
        session.start(requireNotNull(current))
        worker.triggerActions()
        IncognitoMode.setEnabled(context, true)
        IncognitoMode.setEnabled(context, false)
        main.triggerActions()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(preferences.contains("$profile:model"))

        session.suspend()
        session.start(requireNotNull(current))
        finishResolution()
        tracker.update(true)
        repeat(3) {
            SystemClock.sleep(5000)
            tracker.update(true)
        }
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(preferences.contains("$profile:model"))

        current = item("fresh")
        session.start(requireNotNull(current))
        finishResolution()
        assertEquals(1.0, weight(), 0.0)
    }

    @Test
    fun unchangedLearningSettingsDoNotRetireAnUnresolvedDownloadedWatch() {
        current = item()
        session.start(requireNotNull(current))
        worker.triggerActions()
        LocalRecommendations.configure(context, mapOf("enabled" to true, "paused" to false, "shorts" to true), "")
        main.triggerActions()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertEquals(1.0, weight(), 0.0)
    }

    @Test
    fun onlineQueueUsingDownloadedMediaKeepsOneInitialSignalAcrossMetadataAndEngineResumes() {
        val item = requireNotNull(SinglePlayQueue(source.info()).item)
        assertFalse(item.isLocalMedia)
        current = item
        session.start(item, source)
        session.start(item, source)
        finishResolution()
        assertEquals(0, resolutions)
        assertEquals(1.0, weight(), 0.0)
        session.suspend()
        session.start(item, source)
        finishResolution()
        assertEquals(1.0, weight(), 0.0)
        tracker.update(true)
        repeat(3) {
            SystemClock.sleep(5000)
            tracker.update(true)
        }
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertTrue("Fresh active time contributes without another initial signal", weight() > 1.0 && weight() < 2.0)
    }

    @Test
    fun switchingProfilesWhileResolvingDoesNotLearnForEitherProfile() {
        val previous = profile
        current = item()
        session.start(requireNotNull(current))
        worker.triggerActions()
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        assertTrue(ProfileManager.setActiveProfile(context, other.id))
        LocalRecommendations.configure(context, mapOf("enabled" to true), "")
        main.triggerActions()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(preferences.contains("$previous:model"))
        assertFalse(preferences.contains("${other.id}:model"))
    }

    private fun finishResolution() {
        worker.triggerActions()
        main.triggerActions()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
    }

    private fun item(name: String = "audio") = PlayQueueItem.localMedia(name, "file:///test/$name.m4a", 60, "Local tag", null, null, "audio/mp4", -1, false, null)
    private fun model() = JSONObject(preferences.getString("$profile:model", "{}").orEmpty())
    private fun weight(): Double = model().getJSONObject("weights").getDouble("1:astronomy")
}
