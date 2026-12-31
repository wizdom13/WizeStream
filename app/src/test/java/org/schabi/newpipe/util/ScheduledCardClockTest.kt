package org.schabi.newpipe.util

import android.app.Application
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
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
    fun calendarDatesIncludeYearWithoutOverridingCountdownOnly() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val item = StreamInfoItem(0, "https://example.org/live", "Live", StreamType.VIDEO_STREAM)
        val now = System.currentTimeMillis()
        item.startAt = now + 3600000L
        prefs.edit().putBoolean("absolute_video_dates", true).putString("scheduled_card_display", "date").commit()
        val flags = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR
        assertEquals(DateUtils.formatDateTime(app, item.startAt, flags), UpcomingStreamCountdown.label(app, item, now))
        prefs.edit().putString("scheduled_card_display", "countdown").commit()
        val countdown = app.getString(R.string.scheduled_countdown, DateUtils.formatElapsedTime(3600))
        assertEquals(countdown, UpcomingStreamCountdown.label(app, item, now))
    }

    @Test
    fun displayModesUseLocalTimeAndPreserveTheDefaultForUnknownValues() {
        val app = RuntimeEnvironment.getApplication()
        val stream = StreamInfoItem(0, "https://example.org/live", "Live", StreamType.VIDEO_STREAM)
        val now = 1_900_000_000_000L
        stream.startAt = now + 3600000L
        val date = DateUtils.formatDateTime(app, stream.startAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
        val countdown = app.getString(R.string.scheduled_countdown, DateUtils.formatElapsedTime(3600))
        val both = app.getString(R.string.scheduled_card_time, countdown, date)
        val modes = app.resources.getStringArray(R.array.scheduled_card_display_values).toList()
        assertEquals(listOf("both", "countdown", "date"), modes)
        for ((mode, expected) in (modes + "unknown").zip(listOf(both, countdown, date, both))) {
            PreferenceManager.getDefaultSharedPreferences(app).edit().putString(app.getString(R.string.scheduled_card_display_key), mode).commit()
            assertEquals(expected, UpcomingStreamCountdown.label(app, stream, now))
            assertNull(UpcomingStreamCountdown.label(app, stream, stream.startAt))
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "de-rDE-w360dp-h800dp-port-mdpi")
    fun largeMetadataWrapsInNarrowRowsAndRecyclingRestoresSingleLine() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val stream = StreamInfoItem(0, "https://example.org/live", "Live", StreamType.VIDEO_STREAM)
        stream.upcomingStatus = true
        stream.startAt = System.currentTimeMillis() + DateUtils.HOUR_IN_MILLIS
        val date = DateUtils.formatDateTime(context, stream.startAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
        for ((layoutId, width) in listOf(R.layout.list_stream_item to 360, R.layout.list_stream_grid_item to 180, R.layout.list_stream_card_item to 360)) {
            val row = LayoutInflater.from(context).inflate(layoutId, null)
            row.findViewById<TextView>(R.id.itemUploaderView).text = "Example channel"
            val details = row.findViewById<TextView>(R.id.itemAdditionalDetails)
            details.textSize = 20f
            UpcomingStreamCountdown.bind(details, stream, "")
            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            row.layout(0, 0, width, row.measuredHeight)
            assertTrue(details.text.toString(), details.text.endsWith("\n$date"))
            assertTrue(details.lineCount >= 2)
            assertTrue(context.resources.getResourceEntryName(layoutId), details.layout.height <= details.height)
            for (line in 0 until details.lineCount) assertEquals(0, details.layout.getEllipsisCount(line))
            UpcomingStreamCountdown.bind(details, null, "regular")
            assertEquals(1, details.maxLines)
            assertEquals(TextUtils.TruncateAt.END, details.ellipsize)
            assertEquals("regular", details.text.toString())
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun resizeRestoresOneLineWhenBothValuesFit() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val view = LayoutInflater.from(context).inflate(R.layout.list_stream_item, null).findViewById<TextView>(R.id.itemAdditionalDetails)
        val stream = StreamInfoItem(0, "https://example.org/live", "Live", StreamType.VIDEO_STREAM)
        stream.startAt = System.currentTimeMillis() + DateUtils.HOUR_IN_MILLIS
        UpcomingStreamCountdown.bind(view, stream, "")
        view.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        assertTrue(view.text.contains('\n'))
        view.measure(View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        assertTrue(view.text.contains(" · "))
        UpcomingStreamCountdown.clear(view)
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
