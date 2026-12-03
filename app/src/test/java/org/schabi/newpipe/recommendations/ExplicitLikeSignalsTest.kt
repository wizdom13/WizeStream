/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.recommendations

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ExplicitLikeSignalsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE)
    private val profile get() = ProfileManager.getActiveProfileId(context)

    @Before
    fun setUp() {
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        preferences.edit().clear().commit()
        enable()
    }

    @After
    fun drainWorker() {
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
    }

    @Test
    fun originalContributionSurvivesMetadataChangesAndUnlikeReversesItOnce() {
        val original = info("original", "Astronomy orbit")
        LocalRecommendations.watched(context, original, 30)
        val passive = model().getJSONObject("weights").toString()
        LocalRecommendations.liked(context, original, true)
        val first = model().toString()
        val changed = info("original", "Renamed cooking").apply {
            uploaderName = "Different uploader"
            uploaderUrl = "https://example.org/channels/different"
        }
        LocalRecommendations.liked(context, changed, true)
        assertEquals(first, model().toString())
        LocalRecommendations.liked(context, changed, false)
        assertEquals(0, model().getJSONObject("likeWeights").length())
        assertEquals(0, model().getJSONObject("likeChannels").length())
        assertEquals(passive, model().getJSONObject("weights").toString())
        val removed = preferences.all.toMap()
        LocalRecommendations.liked(context, changed, false)
        assertEquals(removed, preferences.all)
    }

    @Test
    fun moreThanTwoHundredLikesRemainIdempotentAndReversibleWhileRankingStaysBounded() {
        repeat(205) { LocalRecommendations.liked(context, info("video$it", "Astronomy topic$it"), true) }
        assertEquals(200, model().getJSONArray("liked").length())
        assertTrue(model().getJSONObject("likeWeights").length() <= 200)
        assertEquals(820.0, model().getJSONObject("likeWeights").getDouble("0:astronomy"), 0.0)
        assertEquals(205, preferences.all.keys.count { it.startsWith("$profile:like_signal:") })
        LocalRecommendations.liked(context, info("video0", "Changed entirely"), true)
        assertEquals(820.0, model().getJSONObject("likeWeights").getDouble("0:astronomy"), 0.0)
        LocalRecommendations.liked(context, info("video0", "Changed entirely"), false)
        assertEquals(816.0, model().getJSONObject("likeWeights").getDouble("0:astronomy"), 0.0)
        assertEquals(612.0, model().getJSONObject("likeChannels").getDouble("0:https://example.org/channels/original"), 0.0)
        val removed = model().toString()
        LocalRecommendations.liked(context, info("video0", "Changed again"), false)
        assertEquals(removed, model().toString())
    }

    @Test
    fun resetRejectsCapturedWorkAndClearsOnlyTheCurrentProfilesSignals() {
        val firstProfile = profile
        val original = info("first", "Astronomy")
        LocalRecommendations.liked(context, original, true)
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        assertTrue(ProfileManager.setActiveProfile(context, other.id))
        enable()
        LocalRecommendations.liked(context, info("second", "Geology", service = 1), true)
        val otherModel = model().toString()
        assertTrue(ProfileManager.setActiveProfile(context, firstProfile))
        val token = RecommendationWorkDispatcher.captureLearningToken(context, firstProfile)
        assertNotNull(token)
        LocalRecommendations.reset(context)
        RecommendationWorkDispatcher.liked(context, original, true, token)
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(preferences.contains("$firstProfile:model"))
        assertFalse(preferences.all.keys.any { ExplicitLikeSignals.isStorageKey("$firstProfile:", it) })
        assertTrue(ProfileManager.setActiveProfile(context, other.id))
        assertEquals(otherModel, model().toString())
        LocalRecommendations.liked(context, original, true, firstProfile)
        assertEquals(otherModel, model().toString())
    }

    @Test
    fun pausedAndIncognitoTapsCannotTrainAfterThoseModesEnd() {
        enable(paused = true)
        val paused = RecommendationWorkDispatcher.captureLearningToken(context, profile)
        assertNull(paused)
        enable()
        RecommendationWorkDispatcher.liked(context, info("paused", "Private"), true, paused)
        IncognitoMode.setEnabled(context, true)
        val incognito = RecommendationWorkDispatcher.captureLearningToken(context, profile)
        assertNull(incognito)
        IncognitoMode.setEnabled(context, false)
        RecommendationWorkDispatcher.liked(context, info("incognito", "Private"), true, incognito)
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertFalse(preferences.contains("$profile:model"))
        assertFalse(preferences.all.keys.any { it.startsWith("$profile:like_signal:") })
    }

    @Test
    fun upgradingKeepsLegacyWeightsSeparateFromNewDurableContributions() {
        val old = info("legacy", "Astronomy")
        preferences.edit().putString(
            "$profile:model",
            JSONObject().put("likeWeights", JSONObject().put("0:astronomy", 4.0))
                .put("liked", JSONArray(listOf("0:${old.url}"))).toString()
        ).commit()
        val fresh = info("fresh", "Geology")
        LocalRecommendations.liked(context, fresh, true)
        assertEquals(4.0, model().getJSONObject("likeWeights").getDouble("0:astronomy"), 0.0)
        assertEquals(4.0, model().getJSONObject("likeWeights").getDouble("0:geology"), 0.0)
        LocalRecommendations.liked(context, old, false)
        assertFalse(model().getJSONObject("likeWeights").has("0:astronomy"))
        assertEquals(4.0, model().getJSONObject("likeWeights").getDouble("0:geology"), 0.0)
        LocalRecommendations.liked(context, fresh, false)
        assertEquals(0, model().getJSONObject("likeWeights").length())
    }

    private fun enable(paused: Boolean = false) = LocalRecommendations.configure(context, mapOf("enabled" to true, "paused" to paused), "")

    private fun model(): JSONObject = JSONObject(preferences.getString("$profile:model", "{}").orEmpty())

    private fun info(id: String, title: String, service: Int = 0) = StreamInfo(service, "https://example.org/$id", "https://example.org/$id", title).apply {
        streamType = StreamType.AUDIO_STREAM
        uploaderName = "Original uploader"
        uploaderUrl = "https://example.org/channels/original"
    }
}
