/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A slow platform language classifier must not create an unbounded queue of comment views. */
internal class CommentTranslationScheduler(
    private val delivery: Delivery,
    maxPendingRequests: Int = MAX_PENDING_REQUESTS,
    private val worker: ThreadPoolExecutor = newWorker(maxPendingRequests)
) {
    interface Delivery {
        /** Always enqueue; callbacks must not run inline while the request lock is held. */
        fun post(runnable: Runnable)
        fun remove(runnable: Runnable)
    }

    fun <C : Any> submit(
        text: String,
        callback: C,
        onRejected: (C) -> Unit,
        work: (CommentTranslationRequest<C>) -> Unit
    ): CommentTranslationRequest<C> {
        val request = CommentTranslationRequest(text, callback, delivery)
        val task = Runnable {
            if (request.startWork()) {
                try {
                    work(request)
                } catch (_: RuntimeException) {
                    request.deliver(onRejected)
                }
            }
        }
        request.attachWork { worker.remove(task) }
        try {
            worker.execute(task)
        } catch (_: RejectedExecutionException) {
            request.startWork()
            request.deliver(onRejected)
        }
        return request
    }

    companion object {
        private const val MAX_PENDING_REQUESTS = 32

        private fun newWorker(maxPendingRequests: Int) = ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(maxPendingRequests),
            { task -> Thread(task, "comment-translation") },
            ThreadPoolExecutor.AbortPolicy()
        )
    }
}
