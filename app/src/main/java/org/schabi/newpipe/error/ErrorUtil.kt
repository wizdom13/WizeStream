package org.schabi.newpipe.error

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.google.android.material.snackbar.Snackbar
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode

/**
 * This class contains all of the methods that should be used to let the user know that an error has
 * occurred in the least intrusive way possible for each case. This class is for unexpected errors,
 * for handled errors (e.g. network errors) use e.g. [ErrorPanelHelper] instead.
 * - Use a snackbar if the exception is not critical and it happens in a place where a root view
 *      is available.
 * - Use a notification if the exception happens inside a background service (player, subscription
 *      import, ...) or there is no activity/fragment from which to extract a root view.
 * - Finally use the error activity only as a last resort in case the exception is critical and
 *      happens in an open activity (since the workflow would be interrupted anyway in that case).
 */
class ErrorUtil {
    companion object {
        private const val ERROR_REPORT_NOTIFICATION_ID = 5340681
        private const val OPTIONAL_STREAM_INFO_REQUEST_PREFIX = "Some info not extracted:"

        /**
         * Starts a new error activity allowing the user to report the provided error. Only use this
         * method directly as a last resort in case the exception is critical and happens in an open
         * activity (since the workflow would be interrupted anyway in that case). So never use this
         * for background services.
         *
         * If the crashed occurred while the app was in the background open a notification instead
         *
         * @param context the context to use to start the new activity
         * @param errorInfo the error info to be reported
         */
        @JvmStatic
        fun openActivity(context: Context, errorInfo: ErrorInfo) {
            if (PreferenceManager.getDefaultSharedPreferences(context)
                    .getBoolean(MainActivity.KEY_IS_IN_BACKGROUND, true)
            ) {
                createNotification(context, errorInfo)
            } else {
                context.startActivity(getErrorActivityIntent(context, errorInfo))
            }
        }

        /**
         * Show a bottom snackbar to the user, with a report button that opens the error activity.
         * Use this method if the exception is not critical and it happens in a place where a root
         * view is available.
         *
         * @param context will be used to obtain the root view if it is an [Activity]; if no root
         *                view can be found an error notification is shown instead
         * @param errorInfo the error info to be reported
         */
        @JvmStatic
        fun showSnackbar(context: Context, errorInfo: ErrorInfo) {
            val rootView = (context as? Activity)?.findViewById<View>(android.R.id.content)
            showSnackbar(context, rootView, errorInfo)
        }

        /**
         * Show a bottom snackbar to the user, with a report button that opens the error activity.
         * Use this method if the exception is not critical and it happens in a place where a root
         * view is available.
         *
         * @param fragment will be used to obtain the root view if it has a connected [Activity]; if
         *                 no root view can be found an error notification is shown instead
         * @param errorInfo the error info to be reported
         */
        @JvmStatic
        fun showSnackbar(fragment: Fragment, errorInfo: ErrorInfo) {
            var rootView = fragment.view
            if (rootView == null && fragment.activity != null) {
                rootView = fragment.requireActivity().findViewById(android.R.id.content)
            }
            showSnackbar(fragment.requireContext(), rootView, errorInfo)
        }

        /**
         * Shortcut to calling [showSnackbar] with an [ErrorInfo] of type [UserAction.UI_ERROR]
         */
        @JvmStatic
        fun showUiErrorSnackbar(context: Context, request: String, throwable: Throwable) {
            showSnackbar(context, ErrorInfo(throwable, UserAction.UI_ERROR, request))
        }

        /**
         * Shortcut to calling [showSnackbar] with an [ErrorInfo] of type [UserAction.UI_ERROR]
         */
        @JvmStatic
        fun showUiErrorSnackbar(fragment: Fragment, request: String, throwable: Throwable) {
            showSnackbar(fragment, ErrorInfo(throwable, UserAction.UI_ERROR, request))
        }

        /**
         * Create an error notification. Tapping on the notification opens the error activity. Use
         * this method if the exception happens inside a background service (player, subscription
         * import, ...) or there is no activity/fragment from which to extract a root view.
         *
         * @param context the context to use to show the notification
         * @param errorInfo the error info to be reported; the error message
         *                  [ErrorInfo.messageStringId] will be shown in the notification
         *                  description
         */
        @JvmStatic
        @JvmOverloads
        fun createNotification(
            context: Context,
            errorInfo: ErrorInfo,
            @StringRes toastMessageRes: Int = R.string.error_report_notification_toast
        ) {
            if (shouldSuppressReleaseOptionalStreamInfoError(errorInfo)) {
                return
            }

            val appContext = context.applicationContext
            val ticket = IncognitoMode.capturePublicSession(appContext)
            val executor = ContextCompat.getMainExecutor(appContext)
            if (ticket < 0L) {
                // Do not construct a report PendingIntent or retain its payload for a private request.
                executor.execute { showErrorToast(appContext, privateToastMessage(toastMessageRes)) }
                return
            }

            executor.execute {
                // Privacy may have changed between admission on a worker and main-thread publication.
                if (!IncognitoMode.isPublicSessionCurrent(appContext, ticket)) {
                    showErrorToast(appContext, privateToastMessage(toastMessageRes))
                    return@execute
                }

                val notificationBuilder = NotificationCompat.Builder(
                    appContext,
                    appContext.getString(R.string.error_report_channel_id)
                )
                    .setSmallIcon(R.drawable.ic_bug_report)
                    .setContentTitle(appContext.getString(R.string.error_report_notification_title))
                    .setContentText(errorInfo.getMessage(appContext))
                    .setAutoCancel(true)
                    .setContentIntent(
                        PendingIntentCompat.getActivity(
                            appContext,
                            0,
                            getErrorActivityIntent(appContext, errorInfo),
                            PendingIntent.FLAG_UPDATE_CURRENT,
                            false
                        )
                    )

                val notificationManager = NotificationManagerCompat.from(appContext)
                if (notificationManager.areNotificationsEnabled()) {
                    notificationManager.notify(ERROR_REPORT_NOTIFICATION_ID, notificationBuilder.build())
                }
                showErrorToast(appContext, toastMessageRes)
            }
        }

        @StringRes
        private fun privateToastMessage(@StringRes message: Int): Int = if (message == R.string.error_report_notification_toast) {
            R.string.incognito_error_report_suppressed
        } else {
            message
        }

        private fun showErrorToast(context: Context, @StringRes message: Int) {
            // Keep specific playback feedback; the ordinary notification toast is short.
            val duration = if (message == R.string.error_report_notification_toast ||
                message == R.string.incognito_error_report_suppressed
            ) {
                Toast.LENGTH_SHORT
            } else {
                Toast.LENGTH_LONG
            }
            Toast.makeText(context, message, duration).show()
        }

        private fun getErrorActivityIntent(context: Context, errorInfo: ErrorInfo): Intent {
            val intent = Intent(context, ErrorActivity::class.java)
            intent.putExtra(ErrorActivity.ERROR_INFO, errorInfo)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return intent
        }

        private fun showSnackbar(context: Context, rootView: View?, errorInfo: ErrorInfo) {
            if (shouldSuppressReleaseOptionalStreamInfoError(errorInfo)) {
                return
            }

            if (rootView == null) {
                // fallback to showing a notification if no root view is available
                createNotification(context, errorInfo)
            } else {
                Snackbar.make(rootView, errorInfo.getMessage(context), Snackbar.LENGTH_LONG)
                    .setAction(context.getString(R.string.error_snackbar_action).uppercase()) {
                        context.startActivity(getErrorActivityIntent(context, errorInfo))
                    }.show()
            }
        }

        private fun shouldSuppressReleaseOptionalStreamInfoError(errorInfo: ErrorInfo): Boolean {
            return !BuildConfig.DEBUG &&
                errorInfo.userAction == UserAction.REQUESTED_STREAM &&
                errorInfo.request.startsWith(OPTIONAL_STREAM_INFO_REQUEST_PREFIX)
        }
    }
}
