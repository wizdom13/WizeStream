/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.util.function.BooleanSupplier
import java.util.function.IntConsumer

/** Keeps a fullscreen player's explicit ancestor height within its measured detail viewport. */
@MainThread
internal class FullscreenViewportSynchronizer(
    owner: LifecycleOwner,
    private val viewport: View,
    active: BooleanSupplier,
    resize: IntConsumer
) : DefaultLifecycleObserver, AutoCloseable {
    private val lifecycle = owner.lifecycle
    private var active: BooleanSupplier? = active
    private var resize: IntConsumer? = resize
    private var pendingObserver: ViewTreeObserver? = null
    private val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refresh() }
    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = refresh()
        override fun onViewDetachedFromWindow(view: View) = cancelPending()
    }
    private val beforeDraw = ViewTreeObserver.OnPreDrawListener {
        cancelPending()
        if (this.active?.asBoolean == true) {
            val height = measuredHeight(viewport)
            if (height > 0) this.resize?.accept(height)
            // Changing child bounds during onLayout can lose a request for another traversal.
            // Apply after layout, then wait for that traversal before drawing the old geometry.
            !viewport.isLayoutRequested
        } else {
            true
        }
    }

    init {
        if (lifecycle.currentState == Lifecycle.State.DESTROYED) {
            close()
        } else {
            viewport.addOnLayoutChangeListener(listener)
            viewport.addOnAttachStateChangeListener(attachListener)
            lifecycle.addObserver(this)
            refresh()
        }
    }

    fun refresh() {
        if (active?.asBoolean != true) {
            cancelPending()
        } else if (pendingObserver == null) {
            pendingObserver = viewport.viewTreeObserver.also { it.addOnPreDrawListener(beforeDraw) }
        }
    }

    private fun cancelPending() {
        val observer = pendingObserver ?: return
        pendingObserver = null
        (if (observer.isAlive) observer else viewport.viewTreeObserver).removeOnPreDrawListener(beforeDraw)
    }

    override fun onDestroy(owner: LifecycleOwner) = close()

    override fun close() {
        // Layout dispatch may hold a listener snapshot. Retired views must not resize a new UI.
        active = null
        resize = null
        cancelPending()
        viewport.removeOnLayoutChangeListener(listener)
        viewport.removeOnAttachStateChangeListener(attachListener)
        lifecycle.removeObserver(this)
    }

    companion object {
        @JvmStatic
        fun measuredHeight(viewport: View): Int = (viewport.height - viewport.paddingTop - viewport.paddingBottom).coerceAtLeast(0)
    }
}
