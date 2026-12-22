package org.schabi.newpipe.util

import android.graphics.Color
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AppCompatActivity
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
