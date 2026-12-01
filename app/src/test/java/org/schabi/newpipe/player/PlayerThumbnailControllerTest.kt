/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import coil3.target.Target
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.framework
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.media.LocalMediaThumbnailLoader
import org.schabi.newpipe.player.ui.PlayerUi
import org.schabi.newpipe.player.ui.PlayerUiList
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.util.image.PreferredImageQuality

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(DelicateCoilApi::class, ExperimentalCoilApi::class)
class PlayerThumbnailControllerTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val player = mock(Player::class.java)
    private lateinit var controller: PlayerThumbnailController
    private lateinit var imageLoader: ImageLoader
    private val requested = mutableListOf<String>()
    private val targets = mutableMapOf<String, Target>()
    private val failed = mutableSetOf<String>()
    private val waiting = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val bitmaps = mutableMapOf<String, Bitmap>()
    private val delivered = mutableListOf<Bitmap?>()

    @Before
    fun setUp() {
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.MEDIUM)
        `when`(player.context).thenReturn(context)
        val interfaces = PlayerUiList(object : PlayerUi(player) {
            override fun onThumbnailLoaded(bitmap: Bitmap?) {
                delivered += bitmap
            }
        })
        `when`(player.UIs()).thenReturn(interfaces)
        imageLoader = ImageLoader.Builder(context)
            .mainCoroutineContext(Dispatchers.Unconfined)
            .coroutineContext(Dispatchers.Unconfined)
            .components {
                add(
                    Interceptor { chain ->
                        val url = chain.request.data.toString()
                        requested += url
                        targets[url] = requireNotNull(chain.request.target)
                        waiting[url]?.await()
                        if (url in failed) throw IOException("Unavailable fixture artwork")
                        val bitmap = bitmaps.getOrPut(url) { Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888) }
                        SuccessResult(bitmap.asImage(), chain.request)
                    }
                )
            }
            .build()
        SingletonImageLoader.setUnsafe(imageLoader)
        controller = PlayerThumbnailController(player)
    }

    @After
    fun tearDown() {
        if (::controller.isInitialized) controller.cancel()
        waiting.values.forEach { it.complete(Unit) }
        if (::imageLoader.isInitialized) imageLoader.shutdown()
        SingletonImageLoader.reset()
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.MEDIUM)
        framework().clearInlineMocks()
    }

    @Test
    fun episodeArtworkTakesPriorityAndMissingEpisodeArtworkUsesTheShow() {
        load(info(EPISODE, SHOW))
        assertEquals(listOf(EPISODE), requested)
        assertSame(bitmaps[EPISODE], controller.getCurrentThumbnail())
        assertSame(controller.getCurrentThumbnail(), delivered.last())

        load(info(null, SHOW))
        assertEquals(listOf(EPISODE, SHOW), requested)
        assertSame(bitmaps[SHOW], controller.getCurrentThumbnail())
    }

    @Test
    fun brokenEpisodeArtworkRetriesTheShowAndExhaustedArtworkUsesAnAudioPlaceholder() {
        failed += EPISODE
        load(info(EPISODE, SHOW))
        assertEquals(listOf(EPISODE, SHOW), requested)
        assertSame(bitmaps[SHOW], controller.getCurrentThumbnail())

        failed += MISSING_SHOW
        load(info(EPISODE, MISSING_SHOW))
        assertEquals(listOf(EPISODE, SHOW, EPISODE, MISSING_SHOW), requested)
        assertSame(LocalMediaThumbnailLoader.audioPlaceholderBitmap(context), controller.getCurrentThumbnail())
        assertSame(controller.getCurrentThumbnail(), delivered.last())
    }

    @Test
    fun identicalEpisodeAndShowArtworkIsAttemptedOnlyOnce() {
        failed += EPISODE
        load(info(EPISODE, EPISODE))
        assertEquals(listOf(EPISODE), requested)
        assertSame(LocalMediaThumbnailLoader.audioPlaceholderBitmap(context), controller.getCurrentThumbnail())
    }

    @Test
    fun missingArtworkAndDisabledImagesStayLocal() {
        load(info(null, null))
        assertTrue(requested.isEmpty())
        assertSame(LocalMediaThumbnailLoader.audioPlaceholderBitmap(context), controller.getCurrentThumbnail())

        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.NONE)
        load(info(EPISODE, SHOW))
        assertTrue(requested.isEmpty())
        assertSame(LocalMediaThumbnailLoader.audioPlaceholderBitmap(context), controller.getCurrentThumbnail())
    }

    @Test
    fun staleSuccessAndFailureCannotOverwriteTheNewEpisodeOrStartItsOldFallback() {
        waiting[EPISODE] = CompletableDeferred()
        load(info(EPISODE, SHOW))
        val oldTarget = requireNotNull(targets[EPISODE])
        assertSame(LocalMediaThumbnailLoader.audioPlaceholderBitmap(context), controller.getCurrentThumbnail())

        load(info(NEXT_EPISODE, SHOW))
        val current = controller.getCurrentThumbnail()
        val callbacks = delivered.size
        oldTarget.onSuccess(Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).asImage())
        oldTarget.onError(null)
        assertSame(current, controller.getCurrentThumbnail())
        assertEquals(callbacks, delivered.size)
        assertEquals(listOf(EPISODE, NEXT_EPISODE), requested)
    }

    @Test
    fun clearingTheQueueCancelsArtworkAndRejectsLateResults() {
        waiting[EPISODE] = CompletableDeferred()
        load(info(EPISODE, SHOW))
        val target = requireNotNull(targets[EPISODE])
        controller.clear()
        target.onSuccess(Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).asImage())
        target.onError(null)
        assertNull(controller.getCurrentThumbnail())
        assertEquals(listOf(EPISODE), requested)
    }

    @Test
    fun disablingImagesDuringALoadRejectsItsResultAndDoesNotRequestTheShow() {
        waiting[EPISODE] = CompletableDeferred()
        load(info(EPISODE, SHOW))
        val target = requireNotNull(targets[EPISODE])
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.NONE)
        target.onSuccess(Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).asImage())
        target.onError(null)
        assertSame(LocalMediaThumbnailLoader.audioPlaceholderBitmap(context), controller.getCurrentThumbnail())
        assertEquals(listOf(EPISODE), requested)
    }

    @Test
    fun videoAndNonPodcastArtworkDoNotUseThePodcastShowFallback() {
        failed += EPISODE
        load(info(EPISODE, SHOW, type = StreamType.VIDEO_STREAM))
        assertNull(controller.getCurrentThumbnail())
        assertEquals(listOf(EPISODE), requested)

        load(info(null, SHOW, service = ServiceList.SoundCloud.serviceId))
        assertSame(LocalMediaThumbnailLoader.audioPlaceholderBitmap(context), controller.getCurrentThumbnail())
        assertEquals(listOf(EPISODE), requested)
    }

    private fun load(info: StreamInfo) {
        controller.load(info)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun info(episode: String?, show: String?, type: StreamType = StreamType.AUDIO_STREAM, service: Int = ServiceList.Podcasts.serviceId) = StreamInfo(service, "episode", "https://podcast.example/episode", "Episode").apply {
        streamType = type
        thumbnailUrl = episode
        uploaderAvatarUrl = show
    }

    companion object {
        private const val EPISODE = "https://artwork.example/episode.png"
        private const val NEXT_EPISODE = "https://artwork.example/next.png"
        private const val SHOW = "https://artwork.example/show.png"
        private const val MISSING_SHOW = "https://artwork.example/missing-show.png"
    }
}
