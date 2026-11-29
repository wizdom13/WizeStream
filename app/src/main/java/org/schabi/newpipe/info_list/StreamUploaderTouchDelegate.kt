/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.info_list

import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import org.schabi.newpipe.R

/**
 * Lets compact uploader labels use the row's existing padding for touch expansion. The video
 * title, thumbnail, metadata and playlist handle keep their own gestures, even inside that area.
 */
internal class StreamUploaderTouchDelegate(
    private val host: ViewGroup,
    private val target: View,
    private val avatar: View,
    private val container: View
) : TouchDelegate(Rect(), target) {
    private var gesture: TouchDelegate? = null
    private var hover: TouchDelegate? = null

    internal val touchRegion: Region
        get() {
            if (!target.isEnabled || !target.isClickable || target.visibility != View.VISIBLE ||
                target.width <= 0 || target.height <= 0
            ) {
                return Region()
            }

            val area = bounds(target)
            if (avatar.visibility == View.VISIBLE) area.union(bounds(avatar))
            val minimum = host.resources.getDimensionPixelSize(R.dimen.stream_item_uploader_touch_target)
            // The compact metadata row and the row's bottom padding provide the vertical extent.
            // Start below the title instead of extending a small label upwards into its text.
            val metadata = bounds(container)
            area.top = metadata.top
            // Large or independently sized metadata can extend past 48dp. Retain the lower
            // padding strip after excluding it, including when there is no avatar beside it.
            area.bottom = maxOf(area.bottom, metadata.bottom + host.paddingBottom, area.top + minimum)
            if (host.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                area.left = minOf(area.left, area.right - minimum)
            } else {
                area.right = maxOf(area.right, area.left + minimum)
            }
            val region = Region(area)
            region.op(Rect(0, 0, host.width, host.height), Region.Op.INTERSECT)
            for (id in protectedViews) {
                host.findViewById<View>(id)?.takeIf { it.visibility == View.VISIBLE }?.let {
                    region.op(bounds(it), Region.Op.DIFFERENCE)
                }
            }
            return region
        }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            cancel()
            val region = touchRegion
            if (!region.contains(event.x.toInt(), event.y.toInt())) return false
            gesture = TouchDelegate(region.bounds, target)
        }
        val delegate = gesture ?: return false
        val copy = MotionEvent.obtain(event)
        return try {
            delegate.onTouchEvent(copy)
        } finally {
            copy.recycle()
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                gesture = null
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    override fun getTouchDelegateInfo(): AccessibilityNodeInfo.TouchDelegateInfo = AccessibilityNodeInfo.TouchDelegateInfo(mapOf(touchRegion to target))

    @RequiresApi(Build.VERSION_CODES.Q)
    override fun onTouchExplorationHoverEvent(event: MotionEvent): Boolean {
        val region = touchRegion
        val inside = region.contains(event.x.toInt(), event.y.toInt())
        if (!inside || event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) {
            val delegate = hover ?: return false
            hover = null
            val exit = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_HOVER_EXIT }
            return try {
                delegate.onTouchExplorationHoverEvent(exit)
            } finally {
                exit.recycle()
            }
        }
        val delegate = hover ?: TouchDelegate(region.bounds, target).also { hover = it }
        val copy = MotionEvent.obtain(event)
        return try {
            delegate.onTouchExplorationHoverEvent(copy)
        } finally {
            copy.recycle()
        }
    }

    fun cancel() {
        val delegate = gesture
        val hoverDelegate = hover
        gesture = null
        hover = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hoverDelegate != null) {
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_EXIT, 0f, 0f, 0)
            try {
                hoverDelegate.onTouchExplorationHoverEvent(event)
            } finally {
                event.recycle()
            }
        }
        if (delegate != null) {
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try {
                delegate.onTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
    }

    private fun bounds(view: View): Rect = Rect(0, 0, view.width, view.height).apply {
        host.offsetDescendantRectToMyCoords(view, this)
    }

    private companion object {
        val protectedViews = intArrayOf(R.id.itemVideoTitleView, R.id.itemThumbnailContainer, R.id.itemAdditionalDetails, R.id.itemHandle)
    }
}
