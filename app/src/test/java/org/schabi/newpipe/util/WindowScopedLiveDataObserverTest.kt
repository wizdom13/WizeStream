/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Activity
import android.widget.FrameLayout
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class WindowScopedLiveDataObserverTest {
    @Test
    fun detachedViewsStopUpdatesEvenWithoutRemovingTheirAdapter() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val activity = controller.get()
            val root = FrameLayout(activity)
            val list = RecyclerView(activity)
            val data = MutableLiveData(0)
            val received = mutableListOf<Int>()
            var refreshes = 0
            val observer = WindowScopedLiveDataObserver(data, Observer { received.add(it) }) { refreshes++ }
            observer.watch(list)
            observer.watch(list)
            assertFalse(data.hasObservers())

            activity.setContentView(root)
            root.addView(list)
            assertTrue(data.hasObservers())
            assertEquals(listOf(0), received)
            assertEquals(1, refreshes)

            root.removeView(list)
            assertFalse(data.hasObservers())
            data.value = 1
            assertEquals(listOf(0), received)

            root.addView(list)
            assertEquals(listOf(0, 1), received)
            assertEquals(2, refreshes)
            observer.unwatch(list)
            observer.unwatch(list)
            assertFalse(data.hasObservers())
            root.removeView(list)
            root.addView(list)
            assertFalse(data.hasObservers())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sharedAdapterKeepsOneObserverUntilLastAttachedOwnerLeaves() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val activity = controller.get()
            val root = FrameLayout(activity)
            activity.setContentView(root)
            val first = RecyclerView(activity)
            val second = RecyclerView(activity)
            root.addView(first)
            root.addView(second)
            val data = MutableLiveData(0)
            val received = mutableListOf<Int>()
            val observer = WindowScopedLiveDataObserver(data, Observer { received.add(it) }) { }
            observer.watch(first)
            observer.watch(second)
            assertEquals(listOf(0), received)
            root.removeView(first)
            data.value = 1
            assertEquals(listOf(0, 1), received)
            observer.unwatch(second)
            assertFalse(data.hasObservers())
            data.value = 2
            root.addView(first)
            assertEquals(listOf(0, 1, 2), received)
            root.removeView(first)
            assertFalse(data.hasObservers())
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
