/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/** Checks fetch metadata only; package work requires a previously persisted, accepted batch. */
class PluginUpdateWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result = try {
        val batchId = inputData.getString(BATCH_ID)
        if (batchId == null) {
            val manual = inputData.getBoolean(MANUAL, false)
            val checked = PluginUpdateCoordinator.check(applicationContext, manual, id.toString()) { isStopped }
            if (checked && !manual) PluginUpdateCoordinator.publish(applicationContext)
            if (checked && PluginUpdateCoordinator.checkFailed(applicationContext)) {
                if (!manual && PluginUpdateCoordinator.shouldRetryCheck(applicationContext)) Result.retry() else Result.failure()
            } else {
                Result.success()
            }
        } else {
            val batch = PluginUpdateCoordinator.state(applicationContext).batch
            if (batch?.id == batchId && !batch.finished) {
                setForegroundAsync(PluginUpdateNotifications.foregroundInfo(applicationContext, PluginUpdateCoordinator.state(applicationContext))).get()
            }
            val complete = PluginUpdateCoordinator.runBatch(applicationContext, batchId, { isStopped }) { state ->
                setForegroundAsync(PluginUpdateNotifications.foregroundInfo(applicationContext, state))
            }
            if (complete) {
                PluginUpdateCoordinator.publish(applicationContext)
                Result.success()
            } else {
                Result.retry()
            }
        }
    } catch (_: CancellationException) {
        // Disabling checks/access while a discovery is running does not create a failure alert.
        // An interrupted accepted batch must remain eligible for WorkManager to resume.
        if (inputData.getString(BATCH_ID) != null) Result.retry() else Result.success()
    } catch (error: Exception) {
        Log.w("PluginUpdates", "Plugin update worker interrupted", error)
        if (inputData.getString(BATCH_ID) != null || isStopped || error is InterruptedException) Result.retry() else Result.failure()
    }

    companion object {
        internal const val PERIODIC_WORK = "plugin-update-periodic-check"
        internal const val LAUNCH_WORK = "plugin-update-launch-check"
        private const val MANUAL_WORK = "plugin-update-manual-check"
        private const val BATCH_ID = "batchId"
        private const val MANUAL = "manual"

        private fun constraints(): Constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        internal fun periodicRequest(): PeriodicWorkRequest = PeriodicWorkRequestBuilder<PluginUpdateWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(24, TimeUnit.HOURS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .setConstraints(constraints())
            .build()

        internal fun schedulePeriodic(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, periodicRequest())
        }

        internal fun enqueueCheck(context: Context, manual: Boolean, id: UUID = UUID.randomUUID()): Operation {
            val request = OneTimeWorkRequestBuilder<PluginUpdateWorker>()
                .setId(id)
                .setInputData(workDataOf(MANUAL to manual))
                // User-initiated checks should report network failures instead of waiting offline.
                .apply { if (!manual) setConstraints(constraints()) }
                .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
                .build()
            return WorkManager.getInstance(context).enqueueUniqueWork(if (manual) "$MANUAL_WORK-$id" else LAUNCH_WORK, ExistingWorkPolicy.KEEP, request)
        }

        internal fun enqueueBatch(context: Context, batchId: String) {
            val request = OneTimeWorkRequestBuilder<PluginUpdateWorker>()
                .setInputData(workDataOf(BATCH_ID to batchId))
                .setConstraints(constraints())
                .build()
            // Reopening the app cannot replace a running batch. Each new accepted batch has
            // its own identity, so an older worker finishing cannot swallow the new request.
            WorkManager.getInstance(context).enqueueUniqueWork("plugin-update-batch-$batchId", ExistingWorkPolicy.KEEP, request)
        }
    }
}
