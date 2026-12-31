package org.schabi.newpipe.util

import android.content.Context
import android.content.SharedPreferences
import android.text.format.DateUtils
import android.view.View
import android.widget.TextView
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Uses provider-supplied scheduled times, never estimates a start from upload age. */
object UpcomingStreamCountdown {
    @JvmStatic
    @JvmOverloads
    fun label(
        context: Context,
        stream: StreamInfoItem,
        nowMillis: Long = System.currentTimeMillis()
    ): String? {
        val futureStart = futureStartMillis(stream, nowMillis) ?: return null
        return describe(context, futureStart, nowMillis, displayMode(context)).inlineText
    }

    private fun displayMode(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)
        .getString(context.getString(R.string.scheduled_card_display_key), "both")

    private data class Label(val inlineText: String, val stackedText: String? = null)

    private fun describe(context: Context, futureStart: Long, nowMillis: Long, mode: String?): Label {
        fun localTime(): String {
            val flags = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME
            val absolute = PreferenceManager.getDefaultSharedPreferences(context).getBoolean("absolute_video_dates", false)
            return DateUtils.formatDateTime(context, futureStart, if (absolute) flags or DateUtils.FORMAT_SHOW_YEAR else flags)
        }
        if (mode == "date") return Label(localTime())
        val remaining = (futureStart - nowMillis - 1) / 1000 + 1
        val countdown = context.getString(R.string.scheduled_countdown, DateUtils.formatElapsedTime(remaining))
        if (mode == "countdown") return Label(countdown)
        val local = localTime()
        return Label(
            context.getString(R.string.scheduled_card_time, countdown, local),
            context.getString(R.string.scheduled_card_time_stacked, countdown, local)
        )
    }

    /** Pick the line break before TextView measures height, including the first grid layout. */
    @JvmStatic
    fun fitToWidth(view: TextView, width: Int) {
        (view.getTag(R.id.scheduled_card_clock) as? Clock)?.fit(width)
    }

    @JvmStatic
    fun bind(view: TextView, stream: StreamInfoItem?, fallback: String) {
        clear(view)
        val now = System.currentTimeMillis()
        val start = stream?.let { futureStartMillis(it, now) }
        if (start == null) {
            if (stream?.upcomingStatus == true) view.setText(R.string.scheduled_card_badge) else view.text = fallback
            return
        }
        val clock = Clock(view, start)
        view.setTag(R.id.scheduled_card_clock, clock)
        clock.bind()
    }

    fun clear(view: TextView) {
        val clock = view.getTag(R.id.scheduled_card_clock) as? Clock ?: return
        clock.unbind()
        view.setTag(R.id.scheduled_card_clock, null)
    }

    private class Clock(private val view: TextView, private val start: Long) : Runnable, View.OnAttachStateChangeListener {
        private val originalLines = view.maxLines
        private val originalEllipsize = view.ellipsize
        private val prefs = PreferenceManager.getDefaultSharedPreferences(view.context)
        private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "absolute_video_dates" || key == view.context.getString(R.string.scheduled_card_display_key)) run()
        }
        private var label: Label? = null

        fun fit(width: Int) {
            val current = label ?: return
            val available = width - view.compoundPaddingLeft - view.compoundPaddingRight
            val text = if (current.stackedText != null && available > 0 && view.paint.measureText(current.inlineText) > available) {
                current.stackedText
            } else {
                current.inlineText
            }
            if (text != view.text.toString()) view.text = text
        }

        fun bind() {
            // Even a single localized date can need more than one line with large fonts.
            view.maxLines = Int.MAX_VALUE
            view.ellipsize = null
            view.addOnAttachStateChangeListener(this)
            if (view.isAttachedToWindow) onViewAttachedToWindow(view) else run()
        }

        fun unbind() {
            onViewDetachedFromWindow(view)
            view.removeOnAttachStateChangeListener(this)
            view.maxLines = originalLines
            view.ellipsize = originalEllipsize
        }

        override fun run() {
            view.removeCallbacks(this)
            val now = System.currentTimeMillis()
            if (now >= start) {
                // Only a new provider response can establish that the broadcast started.
                view.setText(R.string.scheduled_card_badge)
                clear(view)
                return
            }
            val mode = displayMode(view.context)
            label = describe(view.context, start, now, mode)
            fit(view.width)
            if (view.isAttachedToWindow) {
                val delay = if (mode == "date") start - now else (start - now - 1) % 1000 + 1
                view.postDelayed(this, delay)
            }
        }

        override fun onViewAttachedToWindow(v: View) {
            prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
            run()
        }

        override fun onViewDetachedFromWindow(v: View) {
            prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
            v.removeCallbacks(this)
        }
    }

    internal fun futureStartMillis(stream: StreamInfoItem, nowMillis: Long): Long? {
        if (stream.upcomingStatus == false) return null
        val start = stream.startAt.takeIf { it > 0 }?.let {
            if (it < 10_000_000_000L) it * 1_000L else it
        } ?: stream.uploadDate?.takeUnless {
            stream.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID && it.isApproximation
        }?.offsetDateTime()?.toInstant()?.toEpochMilli()
        return start?.takeIf { it > nowMillis }
    }
}
