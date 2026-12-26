/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription.activity

import android.app.Application
import android.content.DialogInterface
import android.os.Looper
import android.widget.EditText
import android.widget.ListView
import android.widget.Spinner
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.dao.SubscriptionActivity
import org.schabi.newpipe.database.subscription.SubscriptionEntity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SubscriptionActivityTest {
    private val now = TimeUnit.DAYS.toMillis(1000)
    private val filter = SubscriptionActivityFilter(now, 3)

    private fun row(id: Long, days: Long) = SubscriptionActivity(
        SubscriptionEntity(uid = id, name = "Channel $id", serviceId = 0),
        now - TimeUnit.DAYS.toMillis(days),
        null,
        false,
        0,
        now,
        1
    )

    @Test
    fun datesSortWithUnknownLastAndOnlyFreshEvidenceQualifiesForElapsedDays() {
        val old = row(1, 90)
        val recent = row(2, 29)
        val unknown = row(3, 365).copy(latest = null)
        val rows = listOf(unknown, old, recent)
        assertEquals(listOf(recent, old, unknown), filter.results(rows, false))
        assertEquals(listOf(old, recent, unknown), filter.results(rows, true))
        assertEquals(listOf(old), filter.results(rows, true, 90))
        assertEquals(emptyList<SubscriptionActivity>(), filter.results(rows, false, 91))
        assertEquals(ActivityQuality.STALE, filter.quality(old.copy(refreshed = now - TimeUnit.DAYS.toMillis(8))))
        assertEquals(ActivityQuality.STALE, filter.quality(old.copy(channel = old.channel.copy(youtubeModeMask = 3))))
        assertEquals(ActivityQuality.UNAVAILABLE, SubscriptionActivityFilter(now, 3, setOf(1L)).quality(old.copy(failedModes = 2)))
        assertEquals(ActivityQuality.UNKNOWN, filter.quality(old.copy(undated = true)))
        assertEquals(ActivityQuality.FAILED, filter.quality(old.copy(failedModes = 1)))
        assertEquals(ActivityQuality.STALE, filter.quality(old.copy(channel = old.channel.copy(feedMuted = true))))
    }

    @Test
    fun changingThresholdDropsEarlierSelectionsAndOnlyConfirmsVisibleMatches() {
        val host = Robolectric.buildActivity(ChannelActivityDialogTest.TestActivity::class.java).setup().visible()
        try {
            var selected = emptyList<Long>()
            val dialog = SubscriptionActivityDialog.create(host.get(), listOf(row(1, 100), row(2, 10)), filter) { channels ->
                selected = channels.map { it.uid }
            }
            dialog.show()
            val main = shadowOf(Looper.getMainLooper())
            main.idle()
            val all = dialog.getButton(DialogInterface.BUTTON_NEUTRAL)
            val submit = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            val list = requireNotNull(dialog.findViewById<ListView>(R.id.activity_channels))
            all.performClick()
            assertEquals(2, list.checkedItemCount)
            requireNotNull(dialog.findViewById<Spinner>(R.id.activity_filter)).setSelection(5)
            main.idle()
            requireNotNull(dialog.findViewById<EditText>(R.id.activity_days)).setText("60")
            main.idle()
            assertFalse(submit.isEnabled)
            assertEquals(1, list.count)
            all.performClick()
            submit.performClick()
            main.idle()
            assertEquals(listOf(1L), selected)
        } finally {
            host.pause().stop().destroy()
        }
    }
}
