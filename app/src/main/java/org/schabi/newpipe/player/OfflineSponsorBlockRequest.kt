/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.content.Context
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Future
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.schabi.newpipe.download.OfflineSponsorBlockStore
import org.schabi.newpipe.extractor.sponsorblock.SponsorBlockSegment

/** One cancellable provider read per playback owner; callbacks are serialized on the main thread. */
internal class OfflineSponsorBlockRequest(
    private val submit: (Runnable) -> Future<*>,
    private val dispatch: (Runnable) -> Unit,
    private val createRead: (String) -> ReadOperation
) {
    internal class ReadOperation(val read: () -> List<SponsorBlockSegment>, val cancel: () -> Unit = {})

    private var generation = 0L
    private var pending: Future<*>? = null
    private var operation: ReadOperation? = null

    fun load(
        uri: String,
        isCurrent: () -> Boolean,
        publish: (List<SponsorBlockSegment>) -> Unit
    ) {
        cancel()
        val request = generation
        val read = createRead(uri)
        operation = read
        pending = submit(
            Runnable {
                val result = try {
                    read.read()
                } catch (_: Exception) {
                    emptyList()
                }
                dispatch(
                    Runnable {
                        if (request == generation) {
                            pending = null
                            operation = null
                            if (isCurrent()) publish(result)
                        }
                    }
                )
            }
        )
    }

    fun cancel() {
        generation++
        pending?.cancel(true)
        pending = null
        operation?.cancel?.invoke()
        operation = null
    }

    companion object {
        // A single worker serializes provider access. Canceled queued tasks do not accumulate
        // while a slow provider is servicing the currently running request.
        private val executor = ScheduledThreadPoolExecutor(1).apply {
            removeOnCancelPolicy = true
        }

        // Canceling a remote provider signal can itself involve Binder IPC. Keep it
        // off the player thread, independently of the possibly blocked read worker.
        // Only the latest queued cancellation matters once the next read has started.
        private val cancellationExecutor = ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(1),
            ThreadPoolExecutor.DiscardOldestPolicy()
        )

        private fun providerRead(context: Context, uri: String): ReadOperation {
            val signal = CancellationSignal()
            val retired = AtomicBoolean()
            val active = AtomicBoolean()
            return ReadOperation(
                {
                    active.set(true)
                    try {
                        if (retired.get()) emptyList() else OfflineSponsorBlockStore.load(context, uri, signal)
                    } finally {
                        active.set(false)
                    }
                },
                {
                    retired.set(true)
                    if (active.get()) cancellationExecutor.execute { signal.cancel() }
                }
            )
        }

        fun create(context: Context): OfflineSponsorBlockRequest {
            val appContext = context.applicationContext
            val handler = Handler(Looper.getMainLooper())
            return OfflineSponsorBlockRequest(
                { executor.submit(it) },
                { handler.post(it) },
                { providerRead(appContext, it) }
            )
        }
    }
}
