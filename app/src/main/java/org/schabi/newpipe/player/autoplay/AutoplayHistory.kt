package org.schabi.newpipe.player.autoplay

import android.content.Context
import androidx.preference.PreferenceManager
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager

internal object AutoplayHistory {
    data class Admission(val profile: String, val ticket: Long) {
        fun current(context: Context): Boolean = profile == ProfileManager.getActiveProfileId(context) &&
            IncognitoMode.isPublicSessionCurrent(context, ticket) &&
            PreferenceManager.getDefaultSharedPreferences(context).getBoolean(context.getString(R.string.enable_watch_history_key), true)
    }

    fun capture(context: Context): Admission? {
        val ticket = IncognitoMode.capturePublicSession(context)
        return Admission(ProfileManager.getActiveProfileId(context), ticket).takeIf { it.current(context) }
    }

    fun exclude(context: Context, admission: Admission, service: Int, items: List<StreamInfoItem>): List<StreamInfoItem> {
        if (!admission.current(context)) return emptyList()
        val urls = items.map { it.url }.distinct().take(100)
        if (urls.isEmpty()) return emptyList()
        val watched = NewPipeDatabase.getInstance(context).streamHistoryDAO()
            .matchingWatchedUrls(admission.profile, service, urls).toSet()
        if (!admission.current(context)) return emptyList()
        return items.filterNot { it.url in watched }
    }
}
