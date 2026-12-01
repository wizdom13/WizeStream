/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.content.Context
import androidx.preference.PreferenceManager
import java.security.MessageDigest
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/** Display overrides are local to a profile and never change provider/content eligibility. */
object ChannelSectionPreferences {
    enum class Choice { INHERIT, SHOW, HIDE }

    enum class Section { COMMENTS, RELATED }

    data class Channel(val serviceId: Int, val url: String)

    private const val PREFIX = "channel_sections.v1."

    @JvmStatic
    fun channel(serviceId: Int, url: String?): Channel? {
        val value = url?.trim()?.takeIf { it.isNotEmpty() && it.length <= 8192 && it.none { char -> char.code < 32 || char.code == 127 } }
        return if (serviceId < 0 || value == null) null else Channel(serviceId, value)
    }

    fun read(context: Context, profileId: String, channel: Channel, section: Section): Choice = runCatching {
        val value = preferences(context).getString(key(profileId, channel, section), null)
        Choice.entries.firstOrNull { it.name == value } ?: Choice.INHERIT
    }.getOrDefault(Choice.INHERIT)

    fun save(context: Context, profileId: String, channel: Channel, comments: Choice, related: Choice): Boolean {
        if (profileId != ProfileManager.getActiveProfileId(context) ||
            ProfileManager.getProfile(context, profileId) == null || KidsMode.requiresParentAccess(context) ||
            ChannelSectionPreferences.channel(channel.serviceId, channel.url) != channel
        ) {
            return false
        }
        preferences(context).edit().apply {
            for ((section, choice) in listOf(Section.COMMENTS to comments, Section.RELATED to related)) {
                val key = key(profileId, channel, section)
                if (choice == Choice.INHERIT) remove(key) else putString(key, choice.name)
            }
        }.apply()
        return true
    }

    @JvmStatic
    fun visible(
        context: Context?,
        section: Section,
        info: StreamInfo?,
        displayedServiceId: Int,
        displayedUrl: String?,
        queue: PlayQueue?,
        globalDefault: Boolean
    ): Boolean {
        if (context == null) return globalDefault
        val channels = displayedChannels(info, displayedServiceId, displayedUrl, queue)
        if (channels.isEmpty()) return globalDefault
        val profileId = ProfileManager.getActiveProfileId(context)
        for (channel in channels) {
            when (read(context, profileId, channel, section)) {
                Choice.SHOW -> return true
                Choice.HIDE -> return false
                Choice.INHERIT -> Unit
            }
        }
        return globalDefault
    }

    @JvmStatic
    fun affects(
        context: Context,
        changedKey: String?,
        info: StreamInfo?,
        displayedServiceId: Int,
        displayedUrl: String?,
        queue: PlayQueue?
    ): Boolean {
        if (changedKey == null || changedKey == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY) return true
        if (!changedKey.startsWith(PREFIX)) return false
        val channels = displayedChannels(info, displayedServiceId, displayedUrl, queue)
        if (channels.isEmpty()) return false
        val profileId = ProfileManager.getActiveProfileId(context)
        return channels.any { channel ->
            Section.entries.any { changedKey == key(profileId, channel, it) }
        }
    }

    @JvmStatic
    fun clearProfile(context: Context, profileId: String) {
        val preferences = preferences(context)
        val prefix = profilePrefix(profileId)
        preferences.edit().apply {
            preferences.all.keys.filter { it.startsWith(prefix) }.forEach(::remove)
        }.apply()
    }

    private fun displayedChannels(info: StreamInfo?, serviceId: Int, url: String?, queue: PlayQueue?): List<Channel> {
        if (url == null) return emptyList()
        if (info != null && info.serviceId == serviceId && (info.url == url || info.originalUrl == url)) {
            // PeerTube video channels belong to an uploader account. Prefer the explicit
            // channel choice for each section, then inherit the account and Content defaults.
            return listOfNotNull(channel(serviceId, info.subChannelUrl), channel(serviceId, info.uploaderUrl)).distinct()
        }
        val item = queue?.item?.takeIf { it.serviceId == serviceId && it.url == url } ?: return emptyList()
        return listOfNotNull(channel(serviceId, item.uploaderUrl))
    }

    internal fun key(profileId: String, channel: Channel, section: Section): String = profilePrefix(profileId) + channel.serviceId + "." + digest(channel.url) + "." + section.name

    private fun profilePrefix(profileId: String) = PREFIX + digest(profileId) + "."

    private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    private fun preferences(context: Context) = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
}
