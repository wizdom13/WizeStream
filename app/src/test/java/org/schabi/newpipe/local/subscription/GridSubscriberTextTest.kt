// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.local.subscription

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GridSubscriberTextTest {
    @Test
    fun largeSubscriberLabelRemainsReadable() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        for (columns in 3..6) {
            val row = LayoutInflater.from(context).inflate(R.layout.list_channel_grid_item, null)
            val width = 360 / columns
            val label = row.findViewById<TextView>(R.id.itemAdditionalDetails)
            label.textSize = 20f
            label.text = "640K subscribers"
            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            row.layout(0, 0, width, row.measuredHeight)
            assertTrue(label.lineCount > 1)
            assertEquals(label.text.length, label.layout.getLineEnd(label.lineCount - 1))
            assertTrue(label.layout.height <= label.height && label.bottom <= row.height)
        }
    }
}
