package org.schabi.newpipe.settings

import android.app.Dialog
import android.graphics.RectF
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.RoundedCornerTreatment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf
import org.schabi.newpipe.R

class MaterialPickerTestActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.LightTheme)
        super.onCreate(savedInstanceState)
        setContentView(FrameLayout(this))
    }
}

internal fun settlePickers(activity: AppCompatActivity) {
    shadowOf(Looper.getMainLooper()).idle()
    if (!activity.supportFragmentManager.isDestroyed) activity.supportFragmentManager.executePendingTransactions()
    shadowOf(Looper.getMainLooper()).idle()
}

internal fun pickerViews(view: View): Sequence<View> = sequence {
    yield(view)
    if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(pickerViews(view.getChildAt(index)))
}

internal fun assertMaterialPickerSurface(dialog: Dialog) {
    var background = dialog.window!!.decorView.background
    while (background is InsetDrawable) background = background.drawable
    assertTrue("The opened picker must draw its Material surface", background is MaterialShapeDrawable)
    val surface = background as MaterialShapeDrawable
    val shape = surface.shapeAppearanceModel
    val bounds = RectF(0f, 0f, 400f, 400f)
    assertTrue(listOf(shape.topLeftCorner, shape.topRightCorner, shape.bottomLeftCorner, shape.bottomRightCorner).all { it is RoundedCornerTreatment })
    assertTrue(listOf(shape.topLeftCornerSize, shape.topRightCornerSize, shape.bottomLeftCornerSize, shape.bottomRightCornerSize).all { it.getCornerSize(bounds) > 0f })
    assertEquals(MaterialColors.getColor(dialog.context, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0), surface.fillColor!!.defaultColor)
}
