package org.schabi.newpipe.recommendations

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.preference.PreferenceManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlaybackTimeRegressionTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val id get() = ProfileManager.getActiveProfileId(ctx)
    private val storage get() = TastePlaybackTime.preferences(ctx)
    private val kids get() = ctx.getSharedPreferences(KidsMode.PREFERENCES, 0)
    private fun info() = mock(StreamInfo::class.java).also {
        `when`(it.serviceId).thenReturn(0)
        `when`(it.url).thenReturn("https://example.org/test")
        `when`(it.name).thenReturn("sample")
        `when`(it.uploaderName).thenReturn("next")
        `when`(it.streamType).thenReturn(StreamType.VIDEO_STREAM)
    }

    @Before fun init() {
        PreferenceManager.getDefaultSharedPreferences(ctx).edit().clear().commit()
        kids.edit().clear().commit()
        storage.edit().clear().commit()
        LocalRecommendations.configure(ctx, mapOf("enabled" to true), "")
    }

    private fun watchedCount(): Int {
        val preferences = ctx.getSharedPreferences(LocalRecommendations.PREFERENCES, 0)
        return JSONObject(preferences.getString("$id:model", "{}")!!).optJSONArray("watched")?.length() ?: 0
    }

    @Test fun briefAutoplayIsDiscardedAndIdleTimeDoesNotQualify() {
        val tracker = RecommendationWatchTracker(ctx)
        tracker.start(info(), autoplay = true)
        tracker.update(true)
        SystemClock.sleep(2000)
        tracker.update(false)
        SystemClock.sleep(60000)
        tracker.update(true)
        SystemClock.sleep(500)
        tracker.close()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertEquals(0L, JSONObject(storage.getString(id, "{}")!!).optLong("vod"))
        assertEquals(0, watchedCount())
    }

    @Test fun autoplayCombinesPlayingIntervalsAcrossPause() {
        val tracker = RecommendationWatchTracker(ctx)
        tracker.start(info(), autoplay = true)
        repeat(2) {
            tracker.update(true)
            SystemClock.sleep(1500)
            tracker.update(false)
        }
        tracker.close()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertEquals(3000L, JSONObject(storage.getString(id, "{}")!!).optLong("vod"))
        assertEquals(1, watchedCount())
    }

    @Test fun kidsModeExit() {
        kids.edit().putStringSet("profiles", setOf(id)).commit()
        assertTrue(KidsMode.isEnabled(ctx))
        val tracker = RecommendationWatchTracker(ctx)
        tracker.start(info())
        tracker.update(true)
        SystemClock.sleep(3000)
        tracker.update(true)
        kids.edit().putStringSet("profiles", emptySet()).commit()
        tracker.update(false)
        tracker.close()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertEquals(0L, JSONObject(storage.getString(id, "{}")!!).optLong("vod"))
    }

    @Test fun topChannels() {
        val channels = JSONObject()
        repeat(50) { channels.put("0:c$it", 60000) }
        storage.edit().putString(id, JSONObject().put("channels", channels).toString()).commit()
        val session = TastePlaybackTime.Session()
        val stream = info()
        repeat(240) { TastePlaybackTime.record(ctx, id, stream, 15000L, session, 0L, 10L) }
        assertEquals(3600000L, JSONObject(storage.getString(id, "{}")!!).getJSONObject("channels").optLong("0:next"))
    }

    @Test fun separateChannelIdentitiesAndRejectRetiredSessions() {
        val stream = info()
        val session = TastePlaybackTime.Session()
        fun record(url: String) {
            `when`(stream.uploaderUrl).thenReturn(url)
            TastePlaybackTime.record(ctx, id, stream, 1000L, session, 0L, 10L)
        }
        record("https://example.org/a")
        record("https://example.org/b")
        `when`(stream.uploaderName).thenReturn("renamed")
        record("https://example.org/a")
        kids.edit().putLong("generation:$id", 2L).commit()
        record("https://example.org/b")
        val data = JSONObject(storage.getString(id, "{}")!!)
        assertEquals(2, data.getJSONObject("channels").length())
        assertEquals(3000L, data.getLong("vod"))
        assertTrue(data.getJSONObject("labels").toString().contains("renamed"))
    }

    @Test fun shortPlay() {
        val tracker = RecommendationWatchTracker(ctx)
        tracker.start(info())
        tracker.update(true)
        SystemClock.sleep(800)
        tracker.update(false)
        tracker.close()
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        assertEquals(800L, JSONObject(storage.getString(id, "{}")!!).optLong("vod"))
    }
}
