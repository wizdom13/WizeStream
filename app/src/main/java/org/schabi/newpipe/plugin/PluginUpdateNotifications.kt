/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.ForegroundInfo
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.SettingsActivity

/** Notifications open the same review UI; tapping a notification never accepts an update. */
object PluginUpdateNotifications {
    const val EXTRA_REVIEW = "org.schabi.newpipe.plugin.REVIEW_UPDATES"
    private const val CHANNEL = "plugin-updates"
    private const val AVAILABLE_ID = 2091
    private const val PROGRESS_ID = 2092
    private const val RESULTS_ID = 2093

    fun foregroundInfo(context: Context, state: PluginUpdateState): ForegroundInfo {
        val items = state.batch?.items.orEmpty()
        val completed = items.count { it.status !in setOf(PluginUpdateStatus.PENDING, PluginUpdateStatus.INSTALLING) }
        val notification = builder(context)
            .setContentTitle(context.getString(R.string.plugin_updates_in_progress))
            .setContentText(context.getString(R.string.plugin_updates_notification_review))
            .setOngoing(true)
            .setProgress(items.size, completed, items.isEmpty())
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(PROGRESS_ID, notification)
        }
    }

    @JvmStatic
    fun publish(context: Context, state: PluginUpdateState) {
        val manager = NotificationManagerCompat.from(context)
        if (!PluginManager.isEnabled(context) || !PluginManager.canManage(context)) {
            dismiss(context)
            return
        }
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            dismiss(context)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (!manager.areNotificationsEnabled()) return
        try {
            val batch = state.batch
            if (batch?.finished == true) {
                manager.cancel(AVAILABLE_ID)
                manager.notify(
                    RESULTS_ID,
                    builder(context)
                        .setContentTitle(context.getString(R.string.plugin_updates_notification_finished))
                        .setContentText(context.getString(R.string.plugin_updates_notification_results))
                        .setAutoCancel(true)
                        .build()
                )
            } else if (batch == null && PluginUpdateCoordinator.isAutomaticChecksEnabled(context) && state.promptOffers.isNotEmpty()) {
                manager.notify(
                    AVAILABLE_ID,
                    builder(context)
                        .setContentTitle(context.getString(R.string.plugin_updates_notification_available))
                        .setContentText(context.getString(R.string.plugin_updates_notification_review))
                        .setAutoCancel(true)
                        .build()
                )
            } else {
                manager.cancel(AVAILABLE_ID)
            }
        } catch (_: SecurityException) {
            // Permission can change while a check runs; the in-app review remains available.
        }
    }

    fun dismiss(context: Context) {
        NotificationManagerCompat.from(context).apply {
            cancel(AVAILABLE_ID)
            cancel(RESULTS_ID)
        }
    }

    private fun builder(context: Context): NotificationCompat.Builder {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.plugin_updates_notification_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.plugin_updates_notification_description)
                }
            )
        }
        val intent = Intent(context, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            data = Uri.parse("wizestream-plugin-updates://review")
            putExtra(SettingsActivity.EXTRA_OPEN_PLUGIN_SETTINGS, true)
            putExtra(EXTRA_REVIEW, true)
        }
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_wizestream_update)
            .setContentIntent(PendingIntentCompat.getActivity(context, AVAILABLE_ID, intent, PendingIntent.FLAG_UPDATE_CURRENT, false))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
    }
}
