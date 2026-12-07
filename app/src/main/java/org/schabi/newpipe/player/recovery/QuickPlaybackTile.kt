/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.recovery

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.annotation.RequiresApi
import org.schabi.newpipe.R

/** No history lookup or user-content label is exposed to System UI. */
@RequiresApi(Build.VERSION_CODES.N)
class QuickPlaybackTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = getString(R.string.quick_playback_resume)
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val request = QuickPlaybackRequests.begin(this) ?: return unavailable()
        val open = Runnable {
            if (isLocked || !QuickPlaybackRequests.current(this, request) || !QuickPlaybackRequests.unlocked(this)) {
                QuickPlaybackRequests.cancel(request)
                return@Runnable
            }
            val intent = Intent(this, QuickPlaybackActivity::class.java)
                .putExtra(QuickPlaybackRequests.ACTIVITY_TOKEN, request.token)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startActivityAndCollapse(
                        PendingIntent.getActivity(
                            this,
                            request.token.hashCode(),
                            intent,
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT
                        )
                    )
                } else {
                    startLegacyActivityAndCollapse(intent)
                }
            } catch (_: RuntimeException) {
                QuickPlaybackRequests.cancel(request)
                unavailable()
            }
        }
        if (isLocked) unlockAndRun(open) else open.run()
    }

    // The PendingIntent overload is unavailable below Android 14.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun startLegacyActivityAndCollapse(intent: Intent) {
        check(Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        startActivityAndCollapse(intent)
    }

    private fun unavailable() {
        Toast.makeText(this, R.string.quick_playback_unavailable, Toast.LENGTH_SHORT).show()
    }
}
