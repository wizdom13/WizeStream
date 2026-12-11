/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.video

import android.app.Activity
import android.app.Application
import android.view.SurfaceView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23], application = Application::class)
class VideoFrameCaptureApi23Test {
    @Test
    fun unsupportedPlatformRejectsCaptureBeforeInspectingSurfaceOrOwner() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val surface = SurfaceView(activity)
            activity.setContentView(surface)
            var callbacks = 0
            VideoFrameCapture().capture(surface, activity, { error("Owner must not be consulted") }) {
                assertNull(it)
                callbacks++
            }
            assertEquals(1, callbacks)
            assertFalse(VideoFrameCapture.canRead(surface, activity))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
