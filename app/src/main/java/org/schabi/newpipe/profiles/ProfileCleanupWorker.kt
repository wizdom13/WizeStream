/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.profiles

import android.content.Context
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters

/** Recover committed local deletions after a process interruption or temporary storage failure. */
class ProfileCleanupWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result = try {
        ProfileDeletionManager.resumePending(applicationContext).blockingAwait()
        Result.success()
    } catch (error: Exception) {
        Log.w(TAG, "Pending local profile cleanup could not finish", error)
        Result.retry()
    }

    companion object {
        private const val TAG = "ProfileCleanupWorker"
        private const val WORK_NAME = "resume-local-profile-cleanup"

        fun scheduleIfPending(context: Context) {
            if (ProfileManager.pendingLocalCleanups(context).isEmpty()) return
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequest.Builder(ProfileCleanupWorker::class.java).build()
            )
        }
    }
}
