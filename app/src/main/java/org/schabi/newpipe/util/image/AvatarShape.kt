// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.util.image

import android.content.SharedPreferences
import android.view.View
import androidx.preference.PreferenceManager
import com.google.android.material.imageview.ShapeableImageView
import org.schabi.newpipe.R

private const val KEY = "square_channel_avatars"

internal class AvatarShape private constructor(private val view: ShapeableImageView) :
    View.OnAttachStateChangeListener,
    SharedPreferences.OnSharedPreferenceChangeListener {
    private val original = view.shapeAppearanceModel
    private val square = original.withCornerSize(0f)
    private val prefs = PreferenceManager.getDefaultSharedPreferences(view.context)

    private fun refresh() {
        val shape = if (prefs.getBoolean(KEY, false)) square else original
        if (view.shapeAppearanceModel !== shape) view.shapeAppearanceModel = shape
    }

    override fun onViewAttachedToWindow(v: View) {
        prefs.registerOnSharedPreferenceChangeListener(this)
        refresh()
    }

    override fun onViewDetachedFromWindow(v: View) {
        prefs.unregisterOnSharedPreferenceChangeListener(this)
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
        if (key == null || key == KEY) refresh()
    }

    companion object {
        fun bind(view: View) {
            if (view !is ShapeableImageView || view.getTag(R.id.avatar_shape_listener) != null) return
            val listener = AvatarShape(view)
            view.setTag(R.id.avatar_shape_listener, listener)
            view.addOnAttachStateChangeListener(listener)
            if (view.isAttachedToWindow) listener.onViewAttachedToWindow(view) else listener.refresh()
        }
    }
}
