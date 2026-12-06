/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.app.Application
import android.os.Looper
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.schabi.newpipe.extractor.ServiceList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class PluginKioskRefreshControllerTest {
    private val plugin = ServiceList.FIRST_DYNAMIC_PLUGIN_ID
    private var idle = true
    private var refreshes = 0
    private val controller = PluginKioskRefreshController({ idle }, { refreshes++ })

    @After
    fun stop() {
        controller.pause()
    }

    @Test
    fun spacesAttemptsAndDoesNotDuplicateTimersOnResume() {
        controller.firstPageRequested(plugin, false)
        controller.resume(plugin)
        controller.resume(plugin)
        advance(119)
        assertEquals(0, refreshes)
        advance(1)
        assertEquals(1, refreshes)
        advance(120)
        assertEquals(2, refreshes)
    }

    @Test
    fun staleResumeRefreshesOnceAndNoWorkRunsWhilePaused() {
        controller.firstPageRequested(plugin, false)
        controller.resume(plugin)
        controller.pause()
        advance(600)
        assertEquals(0, refreshes)
        controller.resume(plugin)
        advance(0)
        assertEquals(1, refreshes)
        controller.pause()
        advance(600)
        assertEquals(1, refreshes)
    }

    @Test
    fun busyOrBuiltInKiosksNeverStartAutomaticRequests() {
        idle = false
        controller.resume(plugin)
        advance(120)
        assertEquals(0, refreshes)
        idle = true
        advance(15)
        assertEquals(1, refreshes)
        controller.resume(ServiceList.YouTube.serviceId)
        advance(600)
        assertEquals(1, refreshes)
    }

    @Test
    fun manualFirstPageRequestRestartsTheRefreshInterval() {
        controller.firstPageRequested(plugin, true)
        advance(110)
        controller.firstPageRequested(plugin, true)
        advance(119)
        assertEquals(0, refreshes)
        advance(1)
        assertEquals(1, refreshes)
    }

    private fun advance(seconds: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(seconds, TimeUnit.SECONDS)
    }
}
