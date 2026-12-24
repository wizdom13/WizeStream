// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.recommendations

import android.app.Application
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.local.tags.TagCollector
import org.schabi.newpipe.local.tags.TagIndexDatabase
import org.schabi.newpipe.local.tags.VideoTag
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class YoutubeTagTasteTest {
    private val app = RuntimeEnvironment.getApplication()
    private val profile = ProfileManager.getActiveProfileId(app)
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val phrase = "Backstreet Boys"

    private fun url(id: String) = "https://www.youtube.com/watch?v=$id"

    private fun video(id: String, channel: String, title: String) = StreamInfoItem(0, url(id), title, StreamType.VIDEO_STREAM).apply {
        uploaderName = channel
        uploaderUrl = "https://www.youtube.com/@$channel"
    }

    private fun details(id: String) = StreamInfo(0, id, url(id), "Interview").apply {
        uploaderName = "Music"
        uploaderUrl = "https://www.youtube.com/@Music"
        duration = 120
        streamType = StreamType.VIDEO_STREAM
        privacy = StreamExtractor.Privacy.PUBLIC
        ageLimit = StreamExtractor.NO_AGE_LIMIT
        tags = listOf(phrase, "backstreet boys")
    }

    @Test
    fun onlyEligiblePlaybackAddsTagWeightsAndCompletionIncreasesThem() {
        LocalRecommendations.configure(app, mapOf("enabled" to true), "")
        val clip = details("abcdefghijk")
        val weights = mutableMapOf<String, YoutubeTagTaste.Signal>()
        fun play(seconds: Long) = YoutubeTagTaste.learn(app, clip, seconds, 1.0, weights)
        play(30)
        assertTrue(weights.isEmpty())
        assertTrue(TagCollector.setEnabled(app, profile, true))
        play(0)
        prefs.edit().putBoolean(IncognitoMode.KEY, true).commit()
        play(30)
        prefs.edit().putBoolean(IncognitoMode.KEY, false).putBoolean(app.getString(R.string.enable_watch_history_key), false).commit()
        play(30)
        prefs.edit().putBoolean(app.getString(R.string.enable_watch_history_key), true).commit()
        clip.privacy = StreamExtractor.Privacy.PRIVATE
        play(30)
        assertTrue(weights.isEmpty())
        clip.privacy = StreamExtractor.Privacy.PUBLIC
        play(30)
        val first = weights.getValue(clip.url).points
        play(30)
        assertEquals(first * 2, weights.getValue(clip.url).points, 0.001)
        weights.clear()
        clip.duration = 30
        play(30)
        assertTrue(weights.getValue(clip.url).points > first)
        repeat(20) { play(60) }
        assertEquals(8.0, weights.getValue(clip.url).points, 0.001)
    }

    @Test
    fun recentLikesAndWholePhrasesOutrankStaleTerms() {
        val recent = YoutubeTagTaste.Signal(1.0, 30)
        assertEquals(0.5, recent.weight(44), 0.001)
        val scores = YoutubeTagTaste.score(
            listOf(VideoTag("one", "backstreet boys", phrase), VideoTag("two", "other", "Other")),
            mapOf("one" to recent, "two" to YoutubeTagTaste.Signal(2.5, 16)),
            setOf("0:one"),
            listOf(video("a", "Band", "Backstreet Boys!"), video("b", "Band", "Backstreet Boysclub")),
            30
        )
        assertEquals(listOf(phrase, "Other"), scores.interests)
        assertEquals(setOf("backstreet boys"), scores.byUrl[url("a")])
        assertFalse(url("b") in scores.boosts)
    }

    @Test
    fun watchedAndCandidateTagsComeFromTheLiveProfileIndex() = runBlocking(Dispatchers.IO) {
        LocalRecommendations.configure(app, mapOf("enabled" to true), "")
        assertTrue(TagCollector.setEnabled(app, profile, true))
        val watched = details("abcdefghijk")
        val matching = details("mnopqrstuvw")
        for (info in listOf(watched, matching)) {
            TagCollector.remember(app, requireNotNull(TagCollector.capture(app, 0)), info)
        }
        val sameTag = video(matching.id, "Music", "Unrelated title")
        val sameChannel = video("12345678901", "Music", "Concert")
        val other = video("22345678901", "New", "Backstreet Boys interview")
        val unrelated = video("32345678901", "New", "Interview")
        LocalRecommendations.observe(app, listOf(unrelated, other, sameChannel, sameTag))
        fun feed() = LocalRecommendations.feedSnapshot(app, 0)
        assertFalse(phrase in feed().interests)
        LocalRecommendations.watched(app, watched, 30)
        val snapshot = feed()
        assertEquals(phrase, snapshot.interests.first())
        assertEquals(listOf(sameTag, sameChannel, other, unrelated).map { it.url }, snapshot.items.map { it.url })
        assertEquals(setOf("backstreet boys"), snapshot.tagMatches[sameTag.url])
        assertEquals(snapshot.interests, LocalRecommendations.tasteSummary(app).interests)
        assertFalse(phrase in LocalRecommendations.feedSnapshot(app, 1).interests)
        assertTrue(TagCollector.setEnabled(app, profile, false))
        assertFalse(phrase in feed().interests)
        assertTrue(TagCollector.setEnabled(app, profile, true))
        LocalRecommendations.removeInterests(app, profile, setOf(phrase))
        assertFalse(phrase in feed().interests)
        LocalRecommendations.reset(app)
        LocalRecommendations.watched(app, watched, 30)
        assertTrue(phrase in feed().interests)
        TagIndexDatabase.forgetProfile(app, profile)
        assertFalse(phrase in feed().interests)
    }
}
