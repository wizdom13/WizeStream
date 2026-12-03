/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.time.Duration
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.framework
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.spy
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** Exercises the artwork action through the real sheet callback and existing player cleanup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port")
class RadioPageCloseTest {
    private lateinit var activityController: ActivityController<AppCompatActivity>
    private lateinit var activity: AppCompatActivity
    private lateinit var fragment: VideoDetailFragment
    private lateinit var binding: FragmentVideoDetailBinding
    private lateinit var parent: CoordinatorLayout
    private lateinit var sheet: BottomSheetBehavior<FrameLayout>
    private lateinit var lifecycle: LifecycleRegistry
    private val holder = mock(PlayerHolder::class.java)
    private val station = PlayQueueItem.radioStation("Station", "https://radio.example/live", "Country", false, null)
    private val queue = LocalMediaPlayQueue(listOf(station), 0)
    private val stackField = VideoDetailFragment::class.java.getDeclaredField("stack").apply { isAccessible = true }
    private var previousStack: Any? = null

    @Before
    fun setUp() {
        previousStack = stackField.get(null)
        stackField.set(null, DetailNavigationHistory())
        activityController = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity = activityController.get().apply { setTheme(R.style.DarkTheme) }
        activityController.setup().visible()
        binding = FragmentVideoDetailBinding.inflate(LayoutInflater.from(activity))
        sheet = BottomSheetBehavior<FrameLayout>().apply {
            isHideable = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        val sheetView = FrameLayout(activity).apply {
            id = R.id.fragment_player_holder
            addView(binding.root)
        }
        parent = CoordinatorLayout(activity).apply {
            addView(FrameLayout(activity).apply { id = R.id.fragment_holder })
            addView(Toolbar(activity).apply { id = R.id.toolbar })
            addView(sheetView, CoordinatorLayout.LayoutParams(-1, -1).apply { behavior = sheet })
        }
        activity.setContentView(parent)

        fragment = spy(VideoDetailFragment.getInstance(station.serviceId, station.url, station.title, queue))
        doReturn(activity).`when`(fragment).requireActivity()
        doReturn(activity).`when`(fragment).requireContext()
        doReturn(activity.resources).`when`(fragment).resources
        doReturn(binding.root).`when`(fragment).requireView()
        doReturn(binding.root).`when`(fragment).view
        val owner = object : LifecycleOwner {
            override val lifecycle: Lifecycle get() = this@RadioPageCloseTest.lifecycle
        }
        lifecycle = LifecycleRegistry(owner).apply { currentState = Lifecycle.State.STARTED }
        doReturn(owner).`when`(fragment).viewLifecycleOwner
        field(fragment, "activity", activity)
        field(fragment, "binding", binding)
        field(fragment, "playerHolder", holder)
        field(fragment, "detailNavigation", binding.root.findViewById<View>(R.id.detail_navigation))
        invoke("setOnClickListeners")
        invoke("setupBottomPlayer")
        layout()
    }

    @After
    fun tearDown() {
        if (::fragment.isInitialized) invoke("clearBottomPlayerViewListeners")
        if (::lifecycle.isInitialized) lifecycle.currentState = Lifecycle.State.DESTROYED
        activityController.pause().stop().destroy()
        queue.dispose()
        stackField.set(null, previousStack)
        framework().clearInlineMocks()
    }

    @Test
    fun artworkCloseStopsPlaybackAndRemovesThePageWithoutLeavingAMiniPlayer() {
        val navigation = stackField.get(null) as DetailNavigationHistory
        navigation.push(StackItem(station.serviceId, station.url, station.title, queue), queue)
        assertEquals(View.VISIBLE, binding.detailRadioCloseButton.visibility)
        assertTrue(binding.detailRadioCloseButton.performClick())
        settle()
        assertEquals(BottomSheetBehavior.STATE_HIDDEN, sheet.state)
        assertEquals(0, sheet.peekHeight)
        assertEquals(View.GONE, binding.detailRadioCloseButton.visibility)
        assertNull(fragment.playQueue)
        assertNull(fragment.currentLocalItem)
        assertTrue("Explicit player close releases its navigation history", navigation.isEmpty())
        verify(holder).stopService()

        // Closing before service metadata arrives must not resurrect the dismissed station.
        fragment.onMetadataUpdate(LocalMediaItemTag.of(station), queue)
        assertEquals(BottomSheetBehavior.STATE_HIDDEN, sheet.state)
        assertNull(fragment.playQueue)
    }

    @Test
    fun backStillAllowsMinimizingAndBothCloseButtonsUseTheSameCleanup() {
        assertFalse(fragment.onBackPressed())
        // MainActivity handles the unconsumed Back by collapsing the sheet.
        sheet.state = BottomSheetBehavior.STATE_COLLAPSED
        settle()
        assertEquals(BottomSheetBehavior.STATE_COLLAPSED, sheet.state)
        assertEquals(View.GONE, binding.detailRadioCloseButton.visibility)
        assertFalse(binding.detailRadioCloseButton.isEnabled)
        verify(holder, never()).stopService()

        assertTrue(binding.overlayCloseButton.performClick())
        settle()
        assertEquals(BottomSheetBehavior.STATE_HIDDEN, sheet.state)
        assertEquals(0, sheet.peekHeight)
        verify(holder).stopService()
    }

    @Test
    fun hiddenArtworkActionCannotCloseTheSheetAfterAnItemTransition() {
        RadioDetailPresentation.updateArtworkAction(binding, station)
        assertEquals(activity.getString(R.string.volume), binding.detailThumbnailRootLayout.contentDescription)
        fragment.setInitialData(0, "https://video.example/next", "Next video", null)
        assertEquals(activity.getString(R.string.play), binding.detailThumbnailRootLayout.contentDescription)
        assertEquals(View.GONE, binding.detailRadioCloseButton.visibility)
        binding.detailRadioCloseButton.performClick()
        assertEquals(BottomSheetBehavior.STATE_EXPANDED, sheet.state)
        verify(holder, never()).stopService()
    }

    @Test
    fun radioArtworkOpensVolumeWithoutInvokingPlaybackRecoveryOrChangingTheQueue() {
        val controls = mock(DirectStreamDetailsController::class.java)
        val player = mock(Player::class.java)
        field(fragment, "currentLocalItem", station)
        field(fragment, "directStreamDetails", controls)
        field(fragment, "player", player)
        val currentQueue = fragment.playQueue
        assertTrue(binding.detailThumbnailRootLayout.performClick())
        verify(controls).showRadioVolume()
        verifyNoInteractions(player)
        assertSame(currentQueue, fragment.playQueue)
        assertEquals(BottomSheetBehavior.STATE_EXPANDED, sheet.state)
        verify(holder, never()).stopService()
    }

    @Test
    fun portraitCloseHasAnAccessibleTouchTargetAndDoesNotTriggerArtworkPlayback() {
        assertAccessiblePlacement()
        var artworkClicks = 0
        binding.detailThumbnailRootLayout.setOnClickListener { artworkClicks++ }
        binding.detailRadioCloseButton.performClick()
        settle()
        assertEquals(0, artworkClicks)
        verify(holder).stopService()
    }

    @Test
    @Config(qualifiers = "w900dp-h600dp-land")
    fun wideLayoutCloseUsesTheSameActionAndAccessibility() {
        assertAccessiblePlacement()
        binding.detailRadioCloseButton.performClick()
        settle()
        assertEquals(BottomSheetBehavior.STATE_HIDDEN, sheet.state)
        verify(holder).stopService()
    }

    @Test
    fun closeFollowsTheStartEdgeInRtlAndCannotKeepFocusWhenCollapsed() {
        val button = binding.detailRadioCloseButton
        binding.detailThumbnailRootLayout.layoutDirection = View.LAYOUT_DIRECTION_RTL
        layout()
        val params = button.layoutParams as FrameLayout.LayoutParams
        assertEquals(binding.detailThumbnailRootLayout.width - params.rightMargin, button.right)
        button.isFocusableInTouchMode = true
        assertTrue(button.requestFocus())
        sheet.state = BottomSheetBehavior.STATE_COLLAPSED
        settle()
        assertFalse(button.hasFocus())
        assertEquals(View.GONE, button.visibility)
    }

    private fun assertAccessiblePlacement() {
        val button = binding.detailRadioCloseButton
        val params = button.layoutParams as FrameLayout.LayoutParams
        val target = (48 * activity.resources.displayMetrics.density).roundToInt()
        assertEquals(target, button.width)
        assertEquals(target, button.height)
        assertEquals(Gravity.TOP or Gravity.START, params.gravity)
        assertEquals(params.leftMargin, button.left)
        assertEquals(params.topMargin, button.top)
        assertEquals(activity.getString(R.string.close), button.contentDescription)
        assertTrue(button.isFocusable)
        assertTrue(button.isEnabled)
        assertTrue(button.isClickable)
    }

    private fun layout() {
        val metrics = activity.resources.displayMetrics
        val config = activity.resources.configuration
        val width = (config.screenWidthDp * metrics.density).roundToInt()
        val height = (config.screenHeightDp * metrics.density).roundToInt()
        parent.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        parent.layout(0, 0, width, height)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        layout()
    }

    private fun invoke(name: String) = VideoDetailFragment::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(fragment)

    private fun field(target: Any, name: String, value: Any?) {
        var type: Class<*>? = target.javaClass
        while (type != null) {
            try {
                type.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                type = type.superclass
            }
        }
        error("Missing field: $name")
    }
}
