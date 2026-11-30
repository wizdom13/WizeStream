/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.service

import android.content.Context
import android.os.Handler
import java.io.IOException
import java.util.function.BooleanSupplier
import org.schabi.newpipe.R
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction

/** A local handoff belongs to one live service instance, including while its Runnable is queued. */
internal object DownloadServiceSubmission {
    @JvmStatic
    @JvmOverloads
    fun post(context: Context, handler: Handler?, active: BooleanSupplier, action: Runnable, rejected: Runnable = Runnable {}): Boolean {
        if (handler == null || !active.getAsBoolean()) {
            rejected.run()
            reportRejected(context)
            return false
        }
        if (!handler.post {
                if (active.getAsBoolean()) {
                    action.run()
                } else {
                    rejected.run()
                    reportRejected(context)
                }
            }
        ) {
            rejected.run()
            reportRejected(context)
            return false
        }
        return true
    }

    fun reportRejected(context: Context) = reportFailure(context, IOException("The download service stopped before the download could be queued"))

    fun reportFailure(context: Context, error: Exception) {
        ErrorUtil.createNotification(context, ErrorInfo(error, UserAction.DOWNLOAD_FAILED, "Preparing download"), R.string.download_failed)
    }
}
