package org.schabi.newpipe.local.feed

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w800dp-h600dp-mdpi")
class FeedGroupToolbarTest {
    @Test fun longGroupUsesBothLinesAndShortGroupRestoresTitle() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val bar = FeedGroupSelector.createToolbarView(context) as FeedGroupToolbar
        val group = bar.findViewById<TextView>(R.id.feed_group_toolbar_label)
        group.visibility = View.VISIBLE
        val exact = View.MeasureSpec.EXACTLY
        group.text = "A long group ".repeat(40)
        bar.measure(exact or 200, exact or 96)
        assertEquals(2, group.maxLines)
        assertEquals(View.GONE, bar.getChildAt(0).visibility)
        group.text = "Music"
        bar.measure(exact or 480, exact or 96)
        assertEquals(1, group.maxLines)
        assertEquals(View.VISIBLE, bar.getChildAt(0).visibility)
    }
}
