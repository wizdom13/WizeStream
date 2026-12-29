// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.util.image

import android.app.Application
import android.graphics.RectF
import android.view.ContextThemeWrapper
import androidx.preference.PreferenceManager
import com.google.android.material.imageview.ShapeableImageView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AvatarShapeTest {
    @Test
    fun recycledAvatarRestoresOriginalCorners() {
        val context = ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            com.google.android.material.R.style.Theme_MaterialComponents
        )
        val view = ShapeableImageView(context)
        val original = view.shapeAppearanceModel.withCornerSize(20f)
        view.shapeAppearanceModel = original
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit().putBoolean("square_channel_avatars", true).apply()
        AvatarShape.bind(view)
        AvatarShape.bind(view)
        assertEquals(0f, view.shapeAppearanceModel.topLeftCornerSize.getCornerSize(RectF()), 0f)
        prefs.edit().remove("square_channel_avatars").apply()
        val listener = view.getTag(org.schabi.newpipe.R.id.avatar_shape_listener) as AvatarShape
        listener.onViewAttachedToWindow(view)
        assertSame(original, view.shapeAppearanceModel)
        listener.onViewDetachedFromWindow(view)
    }
}
