// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.views

import android.content.SharedPreferences
import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import org.schabi.newpipe.R

/** Keep the shortcut inside its own visible list, away from bottom playback controls. */
internal class JumpToTop private constructor(private val list: RecyclerView) :
    RecyclerView.OnScrollListener(),
    View.OnAttachStateChangeListener,
    ViewTreeObserver.OnPreDrawListener,
    SharedPreferences.OnSharedPreferenceChangeListener {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(list.context)
    private val bounds = Rect()
    private val location = IntArray(2)
    private val inset = (16 * list.resources.displayMetrics.density).toInt()
    private var button: FloatingActionButton? = null
    private var enabled = false

    override fun onViewAttachedToWindow(v: View) {
        prefs.registerOnSharedPreferenceChangeListener(this)
        onSharedPreferenceChanged(prefs, KEY)
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
        if (key != null && key != KEY) return
        enabled = prefs.getBoolean(KEY, false)
        if (enabled) list.post { update() } else remove()
    }

    override fun onViewDetachedFromWindow(v: View) {
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        remove()
    }

    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
        if (enabled) update()
    }

    private fun update() {
        if (!enabled || !list.isAttachedToWindow) return
        if (!eligible(list.computeVerticalScrollOffset(), list.height, list.canScrollVertically(-1))) {
            remove()
            return
        }
        if (button != null) return
        val host = hostFor(list) ?: return
        val shortcut = FloatingActionButton(list.context).apply {
            contentDescription = context.getString(R.string.jump_to_top_action)
            setImageResource(R.drawable.ic_jump_to_top)
            size = FloatingActionButton.SIZE_MINI
            setEnsureMinTouchTargetSize(true)
            setOnClickListener {
                list.stopScroll()
                val manager = list.layoutManager
                if (manager is LinearLayoutManager) manager.scrollToPositionWithOffset(0, 0) else list.scrollToPosition(0)
                if (hasFocus()) list.requestFocus()
                remove()
            }
        }
        button = shortcut
        host.addView(shortcut, FrameLayout.LayoutParams(-2, -2))
        list.viewTreeObserver.addOnPreDrawListener(this)
    }

    override fun onPreDraw(): Boolean {
        val shortcut = button ?: return true
        val host = shortcut.parent as? FrameLayout ?: return true
        val visible = list.isShown && list.getGlobalVisibleRect(bounds) &&
            bounds.width() >= shortcut.width + 2 * inset && bounds.height() >= shortcut.height + 2 * inset
        shortcut.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        if (visible) {
            host.getLocationInWindow(location)
            val left = if (list.layoutDirection == View.LAYOUT_DIRECTION_RTL) bounds.left + inset else bounds.right - shortcut.width - inset
            shortcut.x = (left - location[0]).toFloat()
            shortcut.y = (bounds.top + inset - location[1]).toFloat()
        }
        return true
    }

    private fun remove() {
        val shortcut = button ?: return
        button = null
        if (list.viewTreeObserver.isAlive) list.viewTreeObserver.removeOnPreDrawListener(this)
        val host = shortcut.parent as? FrameLayout
        host?.removeView(shortcut)
    }

    companion object {
        private const val KEY = "jump_to_top_enabled"

        // FragmentContainerView and ScrollView are FrameLayouts with restricted child types.
        internal fun hostFor(view: View): FrameLayout? {
            var parent = view.parent
            while (parent != null) {
                if (parent.javaClass == FrameLayout::class.java || (parent is FrameLayout && parent.id == android.R.id.content)) {
                    return parent as FrameLayout
                }
                parent = parent.parent
            }
            return null
        }

        internal fun eligible(offset: Int, height: Int, canScrollUp: Boolean) = canScrollUp && height > 0 && offset >= height

        @JvmStatic
        fun attach(list: RecyclerView) {
            if (list.getTag(R.id.jump_to_top_listener) != null) return
            val listener = JumpToTop(list)
            list.setTag(R.id.jump_to_top_listener, listener)
            list.addOnScrollListener(listener)
            list.addOnAttachStateChangeListener(listener)
            if (list.isAttachedToWindow) listener.onViewAttachedToWindow(list)
        }
    }
}
