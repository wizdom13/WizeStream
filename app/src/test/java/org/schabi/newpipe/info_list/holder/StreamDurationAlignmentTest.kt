/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.info_list.holder

import android.app.Application
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import io.reactivex.rxjava3.core.Single
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.schabi.newpipe.R
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.info_list.InfoItemBuilder
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.util.image.PreferredImageQuality
import org.schabi.newpipe.views.AnimatedProgressBar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class StreamDurationAlignmentTest {
    private lateinit var holder: StreamInfoItemHolder
    private val history = mock(HistoryRecordManager::class.java)
    private val root: ViewGroup get() = holder.itemView as ViewGroup

    @Before
    fun setup() {
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.NONE)
        val context = RuntimeEnvironment.getApplication().apply { setTheme(R.style.LightTheme) }
        holder = StreamInfoItemHolder(InfoItemBuilder(context), FrameLayout(context))
    }

    @After
    fun cleanup() {
        holder.recycle()
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.MEDIUM)
    }

    @Test
    fun durationKeepsItsNormalGapAboveProgressAndReturnsToBottomAfterRecycling() {
        val progress = root.findViewById<AnimatedProgressBar>(R.id.itemProgressView)
        bind("unwatched")
        assertEquals(View.GONE, progress.visibility)
        assertEquals(View.VISIBLE, holder.itemDurationView.visibility)
        val thumbnail = bounds(R.id.itemThumbnailContainer)
        val unwatchedDuration = bounds(R.id.itemDurationView)
        val normalGap = thumbnail.bottom - unwatchedDuration.bottom
        assertTrue(unwatchedDuration.width() > 0 && unwatchedDuration.height() > 0)
        assertTrue(normalGap > 0)

        bind("watched", arrayOf(StreamStateEntity(1, 60_000)))
        assertEquals(View.VISIBLE, progress.visibility)
        assertEquals(60, progress.progress)
        assertEquals(View.GONE, holder.itemMembersOnlyView.visibility)
        val progressBounds = bounds(R.id.itemProgressView)
        val watchedDuration = bounds(R.id.itemDurationView)
        assertEquals(thumbnail, bounds(R.id.itemThumbnailContainer))
        assertTrue(progressBounds.height() > 0)
        assertEquals(thumbnail.bottom, progressBounds.bottom)
        assertTrue(thumbnail.contains(watchedDuration))
        assertEquals("Reserve only the progress strip plus the normal badge gap", normalGap, progressBounds.top - watchedDuration.bottom)

        holder.recycle()
        bind("next-unwatched")
        assertEquals(View.GONE, progress.visibility)
        assertEquals(0, progress.progress)
        assertEquals("A reused row restores the unwatched badge position", unwatchedDuration, bounds(R.id.itemDurationView))
    }

    private fun bind(id: String, states: Array<StreamStateEntity> = emptyArray()) {
        val item = StreamInfoItem(0, "https://example.invalid/$id", "A sample video", StreamType.VIDEO_STREAM).apply {
            duration = 100
            uploaderName = "Channel"
        }
        `when`(history.loadStreamState(item)).thenReturn(Single.just(states))
        holder.updateFromItem(item, history)
        shadowOf(Looper.getMainLooper()).idle()
        root.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
    }

    private fun bounds(id: Int): Rect {
        val view = root.findViewById<View>(id)
        return Rect(0, 0, view.width, view.height).also { root.offsetDescendantRectToMyCoords(view, it) }
    }
}
