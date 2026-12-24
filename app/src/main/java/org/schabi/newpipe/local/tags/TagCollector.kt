/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import androidx.preference.PreferenceManager
import java.net.URI
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.plugin.PluginNsfwPreferences
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceVisibility

data class TagScope(val profileId: String, val serviceId: Int, val serviceKey: String, val instanceKey: String) {
    companion object {
        fun capture(context: Context, serviceId: Int): TagScope? = try {
            val service = NewPipe.getService(serviceId)
            val uri = URI(service.baseUrl).normalize()
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host?.lowercase(Locale.ROOT)
            if (scheme !in listOf("http", "https") || host == null || uri.rawUserInfo != null ||
                uri.rawQuery != null || uri.rawFragment != null
            ) {
                null
            } else {
                val port = if (uri.port == -1 || scheme == "https" && uri.port == 443 ||
                    scheme == "http" && uri.port == 80
                ) {
                    ""
                } else {
                    ":${uri.port}"
                }
                val key = "$scheme://$host$port${uri.rawPath.orEmpty().trimEnd('/')}"
                if (key.length > 512) {
                    null
                } else {
                    TagScope(
                        ProfileManager.getActiveProfileId(context),
                        serviceId,
                        ServiceVisibility.keyForService(serviceId),
                        key
                    )
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    // These two plugins rate their entire catalog 18+. Gate the whole scope on reads
    // and writes so disabling access also hides previously collected topics and matches.
    internal val adultProvider: Boolean
        get() = when (serviceKey) {
            "plugin:org.wizestream.plugin.pornhub" -> instanceKey == "https://www.pornhub.com"
            "plugin:org.wizestream.plugin.xvideos" -> instanceKey == "https://www.xvideos.com"
            else -> false
        }

    internal fun providerAllowed(context: Context): Boolean = !adultProvider ||
        PluginNsfwPreferences.isVisible(context) &&
        PreferenceManager.getDefaultSharedPreferences(context).getBoolean(context.getString(R.string.show_age_restricted_content), false)

    internal fun safePage(value: String, id: String): Boolean = when {
        !adultProvider -> TagCollector.safePage(value, id)

        instanceKey == "https://www.pornhub.com" ->
            id.matches(Regex("[A-Za-z0-9]{1,64}")) && value == "$instanceKey/view_video.php?viewkey=$id"

        else -> id.matches(Regex("[a-z0-9]{1,64}")) &&
            value == "$instanceKey/video${if (id.all(Char::isDigit)) "" else "."}$id/_"
    }

    fun isCurrent(context: Context): Boolean = TagAccessPolicy.permits(context) && providerAllowed(context) &&
        ProfileManager.getProfile(context, profileId) != null &&
        ServiceVisibility.isVisible(context, serviceId) &&
        capture(context, serviceId) == this
}

object TagText {
    fun label(raw: String): String? {
        if (raw.length > 160 || raw.any(Char::isISOControl)) return null
        return Normalizer.normalize(raw.trim().replace(Regex("\\s+"), " "), Normalizer.Form.NFC)
            .takeIf { it.isNotBlank() && it.length <= 160 }
    }

    fun key(raw: String): String? = label(raw)?.lowercase(Locale.ROOT)?.let {
        Normalizer.normalize(it, Normalizer.Form.NFC).takeIf { key -> key.length <= 160 }
    }

    fun tags(values: List<String>): Map<String, String> {
        val tags = LinkedHashMap<String, String>()
        for (raw in values.take(100)) {
            val label = label(raw) ?: continue
            val key = key(label) ?: continue
            tags.putIfAbsent(key, label)
        }
        return tags
    }
}

/** Explicit opt-in, public network extraction only. No extra requests or cached metadata reads. */
object TagCollector {
    private const val PREFIX = "collected_tags_enabled_"
    private const val FILE = "tag_discovery_collection"
    private fun preferences(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val retention = TimeUnit.DAYS.toMillis(180)

    @JvmStatic
    fun isEnabled(context: Context, profileId: String): Boolean = preferences(context).getBoolean(PREFIX + profileId, false)

    @JvmStatic
    fun setEnabled(context: Context, profileId: String, enabled: Boolean): Boolean {
        if (ProfileManager.getActiveProfileId(context) != profileId ||
            !TagAccessPolicy.permits(context)
        ) {
            return false
        }
        return preferences(context).edit()
            .putBoolean(PREFIX + profileId, enabled).commit()
    }

    @JvmStatic
    fun forgetProfile(context: Context, profileId: String) {
        check(preferences(context).edit().remove(PREFIX + profileId).commit()) { "Unable to clear tag collection preference" }
    }

    class Admission internal constructor(internal val scope: TagScope, internal val ticket: Long)

    @JvmStatic
    fun capture(context: Context, serviceId: Int): Admission? {
        val ticket = IncognitoMode.capturePublicSession(context)
        if (ticket < 0 || !isEnabled(context, ProfileManager.getActiveProfileId(context)) ||
            KidsMode.isEnabled(context)
        ) {
            return null
        }
        val scope = TagScope.capture(context, serviceId) ?: return null
        return Admission(scope, ticket).takeIf { current(context, it) }
    }

    private fun current(context: Context, admission: Admission): Boolean = IncognitoMode.isPublicSessionCurrent(context, admission.ticket) &&
        isEnabled(context, admission.scope.profileId) && admission.scope.isCurrent(context)

    @JvmStatic
    fun remember(context: Context, admission: Admission?, info: StreamInfo) {
        if (admission == null) return
        try {
            if (!current(context, admission) || info.serviceId != admission.scope.serviceId ||
                info.privacy != StreamExtractor.Privacy.PUBLIC || info.requiresMembership() ||
                info.ageLimit != StreamExtractor.NO_AGE_LIMIT && !(admission.scope.adultProvider && info.ageLimit == 18)
            ) {
                return
            }
            val tags = TagText.tags(info.tags ?: emptyList())
            if (tags.isEmpty()) return
            val contentId = info.id?.takeIf { it.isNotBlank() && it.length <= 512 && it.none(Char::isISOControl) } ?: return
            val title = info.name?.take(512)?.takeIf { it.isNotBlank() } ?: return
            // Only persist the canonical page URL returned by the registered link factory,
            // never the original request, manifest, playback or authenticated media URLs.
            val service = NewPipe.getService(info.serviceId)
            val canonical = if (service === ServiceList.SoundCloud) {
                // fromId resolves via the network. The extractor already resolved the public permalink.
                info.url.takeIf { service.streamLHFactory.acceptUrl(it) } ?: return
            } else {
                service.streamLHFactory.fromId(contentId, service.baseUrl).url
            }
            if (!admission.scope.safePage(canonical, contentId) || canonical != info.url) return
            val now = System.currentTimeMillis()
            val scope = admission.scope
            val language = info.languageInfo?.toLanguageTag()?.takeIf { it.isNotBlank() && it != "und" }
            val category = TagText.label(info.category.orEmpty())
            val publication = info.uploadDate?.takeUnless { it.isApproximation }?.offsetDateTime()?.toInstant()?.toEpochMilli()
            val contentType = TagContentMetadata.type(info.streamType, info.isShortFormContent)?.name
            val duration = TagContentMetadata.duration(info.streamType, info.duration)
            val rows = tags.map { (key, label) ->
                TagObservation(
                    scope.profileId,
                    scope.serviceKey,
                    scope.instanceKey,
                    key,
                    contentId,
                    label,
                    title,
                    canonical,
                    null,
                    language,
                    null,
                    null,
                    category,
                    publication,
                    now,
                    now,
                    contentType,
                    duration
                )
            }
            val db = TagIndexDatabase.get(context)
            db.runInTransaction {
                if (!current(context, admission)) return@runInTransaction
                db.observations().observe(rows, now - retention, TagObservationDao.MAX_OBSERVATIONS)
                // Roll back if the owner or privacy ticket retired while this transaction ran.
                check(current(context, admission)) { "Tag collection retired" }
            }
        } catch (_: Exception) {
            // Optional collection cannot fail a playback or reveal metadata in logs.
        }
    }

    /** Disable collection before clearing observations; saved topics are independent. */
    internal fun pauseAndClear(context: Context, scope: TagScope): Boolean {
        if (!scope.isCurrent(context) || !setEnabled(context, scope.profileId, false)) return false
        TagIndexDatabase.forgetProfile(context, scope.profileId)
        return true
    }

    internal fun safePage(value: String, id: String): Boolean = try {
        val uri = URI(value)
        val host = uri.host?.lowercase(Locale.ROOT)
        val queryAllowed = uri.rawQuery == null || host in listOf("youtube.com", "www.youtube.com") &&
            uri.rawQuery == "v=$id" && id.matches(Regex("[a-zA-Z0-9_-]{11}"))
        value.length <= 2048 && uri.scheme in listOf("https", "http") && host != null &&
            uri.rawUserInfo == null && uri.rawFragment == null && queryAllowed
    } catch (_: Exception) {
        false
    }
}
