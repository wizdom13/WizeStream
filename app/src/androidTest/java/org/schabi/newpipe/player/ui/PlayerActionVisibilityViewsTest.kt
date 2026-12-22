/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.ui

import android.content.res.Configuration
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onData
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.pressKey
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.lang.reflect.Proxy
import java.util.Locale
import org.hamcrest.Description
import org.hamcrest.TypeSafeMatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.player.event.PlayerServiceEventListener
import org.schabi.newpipe.settings.preferencesearch.SettingsSearchIndex

@RunWith(AndroidJUnit4::class)
class PlayerActionVisibilityViewsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val hiddenKey = PlayerActionVisibility.preferenceKey(context)
    private val orderKey = context.getString(R.string.portrait_player_actions_key)
    private val bottomKey = context.getString(R.string.bottom_player_controls_key)
    private var oldHidden: Set<String>? = null
    private var oldOrder: String? = null
    private var oldBottom: Boolean? = null

    @Before
    fun setUp() {
        oldHidden = preferences.getStringSet(hiddenKey, null)?.toSet()
        oldOrder = preferences.getString(orderKey, null)
        oldBottom = preferences.all[bottomKey] as? Boolean
        PlayerActionVisibility.save(context, emptySet())
    }

    @After
    fun restorePreferences() {
        preferences.edit().apply {
            oldHidden?.let { putStringSet(hiddenKey, it) } ?: remove(hiddenKey)
            oldOrder?.let { putString(orderKey, it) } ?: remove(orderKey)
            oldBottom?.let { putBoolean(bottomKey, it) } ?: remove(bottomKey)
        }.commit()
    }

    @Test
    fun landscapeCompletionKeepsReplayControlsInsideFullscreenPlayer() {
        preferences.edit().putBoolean(bottomKey, false).commit()
        withCaptionPlayer { scenario, player ->
            val transitions = mutableListOf<Boolean>()
            val listener = Proxy.newProxyInstance(
                PlayerServiceEventListener::class.java.classLoader,
                arrayOf(PlayerServiceEventListener::class.java)
            ) { _, method, args ->
                if (method.name == "onFullscreenStateChanged") transitions.add(args!![0] as Boolean)
                if (method.returnType == Boolean::class.javaPrimitiveType) false else null
            } as PlayerServiceEventListener
            lateinit var binding: PlayerBinding
            lateinit var ui: MainPlayerUi
            scenario.onActivity { activity ->
                val landscape = Configuration(activity.resources.configuration).apply {
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                    screenWidthDp = 780
                    screenHeightDp = 360
                }
                val themed = ContextThemeWrapper(activity.createConfigurationContext(landscape), R.style.DarkTheme)
                binding = PlayerBinding.inflate(LayoutInflater.from(themed))
                activity.setContentView(binding.root)
                val selector = DefaultTrackSelector(themed)
                player.setExoPlayerForLifecycle(ExoPlayer.Builder(themed).setTrackSelector(selector).build())
                player.setTrackSelectorForLifecycle(selector)
                player.setFragmentListener(listener)
                ui = MainPlayerUi(player, binding)
                player.UIs().addAndPrepare(ui)
                ui.setFullscreen(true)
                assertTrue(ui.isFullscreen)
                transitions.clear()
                binding.playbackSeekBar.max = 60_000
                binding.playbackSeekBar.progress = 59_000
                ui.onCompleted()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                val root = binding.root
                val density = root.resources.displayMetrics.density
                val width = (780 * density).toInt()
                val height = (360 * density).toInt()
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
                )
                root.layout(0, 0, width, height)
                assertTrue(ui.isFullscreen)
                assertFalse(transitions.contains(false))
                assertEquals(0, binding.playbackControlRoot.paddingTop)
                assertEquals(0, binding.playbackControlRoot.paddingBottom)
                val viewport = Rect(0, 0, width, height)
                for (view in listOf<View>(binding.playbackSeekBar, binding.playbackCurrentTime, binding.screenRotationButton)) {
                    val bounds = Rect(0, 0, view.width, view.height)
                    root.offsetDescendantRectToMyCoords(view, bounds)
                    assertEquals(View.VISIBLE, view.visibility)
                    assertTrue("Replay control outside the player: $bounds", !bounds.isEmpty && viewport.contains(bounds))
                }
                ui.setFullscreen(false)
                assertFalse(ui.isFullscreen)
                assertEquals(listOf(false), transitions)
                player.removeFragmentListener(listener)
            }
        }
    }

    @Test
    fun metadataUpdatesCannotRevealHiddenToolsAndUnhidingRestoresAvailability() = withPlayer { binding ->
        binding.captionTextView.visibility = View.GONE
        binding.projectionButton.visibility = View.INVISIBLE
        binding.castToPairedDevice.visibility = View.VISIBLE
        PlayerActionVisibility.save(context, setOf("captions", "projection", "cast"))
        binding.captionTextView.visibility = View.VISIBLE
        binding.castToPairedDevice.visibility = View.VISIBLE
        assertEquals(View.GONE, binding.captionTextView.visibility)
        assertEquals(View.GONE, binding.projectionButton.visibility)
        assertEquals(View.GONE, binding.castToPairedDevice.visibility)

        // The provider removed captions before the user showed the tools again.
        binding.captionTextView.visibility = View.GONE
        PlayerActionVisibility.save(context, emptySet())
        assertEquals(View.GONE, binding.captionTextView.visibility)
        assertEquals(View.INVISIBLE, binding.projectionButton.visibility)
        assertEquals(View.VISIBLE, binding.castToPairedDevice.visibility)
        binding.captionTextView.visibility = View.VISIBLE
        assertEquals(View.VISIBLE, binding.captionTextView.visibility)
    }

    @Test
    fun hiddenCaptionsCollapseTheirContainerAndHiddenToolsLoseFocus() = withPlayer { binding ->
        binding.captionTextView.visibility = View.VISIBLE
        binding.castToPairedDevice.visibility = View.VISIBLE
        measure(binding.root, 360, 640)
        val row = binding.secondaryControls.getChildAt(0)
        val captionContainer = binding.captionTextView.parent as View
        val originalWidth = row.measuredWidth
        assertTrue(captionContainer.measuredWidth > 0)
        assertTrue(binding.castToPairedDevice.requestFocus())

        PlayerActionVisibility.save(context, setOf("captions", "cast"))
        measure(binding.root, 360, 640)
        assertEquals(0, captionContainer.measuredWidth)
        assertTrue(row.measuredWidth < originalWidth)
        assertFalse(binding.castToPairedDevice.hasFocus())
        assertTrue(binding.playPauseButton.hasFocus())
        val focusable = arrayListOf<View>()
        binding.root.addFocusables(focusable, View.FOCUS_FORWARD, View.FOCUSABLES_ALL)
        assertFalse(binding.captionTextView in focusable)
        assertFalse(binding.castToPairedDevice in focusable)
        assertTrue(binding.playPauseButton in focusable)
    }

    @Test
    fun detachedControlsRefreshOnReattachWithoutLosingTheirRequestedState() = withPlayer { binding ->
        val button = binding.castToPairedDevice
        val row = button.parent as LinearLayout
        val index = row.indexOfChild(button)
        val params = button.layoutParams
        button.visibility = View.VISIBLE
        row.removeView(button)
        assertFalse(button.isAttachedToWindow)
        PlayerActionVisibility.save(context, setOf("cast"))
        assertEquals("Detached controls must not retain a preference listener", View.VISIBLE, button.visibility)
        row.addView(button, index, params)
        assertEquals(View.GONE, button.visibility)
        button.visibility = View.GONE
        row.removeView(button)
        PlayerActionVisibility.save(context, emptySet())
        row.addView(button, index, params)
        assertEquals("An unavailable control must stay unavailable after reattachment", View.GONE, button.visibility)
        button.visibility = View.VISIBLE
        assertEquals(View.VISIBLE, button.visibility)
    }

    @Test
    fun listenEntryCanBeHiddenWhileTheActiveReturnStillWorks() = withPlayer { binding ->
        val button = binding.listenModeButton
        assertEquals(View.VISIBLE, button.visibility)
        PlayerActionVisibility.save(context, setOf("listen"))
        assertEquals(View.GONE, button.visibility)
        button.setListening(true)
        assertEquals(View.VISIBLE, button.visibility)
        assertTrue(button.isActivated)
        assertEquals(context.getString(R.string.exit_listen_mode), button.contentDescription)

        // A live settings change must not remove the active mode's exit action.
        PlayerActionVisibility.save(context, emptySet())
        PlayerActionVisibility.save(context, setOf("listen"))
        assertEquals(View.VISIBLE, button.visibility)
        var returnsToVideo = 0
        button.setOnClickListener {
            returnsToVideo++
            button.setListening(false)
        }
        assertTrue(button.performClick())
        assertEquals(1, returnsToVideo)
        assertEquals(View.GONE, button.visibility)
        assertFalse(button.isActivated)
        assertEquals(context.getString(R.string.enter_listen_mode), button.contentDescription)
        PlayerActionVisibility.save(context, emptySet())
        assertEquals(View.VISIBLE, button.visibility)
    }

    @Test
    fun savedHiddenListenStateRestoresItsReturnOnFreshBindingAndReattachment() {
        PlayerActionVisibility.save(context, setOf("listen"))
        withPlayer { binding ->
            val button = binding.listenModeButton
            assertEquals(View.GONE, button.visibility)
            // MainPlayerUi supplies the retained presentation when a new UI is initialized.
            button.setListening(true)
            val row = button.parent as LinearLayout
            val index = row.indexOfChild(button)
            val params = button.layoutParams
            row.removeView(button)
            PlayerActionVisibility.save(context, emptySet())
            PlayerActionVisibility.save(context, setOf("listen"))
            row.addView(button, index, params)
            assertEquals(View.VISIBLE, button.visibility)
            assertEquals(context.getString(R.string.exit_listen_mode), button.contentDescription)

            button.visibility = View.GONE
            PlayerActionVisibility.save(context, emptySet())
            assertEquals("The mode exception must not override owner availability", View.GONE, button.visibility)
            button.visibility = View.VISIBLE
            PlayerActionVisibility.save(context, setOf("listen"))
            button.setListening(false)
            assertEquals(View.GONE, button.visibility)
            row.removeView(button)
            PlayerActionVisibility.save(context, emptySet())
            assertEquals("Detached controls must release their preference listener", View.GONE, button.visibility)
            row.addView(button, index, params)
            assertEquals(View.VISIBLE, button.visibility)
        }
    }

    @Test
    fun portraitOrderFullscreenReparentingAndPopupAvailabilityKeepTheMask() {
        for (orientation in listOf(Configuration.ORIENTATION_PORTRAIT, Configuration.ORIENTATION_LANDSCAPE)) {
            withPlayer(orientation) { binding ->
                PortraitPlayerActions.save(context, listOf("cast", "share", "captions"))
                val order = preferences.getString(orderKey, null)
                PlayerActionVisibility.save(context, setOf("cast", "share"))
                PortraitPlayerActions.apply(binding.secondaryControls)
                val row = binding.secondaryControls.getChildAt(0) as LinearLayout
                // A single saved order now applies to both orientations, even when tools are hidden.
                assertEquals(R.id.castToPairedDevice, row.getChildAt(0).id)
                assertEquals(R.id.share, row.getChildAt(1).id)
                assertEquals(R.id.share_shortcut, row.getChildAt(2).id)
                assertEquals(View.GONE, binding.shareShortcut.visibility)
                val bottom = BottomPlayerControls(binding)
                preferences.edit().putBoolean(bottomKey, true).commit()
                repeat(2) {
                    assertTrue(bottom.update(true, 0, 0, 0, 0))
                    assertEquals(View.GONE, binding.castToPairedDevice.visibility)
                    assertEquals(View.GONE, binding.share.visibility)
                    bottom.restore()
                }

                // Popup hides some tools. Showing them in settings must not defeat that decision.
                binding.share.visibility = View.GONE
                binding.fullScreenButton.visibility = View.VISIBLE
                PlayerActionVisibility.save(context, emptySet())
                assertEquals(View.GONE, binding.share.visibility)
                assertEquals(View.VISIBLE, binding.castToPairedDevice.visibility)
                assertEquals(View.VISIBLE, binding.fullScreenButton.visibility)
                binding.share.visibility = View.VISIBLE
                assertEquals(View.VISIBLE, binding.share.visibility)
                assertEquals(order, preferences.getString(orderKey, null))
            }
        }
    }

    @Test
    fun tvCastAndKodiAreIndependentAndInflationRespectsSavedVisibility() {
        PlayerActionVisibility.save(context, setOf("cast_tv", "kodi"))
        withPlayer { player ->
            val detail = FragmentVideoDetailBinding.inflate(LayoutInflater.from(player.root.context))
            assertEquals(View.GONE, player.nextReplayPeak.visibility)
            assertEquals(View.VISIBLE, player.castToPairedDevice.visibility)
            assertEquals(View.GONE, player.playWithKodi.visibility)
            assertEquals(View.GONE, detail.detailControlsCast.visibility)
            assertEquals(View.GONE, detail.detailControlsPlayWithKodi.visibility)
            detail.detailControlsCast.visibility = View.VISIBLE
            detail.detailControlsPlayWithKodi.visibility = View.VISIBLE
            assertEquals(View.GONE, detail.detailControlsCast.visibility)
            assertEquals(View.GONE, detail.detailControlsPlayWithKodi.visibility)
        }
    }

    @Test
    fun wideLandscapeDetailsRespectHiddenActionsAndProviderAvailability() {
        PlayerActionVisibility.save(context, setOf("cast_tv", "kodi", "share", "browser"))
        withPlayer(Configuration.ORIENTATION_LANDSCAPE, screenWidthDp = 960) { player ->
            val detail = FragmentVideoDetailBinding.inflate(LayoutInflater.from(player.root.context))
            assertEquals(Configuration.ORIENTATION_LANDSCAPE, detail.root.resources.configuration.orientation)
            assertEquals(960, detail.root.resources.configuration.screenWidthDp)
            val actions = listOf(
                detail.detailControlsCast,
                detail.detailControlsPlayWithKodi,
                detail.detailControlsShare,
                detail.detailControlsOpenInBrowser
            )
            actions.forEach {
                assertEquals(View.GONE, it.visibility)
                it.visibility = View.VISIBLE
                assertEquals(View.GONE, it.visibility)
            }
            detail.detailControlsCast.visibility = View.GONE
            PlayerActionVisibility.save(context, emptySet())
            // Detached details refresh when the actual fragment content is attached.
            player.root.addView(detail.root)
            assertEquals(View.GONE, detail.detailControlsCast.visibility)
            assertEquals(View.VISIBLE, detail.detailControlsPlayWithKodi.visibility)
            assertEquals(View.VISIBLE, detail.detailControlsShare.visibility)
            assertEquals(View.VISIBLE, detail.detailControlsOpenInBrowser.visibility)
            player.root.removeView(detail.root)
        }
    }

    @Test
    fun chooserIsSearchableAndSaveCancelAndResetLeavePortraitOrderAlone() {
        val key = context.getString(R.string.visible_player_actions_key)
        assertTrue(SettingsSearchIndex.build(context).searchFor("Cast").any { it.key == key })
        PortraitPlayerActions.save(context, listOf("cast", "share"))
        val order = preferences.getString(orderKey, null)
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            showNarrowChooser(scenario)
            onData(actionWithKey("cast")).inRoot(isDialog()).perform(click())
            onData(actionWithKey("listen")).inRoot(isDialog()).perform(click())
            assertEquals(emptySet<String>(), PlayerActionVisibility.hidden(context))
            onView(withId(android.R.id.button2)).inRoot(isDialog())
                .check(matches(isCompletelyDisplayed())).perform(click())
            assertEquals(emptySet<String>(), PlayerActionVisibility.hidden(context))

            showNarrowChooser(scenario)
            onData(actionWithKey("cast")).inRoot(isDialog()).perform(click())
            onData(actionWithKey("listen")).inRoot(isDialog()).perform(click())
            onView(withId(android.R.id.button1)).inRoot(isDialog())
                .check(matches(isCompletelyDisplayed())).perform(click())
            assertEquals(setOf("cast", "listen"), PlayerActionVisibility.hidden(context))
            assertEquals(order, preferences.getString(orderKey, null))

            showNarrowChooser(scenario)
            onView(withId(R.id.visible_player_actions_reset)).inRoot(isDialog())
                .check(matches(isCompletelyDisplayed())).perform(click())
            assertEquals(emptySet<String>(), PlayerActionVisibility.hidden(context))
            assertEquals(order, preferences.getString(orderKey, null))
        }
    }

    @Test
    fun largeRtlOrderRowsKeepSeparateIconsLabelsAndAccessibleReordering() {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val themed = ContextThemeWrapper(activity, R.style.DarkTheme).apply {
                    applyOverrideConfiguration(
                        Configuration(activity.resources.configuration).apply {
                            fontScale = 1.8f
                            setLayoutDirection(Locale("ar"))
                        }
                    )
                }
                val keys = mutableListOf("listen", "cast_tv", "cast")
                var preview: List<String> = emptyList()
                val adapter = PortraitPlayerActionsDialog.ActionAdapter(themed, keys) { preview = it.toList() }
                val list = RecyclerView(themed).apply {
                    layoutManager = LinearLayoutManager(themed)
                    this.adapter = adapter
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    itemAnimator = null
                }
                activity.setContentView(list)
                measure(list, 320, 640)
                val holder = list.findViewHolderForAdapterPosition(0) as PortraitPlayerActionsDialog.ActionAdapter.Holder
                assertEquals(themed.getString(R.string.enter_listen_mode), holder.label.text.toString())
                assertEquals(View.LAYOUT_DIRECTION_RTL, holder.itemView.layoutDirection)
                assertTrue(holder.label.width > 0)
                assertTrue(holder.label.layout.lineCount > 1)
                assertTrue(holder.icon.left >= holder.label.right)
                assertTrue(holder.handle.right <= holder.label.left)
                assertTrue(holder.handle.width >= (48 * themed.resources.displayMetrics.density).toInt())
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, holder.icon.importantForAccessibility)
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, holder.handle.importantForAccessibility)
                assertEquals(holder.label.text.toString(), holder.itemView.contentDescription)
                val accessibility = holder.itemView.createAccessibilityNodeInfo()
                assertTrue(accessibility.actionList.any { it.id == R.id.player_action_move_down })
                assertFalse(accessibility.actionList.any { it.id == R.id.player_action_move_up })
                assertTrue(holder.itemView.performAccessibilityAction(R.id.player_action_move_down, null))
                measure(list, 320, 640)
                assertEquals(listOf("cast_tv", "listen", "cast"), preview)
                val moved = list.findViewHolderForAdapterPosition(1) as PortraitPlayerActionsDialog.ActionAdapter.Holder
                assertEquals(themed.getString(R.string.enter_listen_mode), moved.label.text.toString())
                assertTrue(moved.itemView.createAccessibilityNodeInfo().actionList.any { it.id == R.id.player_action_move_up })
            }
        }
    }

    private fun actionWithKey(key: String) = object : TypeSafeMatcher<PlayerActionVisibility.Action>() {
        override fun matchesSafely(item: PlayerActionVisibility.Action): Boolean = item.key == key

        override fun describeTo(description: Description) {
            description.appendText("player action ").appendValue(key)
        }
    }

    private fun showNarrowChooser(scenario: ActivityScenario<AboutActivity>) {
        scenario.onActivity { activity ->
            val dialog = PlayerActionVisibilityDialog.show(activity)
            val width = (320 * activity.resources.displayMetrics.density).toInt()
            dialog.window!!.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun withPlayer(
        orientation: Int = Configuration.ORIENTATION_PORTRAIT,
        screenWidthDp: Int = 360,
        block: (PlayerBinding) -> Unit
    ) {
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            var wasInTouchMode = false
            scenario.onActivity { wasInTouchMode = it.window.decorView.isInTouchMode }
            try {
                lateinit var binding: PlayerBinding
                scenario.onActivity { activity ->
                    val configuration = Configuration(activity.resources.configuration).apply {
                        this.orientation = orientation
                        this.screenWidthDp = screenWidthDp
                    }
                    val themed = ContextThemeWrapper(activity.createConfigurationContext(configuration), R.style.DarkTheme)
                    binding = PlayerBinding.inflate(LayoutInflater.from(themed))
                    binding.loadingPanel.visibility = View.GONE
                    binding.playbackControlRoot.visibility = View.VISIBLE
                    binding.secondaryControls.visibility = View.VISIBLE
                    activity.setContentView(binding.root)
                }
                // A real key leaves touch mode after earlier Espresso taps, including on API 35.
                onView(withId(R.id.playbackControlRoot)).check(matches(isDisplayed()))
                    .perform(pressKey(KeyEvent.KEYCODE_DPAD_DOWN))
                scenario.onActivity {
                    assertTrue(binding.root.isAttachedToWindow)
                    assertTrue(binding.root.isLaidOut)
                    assertTrue(binding.root.hasWindowFocus())
                    assertFalse(binding.root.isInTouchMode)
                    block(binding)
                }
            } finally {
                instrumentation.setInTouchMode(wasInTouchMode)
            }
        }
    }

    private fun measure(root: View, widthDp: Int, heightDp: Int) {
        val density = root.resources.displayMetrics.density
        root.measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
    }
}
