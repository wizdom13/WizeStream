/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import us.shandian.giga.get.DownloadMission
import us.shandian.giga.util.Utility

/** Foreground notification ownership follows the existing download service lifecycle. */
class DownloadProgressNotifications(
    private val context: Context,
    private val manager: DownloadManager,
    private val openDownloads: PendingIntent,
    private val icon: Bitmap,
    private val notificationId: Int
) {
    private val handler = Handler(Looper.getMainLooper())
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private var active = false
    private var sampledMission: DownloadMission? = null
    private var sample: DownloadProgressSample? = null
    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            publish()
            handler.postDelayed(this, UPDATE_INTERVAL_MS)
        }
    }

    fun start(): Notification {
        active = true
        handler.removeCallbacks(tick)
        val notification = build()
        handler.postDelayed(tick, UPDATE_INTERVAL_MS)
        return notification
    }

    fun stop() {
        active = false
        handler.removeCallbacks(tick)
        sampledMission = null
        sample = null
    }

    fun refresh() {
        handler.post {
            if (active) publish()
        }
    }

    @SuppressLint("MissingPermission")
    private fun publish() {
        // A denied notification permission must not stop active downloads.
        try {
            notifications?.notify(notificationId, build())
        } catch (_: SecurityException) {
            // The foreground service remains responsible for the mission.
        }
    }

    private fun builder(): NotificationCompat.Builder = NotificationCompat.Builder(
        context,
        context.getString(R.string.notification_channel_id)
    ).setContentIntent(openDownloads)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setLargeIcon(icon)
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setShowWhen(false)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

    private fun generic(): Notification = builder()
        .setContentTitle(context.getString(R.string.msg_running))
        .setContentText(context.getString(R.string.msg_running_detail))
        .setProgress(0, 0, true)
        .build()

    private fun build(): Notification {
        val missions = manager.pendingMissionsSnapshot.filter { it.running && !it.deleted }
        if (IncognitoMode.isEnabled(context) || missions.isEmpty()) {
            sampledMission = null
            sample = null
            return generic()
        }
        if (missions.size > 1) {
            sampledMission = null
            sample = null
            val title = context.resources.getQuantityString(
                R.plurals.download_progress_active_count,
                missions.size,
                missions.size
            )
            val summary = missions.take(MAX_SUMMARY_ITEMS).joinToString("\n") { mission ->
                missionTitle(mission)
            }
            return builder()
                .setContentTitle(title)
                .setContentText(missionTitle(missions.first()))
                .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
                .setPublicVersion(generic())
                .setProgress(0, 0, true)
                .build()
        }
        val mission = missions.single()
        val done = mission.done.coerceAtLeast(0)
        val postProcessing = mission.isPsRunning
        val total = if (mission.unknownLength || !mission.isInitialized || postProcessing || mission.isRecovering) {
            null
        } else {
            runCatching { mission.getLength() }.getOrNull()
                ?.takeIf { it > 0 }
        }
        val next = DownloadProgressSample(done, SystemClock.elapsedRealtime())
        val speed = if (sampledMission === mission && !postProcessing && !mission.isRecovering) {
            sample?.let { next.speedSince(it) }
        } else {
            null
        }
        sampledMission = mission
        sample = if (postProcessing || mission.isRecovering) null else next
        val percent = DownloadProgressSample.percent(done, total)
        val state = when {
            postProcessing -> context.getString(
                if (mission.isConvertingToMp3) R.string.converting_to_mp3 else R.string.post_processing
            )

            mission.isRecovering -> context.getString(R.string.recovering)

            !mission.isInitialized -> context.getString(R.string.download_progress_preparing)

            else -> {
                val bytes = if (total != null) {
                    context.getString(
                        R.string.download_progress_bytes,
                        Utility.formatBytes(done),
                        Utility.formatBytes(total)
                    )
                } else {
                    Utility.formatBytes(done)
                }
                listOfNotNull(
                    bytes,
                    percent?.let { context.getString(R.string.download_progress_percent, it) },
                    speed?.let { Utility.formatSpeed(it) },
                    if (speed != null && total != null && total > done) {
                        context.getString(
                            R.string.download_progress_eta,
                            Utility.stringifySeconds(((total - done) / speed).toLong().coerceAtLeast(1))
                        )
                    } else {
                        null
                    }
                ).joinToString(" · ")
            }
        }
        val uploader = mission.uploader.orEmpty().trim().take(MAX_TEXT_LENGTH)
        val detail = listOf(uploader, state).filter(String::isNotBlank).joinToString("\n")
        return builder()
            .setContentTitle(missionTitle(mission))
            .setContentText(state)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setPublicVersion(generic())
            .setProgress(100, percent ?: 0, percent == null)
            .build()
    }

    private fun missionTitle(mission: DownloadMission): String = mission.title.orEmpty().trim()
        .take(MAX_TEXT_LENGTH).ifBlank {
            context.getString(R.string.msg_running)
        }

    companion object {
        private const val UPDATE_INTERVAL_MS = 1000L
        private const val MAX_TEXT_LENGTH = 180
        private const val MAX_SUMMARY_ITEMS = 3
    }
}

internal data class DownloadProgressSample(val bytes: Long, val elapsedMs: Long) {
    fun speedSince(previous: DownloadProgressSample): Double? {
        val interval = elapsedMs - previous.elapsedMs
        if (interval <= 0 || bytes <= previous.bytes) return null
        return (bytes - previous.bytes).toDouble() * 1000 / interval
    }

    companion object {
        /** Mission sizes are estimates until completion; never present an active job as finished. */
        fun percent(done: Long, total: Long?): Int? = total?.takeIf { it > 0 }?.let {
            (done.coerceAtLeast(0).toDouble() / it * 100).toInt().coerceIn(0, 99)
        }
    }
}
