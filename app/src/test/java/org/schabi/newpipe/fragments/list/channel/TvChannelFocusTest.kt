/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.channel

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.AppBarLayout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TvChannelFocusTest {
    private class Header(context: Context) : AppBarLayout(context) {
        var open = true
        override fun setExpanded(expanded: Boolean, animate: Boolean) {
            open = expanded
            super.setExpanded(expanded, animate)
        }
    }

    @Test
    fun remoteFocusCollapsesBothHeadersAndSelectionRestoresTheCorrectRow() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setTheme(R.style.DarkTheme)
            val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val header = Header(activity)
            val filters = Header(activity)
            val tabs = View(activity).apply { isFocusableInTouchMode = true }
            val list = RecyclerView(activity)
            list.layoutManager = LinearLayoutManager(activity)
            list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun getItemCount() = 15
                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                    val row = View(activity).apply {
                        isFocusableInTouchMode = true
                        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 64)
                    }
                    return object : RecyclerView.ViewHolder(row) {}
                }
            }
            for (view in listOf(header, tabs, filters)) root.addView(view, 800, 48)
            root.addView(list, 800, 240)
            activity.setContentView(root)
            root.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(384, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 800, 384)
            val focus = TvChannelFocus(list, filters, header, tabs)
            focus.attach()
            tabs.requestFocus()
            assertTrue(list.getChildAt(0).requestFocus())
            assertFalse(header.open)
            assertFalse(filters.open)
            assertTrue(tabs.requestFocus())
            assertTrue(header.open)
            assertTrue(filters.open)
            focus.restoreSelection { it == 2 }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(list.getChildAt(2).hasFocus())
            assertFalse(header.open)
            assertFalse(filters.open)
            tabs.requestFocus()
            focus.restoreSelection { it == 1 }
            focus.detach()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(tabs.hasFocus())
        }
    }
}
