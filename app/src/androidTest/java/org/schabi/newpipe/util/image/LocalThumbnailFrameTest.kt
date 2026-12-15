/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import android.graphics.Bitmap
import android.util.Base64
import androidx.preference.PreferenceManager
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

class LocalThumbnailFrameTest {
    @Test
    fun extractsABoundedLocalEndFrameWithoutNetworkAccess() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val previousQuality = PreferredImageQuality.fromPreferenceKey(context, preferences.getString(context.getString(R.string.image_quality_key), null))
        val video = File(context.cacheDir, "local-thumbnail-frame-test.mp4")
        video.writeBytes(Base64.decode(instrumentation.context.assets.open("spherical/longitude.mp4.base64").use { it.readBytes() }, Base64.DEFAULT))
        val completion = CountDownLatch(1)
        val result = AtomicReference<Bitmap?>()
        var request: ThumbnailFrameCancellation? = null
        try {
            ImageStrategy.setPreferredImageQuality(PreferredImageQuality.MEDIUM)
            val privateSession = IncognitoMode.isEnabled(context)
            val key = ThumbnailFrameKey(
                ProfileManager.getActiveProfileId(context),
                ThumbnailFrameSource(-1, video.toURI().toString(), true),
                ThumbnailFramePosition.END,
                privateSession,
                IncognitoMode.captureSession(context, privateSession)
            )
            request = DefaultThumbnailFrameBackend.load(context, key, false) {
                result.set(it)
                completion.countDown()
            }
            assertTrue("Local frame extraction did not complete", completion.await(15, TimeUnit.SECONDS))
            assertNotNull("The bundled local MP4 should provide an end frame", result.get())
            assertTrue(result.get()!!.width in 1..320)
            assertTrue(result.get()!!.height in 1..180)
        } finally {
            request?.cancel()
            VideoFrameThumbnails.clearCache()
            ImageStrategy.setPreferredImageQuality(previousQuality)
            video.delete()
        }
    }
}
