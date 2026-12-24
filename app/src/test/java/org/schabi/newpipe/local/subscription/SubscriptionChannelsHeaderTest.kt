package org.schabi.newpipe.local.subscription

import android.app.Activity
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.SubscriptionChannelsHeaderBinding
import org.schabi.newpipe.local.subscription.item.SubscriptionChannelsHeader

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], qualifiers = "mdpi")
class SubscriptionChannelsHeaderTest {
    @Test
    fun reviewSwitchesEditToRetryAndPreventsDuplicateRetries() {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.LightTheme)
        controller.setup()
        try {
            val binding = SubscriptionChannelsHeaderBinding.inflate(LayoutInflater.from(activity))
            var retries = 0
            val header = SubscriptionChannelsHeader({ error("unexpected edit") }, {}, {}).apply {
                count = 2
                onAttention = { attentionOnly = !attentionOnly }
                onRetryAll = { retries++ }
            }
            header.bindControls(binding)
            binding.channelsHeaderAttention.performClick()
            header.bindControls(binding)
            assertTrue(binding.channelsHeaderAttention.isSelected)
            assertEquals(activity.getString(R.string.feed_attention_retry_all), binding.channelsHeaderEdit.contentDescription)
            binding.channelsHeaderEdit.performClick()
            assertEquals(1, retries)
            header.retrying = true
            header.bindControls(binding)
            assertFalse(binding.channelsHeaderEdit.isEnabled)
            header.retrying = false
            header.count = 0
            header.bindControls(binding)
            assertFalse(binding.channelsHeaderEdit.isEnabled)
            binding.channelsHeaderAttention.performClick()
            header.bindControls(binding)
            assertTrue(binding.channelsHeaderEdit.isEnabled)
            assertEquals(activity.getString(R.string.subscription_channels_edit), binding.channelsHeaderEdit.contentDescription)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun countStaysNumericAndActionsKeepTheirAccessibleMeaningInBrowseAndEditModes() {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.LightTheme)
        controller.setup()
        try {
            val binding = SubscriptionChannelsHeaderBinding.inflate(LayoutInflater.from(activity))
            var edits = 0
            var searches = 0
            var collapses = 0
            var filters = 0
            val header = SubscriptionChannelsHeader({ edits++ }, { searches++ }, { collapses++ }, { filters++ })
            header.count = 42
            header.collapsed = true
            header.bind(binding, 0)
            assertEquals("42", binding.channelsHeaderCount.text.toString())
            assertEquals(activity.resources.getQuantityString(R.plurals.subscription_total_count, 42, 42), binding.channelsHeaderCount.contentDescription)
            assertEquals(activity.getString(R.string.subscription_channels_expand), binding.channelsHeaderCollapse.contentDescription)
            assertEquals(activity.getString(R.string.subscription_service_filter), binding.channelsHeaderFilter.contentDescription)
            assertFalse(binding.channelsHeaderFilter.isSelected)
            binding.channelsHeaderEdit.performClick()
            binding.channelsHeaderSearch.performClick()
            binding.channelsHeaderCollapse.performClick()
            binding.channelsHeaderFilter.performClick()
            assertEquals(listOf(1, 1, 1, 1), listOf(edits, searches, collapses, filters))
            header.bindControls(binding, editing = true)
            assertEquals(View.GONE, binding.channelsHeaderCollapse.visibility)
            assertEquals(activity.getString(R.string.playlist_edit_done), binding.channelsHeaderEdit.contentDescription)
            assertTrue(header.collapsed)
            binding.channelsHeaderEdit.performClick()
            binding.channelsHeaderSearch.performClick()
            binding.channelsHeaderFilter.performClick()
            assertEquals(listOf(2, 2, 1, 2), listOf(edits, searches, collapses, filters))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun serviceFilterStateAndAccessibleLabelResetWithoutChangingTheTotalCount() {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.LightTheme)
        controller.setup()
        try {
            val binding = SubscriptionChannelsHeaderBinding.inflate(LayoutInflater.from(activity))
            val header = SubscriptionChannelsHeader({}, {}, {}).apply {
                count = 42
                serviceFilterName = "SoundCloud"
            }
            for (editing in listOf(false, true)) {
                header.bindControls(binding, editing)
                assertTrue(binding.channelsHeaderFilter.isSelected)
                assertEquals(activity.getString(R.string.subscription_service_filter_active, "SoundCloud"), binding.channelsHeaderFilter.contentDescription)
                assertEquals(MaterialColors.getColor(binding.channelsHeaderFilter, com.google.android.material.R.attr.colorPrimary), binding.channelsHeaderFilter.imageTintList?.defaultColor)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    assertEquals(binding.channelsHeaderFilter.contentDescription, binding.channelsHeaderFilter.tooltipText)
                }
                assertEquals("42", binding.channelsHeaderCount.text.toString())
                assertEquals(activity.resources.getQuantityString(R.plurals.subscription_total_count, 42, 42), binding.channelsHeaderCount.contentDescription)
            }

            header.serviceFilterName = null
            header.bindControls(binding)
            assertFalse(binding.channelsHeaderFilter.isSelected)
            assertEquals(activity.getString(R.string.subscription_service_filter), binding.channelsHeaderFilter.contentDescription)
            assertEquals(MaterialColors.getColor(binding.channelsHeaderFilter, com.google.android.material.R.attr.colorOnSurfaceVariant), binding.channelsHeaderFilter.imageTintList?.defaultColor)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                assertEquals(binding.channelsHeaderFilter.contentDescription, binding.channelsHeaderFilter.tooltipText)
            }
            assertEquals("42", binding.channelsHeaderCount.text.toString())
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
