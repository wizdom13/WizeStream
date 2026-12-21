/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.preference.PreferenceManager
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class ThumbnailFrameBindingTest {
    private lateinit var controller: ActivityController<Activity>
    private lateinit var root: FrameLayout
    private lateinit var image: ImageView
    private lateinit var backend: FakeBackend
    private var profile = "profile-a"
    private val source = ThumbnailFrameSource(0, "https://example.com/video", false)

    @Before
    fun setUp() {
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.MEDIUM)
        controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        root = FrameLayout(controller.get())
        image = ImageView(controller.get())
        root.addView(image)
        controller.get().setContentView(root)
        preferences().edit().clear().putString(ThumbnailFramePolicy.MODE, "middle").commit()
        backend = FakeBackend()
        assertTrue(image.isAttachedToWindow)
    }

    @After
    fun tearDown() {
        VideoFrameThumbnails.clear(image)
        controller.pause().stop().destroy()
        preferences().edit().clear().commit()
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.MEDIUM)
    }

    @Test
    fun unknownYoutubeDurationOnlyRequestsPublishedFramesInTheFeed() {
        val item = org.schabi.newpipe.database.stream.model.StreamEntity(
            serviceId = 0,
            url = "https://www.youtube.com/watch?v=abcdefghijk",
            title = "Feed",
            streamType = org.schabi.newpipe.extractor.stream.StreamType.VIDEO_STREAM,
            duration = -1,
            uploader = "Channel"
        )
        assertTrue(VideoFrameThumbnails.storedSource(item, false) == null)
        assertTrue(VideoFrameThumbnails.storedSource(item.copy(upcomingStatus = true), true) == null)
        val feed = requireNotNull(VideoFrameThumbnails.storedSource(item, true))
        assertTrue(feed.publishedOnly)
        install(feed)
        advance()
        assertFalse(backend.requests.single().networkAllowed)
        backend.requests.single().callback(null)
        assertArtwork()
    }

    @Test
    fun rebindAndRecycleCancelWorkAndRejectItsLateResult() {
        install()
        advance()
        val old = backend.requests.single()
        install(source.copy(url = "https://example.com/another"))
        assertTrue(old.cancelled)
        old.callback(bitmap())
        assertArtwork()
        advance()
        val current = backend.requests.last()
        val frame = bitmap()
        current.callback(frame)
        assertSame(frame, (image.drawable as BitmapDrawable).bitmap)
        VideoFrameThumbnails.clear(image)
        val stale = bitmap()
        current.callback(stale)
        assertNotSame(stale, (image.drawable as BitmapDrawable).bitmap)
    }

    @Test
    fun detachedRowsCancelAndAttachedRowsRequestAgain() {
        install()
        advance()
        val old = backend.requests.single()
        root.removeView(image)
        assertTrue(old.cancelled)
        old.callback(bitmap())
        assertArtwork()
        root.addView(image)
        advance()
        assertEquals(2, backend.requests.size)
        backend.requests.last().callback(bitmap())
        assertTrue(image.drawable is BitmapDrawable)
    }

    @Test
    fun fastScrollingOriginalModeAndDisabledImagesDoNotStartFrameWork() {
        install()
        root.removeView(image)
        advance()
        assertTrue(backend.requests.isEmpty())
        preferences().edit().putString(ThumbnailFramePolicy.MODE, "original").commit()
        root.addView(image)
        advance()
        assertTrue(backend.requests.isEmpty())
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.NONE)
        preferences().edit().putString(ThumbnailFramePolicy.MODE, "end").commit()
        advance()
        assertTrue(backend.requests.isEmpty())
        assertArtwork()
    }

    @Test
    fun changingToOriginalOrDisablingImagesRestoresArtworkAndRejectsResults() {
        install()
        advance()
        val first = backend.requests.single()
        first.callback(bitmap())
        preferences().edit().putString(ThumbnailFramePolicy.MODE, "original").commit()
        assertArtwork()
        first.callback(bitmap())
        assertArtwork()
        preferences().edit().putString(ThumbnailFramePolicy.MODE, "end").commit()
        advance()
        val second = backend.requests.last()
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.NONE)
        preferences().edit().putString(controller.get().getString(R.string.image_quality_key), controller.get().getString(R.string.image_quality_none_key)).commit()
        assertTrue(second.cancelled)
        second.callback(bitmap())
        assertArtwork()
    }

    @Test
    fun changingProfileInvalidatesTheOwnerAndItsLateCallbacks() {
        install()
        advance()
        val request = backend.requests.single()
        assertEquals("profile-a", request.key.profile)
        profile = "profile-b"
        preferences().edit().putString(ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY, profile).commit()
        assertTrue(request.cancelled)
        val placeholder = image.drawable
        request.callback(bitmap())
        assertSame(placeholder, image.drawable)
        advance()
        assertEquals(1, backend.requests.size)
    }

    @Test
    fun meteredProviderRequestsAreCacheOnlyAndLocalFramesRemainAvailable() {
        install()
        advance()
        assertFalse(backend.requests.single().networkAllowed)
        install(ThumbnailFrameSource(-1, "file:///storage/emulated/0/Movies/video.mp4", true))
        advance()
        assertTrue(backend.requests.last().networkAllowed)
        assertTrue(backend.requests.last().key.source.local)
        backend.requests.last().callback(null)
        assertArtwork()
    }

    @Test
    fun privacyTransitionsRetireTheOldOwnerAndRejectLateResults() {
        install()
        advance()
        val request = backend.requests.single()
        IncognitoMode.setEnabled(controller.get(), true)
        assertTrue(request.cancelled)
        val placeholder = image.drawable
        request.callback(bitmap())
        assertSame(placeholder, image.drawable)
        IncognitoMode.setEnabled(controller.get(), false)
        advance()
        assertEquals(1, backend.requests.size)
        request.callback(bitmap())
        install()
        advance()
        assertEquals(2, backend.requests.size)
        assertFalse(backend.requests.last().key.privateSession)
        assertTrue(request.key.privacyTicket != backend.requests.last().key.privacyTicket)
    }

    @Test
    fun privateRowsKeepOrdinaryRemoteArtworkAndAllowLocalFrames() {
        IncognitoMode.setEnabled(controller.get(), true)
        install()
        advance()
        assertTrue(backend.requests.isEmpty())
        assertArtwork()
        install(ThumbnailFrameSource(-1, "file:///storage/emulated/0/Movies/video.mp4", true))
        advance()
        val local = backend.requests.single()
        assertTrue(local.key.privateSession)
        IncognitoMode.setEnabled(controller.get(), false)
        assertTrue(local.cancelled)
        val placeholder = image.drawable
        local.callback(bitmap())
        assertSame(placeholder, image.drawable)
    }

    private fun install(item: ThumbnailFrameSource = source) = ThumbnailFrameBinding(
        image,
        item,
        { image.setImageDrawable(ColorDrawable(Color.GRAY)) },
        backend,
        { profile },
        { false }
    ).install()

    private fun preferences() = PreferenceManager.getDefaultSharedPreferences(controller.get())
    private fun advance() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(160))
    private fun bitmap() = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888)
    private fun assertArtwork() = assertTrue(image.drawable is ColorDrawable)

    private class FakeBackend : ThumbnailFrameBackend {
        data class Request(val key: ThumbnailFrameKey, val networkAllowed: Boolean, val callback: (Bitmap?) -> Unit, var cancelled: Boolean = false)
        val requests = mutableListOf<Request>()
        override fun load(context: Context, key: ThumbnailFrameKey, allowNetwork: Boolean, callback: (Bitmap?) -> Unit): ThumbnailFrameCancellation {
            val request = Request(key, allowNetwork, callback)
            requests.add(request)
            return ThumbnailFrameCancellation { request.cancelled = true }
        }
    }
}
