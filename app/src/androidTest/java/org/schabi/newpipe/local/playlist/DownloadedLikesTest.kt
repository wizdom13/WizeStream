/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import io.reactivex.rxjava3.disposables.CompositeDisposable
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicBoolean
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
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.database.playlist.model.PlaylistStreamEntity
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.download.DownloadSegment
import org.schabi.newpipe.download.DownloadSegments
import org.schabi.newpipe.download.OfflineDownloadFixture
import org.schabi.newpipe.download.OfflinePlaybackMetadata
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.info_list.dialog.InfoItemDialog
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.recommendations.LocalRecommendations
import org.schabi.newpipe.recommendations.RecommendationWorkDispatcher
import org.schabi.newpipe.testUtil.TestDatabase

/** Real file signatures, Room writes and detail/menu widgets; no provider network requests. */
@RunWith(AndroidJUnit4::class)
class DownloadedLikesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val recommendations = context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE)
    private val profile = ProfileManager.getActiveProfileId(context)
    private val queryExecutor = Executors.newSingleThreadExecutor()
    private val database = TestDatabase.createReplacingNewPipeDatabase(queryExecutor)
    private val tasks = CompositeDisposable()
    private var savedDefaults: Map<String, Any?> = emptyMap()
    private var savedRecommendations: Map<String, Any?> = emptyMap()

    @Before
    fun setUp() {
        assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
        val keys = setOf(LikedVideosStore.preferenceKey(profile), LikedVideosStore.preferenceKey("download-like-other"), context.getString(R.string.show_local_like_controls_key), IncognitoMode.KEY)
        savedDefaults = keys.associateWith { preferences.all[it] }
        savedRecommendations = recommendations.all.filterKeys { it.startsWith("$profile:") }
        preferences.edit().remove(LikedVideosStore.preferenceKey(profile))
            .putBoolean(context.getString(R.string.show_local_like_controls_key), true)
            .putBoolean(IncognitoMode.KEY, false).commit()
        recommendations.edit().apply {
            recommendations.all.keys.filter { it.startsWith("$profile:") }.forEach(::remove)
        }.commit()
        LocalRecommendations.configure(context, mapOf("enabled" to true), "")
    }

    @After
    fun tearDown() {
        tasks.clear()
        try {
            queryExecutor.submit {}.get(10, SECONDS)
            assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
            restore(preferences, savedDefaults)
            val current = recommendations.all.keys.filter { it.startsWith("$profile:") }
            restore(recommendations, current.associateWith { savedRecommendations[it] } + savedRecommendations)
        } finally {
            TestDatabase.closeReplacingNewPipeDatabase(database)
            queryExecutor.shutdown()
            assertTrue(queryExecutor.awaitTermination(10, SECONDS))
        }
    }

    @Test
    fun downloadedVideoAndAliasesShareOneLikeAndTheStoredUnlikeWorksAfterDeletion() {
        OfflineDownloadFixture(context).use { fixture ->
            fixture.info.uploaderUrl = "https://www.youtube.com/channel/UCofflineTeacher"
            fixture.save(fixture.video, 'v')
            val item = local(fixture.uri())
            val source = requireNotNull(LocalLikeSource.downloaded(context, item))
            assertEquals(fixture.info.uploaderUrl, source.stream.uploaderUrl)
            val alias = FileProvider.getUriForFile(context, "${context.packageName}.provider", fixture.video).toString()
            assertEquals(source.stream.url, requireNotNull(LocalLikeSource.downloaded(context, local(alias))).stream.url)
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                lateinit var binding: FragmentVideoDetailBinding
                lateinit var button: MaterialButton
                scenario.onActivity { activity ->
                    binding = FragmentVideoDetailBinding.inflate(activity.layoutInflater)
                    button = binding.detailLocalLikes.getChildAt(0) as MaterialButton
                    activity.setContentView(binding.root)
                    LocalDownloadLikes.bind(binding, item)
                    // Match VideoDetailFragment.showContent() after local metadata is bound.
                    binding.detailContentRootHiding.visibility = View.VISIBLE
                }
                await(scenario, "Resolve downloaded video", binding, button) { button.isEnabled && button.isShown }
                scenario.onActivity {
                    assertEquals(View.VISIBLE, binding.detailsPanel.visibility)
                    assertEquals(View.GONE, binding.detailViewCountView.visibility)
                    assertEquals(View.GONE, binding.detailThumbsUpImgView.visibility)
                    assertEquals(View.GONE, binding.detailThumbsDownImgView.visibility)
                    button.performClick()
                }
                await(scenario, "Save first downloaded like", binding, button) { button.isEnabled && button.isChecked }
                assertTrue("Canonical source must be stored before alias rebinding", store().observeLiked(source.stream.serviceId, source.stream.url).blockingFirst())
                scenario.onActivity { LocalDownloadLikes.bind(binding, local(alias)) }
                await(scenario, "Restore saved like through URI alias", binding, button) { button.isEnabled && button.isChecked }
            }
            assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
            val trained = model().toString()
            val online = requireNotNull(LocalLikeSource.from(fixture.info))
            assertTrue(LocalLikeActions.setLiked(context, profile, online, true).blockingGet())
            assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
            assertEquals(trained, model().toString())
            val playlist = store().getOrCreatePlaylist()
            assertEquals(1, database.playlistStreamDAO().getQuickAddEntries(playlist).size)

            assertTrue(fixture.video.delete())
            OfflinePlaybackMetadata.remove(context, fixture.uri())
            OfflinePlaybackMetadata.remove(context, alias)
            assertNull(LocalLikeSource.downloaded(context, item))
            database.streamDAO().deleteOrphans()
            val saved = database.playlistStreamDAO().getOrderedStreamsDirect(playlist).single()
            assertEquals(fixture.source, saved.url)
            assertEquals(fixture.info.name, saved.title)
            assertEquals(fixture.info.uploaderName, saved.uploader)
            assertFalse(saved.isLocalMedia)

            // The row has enough identity to unlike without extracting an unavailable source;
            // renamed display metadata must not change the original training reversal.
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val fragment = Fragment()
                    activity.supportFragmentManager.beginTransaction().add(fragment, "unlike").commitNow()
                    val renamed = saved.copy(title = "Changed title", uploader = "Changed channel", uploaderUrl = "https://example.org/changed")
                    val builder = InfoItemDialog.Builder(activity, activity, fragment, renamed.toStreamInfoItem(), false)
                    LocalLikeActions.addUnlikeEntry(builder, fragment, profile, playlist, renamed, tasks)
                    builder.create().show()
                }
                onView(withText(R.string.local_unlike)).inRoot(isDialog()).perform(click())
                awaitStored {
                    !store().observeLiked(saved.serviceId, saved.url).blockingFirst() &&
                        model().optJSONObject("likeWeights")?.length() == 0
                }
            }
            assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
            assertEquals(0, model().getJSONObject("likeWeights").length())
            assertEquals(0, model().getJSONObject("likeChannels").length())
            assertFalse(LocalLikeActions.setLiked(context, profile, online, false).blockingGet())
            assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
            assertEquals(0, model().getJSONObject("likeWeights").length())
        }
    }

    @Test
    fun unverifiedReplacedAndSubtitleFilesNeverAcquireAProviderIdentity() {
        OfflineDownloadFixture(context).use { fixture ->
            assertNotNull(LocalLikeSource.downloaded(context, local(fixture.uri())))
            assertNull(LocalLikeSource.downloaded(context, local(fixture.uri(fixture.caption))))
            val unknown = File(fixture.directory, "known-looking-youtube-id.mp4").apply { writeBytes(fixture.video.readBytes()) }
            assertNull(LocalLikeSource.downloaded(context, local(fixture.uri(unknown))))
            fixture.video.appendBytes(byteArrayOf(1))
            assertNull(LocalLikeSource.downloaded(context, local(fixture.uri())))
            fixture.save(fixture.video, 'v')
            fixture.register()
            OfflinePlaybackMetadata.remove(context, fixture.uri())
            val legacy = OfflinePlaybackMetadata.resolve(context, fixture.uri())
            assertNotNull(legacy.sourceInfo)
            assertFalse(legacy.verifiedDownload)
            assertNull(LocalLikeSource.downloaded(context, local(fixture.uri())))
        }
    }

    @Test
    fun verifiedAudioAndSelectedExportsKeepTheSourceIdentityInWideDetails() {
        OfflineDownloadFixture(context).use { fixture ->
            val audio = File(fixture.directory, "audio.mp3").apply {
                val encoded = InstrumentationRegistry.getInstrumentation().context.assets.open("audio-artwork/tone.mp3.base64").use { it.readBytes() }
                writeBytes(Base64.decode(encoded, Base64.DEFAULT))
            }
            val ranges = DownloadSegments.encode(listOf(DownloadSegment(0, 1000)))
            fixture.save(audio, 'a', requireNotNull(OfflinePlaybackMetadata.capture(context, fixture.info, 'a', "${fixture.source}#wizestream-segments=$ranges", ranges)))
            val item = local(fixture.uri(audio), audio = true)
            val source = requireNotNull(LocalLikeSource.downloaded(context, item))
            assertEquals(fixture.source, source.stream.url)
            assertEquals(StreamType.AUDIO_STREAM, source.stream.streamType)
            assertEquals(0L, source.stream.duration)
            ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                lateinit var binding: FragmentVideoDetailBinding
                lateinit var button: MaterialButton
                scenario.onActivity { activity ->
                    val configuration = Configuration(activity.resources.configuration).apply {
                        orientation = Configuration.ORIENTATION_LANDSCAPE
                        screenWidthDp = 960
                    }
                    val themed = ContextThemeWrapper(activity.createConfigurationContext(configuration), R.style.DarkTheme)
                    binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(themed))
                    button = binding.detailLocalLikes.getChildAt(0) as MaterialButton
                    activity.setContentView(binding.root)
                    binding.detailsPanel.visibility = View.GONE
                    LocalDownloadLikes.bind(binding, item)
                    binding.detailContentRootHiding.visibility = View.VISIBLE
                    assertNull(binding.detailLikesRow)
                }
                await(scenario, "Resolve downloaded audio in wide Details", binding, button) { button.isEnabled && button.isShown }
                scenario.onActivity {
                    assertEquals(View.GONE, binding.detailsPanel.visibility)
                    button.performClick()
                }
                await(scenario, "Save downloaded audio like", binding, button) { button.isEnabled && button.isChecked }
            }
            assertTrue(store().observeLiked(source.stream.serviceId, fixture.source).blockingFirst())
            assertEquals(StreamType.AUDIO_STREAM, database.playlistStreamDAO().getOrderedStreamsDirect(store().getOrCreatePlaylist()).single().streamType)
        }
    }

    @Test
    fun legacyYouTubeAliasesDeduplicateAndUnlikeWithoutTouchingAnotherProfile() {
        val canonical = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
        val source = requireNotNull(LocalLikeSource.from(org.schabi.newpipe.extractor.stream.StreamInfo(0, canonical, canonical, "Music").apply { streamType = StreamType.VIDEO_STREAM }))
        val playlist = store().getOrCreatePlaylist()
        val legacyId = database.streamDAO().upsert(source.stream.copy(url = "https://youtu.be/dQw4w9WgXcQ"))
        database.playlistStreamDAO().insert(PlaylistStreamEntity(playlist, legacyId, 0))
        assertTrue(store().setLiked(source.stream, true))
        assertEquals(1, database.playlistStreamDAO().getQuickAddEntries(playlist).size)
        val other = LikedVideosStore(database, preferences, "download-like-other", "Other likes")
        other.setLiked(source.stream, true)
        assertTrue(store().observeLiked(0, canonical).blockingFirst())
        assertFalse(store().setLiked(source.stream, false))
        assertTrue(other.observeLiked(0, canonical).blockingFirst())
        preferences.edit().remove(LikedVideosStore.preferenceKey("download-like-other")).commit()
    }

    private fun store() = LikedVideosStore(database, preferences, profile, "Liked videos")
    private fun model() = JSONObject(recommendations.getString("$profile:model", "{}").orEmpty())
    private fun local(uri: String, audio: Boolean = false) = PlayQueueItem.localMedia("Local file", uri, 8, "Local tag", null, null, if (audio) "audio/mpeg" else "video/mp4", -1, !audio, null)

    private fun await(scenario: ActivityScenario<AboutActivity>, phase: String, binding: FragmentVideoDetailBinding, button: MaterialButton, condition: () -> Boolean) {
        val ready = AtomicBoolean()
        val deadline = SystemClock.elapsedRealtime() + 12_000
        while (!ready.get() && SystemClock.elapsedRealtime() < deadline) {
            scenario.onActivity { ready.set(condition()) }
            if (!ready.get()) SystemClock.sleep(25)
        }
        if (!ready.get()) {
            var state = ""
            scenario.onActivity {
                state = "enabled=${button.isEnabled}, checked=${button.isChecked}, shown=${button.isShown}, " +
                    "attached=${button.isAttachedToWindow}, localVisibility=${binding.detailLocalLikes.visibility}, " +
                    "panelVisibility=${binding.detailsPanel.visibility}, contentVisibility=${binding.detailContentRootHiding.visibility}, " +
                    "activeProfileMatches=${preferences.getString(ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY, null) == profile}, " +
                    "likedPlaylist=${preferences.all[LikedVideosStore.preferenceKey(profile)]}"
            }
            assertTrue("$phase did not settle: $state", ready.get())
        }
    }

    private fun awaitStored(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 12_000
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(25)
        assertTrue("Saved like state did not settle", condition())
    }

    private fun restore(target: SharedPreferences, values: Map<String, Any?>) {
        target.edit().apply {
            values.forEach { (key, value) ->
                when (value) {
                    null -> remove(key)
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Long -> putLong(key, value)
                    is Int -> putInt(key, value)
                    is Float -> putFloat(key, value)
                    is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
        }.commit()
    }
}
