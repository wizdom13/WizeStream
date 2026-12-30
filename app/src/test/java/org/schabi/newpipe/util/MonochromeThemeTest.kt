package org.schabi.newpipe.util

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.ImageViewCompat
import androidx.preference.PreferenceManager
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.ActivityMainBinding
import org.schabi.newpipe.databinding.DrawerHeaderBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35])
class MonochromeThemeTest {
    @Test
    fun mainNavigationInflatesWithResourceBackedTextColors() {
        Robolectric.buildActivity(AppCompatActivity::class.java).use { controller ->
            val activity = controller.get()
            activity.setTheme(R.style.MonochromeTheme)
            controller.setup()
            val colors = activity.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary, android.R.attr.textColorSecondary))
            try {
                assertEquals(R.color.monochrome_text_primary, colors.getResourceId(0, 0))
                assertEquals(R.color.monochrome_text_secondary, colors.getResourceId(1, 0))
            } finally {
                colors.recycle()
            }
            val binding = ActivityMainBinding.inflate(activity.layoutInflater)
            assertEquals(R.id.main_bottom_navigation, binding.mainBottomNavigation.id)
            assertEquals(R.id.main_navigation_rail, binding.mainNavigationRail.id)
        }
    }

    @Test
    fun drawerUsesBlackSurfaceOnlyInMonochrome() {
        for (theme in listOf(R.style.MonochromeTheme, R.style.LightTheme, R.style.DarkTheme)) {
            Robolectric.buildActivity(AppCompatActivity::class.java).use { controller ->
                val context = controller.get()
                context.setTheme(theme)
                controller.setup()
                val header = DrawerHeaderBinding.inflate(context.layoutInflater)
                val primary = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, "primary")
                val onPrimary = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimary, "foreground")
                val mono = theme == R.style.MonochromeTheme
                val foreground = if (mono) Color.WHITE else onPrimary
                assertEquals(if (mono) Color.BLACK else primary, (header.root.background as ColorDrawable).color)
                assertEquals(foreground, header.drawerHeaderWizestreamTitle.currentTextColor)
                assertEquals(foreground, header.drawerHeaderServiceView.currentTextColor)
                for (icon in listOf(header.drawerHeaderServiceIcon, header.drawerArrow, header.drawerHeaderManageServices)) {
                    assertEquals(foreground, ImageViewCompat.getImageTintList(icon)?.defaultColor)
                }
            }
        }
    }

    @Test
    fun fixedPaletteWinsOverDynamicColors() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), 0)
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(context.getString(R.string.theme_key), context.getString(R.string.monochrome_theme_key))
            .apply()
        ThemeHelper.setTheme(context)
        assertFalse(ThemeHelper.isFollowSystemThemeColor(context))
        assertEquals(Color.BLACK, MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, "surface"))
        assertEquals(Color.WHITE, MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, "primary"))
        assertEquals(R.style.MonochromeSettingsTheme, ThemeHelper.getSettingsThemeStyle(context))
    }
}
