/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.service

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.util.ThemeHelper

/** The actual deletion is authorized again by the live service after user confirmation. */
class DownloadNotificationCancelActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.setTheme(this)
        super.onCreate(savedInstanceState)
        val token = intent.getStringExtra(DownloadProgressNotifications.EXTRA_TOKEN)
        if (token.isNullOrBlank() || token.length > 64 || IncognitoMode.isEnabled(this)) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.download_progress_cancel)
            .setMessage(R.string.download_progress_cancel_confirmation)
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setPositiveButton(R.string.download_progress_cancel) { _, _ ->
                if (!IncognitoMode.isEnabled(this)) {
                    startService(
                        DownloadProgressNotifications.actionIntent(
                            this,
                            DownloadProgressNotifications.ACTION_CANCEL,
                            token
                        )
                    )
                }
                finish()
            }
            .setOnCancelListener { finish() }
            .show()
    }
}
