package org.schabi.newpipe.util

import android.app.Application
import android.text.format.DateUtils
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun countdownPrecedesLocalTimeAndTicksUntilStart() {
        val app: Application = RuntimeEnvironment.getApplication()
        val start = 1_900_000_000_000L
        val item = StreamInfoItem(0, "https://example.org/live", "Live", StreamType.VIDEO_STREAM)
        item.upcomingStatus = true
        item.startAt = start / 1000
        for (seconds in listOf(3601L, 60L, 59L, 1L)) {
            val label = UpcomingStreamCountdown.label(app, item, start - seconds * 1000 + 50)
            val expected = app.getString(R.string.scheduled_countdown, DateUtils.formatElapsedTime(seconds))
            assertTrue(label.orEmpty().startsWith(expected))
        }
        assertNull(UpcomingStreamCountdown.label(app, item, start))
    }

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
