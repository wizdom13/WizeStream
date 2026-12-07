package org.schabi.newpipe.fragments.detail

import android.content.res.Configuration
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.view.ContextThemeWrapper
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.appbar.AppBarLayout
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.databinding.DirectStreamDetailsBinding
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.player.playqueue.PlayQueueItem

@RunWith(AndroidJUnit4::class)
class RadioDetailPresentationTest {
    @Test
    fun radioReplacesOldVideoLabelsAndHidesVideoSpecificContent() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val binding = FragmentVideoDetailBinding.inflate(activity.layoutInflater)
                activity.setContentView(binding.root)
                binding.detailVideoTitleView.text = "Previous video"
                binding.detailSubChannelTextView.text = "Previous channel"
                binding.viewPager.visibility = View.VISIBLE
                binding.detailControlsDownload.visibility = View.VISIBLE
                val station = PlayQueueItem.radioStation("Station", "https://example.com/live", "Country · Language", false, null)

                RadioDetailPresentation.show(binding, station)

                assertEquals("Station", binding.detailVideoTitleView.text.toString())
                assertEquals("Country · Language", binding.detailSubChannelTextView.text.toString())
                assertEquals(View.GONE, binding.viewPager.visibility)
                assertEquals(View.GONE, binding.detailControlsDownload.visibility)
                assertEquals(View.GONE, binding.detailControlsPopup.visibility)
                assertEquals(View.GONE, binding.detailDurationView.visibility)
                assertEquals(View.GONE, binding.detailThumbnailPlayButton.visibility)
                assertEquals(activity.getString(R.string.volume), binding.detailThumbnailRootLayout.contentDescription)
            }
        }
    }

    @Test
    fun radioAndTvActionsFitNarrowLargeArabicTextAndRemainReachableByScrolling() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            for (radio in listOf(true, false)) {
                lateinit var binding: DirectStreamDetailsBinding
                lateinit var controller: DirectStreamDetailsController
                scenario.onActivity { activity ->
                    val locale = Locale.forLanguageTag("ar")
                    val configuration = Configuration(activity.resources.configuration).apply {
                        fontScale = 1.8f
                        setLocale(locale)
                        setLayoutDirection(locale)
                    }
                    val context = ContextThemeWrapper(activity.createConfigurationContext(configuration), R.style.DarkTheme)
                    binding = DirectStreamDetailsBinding.inflate(LayoutInflater.from(context))
                    binding.root.layoutDirection = View.LAYOUT_DIRECTION_RTL
                    activity.setContentView(binding.root)
                    controller = DirectStreamDetailsController(activity, binding, Runnable {}, Runnable {}, Runnable {}, Runnable {})
                    val item = if (radio) {
                        PlayQueueItem.radioStation("إذاعة الموسيقى", "https://radio.example/live", "العربية", false, null)
                    } else {
                        PlayQueueItem.liveTv("قناة الأخبار", "https://tv.example/live.m3u8", "أخبار", "application/x-mpegURL", null)
                    }
                    controller.bind(item, null)
                    if (radio) {
                        binding.radioNowPlaying.visibility = View.VISIBLE
                        binding.radioSongTitle.text = "عنوان أغنية طويل لاختبار عرض النص دون اقتطاعه"
                        binding.radioSongArtist.text = "اسم الفنان الذي يؤدي هذه الأغنية"
                        binding.radioSongAlbum.text = "الألبوم: مجموعة الموسيقى العربية"
                    }
                }
                try {
                    awaitAttached(scenario) { binding.root }
                    scenario.onActivity {
                        val density = binding.root.resources.displayMetrics.density
                        val width = (320 * density).toInt()
                        val height = (480 * density).toInt()
                        binding.root.measure(
                            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
                        )
                        binding.root.layout(0, 0, width, height)
                        assertEquals(1.8f, binding.root.resources.configuration.fontScale, 0.01f)
                        assertEquals(View.LAYOUT_DIRECTION_RTL, binding.directStreamCopyDetails.layoutDirection)
                        assertEquals(if (radio) View.GONE else View.VISIBLE, binding.directStreamTvModes.visibility)
                        assertEquals(if (radio) View.VISIBLE else View.GONE, binding.radioFindStation.visibility)
                        val buttons = listOf(
                            binding.directStreamPrevious,
                            binding.directStreamNext,
                            binding.directStreamPlayPause,
                            binding.directStreamSleepTimer,
                            binding.directStreamInformation,
                            binding.directStreamAudioPlayer,
                            binding.directStreamWatch,
                            binding.directStreamBackground,
                            binding.directStreamPip,
                            binding.directStreamPopup,
                            binding.radioCopySong,
                            binding.radioSearchSong,
                            binding.directStreamCopyDetails,
                            binding.radioFindStation
                        ).filter { it.isShown }
                        assertTrue(buttons.size >= 7)
                        buttons.forEach { button ->
                            assertTrue("Touch target: ${button.text}", button.height >= (48 * density).toInt())
                            val text = requireNotNull(button.layout)
                            assertTrue(
                                "Text height: ${button.text}",
                                text.getLineBottom(text.lineCount - 1) <= button.height - button.compoundPaddingTop - button.compoundPaddingBottom
                            )
                            for (line in 0 until text.lineCount) assertEquals("Ellipsized: ${button.text}", 0, text.getEllipsisCount(line))
                        }
                        if (radio) {
                            listOf(binding.radioSongTitle, binding.radioSongArtist, binding.radioSongAlbum).forEach { label ->
                                assertEquals(View.LAYOUT_DIRECTION_RTL, label.layoutDirection)
                                val text = requireNotNull(label.layout)
                                assertTrue(text.getLineBottom(text.lineCount - 1) <= label.height - label.compoundPaddingTop - label.compoundPaddingBottom)
                                for (line in 0 until text.lineCount) assertEquals(0, text.getEllipsisCount(line))
                            }
                        }
                        binding.root.scrollTo(0, binding.root.getChildAt(0).height)
                        assertFalse(binding.root.canScrollVertically(1))
                        val viewport = IntArray(2)
                        val last = IntArray(2)
                        binding.root.getLocationInWindow(viewport)
                        val lastButton = if (radio) binding.radioFindStation else binding.directStreamCopyDetails
                        lastButton.getLocationInWindow(last)
                        assertTrue(last[1] >= viewport[1])
                        assertTrue(last[1] + lastButton.height <= viewport[1] + binding.root.height)
                    }
                } finally {
                    scenario.onActivity { controller.close() }
                }
            }
        }
    }

    @Test
    fun wideDetailsUseTheSameScrollingPageAndClearTheOldSourceActions() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val configuration = Configuration(activity.resources.configuration).apply {
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                    screenWidthDp = 960
                    screenHeightDp = 600
                }
                val context = ContextThemeWrapper(activity.createConfigurationContext(configuration), R.style.DarkTheme)
                val binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(context))
                activity.setContentView(binding.root)
                assertTrue(binding.relatedItemsLayout != null)
                val params = binding.directStreamDetails.root.layoutParams as CoordinatorLayout.LayoutParams
                assertTrue(params.behavior is AppBarLayout.ScrollingViewBehavior)
                val controller = DirectStreamDetailsController(activity, binding.directStreamDetails, Runnable {}, Runnable {}, Runnable {}, Runnable {})
                try {
                    val station = PlayQueueItem.radioStation("Station", "https://radio.example/live", "Rock", false, null)
                    RadioDetailPresentation.show(binding, station)
                    controller.bind(station, null)
                    assertEquals(View.VISIBLE, binding.directStreamDetails.root.visibility)
                    assertEquals(View.GONE, binding.directStreamDetails.directStreamTvModes.visibility)
                    assertEquals(View.GONE, binding.relatedItemsLayout!!.visibility)
                    val channel = PlayQueueItem.liveTv("Channel", "https://tv.example/live.m3u8", "News", "application/x-mpegURL", null)
                    LiveTvDetailPresentation.show(binding, channel)
                    assertEquals(activity.getString(R.string.play), binding.detailThumbnailRootLayout.contentDescription)
                    controller.bind(channel, null)
                    assertEquals(View.VISIBLE, binding.directStreamDetails.directStreamTvModes.visibility)
                    assertEquals(View.GONE, binding.viewPager.visibility)
                    assertEquals(View.GONE, binding.detailControlsDownload.visibility)
                    assertEquals("Channel", binding.detailVideoTitleView.text.toString())
                    controller.bind(null, null)
                    assertEquals(View.GONE, binding.directStreamDetails.root.visibility)
                } finally {
                    controller.close()
                }
            }
        }
    }

    private fun awaitAttached(scenario: ActivityScenario<AboutActivity>, view: () -> View) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            var attached = false
            scenario.onActivity { attached = view().isAttachedToWindow }
            if (attached) return
            SystemClock.sleep(10)
        }
        throw AssertionError("The direct-stream page did not attach to its activity")
    }
}
