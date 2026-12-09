/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.views

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity

@RunWith(AndroidJUnit4::class)
class CollapsibleListHeaderTest {
    @Test
    fun playlistChannelAndSearchControlsCollapseAndReappearOnNestedVerticalScroll() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            for (layout in listOf(R.layout.fragment_playlist, R.layout.fragment_channel_tab, R.layout.fragment_search)) {
                scenario.onActivity { activity ->
                    val root = LayoutInflater.from(activity).inflate(layout, null) as CoordinatorLayout
                    val header = root.findViewById<CollapsibleListHeader>(R.id.list_controls_header)
                    val list = root.findViewById<RecyclerView>(R.id.items_list)
                    val viewport = if (layout == R.layout.fragment_channel_tab) {
                        root.findViewById<View>(R.id.channel_tab_refresh)
                    } else {
                        list
                    }
                    fun assertViewport() {
                        assertEquals(header.bottom, viewport.top)
                        assertEquals(root.height, viewport.bottom)
                        assertEquals(root.height - header.bottom, viewport.measuredHeight)
                    }
                    if (layout == R.layout.fragment_search) {
                        root.findViewById<View>(R.id.podcast_search_notice).visibility = View.VISIBLE
                        root.findViewById<View>(R.id.deep_search_controls).visibility = View.VISIBLE
                        root.findViewById<View>(R.id.correct_suggestion).visibility = View.GONE
                        root.findViewById<View>(R.id.search_meta_info_text_view).visibility = View.GONE
                        root.findViewById<View>(R.id.search_meta_info_separator).visibility = View.GONE
                        assertTrue(root.findViewById<View>(R.id.suggestions_panel).parent === root)
                        assertTrue(root.findViewById<View>(R.id.error_panel).parent === root)
                    }
                    val scroller = root.findViewById<View>(R.id.history_date_fast_scroller)
                    root.findViewById<View>(R.id.history_date_jump_button)?.visibility = View.VISIBLE
                    scroller?.visibility = View.VISIBLE
                    list.layoutManager = LinearLayoutManager(activity)
                    list.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                        override fun getItemCount() = 100

                        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                            val text = TextView(parent.context).apply {
                                layoutParams = RecyclerView.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    (56 * resources.displayMetrics.density).toInt()
                                )
                            }
                            return object : RecyclerView.ViewHolder(text) {}
                        }

                        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                            (holder.itemView as TextView).text = position.toString()
                        }
                    }
                    activity.setContentView(root)
                    val density = root.resources.displayMetrics.density
                    fun layoutViewport() {
                        root.measure(
                            View.MeasureSpec.makeMeasureSpec((640 * density).toInt(), View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY)
                        )
                        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                    }
                    layoutViewport()
                    val range = header.totalScrollRange
                    assertTrue(range > 0)
                    assertEquals(range, header.bottom)
                    assertViewport()
                    scroller?.let {
                        assertEquals(header.bottom, it.top)
                        assertEquals(root.height, it.bottom)
                    }

                    assertTrue(list.startNestedScroll(ViewCompat.SCROLL_AXIS_VERTICAL, ViewCompat.TYPE_TOUCH))
                    try {
                        val consumed = IntArray(2)
                        list.dispatchNestedPreScroll(0, range, consumed, null, ViewCompat.TYPE_TOUCH)
                        root.dispatchDependentViewsChanged(header)
                        layoutViewport()
                        assertEquals(range, consumed[1])
                        assertEquals(0, header.bottom)
                        assertViewport()
                        scroller?.let {
                            assertEquals(0, it.top)
                            assertEquals(root.height, it.bottom)
                        }
                        consumed.fill(0)
                        list.dispatchNestedPreScroll(0, -range, consumed, null, ViewCompat.TYPE_TOUCH)
                        root.dispatchDependentViewsChanged(header)
                        layoutViewport()
                        assertEquals(-range, consumed[1])
                        assertEquals(range, header.bottom)
                        assertViewport()
                        scroller?.let {
                            assertEquals(header.bottom, it.top)
                            assertEquals(root.height, it.bottom)
                        }
                    } finally {
                        list.stopNestedScroll(ViewCompat.TYPE_TOUCH)
                    }
                }
            }
        }
    }
}
