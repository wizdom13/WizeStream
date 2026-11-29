/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.RadioButton
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.app.AppCompatDialog
import androidx.core.os.ConfigurationCompat
import androidx.core.os.LocaleListCompat
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.google.android.material.R as MaterialR
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.about.AboutActivity

@RunWith(AndroidJUnit4::class)
class DialogPaletteTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val colorKey = context.getString(R.string.theme_color_key)
    private val themeKey = context.getString(R.string.theme_key)
    private lateinit var previousPreferences: Map<String, String?>
    private val modes = listOf(
        Triple(R.style.LightTheme, R.string.light_theme_key, Configuration.UI_MODE_NIGHT_NO),
        Triple(R.style.DarkTheme, R.string.dark_theme_key, Configuration.UI_MODE_NIGHT_YES),
        Triple(R.style.BlackTheme, R.string.black_theme_key, Configuration.UI_MODE_NIGHT_YES)
    )
    private val paletteRoles = intArrayOf(
        R.attr.colorPrimary,
        MaterialR.attr.colorOnPrimary,
        MaterialR.attr.colorPrimaryContainer,
        MaterialR.attr.colorOnPrimaryContainer,
        MaterialR.attr.colorSecondary,
        MaterialR.attr.colorOnSecondary,
        MaterialR.attr.colorSecondaryContainer,
        MaterialR.attr.colorOnSecondaryContainer
    )

    @Before
    fun savePreferences() {
        previousPreferences = listOf(colorKey, themeKey).associateWith {
            preferences.getString(it, null)
        }
    }

    @After
    fun restorePreferences() {
        preferences.edit().apply {
            previousPreferences.forEach { (key, value) ->
                if (value == null) remove(key) else putString(key, value)
            }
        }.commit()
    }

    @Test
    fun customDialogsInheritTheHostPaletteAndDownloadControlColors() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            modes.take(2).forEach { mode ->
                val host = host(mode, "follow_system")
                // Model an activity whose colors have already been supplied by Material You.
                host.theme.applyStyle(R.style.ThemeOverlay_wizestream_TestPalette, true)
                dialogThemes(host).forEach { theme ->
                    val dialog = AppCompatDialog(host, theme)
                    try {
                        val themed = dialog.context
                        assertPalette(host, themed)
                        assertColor(host, MaterialR.attr.colorOnSurface, themed, MaterialR.attr.colorOnSurface)
                        assertColor(host, MaterialR.attr.colorOutline, themed, MaterialR.attr.colorOutline)
                        assertColor(host, MaterialR.attr.colorSurfaceContainerHigh, themed, MaterialR.attr.colorSurface)
                        assertEquals(Color.TRANSPARENT, color(themed, android.R.attr.windowBackground))
                        assertColor(themed, MaterialR.attr.colorSurface, themed, R.attr.windowBackground)
                        assertColor(themed, MaterialR.attr.colorOnSurface, themed, android.R.attr.textColorPrimary)
                        val content = LayoutInflater.from(themed).inflate(R.layout.download_dialog, null)
                        dialog.setContentView(content)
                        assertTrue("The installed dialog window must float", dialog.window!!.isFloating)
                        assertRoundedSurface(content, color(themed, MaterialR.attr.colorSurface))
                        val video = content.findViewById<RadioButton>(R.id.video_button)
                        assertEquals(
                            color(host, R.attr.colorPrimary),
                            video.buttonTintList!!.getColorForState(
                                intArrayOf(android.R.attr.state_enabled, android.R.attr.state_checked),
                                0
                            )
                        )
                        val alert = MaterialAlertDialogBuilder(themed).setTitle("Playlist").create()
                        assertPalette(host, alert.context)
                        alert.dismiss()
                    } finally {
                        dialog.dismiss()
                    }
                }
            }
        }
    }

    @Test
    fun materialAlertsUseTheCurrentPaletteAndRoundedInsetBackgrounds() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            modes.forEach { mode ->
                val host = host(mode, "follow_system")
                host.theme.applyStyle(R.style.ThemeOverlay_wizestream_TestPalette, true)
                if (mode.first == R.style.BlackTheme) {
                    host.theme.applyStyle(R.style.ThemeOverlay_wizestream_BlackSurfaces, true)
                }
                listOf(
                    MaterialAlertDialogBuilder(host) to MaterialR.attr.colorSurfaceContainerHigh,
                    MaterialAlertDialogBuilder(
                        ContextThemeWrapper(host, ThemeHelper.getDialogTheme(host))
                    ) to MaterialR.attr.colorSurfaceContainerHigh,
                    MaterialAlertDialogBuilder(
                        host,
                        R.style.ThemeOverlay_wizestream_StreamActionDialog
                    ) to MaterialR.attr.colorSurfaceContainer
                ).forEach { (builder, surfaceRole) ->
                    val dialog = builder.setTitle("Material dialog").setMessage("Content").create()
                    try {
                        assertPalette(host, dialog.context)
                        val window = requireNotNull(dialog.window)
                        assertTrue(window.isFloating)
                        val background = window.decorView.background
                        assertTrue("Alerts retain Material outside-touch insets", background is InsetDrawable)
                        val insets = Rect()
                        background.getPadding(insets)
                        assertTrue(insets.left > 0 && insets.top > 0 && insets.right > 0 && insets.bottom > 0)
                        val surface = (background as InsetDrawable).drawable
                        assertTrue("The installed background must be a Material shape", surface is MaterialShapeDrawable)
                        surface as MaterialShapeDrawable
                        assertEquals(color(host, surfaceRole), surface.fillColor!!.defaultColor)
                        assertRoundedCorners(surface.shapeAppearanceModel, dialog.context)
                        assertTransparentCorners(surface, dialog.context)
                    } finally {
                        dialog.dismiss()
                    }
                }
            }
        }
    }

    @Test
    fun customContentUsesRoundedClippingInAllPalettesAndWithLargeRtlText() {
        val layouts = listOf(
            R.layout.download_dialog,
            R.layout.download_loading_dialog,
            R.layout.dialog_playlists,
            R.layout.select_channel_fragment,
            R.layout.select_feed_group_fragment,
            R.layout.select_kiosk_fragment,
            R.layout.select_playlist_fragment
        )
        lateinit var originalLocales: LocaleListCompat
        // Initialize AppCompat's auto-stored locales before saving their actual value.
        ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
            onMainActivity(scenario) {
                originalLocales = applicationLocales()
            }
        }
        try {
            listOf(false, true).forEach { largeRtl ->
                val language = if (largeRtl) "ar" else "en"
                // Change locales before launching the host: even an already-English activity
                // can be recreated when the app override changes from empty to English.
                setApplicationLocales(LocaleListCompat.forLanguageTags(language))
                ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                    awaitLanguage(scenario, language)
                    modes.forEach { mode ->
                        val expectedDirection = if (largeRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                        lateinit var themedHost: ContextThemeWrapper
                        var dialog: AppCompatDialog? = null
                        try {
                            onMainActivity(scenario) { activity ->
                                themedHost = host(mode, "follow_system", largeRtl, activity)
                                val windowDialog = AppCompatDialog(themedHost, ThemeHelper.getDialogTheme(themedHost))
                                dialog = windowDialog
                                windowDialog.delegate.localNightMode = if (mode.third == Configuration.UI_MODE_NIGHT_YES) {
                                    AppCompatDelegate.MODE_NIGHT_YES
                                } else {
                                    AppCompatDelegate.MODE_NIGHT_NO
                                }
                                windowDialog.setContentView(LayoutInflater.from(windowDialog.context).inflate(layouts.first(), null))
                                // Set the window boundary; the rounded surface and its content inherit it.
                                requireNotNull(windowDialog.window).decorView.layoutDirection = expectedDirection
                                windowDialog.show()
                            }
                            awaitCondition("The dialog must attach and complete its first layout") {
                                val windowDialog = requireNotNull(dialog)
                                val decor = requireNotNull(windowDialog.window).decorView
                                windowDialog.isShowing && decor.isAttachedToWindow && decor.isLaidOut &&
                                    decor.width > 0 && decor.height > 0 && !decor.isLayoutRequested
                            }
                            onMainActivity(scenario) {
                                val windowDialog = requireNotNull(dialog)
                                val window = requireNotNull(windowDialog.window)
                                assertTrue("The dialog must be attached to a real activity window", window.decorView.isAttachedToWindow)
                                assertEquals(expectedDirection, window.decorView.layoutDirection)
                                val configuration = windowDialog.context.resources.configuration
                                assertEquals(language, ConfigurationCompat.getLocales(configuration)[0]?.language)
                                assertEquals(expectedDirection, configuration.layoutDirection)
                                assertEquals(if (largeRtl) 1.8f else 1f, configuration.fontScale, 0f)
                                assertEquals(mode.third, configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                                layouts.forEach { layout ->
                                    val content = LayoutInflater.from(windowDialog.context).inflate(layout, null)
                                    windowDialog.setContentView(content)
                                    val width = (320 * content.resources.displayMetrics.density).toInt()
                                    val height = (640 * content.resources.displayMetrics.density).toInt()
                                    content.measure(
                                        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST)
                                    )
                                    content.layout(0, 0, content.measuredWidth, content.measuredHeight)
                                    assertTrue("Custom content must be attached", content.isAttachedToWindow)
                                    assertTrue("Custom content must remain visible", content.height > 0)
                                    assertEquals(width, content.width)
                                    assertEquals(expectedDirection, content.layoutDirection)
                                    assertEquals(
                                        "Inner content must inherit the dialog direction",
                                        expectedDirection,
                                        (content as ViewGroup).getChildAt(0).layoutDirection
                                    )
                                    assertRoundedSurface(content, color(themedHost, MaterialR.attr.colorSurfaceContainerHigh))
                                    val background = window.decorView.background
                                    assertTrue("A square window must not show behind the rounded content", background is ColorDrawable)
                                    assertEquals(Color.TRANSPARENT, (background as ColorDrawable).color)
                                }
                            }
                        } finally {
                            dialog?.let { windowDialog ->
                                onMainThread { windowDialog.dismiss() }
                                awaitCondition("The dismissed dialog must detach its animated content") {
                                    !windowDialog.isShowing && windowDialog.window?.decorView?.isAttachedToWindow != true
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            setApplicationLocales(originalLocales)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                // Activity attachment also persists the restored AppCompat locales.
                ActivityScenario.launch(AboutActivity::class.java).use { scenario ->
                    onMainActivity(scenario) { assertEquals(originalLocales, applicationLocales()) }
                }
            }
        }
    }

    private fun applicationLocales(): LocaleListCompat {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LocaleListCompat.wrap(requireNotNull(context.getSystemService(LocaleManager::class.java)).applicationLocales)
        } else {
            AppCompatDelegate.getApplicationLocales()
        }
    }

    private fun setApplicationLocales(locales: LocaleListCompat) {
        onMainThread {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // AppCompat's API 33+ bridge requires an active delegate; these hosts are closed.
                requireNotNull(context.getSystemService(LocaleManager::class.java)).applicationLocales =
                    LocaleList.forLanguageTags(locales.toLanguageTags())
            } else {
                AppCompatDelegate.setApplicationLocales(locales)
            }
        }
        awaitCondition("The app locale override must match ${locales.toLanguageTags()}") {
            applicationLocales() == locales
        }
    }

    private fun awaitLanguage(scenario: ActivityScenario<AboutActivity>, language: String) {
        awaitCondition("The app language '$language' must reach the dialog's resumed activity") {
            val resumed = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED).filterIsInstance<AboutActivity>().singleOrNull()
            var resolved = false
            if (resumed != null) {
                scenario.onActivity { activity ->
                    resolved = activity === resumed &&
                        ConfigurationCompat.getLocales(activity.resources.configuration)[0]?.language == language
                }
            }
            resolved
        }
    }

    private fun awaitCondition(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5000
        var resolved = false
        while (!resolved && SystemClock.uptimeMillis() < deadline) {
            onMainThread { resolved = condition() }
            if (!resolved) SystemClock.sleep(20)
        }
        assertTrue(message, resolved)
    }

    private fun onMainActivity(scenario: ActivityScenario<AboutActivity>, action: (AboutActivity) -> Unit) {
        onMainThread { scenario.onActivity { action(it) } }
    }

    // Off-main ActivityScenario callbacks wait for global idleness before running. A shown
    // indeterminate progress indicator can keep that wait from completing on older Android.
    private fun onMainThread(action: () -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        val completed = CountDownLatch(1)
        var failure: Throwable? = null
        val callback = Runnable {
            try {
                action()
            } catch (error: Throwable) {
                failure = error
            } finally {
                completed.countDown()
            }
        }
        handler.post(callback)
        try {
            assertTrue("Dialog fixture main-thread callback did not complete", completed.await(10, TimeUnit.SECONDS))
            failure?.let { throw it }
        } finally {
            handler.removeCallbacks(callback)
        }
    }

    @Test
    fun screenBackgroundsFollowAnUpdatedSurfacePalette() {
        modes.take(2).forEach { mode ->
            val host = host(mode, "follow_system")
            host.theme.applyStyle(R.style.ThemeOverlay_wizestream_TestPalette, true)
            assertColor(host, MaterialR.attr.colorSurface, host, android.R.attr.windowBackground)
            assertColor(host, MaterialR.attr.colorSurface, host, R.attr.windowBackground)
        }
    }

    @Test
    fun blackSurfacesKeepTheirDynamicAccentsInBothDialogSizes() {
        val host = host(modes.last(), "follow_system")
        host.theme.applyStyle(R.style.ThemeOverlay_wizestream_TestPalette, true)
        host.theme.applyStyle(R.style.ThemeOverlay_wizestream_BlackSurfaces, true)
        assertEquals(Color.BLACK, color(host, MaterialR.attr.colorSurface))
        assertEquals(Color.BLACK, color(host, android.R.attr.windowBackground))
        dialogThemes(host).forEach { theme ->
            val dialog = ContextThemeWrapper(host, theme)
            assertPalette(host, dialog)
            assertColor(host, MaterialR.attr.colorSurfaceContainerHigh, dialog, MaterialR.attr.colorSurface)
        }
    }

    @Test
    fun appDefaultAndManualPalettesRemainSelected() {
        modes.forEach { mode ->
            listOf("wizestream", "neutral", "green", "blue", "purple", "orange", "pink", "red").forEach { preset ->
                val host = host(mode, preset)
                ThemeHelper.applyThemeColorOverlay(host)
                dialogThemes(host).forEach { theme ->
                    assertPalette(host, ContextThemeWrapper(host, theme))
                }
            }
        }
    }

    @Test
    fun fallbackPaletteAndMinimumDialogWidthRemainAvailable() {
        modes.forEach { mode ->
            val host = host(mode, "follow_system")
            dialogThemes(host).forEach { theme ->
                assertPalette(host, ContextThemeWrapper(host, theme))
            }
            val dialog = ContextThemeWrapper(host, ThemeHelper.getMinWidthDialogTheme(host))
            listOf(
                android.R.attr.windowMinWidthMajor,
                android.R.attr.windowMinWidthMinor,
                androidx.appcompat.R.attr.windowMinWidthMajor,
                androidx.appcompat.R.attr.windowMinWidthMinor
            ).forEach { attribute ->
                val value = TypedValue()
                assertTrue(dialog.theme.resolveAttribute(attribute, value, true))
                val width = when (value.type) {
                    TypedValue.TYPE_FRACTION -> value.getFraction(1000f, 1000f)
                    TypedValue.TYPE_DIMENSION -> value.getDimension(dialog.resources.displayMetrics)
                    else -> 0f
                }
                assertTrue("Dialog minimum width must be positive", width > 0f)
            }
        }
    }

    private fun host(mode: Triple<Int, Int, Int>, preset: String, largeRtl: Boolean = false, base: Context = context): ContextThemeWrapper {
        preferences.edit().putString(colorKey, preset)
            .putString(themeKey, context.getString(mode.second)).commit()
        val configuration = Configuration(base.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode.third
            fontScale = if (largeRtl) 1.8f else 1f
            val locale = if (largeRtl) Locale("ar") else Locale.ENGLISH
            setLocale(locale)
            setLayoutDirection(locale)
        }
        return ContextThemeWrapper(base, mode.first).apply {
            applyOverrideConfiguration(configuration)
        }
    }

    private fun dialogThemes(host: Context) = listOf(
        ThemeHelper.getDialogTheme(host),
        ThemeHelper.getMinWidthDialogTheme(host)
    )

    private fun assertPalette(host: Context, dialog: Context) {
        paletteRoles.forEach { attribute -> assertColor(host, attribute, dialog, attribute) }
    }

    private fun assertColor(source: Context, sourceAttr: Int, target: Context, targetAttr: Int) {
        assertEquals(source.resources.getResourceEntryName(sourceAttr), color(source, sourceAttr), color(target, targetAttr))
    }

    private fun assertRoundedSurface(content: View, expectedColor: Int) {
        assertTrue("Custom content must have a rounded Material container", content is MaterialCardView)
        val surface = content as MaterialCardView
        assertEquals(expectedColor, surface.cardBackgroundColor.defaultColor)
        assertTrue("Opaque toolbars and rows must stay inside the rounded corners", surface.clipToOutline)
        assertRoundedCorners(surface.shapeAppearanceModel, surface.context)
    }

    private fun assertRoundedCorners(shape: ShapeAppearanceModel, context: Context) {
        val density = context.resources.displayMetrics.density
        val bounds = RectF(0f, 0f, 320 * density, 240 * density)
        listOf(shape.topLeftCornerSize, shape.topRightCornerSize, shape.bottomLeftCornerSize, shape.bottomRightCornerSize).forEach {
            assertEquals("Material 3 dialogs use the extra-large 28dp corner", 28 * density, it.getCornerSize(bounds), 0.5f)
        }
        assertTrue("Rounded rectangular surfaces must support outline clipping", shape.isRoundRect(bounds))
    }

    private fun assertTransparentCorners(surface: MaterialShapeDrawable, context: Context) {
        val width = (240 * context.resources.displayMetrics.density).toInt()
        val height = (160 * context.resources.displayMetrics.density).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            surface.setBounds(0, 0, width, height)
            surface.draw(Canvas(bitmap))
            assertEquals("The rounded corner must expose the dimmed backdrop", 0, Color.alpha(bitmap.getPixel(0, 0)))
            assertEquals(255, Color.alpha(bitmap.getPixel(width / 2, height / 2)))
        } finally {
            bitmap.recycle()
        }
    }

    private fun color(context: Context, attribute: Int): Int = ThemeHelper.resolveColorFromAttr(context, attribute)
}
