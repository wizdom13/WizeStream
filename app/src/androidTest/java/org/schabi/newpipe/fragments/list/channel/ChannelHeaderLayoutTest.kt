package org.schabi.newpipe.fragments.list.channel

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.appbar.AppBarLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.info_list.holder.ChannelItemCounts
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.views.ChannelAppBarLayout

@RunWith(AndroidJUnit4::class)
class ChannelHeaderLayoutTest {
    @Test
    fun headerControlsStayVisibleAcrossOrientationsAndBannerStates() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.LightTheme)

            assertHeaderAtSize(context, 1080, 2400, showBanner = true)
            assertHeaderAtSize(context, 1080, 2400, showBanner = false)
            assertHeaderAtSize(context, 2400, 1080, showBanner = true)
            assertHeaderAtSize(context, 2400, 1080, showBanner = false)
        }
    }

    @Test
    fun podcastCountHidesWithoutRemovingActionsAndRebindingRestoresOtherServiceCounts() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.LightTheme)
            listOf(1080 to 2400, 2400 to 1080).forEach { (width, height) ->
                val root = LayoutInflater.from(context)
                    .inflate(R.layout.fragment_channel, FrameLayout(context), false)
                val title = root.findViewById<TextView>(R.id.channel_title_view)
                val subscribers = root.findViewById<TextView>(R.id.channel_subscriber_view)
                val actions = root.findViewById<View>(R.id.channel_subscription_actions)
                val subscribeButton = root.findViewById<View>(R.id.channel_subscribe_button)
                val groupButton = root.findViewById<View>(R.id.channel_group_button)
                title.text = "Independent podcast"
                groupButton.visibility = View.VISIBLE

                listOf(-1L, 0L, 12_345L).forEach { count ->
                    ChannelItemCounts.bindSubscriberCount(subscribers, ServiceList.YouTube.serviceId, count)
                    measureAndLayout(root, width, height)
                    assertVisibleAndMeasured(subscribers)
                    val expected = if (count < 0) {
                        context.getString(R.string.subscribers_count_not_available)
                    } else {
                        Localization.shortSubscriberCount(context, count)
                    }
                    assertEquals(expected, subscribers.text.toString())

                    ChannelItemCounts.bindSubscriberCount(subscribers, ServiceList.Podcasts.serviceId, count)
                    measureAndLayout(root, width, height)
                    assertEquals(View.GONE, subscribers.visibility)
                    assertEquals("", subscribers.text.toString())
                    listOf(title, actions, subscribeButton, groupButton).forEach(::assertVisibleAndMeasured)
                    assertEquals("Independent podcast", title.text.toString())
                }
            }
        }
    }

    private fun assertHeaderAtSize(
        context: Context,
        widthPixels: Int,
        heightPixels: Int,
        showBanner: Boolean
    ) {
        val root = LayoutInflater.from(context)
            .inflate(R.layout.fragment_channel, FrameLayout(context), false)
        val appBar = root.findViewById<AppBarLayout>(R.id.app_bar_layout)
        val bannerContainer = root.findViewById<View>(R.id.channel_banner_container)
        val banner = root.findViewById<ImageView>(R.id.channel_banner_image)

        assertTrue(appBar is ChannelAppBarLayout)
        assertTrue(bannerContainer is FrameLayout)
        assertEquals(View.GONE, bannerContainer.visibility)
        measureAndLayout(root, widthPixels, heightPixels)

        if (showBanner) {
            // Channel banners arrive asynchronously with ChannelInfo. Exercise the real transition
            // from no reserved banner space to a newly visible, measured banner.
            bannerContainer.visibility = View.VISIBLE
            measureAndLayout(root, widthPixels, heightPixels)
        }

        val metadataRow = root.findViewById<View>(R.id.channel_metadata_row)
        val avatar = root.findViewById<ImageView>(R.id.channel_avatar_view)
        val title = root.findViewById<TextView>(R.id.channel_title_view)
        title.text = "Sabine Hossenfelder and the science of everything"
        measureAndLayout(root, widthPixels, heightPixels)
        assertEquals(2, title.maxLines)
        assertTrue(title.lineCount in 1..2)
        val subscriberCount = root.findViewById<View>(R.id.channel_subscriber_view)
        val subscriptionActions =
            root.findViewById<View>(R.id.channel_subscription_actions)
        val subscribeButton = root.findViewById<View>(R.id.channel_subscribe_button)

        if (showBanner) {
            assertVisibleAndMeasured(banner)
            assertVisibleAndMeasured(bannerContainer)
            assertEquals(ImageView.ScaleType.CENTER_CROP, banner.scaleType)
            assertEquals(bannerContainer.height, banner.height)
            assertTrue(metadataRow.top >= bannerContainer.bottom)
        } else {
            assertEquals(View.GONE, bannerContainer.visibility)
            assertEquals(0, metadataRow.top)
        }

        val metadataLayoutParams = metadataRow.layoutParams as AppBarLayout.LayoutParams
        assertEquals(0, metadataLayoutParams.scrollFlags)
        assertTrue(appBar.totalScrollRange <= bannerContainer.height)
        assertTrue(appBar.height - appBar.totalScrollRange >= metadataRow.height)
        assertTrue(metadataRow.bottom <= appBar.height)
        // The outer pager must fit even when the inner tab has consumed the scroll
        // and the banner is still expanded.
        val pager = root.findViewById<View>(R.id.view_pager)
        val container = pager.parent as View
        assertTrue(container.top + pager.bottom <= root.height)
        assertTrue(pager.height > 0)
        assertEquals(ImageView.ScaleType.CENTER_CROP, avatar.scaleType)
        assertTrue(subscriptionActions.right < metadataRow.width)

        listOf(avatar, title, subscriberCount, subscriptionActions, subscribeButton).forEach {
            assertVisibleAndMeasured(it)
            assertContainedIn(metadataRow, it)
        }
    }

    private fun measureAndLayout(root: View, widthPixels: Int, heightPixels: Int) {
        val width = View.MeasureSpec.makeMeasureSpec(widthPixels, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(heightPixels, View.MeasureSpec.EXACTLY)
        root.measure(width, height)
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
    }

    private fun assertVisibleAndMeasured(view: View) {
        assertEquals(View.VISIBLE, view.visibility)
        assertTrue(view.width > 0)
        assertTrue(view.height > 0)
    }

    private fun assertContainedIn(container: View, child: View) {
        assertTrue(child.left >= 0)
        assertTrue(child.top >= 0)
        assertTrue(child.right <= container.width)
        assertTrue(child.bottom <= container.height)
    }
}
