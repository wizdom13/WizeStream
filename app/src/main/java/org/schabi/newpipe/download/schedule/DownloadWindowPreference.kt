package org.schabi.newpipe.download.schedule

import android.content.Context
import android.util.AttributeSet
import androidx.preference.DialogPreference
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R

class DownloadWindowPreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : DialogPreference(context, attrs) {
    internal fun saveWindow(enabled: Boolean, start: Int, end: Int, unmetered: Boolean, charging: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(DownloadWindow.ENABLED, enabled)
            .putInt(DownloadWindow.START, start)
            .putInt(DownloadWindow.END, end)
            .putBoolean(DownloadWindow.UNMETERED, unmetered)
            .putBoolean(DownloadWindow.CHARGING, charging).apply()
        DownloadWindow.schedule(context)
        notifyChanged()
    }

    override fun getSummary(): CharSequence {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        return if (prefs.getBoolean(DownloadWindow.ENABLED, false)) {
            context.getString(R.string.download_window_summary, formatTime(prefs.getInt(DownloadWindow.START, 0)), formatTime(prefs.getInt(DownloadWindow.END, 360)))
        } else {
            context.getString(R.string.download_window_disabled)
        }
    }

    companion object {
        internal fun formatTime(minute: Int) = "%02d:%02d".format(minute / 60, minute % 60)
    }
}
