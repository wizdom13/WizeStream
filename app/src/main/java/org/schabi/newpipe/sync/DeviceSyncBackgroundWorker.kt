/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.sync

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import androidx.core.content.getSystemService
import androidx.preference.PreferenceManager
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.App
import org.schabi.newpipe.R

class DeviceSyncBackgroundWorker(
    appContext: Context,
    workerParameters: WorkerParameters
) : Worker(appContext, workerParameters) {
    private val cancellation = BackgroundSyncCancellation()

    override fun doWork(): Result {
        return try {
            cancellation.run {
                if (isStopped || !hasLocalNetwork(applicationContext) || !isBackgroundEnabled()) {
                    return@run Result.success()
                }

                val manager = DeviceSyncManager.get(applicationContext)
                if (manager.trustedPeers.isEmpty()) return@run Result.success()
                cancellation.requireActive()
                val summary = manager.syncInBackground()
                cancellation.requireActive()
                Log.i(
                    TAG,
                    "Background synchronization completed: " +
                        "${summary.succeeded} succeeded, ${summary.failed} unavailable"
                )
                Result.success()
            }
        } catch (error: Exception) {
            if (isStopped || DeviceSyncTransportRecovery.isCancellation(error)) {
                Log.i(TAG, "Background synchronization retired")
            } else {
                Log.w(TAG, "Background synchronization could not run", error)
            }
            // WorkManager owns the cancellation state; do not request a retry for a retired job.
            Result.success()
        }
    }

    override fun onStopped() {
        cancellation.stop()
        super.onStopped()
    }

    private fun isBackgroundEnabled(): Boolean = PreferenceManager.getDefaultSharedPreferences(applicationContext)
        .getBoolean(applicationContext.getString(R.string.device_sync_background_key), true)

    private fun hasLocalNetwork(context: Context): Boolean {
        val connectivityManager = context.getSystemService<ConnectivityManager>()
            ?: return false
        return localSyncNetworks(connectivityManager).isNotEmpty()
    }

    companion object {
        private const val TAG = "DeviceSyncWorker"
    }
}

object DeviceSyncBackgroundScheduler {
    fun initialize(context: Context, hasTrustedPeers: Boolean) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val enabled = preferences.getBoolean(
            context.getString(R.string.device_sync_background_key),
            true
        )
        setEnabled(context, enabled, hasTrustedPeers)
    }

    fun setEnabled(
        context: Context,
        enabled: Boolean,
        hasTrustedPeers: Boolean,
        onlyWhileCharging: Boolean = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.device_sync_charging_key), false)
    ) {
        if (!DeviceSyncBackgroundPolicy.shouldSchedule(enabled, hasTrustedPeers)) {
            cancel(context)
            return
        }

        val constraints = DeviceSyncBackgroundPolicy.constraints(onlyWhileCharging)
        val request = PeriodicWorkRequest.Builder(
            DeviceSyncBackgroundWorker::class.java,
            DeviceSyncBackgroundPolicy.REPEAT_INTERVAL_HOURS,
            TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .addTag(WORK_NAME)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(WORK_NAME)
    }

    private const val WORK_NAME = App.PACKAGE_NAME + "_device_sync_background"
}

internal object DeviceSyncBackgroundPolicy {
    const val REPEAT_INTERVAL_HOURS = 1L

    fun constraints(onlyWhileCharging: Boolean): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .setRequiresCharging(onlyWhileCharging)
        .build()

    fun shouldSchedule(enabled: Boolean, hasTrustedPeers: Boolean): Boolean {
        return enabled && hasTrustedPeers
    }

    fun hasLocalTransport(wifi: Boolean, ethernet: Boolean): Boolean {
        return wifi || ethernet
    }
}
