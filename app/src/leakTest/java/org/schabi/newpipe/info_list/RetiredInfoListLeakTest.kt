/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.info_list

import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import leakcanary.AppWatcher
import leakcanary.DetectLeaksAfterTestSuccess
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.util.ContentBlockingHelper

/** Real adapter/window teardown; no network calls or user data needed. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 28, maxSdkVersion = 35)
class RetiredInfoListLeakTest {
    @get:Rule
    val detectLeaks = DetectLeaksAfterTestSuccess()

    @Before
    fun beginScope() {
        // Do not attribute retained objects from unrelated earlier tests to this regression.
        AppWatcher.objectWatcher.clearWatchedObjects()
    }

    @Test
    fun repeatedlyRemovedListWindowsDoNotRetainAdaptersOrViews() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            lateinit var container: FrameLayout
            scenario.onActivity { activity ->
                container = FrameLayout(activity)
                activity.setContentView(container)
            }
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()
            repeat(6) {
                scenario.onActivity { activity ->
                    val adapter = InfoListAdapter(activity, ContentBlockingHelper.Target.KIOSKS)
                    val list = RecyclerView(activity).apply {
                        layoutManager = LinearLayoutManager(activity)
                        this.adapter = adapter
                    }
                    container.addView(list)
                    assertTrue(list.isAttachedToWindow)
                    container.removeView(list)
                    // This is the reported lifecycle path: view removal, not setAdapter(null).
                    assertSame(adapter, list.adapter)
                    AppWatcher.objectWatcher.expectWeaklyReachable(adapter, "Retired InfoListAdapter")
                    AppWatcher.objectWatcher.expectWeaklyReachable(list, "Retired RecyclerView")
                }
                instrumentation.waitForIdleSync()
            }
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }
}
