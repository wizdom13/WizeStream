/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playqueue

import android.os.Looper
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class QueueRowsTest {
    private val context = android.view.ContextThemeWrapper(RuntimeEnvironment.getApplication(), org.schabi.newpipe.R.style.LightTheme)
    private val queue = LocalMediaPlayQueue(seeds(2), 0).apply { init() }
    private val adapter = PlayQueueAdapter(context, queue)

    @Test
    fun layoutBetweenAppendAndDeliveryAndReplacingAutomaticTail() {
        val list = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@QueueRowsTest.adapter
        }
        fun layout() {
            list.requestLayout()
            list.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY))
            list.layout(0, 0, 800, 1600)
        }
        layout()
        queue.append(listOf(seeds(3)[2]))
        assertEquals(2, adapter.itemCount)
        layout()
        shadowOf(Looper.getMainLooper()).idle()
        layout()
        assertEquals(3, adapter.itemCount)
        queue.getItem(2)!!.setAutoQueued(true)
        queue.append(listOf(seeds(4)[3]))
        layout()
        shadowOf(Looper.getMainLooper()).idle()
        layout()
        assertEquals(3, adapter.itemCount)
        assertEquals(queue.getItem(2), adapter.items[2])
    }

    @Test
    fun coalescesRapidEditsAndKeepsFooterAfterRows() {
        adapter.setFooter(View(context))
        adapter.showFooter(true)
        repeat(5) { queue.append(listOf(seeds(1)[0])) }
        queue.remove(0)
        queue.shuffle()
        queue.unshuffle()
        assertEquals(3, adapter.itemCount)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(queue.streams, adapter.items)
        assertEquals(7, adapter.itemCount)
        adapter.showFooter(false)
        assertEquals(6, adapter.itemCount)
    }

    private fun seeds(count: Int): LazyQueueItems = LazyQueueItems.fromSeeds(
        List(count) { index ->
            QueueItemSeed.from(
                StreamEntity(
                    serviceId = 0,
                    url = "https://fixture.example/$index",
                    title = "Stream $index",
                    streamType = StreamType.VIDEO_STREAM,
                    duration = 120,
                    uploader = "Channel"
                )
            )
        }
    )
}
