package org.schabi.newpipe.util

import android.graphics.Color
import android.view.ContextThemeWrapper
import androidx.preference.PreferenceManager
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35])
class MonochromeThemeTest {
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
