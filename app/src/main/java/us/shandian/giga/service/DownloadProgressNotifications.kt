/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.preference.PreferenceManager
import java.util.IdentityHashMap
import java.util.UUID
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import us.shandian.giga.get.DownloadMission
import us.shandian.giga.util.Utility

/** Foreground notification ownership follows the existing download service lifecycle. */
class DownloadProgressNotifications(
    private val context: Context,
    private val manager: DownloadManager,
    private val openDownloads: PendingIntent,
    private val icon: Bitmap?,
    private val notificationId: Int
) {
    private data class Entry(val token: String = UUID.randomUUID().toString(), var sample: DownloadProgressSample? = null)

    private val handler = Handler(Looper.getMainLooper())
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val entries = IdentityHashMap<DownloadMission, Entry>()
    private val postedChildren = mutableSetOf<String>()
    private var active = false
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
        val notification = build(false)
        handler.postDelayed(tick, UPDATE_INTERVAL_MS)
        return notification
    }

    fun stop() {
        active = false
        handler.removeCallbacks(tick)
        clearChildren()
        entries.clear()
    }

    fun refresh() {
        handler.post {
            if (active) publish()
        }
    }

    /** Only a still-owned active mission can consume an opaque service-lifetime action token. */
    fun handleAction(intent: Intent): Boolean {
        val action = intent.action
        if (action != ACTION_PAUSE && action != ACTION_CANCEL) return false
        if (!active || IncognitoMode.isEnabled(context)) return true
        val token = intent.getStringExtra(EXTRA_TOKEN) ?: return true
        val mission = entries.entries.firstOrNull { it.value.token == token }?.key ?: return true
        if (!manager.pendingMissionsSnapshot.any { it === mission } || mission.deleted ||
            !mission.running || mission.isFinished
        ) {
            return true
        }
        if (action == ACTION_PAUSE) {
            if (!mission.isPsRunning) manager.pauseMission(mission)
        } else {
            manager.cancelActiveNotificationMission(mission)
        }
        refresh()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun publish() {
        try {
            notifications?.notify(notificationId, build(true))
        } catch (_: SecurityException) {
            // Denied notification permission must not stop active downloads.
        }
    }

    private fun builder(): NotificationCompat.Builder = NotificationCompat.Builder(
        context,
        context.getString(R.string.notification_channel_id)
    ).setContentIntent(openDownloads)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .apply { icon?.let { setLargeIcon(it) } }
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

    private fun applyPrivacy(builder: NotificationCompat.Builder): NotificationCompat.Builder {
        return when (DownloadNotificationPresentation.visibility(preferences.getString(LOCKSCREEN, "private"))) {
            "public" -> builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            "secret" -> builder.setVisibility(NotificationCompat.VISIBILITY_SECRET)
            else -> builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(generic())
        }
    }

    @SuppressLint("MissingPermission")
    private fun build(postChildren: Boolean): Notification {
        val missions = manager.pendingMissionsSnapshot.filter { it.running && !it.deleted && !it.isFinished }
        if (IncognitoMode.isEnabled(context) || missions.isEmpty()) {
            entries.clear()
            clearChildren()
            return generic()
        }
        val individual = preferences.getBoolean(INDIVIDUAL, true)
        val visible = missions.take(DownloadNotificationPresentation.visibleCount(missions.size, individual))
        entries.keys.retainAll(visible.toSet())
        visible.forEach { if (!entries.containsKey(it)) entries[it] = Entry() }
        if (missions.size == 1) {
            clearChildren()
            return missionNotification(missions.single(), checkNotNull(entries[missions.single()]), false)
        }
        val title = context.resources.getQuantityString(
            R.plurals.download_progress_active_count,
            missions.size,
            missions.size
        )
        val progress = missions.map { mission ->
            DownloadProgressSample.Transfer(mission.done.coerceAtLeast(0), transferLength(mission))
        }
        val aggregate = DownloadProgressSample.combinedPercent(progress)
        val lines = missions.take(MAX_SUMMARY_ITEMS).mapIndexed { index, mission ->
            val transfer = progress[index]
            val percent = DownloadProgressSample.percent(transfer.done, transfer.total)
            val status = when {
                mission.isPsRunning -> context.getString(
                    if (mission.isConvertingToMp3) R.string.converting_to_mp3 else R.string.post_processing
                )

                mission.isRecovering -> context.getString(R.string.recovering)

                !mission.isInitialized -> context.getString(R.string.download_progress_preparing)

                percent != null -> context.getString(R.string.download_progress_percent, percent)

                else -> Utility.formatBytes(transfer.done)
            }
            "$status · ${missionTitle(mission)}"
        }
        val desired = if (individual) visible.map { checkNotNull(entries[it]).token }.toSet() else emptySet()
        val obsolete = postedChildren - desired
        obsolete.forEach { notifications?.cancel(childTag(it), notificationId) }
        postedChildren.removeAll(obsolete)
        if (postChildren && individual) {
            visible.forEach { mission ->
                val entry = checkNotNull(entries[mission])
                notifications?.notify(childTag(entry.token), notificationId, missionNotification(mission, entry, true))
                postedChildren.add(entry.token)
            }
        }
        val builder = builder().setContentTitle(title)
            .setContentText(lines.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setProgress(100, aggregate ?: 0, aggregate == null)
        if (individual) {
            builder.setGroup(GROUP).setGroupSummary(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
        }
        return applyPrivacy(builder).build()
    }

    private fun transferLength(mission: DownloadMission): Long? {
        if (mission.unknownLength || !mission.isInitialized || mission.isPsRunning || mission.isRecovering) return null
        return runCatching { mission.getLength() }.getOrNull()?.takeIf { it > 0 }
    }

    private fun missionNotification(mission: DownloadMission, entry: Entry, grouped: Boolean): Notification {
        val done = mission.done.coerceAtLeast(0)
        val postProcessing = mission.isPsRunning
        val total = transferLength(mission)
        val next = DownloadProgressSample(done, SystemClock.elapsedRealtime())
        val speed = if (!postProcessing && !mission.isRecovering) entry.sample?.let { next.speedSince(it) } else null
        entry.sample = if (postProcessing || mission.isRecovering) null else next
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
        val builder = builder().setContentTitle(missionTitle(mission))
            .setContentText(state)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setProgress(100, percent ?: 0, percent == null)
        if (grouped) builder.setGroup(GROUP).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
        if (!postProcessing) {
            builder.addAction(android.R.drawable.ic_media_pause, context.getString(R.string.pause), pauseIntent(entry.token))
        }
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, context.getString(R.string.download_progress_cancel), cancelIntent(entry.token))
        builder.addAction(android.R.drawable.ic_menu_view, context.getString(R.string.downloads), openDownloads)
        return applyPrivacy(builder).build()
    }

    private fun pauseIntent(token: String): PendingIntent = PendingIntent.getService(
        context,
        0,
        actionIntent(context, ACTION_PAUSE, token),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun cancelIntent(token: String): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, DownloadNotificationCancelActivity::class.java).apply {
            data = Uri.parse("wizestream-download-confirm:" + token)
            putExtra(EXTRA_TOKEN, token)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun clearChildren() {
        postedChildren.forEach { notifications?.cancel(childTag(it), notificationId) }
        postedChildren.clear()
    }

    private fun childTag(token: String): String = "active-download-" + token

    private fun missionTitle(mission: DownloadMission): String = mission.title.orEmpty().trim()
        .take(MAX_TEXT_LENGTH).ifBlank {
            context.getString(R.string.msg_running)
        }

    companion object {
        private const val UPDATE_INTERVAL_MS = 1000L
        private const val MAX_TEXT_LENGTH = 180
        private const val MAX_SUMMARY_ITEMS = 3
        private const val GROUP = "wizestream.active.downloads"
        private const val INDIVIDUAL = "download_progress_individual_notifications"
        private const val LOCKSCREEN = "download_progress_lockscreen"
        internal const val EXTRA_TOKEN = "download_progress_action_token"
        internal const val ACTION_CANCEL = "org.schabi.newpipe.download.CANCEL_CONFIRMED"
        private const val ACTION_PAUSE = "org.schabi.newpipe.download.PAUSE"

        @JvmStatic
        fun isPresentationPreference(key: String?): Boolean = key == INDIVIDUAL || key == LOCKSCREEN

        internal fun actionIntent(context: Context, action: String, token: String): Intent {
            return Intent(context, DownloadManagerService::class.java).apply {
                this.action = action
                data = Uri.parse("wizestream-download-action:" + token)
                putExtra(EXTRA_TOKEN, token)
            }
        }
    }
}

internal object DownloadNotificationPresentation {
    fun visibleCount(active: Int, individual: Boolean): Int = when {
        active <= 0 -> 0
        active == 1 -> 1
        individual -> active.coerceAtMost(5)
        else -> 0
    }

    fun visibility(value: String?): String = value.takeIf { it in setOf("private", "public", "secret") } ?: "private"
}

internal data class DownloadProgressSample(val bytes: Long, val elapsedMs: Long) {
    fun speedSince(previous: DownloadProgressSample): Double? {
        val interval = elapsedMs - previous.elapsedMs
        if (interval <= 0 || bytes <= previous.bytes) return null
        return (bytes - previous.bytes).toDouble() * 1000 / interval
    }

    data class Transfer(val done: Long, val total: Long?)

    companion object {
        /** Weight by bytes. One overrun must not hide unfinished work in another mission. */
        fun combinedPercent(transfers: List<Transfer>): Int? {
            if (transfers.isEmpty()) return null
            var completed = 0.0
            var expected = 0.0
            for (transfer in transfers) {
                val total = transfer.total?.takeIf { it > 0 } ?: return null
                completed += transfer.done.coerceIn(0L, total).toDouble()
                expected += total.toDouble()
            }
            return (completed / expected * 100).toInt().coerceIn(0, 99)
        }

        /** Mission sizes are estimates until completion; never present an active job as finished. */
        fun percent(done: Long, total: Long?): Int? = total?.takeIf { it > 0 }?.let {
            (done.coerceAtLeast(0).toDouble() / it * 100).toInt().coerceIn(0, 99)
        }
    }
}
