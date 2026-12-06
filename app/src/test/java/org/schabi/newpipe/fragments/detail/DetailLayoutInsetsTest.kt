/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DetailLayoutInsetsTest {
    @Test
    fun repeatedInsetChangesUseBaseMarginsRatherThanAccumulating() {
        val context = RuntimeEnvironment.getApplication()
        val navigation = View(context)
        val pager = View(context)
        val directDetails = View(context)
        val root = FrameLayout(context)
        listOf(navigation, pager, directDetails).forEach { root.addView(it, FrameLayout.LayoutParams(100, 100)) }

        fun margins() = listOf(navigation, pager, directDetails).map {
            (it.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin
        }
        repeat(2) {
            DetailLayoutInsets.applyBottomMargins(navigation, pager, directDetails, 12, 24, 30)
            assertEquals(listOf(42, 54, 30), margins())
        }
        DetailLayoutInsets.applyBottomMargins(navigation, pager, directDetails, 12, 24, 0)
        assertEquals(listOf(12, 24, 0), margins())
        DetailLayoutInsets.applyBottomMargins(navigation, pager, directDetails, 12, 24, 18)
        assertEquals(listOf(30, 42, 18), margins())
    }

    @Test
    fun fullscreenAndWideDetailKeepExistingInsetRules() {
        assertEquals(30, DetailLayoutInsets.bottomInset(false, false, 20, 30))
        assertEquals(0, DetailLayoutInsets.bottomInset(false, true, 20, 30))
        assertEquals(0, DetailLayoutInsets.bottomInset(true, false, 20, 30))
        assertEquals(0, DetailLayoutInsets.topMargin(false, -1))
        assertEquals(0, DetailLayoutInsets.topMargin(true, 30))
    }
}
