/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Future
import java.util.concurrent.ScheduledThreadPoolExecutor
import org.schabi.newpipe.download.OfflineSponsorBlockStore
import org.schabi.newpipe.extractor.sponsorblock.SponsorBlockSegment

/** One cancellable provider read per playback owner; callbacks are serialized on the main thread. */
internal class OfflineSponsorBlockRequest(
    private val submit: (Runnable) -> Future<*>,
    private val dispatch: (Runnable) -> Unit,
    private val read: (String) -> List<SponsorBlockSegment>
) {
    private var generation = 0L
    private var pending: Future<*>? = null

    fun load(
        uri: String,
        isCurrent: () -> Boolean,
        publish: (List<SponsorBlockSegment>) -> Unit
    ) {
        cancel()
        val request = generation
        pending = submit(
            Runnable {
                val result = read(uri)
                dispatch(
                    Runnable {
                        if (request == generation) {
                            pending = null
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
    }

    companion object {
        // A single worker serializes provider access. Canceled queued tasks do not accumulate
        // while a slow provider is servicing the currently running request.
        private val executor = ScheduledThreadPoolExecutor(1).apply {
            removeOnCancelPolicy = true
        }

        fun create(context: Context): OfflineSponsorBlockRequest {
            val appContext = context.applicationContext
            val handler = Handler(Looper.getMainLooper())
            return OfflineSponsorBlockRequest(
                { executor.submit(it) },
                { handler.post(it) },
                { OfflineSponsorBlockStore.load(appContext, it) }
            )
        }
    }
}
