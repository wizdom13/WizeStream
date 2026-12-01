/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import io.reactivex.rxjava3.disposables.Disposable

/** Owns the input and UI callback, including while a result is waiting for the main thread. */
internal class CommentTranslationRequest<C : Any>(
    text: String,
    callback: C,
    private val delivery: CommentTranslationScheduler.Delivery
) : Disposable {
    private val lock = Any()
    private var inputText: String? = text
    private var callback: C? = callback
    private var disposed = false
    private var removeWork: (() -> Unit)? = null
    private var result: ((C) -> Unit)? = null
    private val cancellationActions = mutableListOf<() -> Unit>()
    private val deliverResult = Runnable { deliverOnMainThread() }

    val text: String?
        get() = synchronized(lock) { inputText }

    override fun isDisposed(): Boolean = synchronized(lock) { disposed }

    internal fun attachWork(remove: () -> Unit) {
        synchronized(lock) { removeWork = remove }
    }

    internal fun startWork(): Boolean = synchronized(lock) {
        removeWork = null
        !disposed && result == null
    }

    /** Platform resources created after cancellation must be released immediately as well. */
    fun onCancel(action: () -> Unit) {
        val alreadyDisposed = synchronized(lock) {
            if (disposed) {
                true
            } else {
                cancellationActions.add(action)
                false
            }
        }
        if (alreadyDisposed) {
            action()
        }
    }

    fun deliver(action: (C) -> Unit) {
        synchronized(lock) {
            if (disposed || result != null) {
                return
            }
            inputText = null
            result = action
            // Enqueue under the same lock as cancellation, so removal cannot race ahead of post.
            delivery.post(deliverResult)
        }
    }

    override fun dispose() {
        val cleanup = synchronized(lock) {
            if (disposed) {
                return
            }
            disposed = true
            inputText = null
            callback = null
            result = null
            removeWork?.invoke()
            removeWork = null
            delivery.remove(deliverResult)
            cancellationActions.toList().also { cancellationActions.clear() }
        }
        cleanup.forEach { it() }
    }

    private fun deliverOnMainThread() {
        val invocation = synchronized(lock) {
            if (disposed) {
                return
            }
            val target = callback ?: return
            val action = result ?: return
            disposed = true
            inputText = null
            callback = null
            result = null
            removeWork = null
            cancellationActions.clear()
            Pair(target, action)
        }
        invocation.second(invocation.first)
    }
}
