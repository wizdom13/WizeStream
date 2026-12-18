package org.schabi.newpipe.util

import android.app.Application
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ScheduledCardClockTest {
    @Test
    fun pendingAndRecycledRowsNeverAssumeALiveTransition() {
        val view = TextView(RuntimeEnvironment.getApplication())
        val stream = StreamInfoItem(0, "https://example.org/event", "Event", StreamType.VIDEO_STREAM)
        stream.upcomingStatus = true
        stream.startAt = System.currentTimeMillis() + 3600000L
        UpcomingStreamCountdown.bind(view, stream, "")
        assertNotNull(view.getTag(R.id.scheduled_card_clock))
        stream.startAt = System.currentTimeMillis() - 1000L
        UpcomingStreamCountdown.bind(view, stream, "")
        assertEquals(view.context.getString(R.string.scheduled_card_badge), view.text.toString())
        assertNull(view.getTag(R.id.scheduled_card_clock))
        UpcomingStreamCountdown.bind(view, null, "regular")
        assertEquals("regular", view.text.toString())
    }
}
