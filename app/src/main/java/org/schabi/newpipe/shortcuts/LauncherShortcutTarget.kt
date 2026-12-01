/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.shortcuts

import android.content.Context
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.radio.RadioStation
import org.schabi.newpipe.local.tv.TvChannel
import org.schabi.newpipe.local.tv.tvUrl
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ServiceVisibility

/** Only a digest of this private destination is given to the launcher. */
data class LauncherShortcutTarget internal constructor(
    val kind: Kind,
    val title: String,
    val serviceId: Int = -1,
    val serviceKey: String = "",
    val url: String = "",
    val playlistId: Long = -1,
    val radioJson: String = "",
    val youtubeMusic: Boolean = false
) {
    enum class Kind { SERVICE, CHANNEL, PLAYLIST, LOCAL_PLAYLIST, RADIO_PAGE, TV_PAGE, LEARNING, RADIO_STATION, TV_STATION }

    internal fun id(profileId: String): String {
        val identity = JSONArray(listOf(profileId, kind.name, serviceKey, url, playlistId, youtubeMusic)).toString()
        return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    internal fun json(): JSONObject = JSONObject()
        .put("kind", kind.name).put("title", title).put("serviceId", serviceId)
        .put("serviceKey", serviceKey).put("url", url).put("playlistId", playlistId)
        .put("radio", radioJson).put("youtubeMusic", youtubeMusic)

    internal fun isValid(): Boolean = title.isNotBlank() && title.length <= 256 && url.length <= 8192 &&
        radioJson.length <= 32_768 && (!youtubeMusic || kind == Kind.SERVICE && serviceId == ServiceList.YouTube.serviceId) &&
        when (kind) {
            Kind.SERVICE -> serviceId >= 0 && serviceKey.isNotBlank()
            Kind.CHANNEL, Kind.PLAYLIST -> serviceId >= 0 && serviceKey.isNotBlank() && url.isNotBlank()
            Kind.LOCAL_PLAYLIST -> playlistId > 0
            Kind.RADIO_STATION -> runCatching { RadioStation.fromJson(JSONObject(radioJson))?.url == url }.getOrDefault(false)
            Kind.TV_STATION -> tvUrl(url) == url
            Kind.RADIO_PAGE, Kind.TV_PAGE, Kind.LEARNING -> true
        }

    companion object {
        @JvmStatic
        fun service(context: Context): LauncherShortcutTarget = LauncherShortcutTarget(
            Kind.SERVICE,
            label(ServiceHelper.getSelectedServiceName(context)),
            ServiceHelper.getSelectedServiceId(context),
            ServiceVisibility.keyForService(ServiceHelper.getSelectedServiceId(context)),
            youtubeMusic = ServiceHelper.isYoutubeMusicMode(context)
        )

        @JvmStatic
        fun channel(serviceId: Int, url: String?, title: String?): LauncherShortcutTarget = provider(Kind.CHANNEL, serviceId, url, title)

        @JvmStatic
        fun playlist(serviceId: Int, url: String?, title: String?): LauncherShortcutTarget = provider(Kind.PLAYLIST, serviceId, url, title)

        @JvmStatic
        fun localPlaylist(id: Long?, title: String?): LauncherShortcutTarget = LauncherShortcutTarget(Kind.LOCAL_PLAYLIST, label(title), playlistId = id ?: -1)

        fun radioPage(context: Context) = LauncherShortcutTarget(Kind.RADIO_PAGE, context.getString(R.string.live_radio))
        fun tvPage(context: Context) = LauncherShortcutTarget(Kind.TV_PAGE, context.getString(R.string.live_tv))
        fun learning(context: Context) = LauncherShortcutTarget(Kind.LEARNING, context.getString(R.string.learning_dashboard_title))
        internal fun radio(station: RadioStation) = LauncherShortcutTarget(Kind.RADIO_STATION, label(station.name), url = station.url, radioJson = station.json().toString())
        internal fun tv(channel: TvChannel) = LauncherShortcutTarget(Kind.TV_STATION, label(channel.name), url = channel.url)

        private fun provider(kind: Kind, serviceId: Int, url: String?, title: String?) = LauncherShortcutTarget(
            kind,
            label(title),
            serviceId,
            ServiceVisibility.keyForService(serviceId),
            url.orEmpty()
        )

        private fun label(value: String?): String = value.orEmpty().replace(Regex("[\\p{Cntrl}]"), " ").trim().take(256)

        internal fun parse(json: JSONObject): LauncherShortcutTarget? = runCatching {
            LauncherShortcutTarget(
                Kind.valueOf(json.getString("kind")),
                json.getString("title"),
                json.optInt("serviceId", -1),
                json.optString("serviceKey"),
                json.optString("url"),
                json.optLong("playlistId", -1),
                json.optString("radio"),
                json.optBoolean("youtubeMusic")
            ).takeIf { it.isValid() }
        }.getOrNull()
    }
}
