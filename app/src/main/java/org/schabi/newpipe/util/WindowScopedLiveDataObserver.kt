/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.view.View
import androidx.annotation.MainThread
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.function.Consumer

/**
 * Observe a process-wide source only while at least one of an adapter's views is in a window.
 * Adapter replacement and temporary window detachment are independent ownership events.
 */
class WindowScopedLiveDataObserver<T>(
    private val data: LiveData<T>,
    private val observer: Observer<T>,
    private val onAttached: Consumer<View>
) {
    // An adapter can outlive its previous detached RecyclerView.
    private val watched = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val attached = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())

    private val listener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = attach(view)

        override fun onViewDetachedFromWindow(view: View) = detach(view)
    }

    @MainThread
    fun watch(view: View) {
        if (!watched.add(view)) return
        view.addOnAttachStateChangeListener(listener)
        if (view.isAttachedToWindow) attach(view)
    }

    @MainThread
    fun unwatch(view: View) {
        if (!watched.remove(view)) return
        view.removeOnAttachStateChangeListener(listener)
        detach(view)
    }

    private fun attach(view: View) {
        if (view !in watched || !attached.add(view)) return
        if (attached.size == 1) data.observeForever(observer)
        if (view in attached) onAttached.accept(view)
    }

    private fun detach(view: View) {
        if (attached.remove(view) && attached.isEmpty()) data.removeObserver(observer)
    }
}
