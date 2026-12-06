/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.function.BooleanSupplier
import org.schabi.newpipe.extractor.ServiceList

/** A single visible-view timer. Pausing removes callbacks; busy lists retry without networking. */
internal class PluginKioskRefreshController(
    private val eligible: BooleanSupplier,
    private val refresh: Runnable
) {
    private val handler = Handler(Looper.getMainLooper())
    private var serviceId = -1
    private var resumed = false
    private var lastAttempt: Long? = null
    private val tick = Runnable { checkRefresh() }

    fun resume(serviceId: Int) {
        selectService(serviceId)
        resumed = true
        schedule(remaining())
    }

    fun pause() {
        resumed = false
        handler.removeCallbacks(tick)
    }

    fun firstPageRequested(serviceId: Int, resumed: Boolean) {
        selectService(serviceId)
        this.resumed = resumed
        lastAttempt = SystemClock.elapsedRealtime()
        schedule(REFRESH_INTERVAL)
    }

    private fun selectService(id: Int) {
        if (serviceId == id) return
        serviceId = id
        lastAttempt = null
    }

    private fun remaining(): Long {
        val elapsed = lastAttempt?.let { SystemClock.elapsedRealtime() - it } ?: REFRESH_INTERVAL
        return (REFRESH_INTERVAL - elapsed).coerceIn(0, REFRESH_INTERVAL)
    }

    private fun schedule(delay: Long) {
        handler.removeCallbacks(tick)
        if (resumed && serviceId >= ServiceList.FIRST_DYNAMIC_PLUGIN_ID) {
            handler.postDelayed(tick, delay)
        }
    }

    private fun checkRefresh() {
        if (!resumed || serviceId < ServiceList.FIRST_DYNAMIC_PLUGIN_ID) return
        val remaining = remaining()
        if (remaining > 0) {
            schedule(remaining)
            return
        }
        if (!eligible.asBoolean) {
            schedule(BUSY_RECHECK_INTERVAL)
            return
        }
        // Also space unsuccessful attempts to avoid rapid retries on slow or unavailable sites.
        lastAttempt = SystemClock.elapsedRealtime()
        refresh.run()
        schedule(REFRESH_INTERVAL)
    }

    companion object {
        internal const val REFRESH_INTERVAL = 120_000L
        private const val BUSY_RECHECK_INTERVAL = 15_000L
    }
}
