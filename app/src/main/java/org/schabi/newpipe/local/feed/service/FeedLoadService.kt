/*
 * Copyright 2019 Mauricio Colli <mauriciocolli@outlook.com>
 * FeedLoadService.kt is part of NewPipe
 *
 * License: GPL-3.0+
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package org.schabi.newpipe.local.feed.service

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.functions.Function
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.App
import org.schabi.newpipe.MainActivity.DEBUG
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.ktx.throttleLatestDropOverflow
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.feed.service.FeedEventManager.Event.ErrorResultEvent
import org.schabi.newpipe.profiles.ProfileManager

class FeedLoadService : Service() {
    companion object {
        private val TAG = FeedLoadService::class.java.simpleName
        const val NOTIFICATION_ID = 7293450
        private const val ACTION_CANCEL =
            App.PACKAGE_NAME + ".local.feed.service.FeedLoadService.CANCEL"

        @JvmStatic
        fun cancel(context: Context) {
            context.sendBroadcast(cancelIntent(context))
        }

        private fun cancelIntent(context: Context): Intent {
            return Intent(ACTION_CANCEL).setPackage(context.packageName)
        }

        /**
         * How often the notification will be updated.
         */
        private const val NOTIFICATION_SAMPLING_PERIOD = 1500

        fun createLoadIntent(
            context: Context,
            groupId: Long,
            scope: FeedScope,
            ignoreOutdatedThreshold: Boolean = false
        ): Intent = Intent(context, FeedLoadService::class.java).apply {
            putExtra(EXTRA_GROUP_ID, groupId)
            putExtra(EXTRA_SERVICE_ID, scope.serviceId)
            putExtra(EXTRA_YOUTUBE_MODE_MASK, scope.youtubeModeMask)
            putExtra(EXTRA_IGNORE_OUTDATED_THRESHOLD, ignoreOutdatedThreshold)
        }

        internal const val EXTRA_UPCOMING_REQUESTED = "FeedLoadService.EXTRA_UPCOMING_REQUESTED"
        const val EXTRA_IGNORE_OUTDATED_THRESHOLD = "FeedLoadService.EXTRA_IGNORE_OUTDATED_THRESHOLD"
        const val EXTRA_GROUP_ID: String = "FeedLoadService.EXTRA_GROUP_ID"
        const val EXTRA_SERVICE_ID: String = "FeedLoadService.EXTRA_SERVICE_ID"
        const val EXTRA_YOUTUBE_MODE_MASK: String =
            "FeedLoadService.EXTRA_YOUTUBE_MODE_MASK"
    }

    private var loadingDisposable: Disposable? = null
    private var notificationDisposable: Disposable? = null

    private lateinit var feedLoadManager: FeedLoadManager
    private lateinit var feedScope: FeedScope
    private lateinit var profileId: String

    // /////////////////////////////////////////////////////////////////////////
    // Lifecycle
    // /////////////////////////////////////////////////////////////////////////

    override fun onCreate() {
        super.onCreate()
        profileId = ProfileManager.getActiveProfileId(this)
        feedLoadManager = FeedLoadManager(this, profileId)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (DEBUG) {
            Log.d(
                TAG,
                "onStartCommand() called with: intent = [" + intent + "]," +
                    " flags = [" + flags + "], startId = [" + startId + "]"
            )
        }

        if (intent == null || loadingDisposable != null) {
            return START_NOT_STICKY
        }

        setupNotification()
        setupBroadcastReceiver()

        val groupId = intent.getLongExtra(EXTRA_GROUP_ID, FeedGroupEntity.GROUP_ALL_ID)
        val selectedScope = FeedScope.forFeeds(this)
        feedScope = FeedScope(
            intent.getIntExtra(EXTRA_SERVICE_ID, selectedScope.serviceId),
            intent.getIntExtra(
                EXTRA_YOUTUBE_MODE_MASK,
                selectedScope.youtubeModeMask
            )
        )
        feedLoadManager.upcomingRequested = if (intent.hasExtra(EXTRA_UPCOMING_REQUESTED)) {
            intent.getBooleanExtra(EXTRA_UPCOMING_REQUESTED, false)
        } else {
            null
        }
        loadingDisposable = feedLoadManager.startLoading(
            groupId,
            ignoreOutdatedThreshold = intent.getBooleanExtra(EXTRA_IGNORE_OUTDATED_THRESHOLD, false),
            scope = feedScope
        )
            .observeOn(AndroidSchedulers.mainThread())
            .doOnSubscribe {
                startForeground(NOTIFICATION_ID, notificationBuilder.build())
            }
            .subscribe { _, error: Throwable? ->
                // explicitly mark error as nullable
                if (error != null) {
                    Log.e(TAG, "Error while storing result", error)
                    handleError(error)
                    return@subscribe
                }
                stopService()
            }
        return START_NOT_STICKY
    }

    private fun disposeAll() {
        broadcastReceiver?.let {
            unregisterReceiver(it)
            broadcastReceiver = null
        }
        loadingDisposable?.dispose()
        loadingDisposable = null
        notificationDisposable?.dispose()
        notificationDisposable = null
    }

    private fun cancelLoading() {
        feedLoadManager.cancel()
        loadingDisposable?.dispose()
        if (::feedScope.isInitialized) {
            FeedEventManager.reset(feedScope, profileId)
        }
        stopService()
    }

    override fun onDestroy() {
        val wasLoading = loadingDisposable != null
        if (wasLoading) {
            feedLoadManager.cancel()
        }
        disposeAll()
        if (wasLoading && ::feedScope.isInitialized) {
            FeedEventManager.reset(feedScope, profileId)
        }
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 limits data-sync foreground service time while the app is
        // in the background. Keep committed results and release outstanding work.
        cancelLoading()
    }

    private fun stopService() {
        disposeAll()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    // /////////////////////////////////////////////////////////////////////////
    // Loading & Handling
    // /////////////////////////////////////////////////////////////////////////

    class RequestException @JvmOverloads constructor(
        val subscriptionId: Long,
        message: String,
        cause: Throwable,
        val fast: Boolean = false
    ) : Exception(message, cause)

    // /////////////////////////////////////////////////////////////////////////
    // Notification
    // /////////////////////////////////////////////////////////////////////////

    private lateinit var notificationManager: NotificationManagerCompat
    private lateinit var notificationBuilder: NotificationCompat.Builder

    private fun createNotification(): NotificationCompat.Builder {
        val cancelActionIntent = PendingIntentCompat
            .getBroadcast(this, NOTIFICATION_ID, cancelIntent(this), 0, false)

        return NotificationCompat.Builder(this, getString(R.string.notification_channel_id))
            .setOngoing(true)
            .setProgress(-1, -1, true)
            .setSmallIcon(R.drawable.ic_wizestream_triangle_white)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, getString(R.string.cancel), cancelActionIntent)
            .setContentTitle(getString(R.string.feed_notification_loading))
    }

    private fun setupNotification() {
        notificationManager = NotificationManagerCompat.from(this)
        notificationBuilder = createNotification()

        val throttleAfterFirstEmission = Function { flow: Flowable<FeedLoadState> ->
            flow.take(1).concatWith(
                flow.skip(1).throttleLatestDropOverflow(
                    NOTIFICATION_SAMPLING_PERIOD.toLong(),
                    TimeUnit.MILLISECONDS
                )
            )
        }

        notificationDisposable = feedLoadManager.notification
            .publish(throttleAfterFirstEmission)
            .observeOn(AndroidSchedulers.mainThread())
            .doOnTerminate { notificationManager.cancel(NOTIFICATION_ID) }
            .subscribe(this::updateNotificationProgress)
    }

    private fun updateNotificationProgress(state: FeedLoadState) {
        notificationBuilder.setProgress(state.maxProgress, state.currentProgress, state.maxProgress == -1)

        if (state.maxProgress == -1) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) notificationBuilder.setContentInfo(null)
            if (state.updateDescription.isNotEmpty()) notificationBuilder.setContentText(state.updateDescription)
            notificationBuilder.setContentText(state.updateDescription)
        } else {
            val progressText = state.currentProgress.toString() + "/" + state.maxProgress

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                if (state.updateDescription.isNotEmpty()) {
                    notificationBuilder.setContentText("${state.updateDescription}  ($progressText)")
                }
            } else {
                notificationBuilder.setContentInfo(progressText)
                if (state.updateDescription.isNotEmpty()) {
                    notificationBuilder.setContentText(state.updateDescription)
                }
            }
        }

        if (notificationManager.areNotificationsEnabled()) {
            notificationManager.notify(NOTIFICATION_ID, notificationBuilder.build())
        }
    }

    // /////////////////////////////////////////////////////////////////////////
    // Notification Actions
    // /////////////////////////////////////////////////////////////////////////

    private var broadcastReceiver: BroadcastReceiver? = null

    private fun setupBroadcastReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == ACTION_CANCEL) {
                    cancelLoading()
                }
            }
        }
        broadcastReceiver = receiver
        ContextCompat.registerReceiver(
            this,
            receiver,
            IntentFilter(ACTION_CANCEL),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    // /////////////////////////////////////////////////////////////////////////
    // Error handling
    // /////////////////////////////////////////////////////////////////////////

    private fun handleError(error: Throwable) {
        FeedEventManager.postEvent(feedScope, ErrorResultEvent(error), profileId)
        stopService()
    }
}
