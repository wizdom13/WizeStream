package org.schabi.newpipe.util

import android.app.Activity
import android.app.Dialog
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt

/**
 * Sizes custom floating modal surfaces against the current host window, not the full display.
 * Fullscreen panels and platform pickers deliberately do not use this policy.
 */
internal class ModalDialogSizing(
    private val activity: Activity,
    dialog: Dialog,
    private val heightFraction: Float? = null
) {
    private val host = activity.window.decorView
    private val window = dialog.window
    private val originalHeight = window?.attributes?.height
    private val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        update()
    }

    init {
        host.addOnLayoutChangeListener(listener)
        update()
    }

    fun close() {
        host.removeOnLayoutChangeListener(listener)
    }

    private fun update() {
        val target = window ?: return
        val metrics = activity.resources.displayMetrics
        val insets = ViewCompat.getRootWindowInsets(host)?.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        val width = host.width.takeIf { it > 0 } ?: metrics.widthPixels
        val height = host.height.takeIf { it > 0 } ?: metrics.heightPixels
        val safeWidth = (width - (insets?.left ?: 0) - (insets?.right ?: 0)).coerceAtLeast(1)
        val safeHeight = (height - (insets?.top ?: 0) - (insets?.bottom ?: 0)).coerceAtLeast(1)
        val desiredWidth = widthFor(safeWidth, metrics.density)
        val desiredHeight = heightFraction?.let { heightFor(safeHeight, it) }
            ?: originalHeight ?: target.attributes.height
        if (target.attributes.width != desiredWidth || target.attributes.height != desiredHeight) {
            target.setLayout(desiredWidth, desiredHeight)
        }
    }

    companion object {
        internal fun widthFor(availablePixels: Int, density: Float): Int {
            require(availablePixels > 0 && density.isFinite() && density > 0f)
            val margin = (16 * density).roundToInt().coerceAtMost((availablePixels - 1) / 2)
            return minOf(availablePixels - 2 * margin, (560 * density).roundToInt().coerceAtLeast(1))
        }

        internal fun heightFor(availablePixels: Int, fraction: Float): Int {
            require(availablePixels > 0 && fraction.isFinite() && fraction > 0f && fraction <= 1f)
            return (availablePixels * fraction).roundToInt().coerceIn(1, availablePixels)
        }
    }
}
