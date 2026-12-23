package org.schabi.newpipe.util

import android.content.Context
import android.text.format.DateUtils
import android.view.View
import android.widget.TextView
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
        return describe(context, futureStart, nowMillis)
    }

    private fun describe(context: Context, futureStart: Long, nowMillis: Long): String {
        val remaining = (futureStart - nowMillis - 1) / 1000 + 1
        val countdown = context.getString(R.string.scheduled_countdown, DateUtils.formatElapsedTime(remaining))
        val local = DateUtils.formatDateTime(context, futureStart, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
        // Compact channel and feed rows ellipsize the end of their metadata line.
        return context.getString(R.string.scheduled_card_time, countdown, local)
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
        view.addOnAttachStateChangeListener(clock)
        clock.run()
    }

    fun clear(view: TextView) {
        val clock = view.getTag(R.id.scheduled_card_clock) as? Clock ?: return
        view.removeCallbacks(clock)
        view.removeOnAttachStateChangeListener(clock)
        view.setTag(R.id.scheduled_card_clock, null)
    }

    private class Clock(private val view: TextView, private val start: Long) : Runnable, View.OnAttachStateChangeListener {
        override fun run() {
            view.removeCallbacks(this)
            val now = System.currentTimeMillis()
            if (now >= start) {
                // Only a new provider response can establish that the broadcast started.
                view.setText(R.string.scheduled_card_badge)
                clear(view)
                return
            }
            view.text = describe(view.context, start, now)
            if (view.isAttachedToWindow) view.postDelayed(this, (start - now - 1) % 1000 + 1)
        }

        override fun onViewAttachedToWindow(v: View) = run()

        override fun onViewDetachedFromWindow(v: View) {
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
