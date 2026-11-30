/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.subscription.workers.SubscriptionImportInput
import org.schabi.newpipe.local.subscription.workers.SubscriptionImportWorker
import org.schabi.newpipe.profiles.ProfileManager

/** Keep the import destination selected before the picker, including across recreation. */
object SubscriptionImportScheduling {
    @JvmStatic
    fun message(context: Context, input: SubscriptionImportInput, profileId: String): String {
        val profile = ProfileManager.getProfile(context, profileId)
            ?: return context.getString(R.string.subscription_transfer_profile_unavailable)
        val name = ProfileManager.getDisplayName(context, profile)
        return if (isPodcastFile(input)) {
            context.getString(R.string.podcast_opml_import_confirmation, name)
        } else {
            context.getString(R.string.subscription_import_profile, name, context.getString(R.string.import_network_expensive_warning))
        }
    }

    @JvmStatic
    fun enqueue(context: Context, input: SubscriptionImportInput, profileId: String) {
        if (ProfileManager.getProfile(context, profileId) == null) {
            Toast.makeText(context, R.string.subscription_transfer_profile_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        WorkManager.getInstance(context).enqueueUniqueWork(
            SubscriptionImportWorker.WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request(input, profileId)
        )
    }

    internal fun request(input: SubscriptionImportInput, profileId: String): OneTimeWorkRequest {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (isPodcastFile(input)) NetworkType.NOT_REQUIRED else NetworkType.CONNECTED)
            .build()
        return OneTimeWorkRequestBuilder<SubscriptionImportWorker>()
            .setInputData(Data.Builder().putAll(input.toData()).putString(SubscriptionImportWorker.PROFILE_ID_KEY, profileId).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(constraints)
            .build()
    }

    @JvmStatic
    fun retainPermission(context: Context, intent: Intent?) {
        val uri = intent?.data ?: return
        if (intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION == 0) return
        val read = intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
        val write = intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0
        val flags = when {
            read && write -> Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            read -> Intent.FLAG_GRANT_READ_URI_PERMISSION
            write -> Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            else -> return
        }
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
    }

    private fun isPodcastFile(input: SubscriptionImportInput): Boolean = input is SubscriptionImportInput.InputStreamMode &&
        input.serviceId == ServiceList.Podcasts.serviceId
}
