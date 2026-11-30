/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.disposables.SerialDisposable
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueEvent

/** Keeps the active queue's overlay updates within the lifetime of one detail view. */
@MainThread
class DetailPlayQueueObserver(owner: LifecycleOwner, onChanged: Runnable) : DefaultLifecycleObserver, AutoCloseable {
    private val lifecycle = owner.lifecycle
    private val subscription = SerialDisposable()
    private var events: Flowable<PlayQueueEvent>? = null
    private var callback: Runnable? = onChanged
    private var closed = false

    init {
        if (lifecycle.currentState == Lifecycle.State.DESTROYED) {
            close()
        } else {
            lifecycle.addObserver(this)
        }
    }

    fun bind(queue: PlayQueue?) {
        if (closed) return
        val next = queue?.broadcastReceiver
        // A retained queue can acquire a new event bus when playback is initialized again.
        // Compare the source rather than only the queue, while avoiding duplicate bindings.
        if (events === next) return
        events = next
        subscription.set(null)
        if (next != null) {
            subscription.set(
                next.subscribe {
                    if (events === next) callback?.run()
                }
            )
        }
    }

    override fun onDestroy(owner: LifecycleOwner) = close()

    override fun close() {
        if (closed) return
        closed = true
        // Drop the fragment/view callback before cancelling any queued main-thread emission.
        callback = null
        events = null
        subscription.dispose()
        lifecycle.removeObserver(this)
    }
}
