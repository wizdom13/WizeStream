package org.schabi.newpipe.local.tv

import android.content.Context
import java.io.IOException
import java.text.Collator
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor

internal enum class TvDirectorySource(val key: String, val title: String) {
    IPTV_ORG("iptv-org", "IPTV-org"),
    FREE_TV("free-tv", "Free-TV")
}

internal data class TvDirectorySelection(
    val source: TvDirectorySource,
    val area: TvDirectoryArea,
    val areaLabel: String = area.label()
) {
    init {
        require(area.supports(source))
    }

    // Existing country IDs remain unchanged so saved selections and favorites keep working.
    val id: String get() = "directory:${source.key}:" + if (area.scope == TvDirectoryScope.COUNTRY) area.code else area.identityScope
    val name: String get() = "${source.title} · $areaLabel"
    val address: String get() = area.address(source)
    val country: String get() = area.code.takeIf { area.scope == TvDirectoryScope.COUNTRY }.orEmpty()
}

/** Geographic catalogs are bundled; only the selected playlist is downloaded. */
internal object TvDirectory {
    const val REFRESH_INTERVAL = 24 * 60 * 60 * 1000L
    private var catalog: List<TvDirectoryCountry>? = null

    @Synchronized
    fun countries(context: Context): List<TvDirectoryCountry> {
        catalog?.let { return it }
        val json = JSONArray(context.assets.open("live-tv/countries.json").bufferedReader().use { it.readText() })
        return (0 until json.length()).map { index ->
            val row = json.getJSONObject(index)
            val code = row.getString("code")
            val free = row.optString("free")
            require(code.matches(Regex("[A-Z]{2}")) && free.matches(Regex("[a-z_]*")))
            TvDirectoryCountry(code, row.getString("name"), row.getBoolean("iptv"), free)
        }.also { catalog = it }
    }

    fun choices(context: Context, source: TvDirectorySource, scope: TvDirectoryScope = TvDirectoryScope.COUNTRY): List<TvDirectoryArea> = when (scope) {
        TvDirectoryScope.COUNTRY -> countries(context)
        TvDirectoryScope.REGION -> tvDirectoryRegions
        TvDirectoryScope.INTERNATIONAL -> listOf(TvDirectoryInternational)
    }.filter { it.supports(source) }.sortedWith(compareBy(Collator.getInstance()) { it.label(context) })

    fun selection(context: Context, playlist: TvPlaylist): TvDirectorySelection? = selection(context, playlist.id, playlist.address)

    fun selection(context: Context, id: String, address: String?): TvDirectorySelection? {
        val parts = id.split(':')
        if (parts.size !in 3..4 || parts[0] != "directory") return null
        val source = TvDirectorySource.entries.firstOrNull { it.key == parts[1] } ?: return null
        val area = when {
            parts.size == 3 -> countries(context).firstOrNull { it.code == parts[2] }
            parts[2] == TvDirectoryScope.REGION.key -> tvDirectoryRegions.firstOrNull { it.code == parts[3] }
            parts[2] == TvDirectoryScope.INTERNATIONAL.key && parts[3] == TvDirectoryInternational.code -> TvDirectoryInternational
            else -> null
        }?.takeIf { it.supports(source) } ?: return null
        return TvDirectorySelection(source, area, area.label(context)).takeIf { it.address == address }
    }

    fun stale(playlist: TvPlaylist, now: Long): Boolean = playlist.updatedAt <= 0 || now < playlist.updatedAt || now - playlist.updatedAt >= REFRESH_INTERVAL

    suspend fun load(selection: TvDirectorySelection): Pair<TvPlaylist, Int> {
        val result = TvPlaylistLoader.load(selection.address, selection.name, TvPlaylistLimits.DIRECTORY).second
        return prepare(selection, result)
    }

    fun prepare(selection: TvDirectorySelection, result: TvImport, now: Long = System.currentTimeMillis()): Pair<TvPlaylist, Int> {
        val supported = result.channels.filter { channel ->
            val host = channel.url.toHttpUrlOrNull()?.host.orEmpty().removePrefix("www.")
            host !in setOf("youtube.com", "youtu.be", "m.youtube.com", "dailymotion.com", "dai.ly")
        }.map { channel ->
            channel.copy(
                name = directoryName(channel.name).ifBlank { channel.name },
                country = selection.country,
                directoryScope = selection.area.identityScope,
                tvgId = directoryId(channel.tvgId),
                origins = channel.urls.map { url ->
                    TvStreamOrigin(
                        url,
                        if (selection.source == TvDirectorySource.IPTV_ORG) DirectStreamDescriptor.Source.IPTV_ORG else DirectStreamDescriptor.Source.FREE_TV,
                        selection.source.title,
                        selection.address,
                        channel.tvgId,
                        selection.country
                    )
                }
            )
        }
        if (supported.isEmpty()) throw IOException("No supported channels in this directory")
        val channels = combineTvChannels(supported)
        return TvPlaylist(selection.id, selection.name, selection.address, channels, now) to
            (result.skipped + result.channels.size - supported.size)
    }
}

private val directoryQuality = Regex("\\s*\\(\\d{3,4}p\\)", RegexOption.IGNORE_CASE)
private val directoryNotAlwaysOn = Regex("\\s*\\[Not 24/7]", RegexOption.IGNORE_CASE)
private val directoryQualityId = Regex("@(SD|HD|FHD|UHD|4K|8K)$", RegexOption.IGNORE_CASE)

private fun directoryName(name: String): String = name.replace(directoryQuality, "")
    .replace(directoryNotAlwaysOn, "").replace("Ⓖ", "").replace("Ⓢ", "").trim()

private fun directoryId(id: String): String = id.replace(directoryQualityId, "").lowercase(Locale.ROOT)

private val TvChannel.identityScope: String get() = directoryScope.ifEmpty { country.takeIf(String::isNotEmpty)?.let { "country:$it" }.orEmpty() }

internal fun TvChannel.directoryIdentity(): String = when {
    identityScope.isEmpty() -> url

    tvgId.isNotEmpty() -> "channel:$tvgId"

    identityScope.startsWith("country:") -> "$identityScope:${name.lowercase(Locale.ROOT)}"

    // Broad areas can contain unrelated stations with the same name in different countries.
    else -> url
}

/** Merge identified directory channels across overlapping areas, keeping custom imports distinct. */
internal fun combineTvChannels(channels: List<TvChannel>): List<TvChannel> {
    val output = linkedMapOf<String, TvChannel>()
    val names = mutableMapOf<String, String>()
    val seenUrls = mutableSetOf<String>()
    for (channel in channels) {
        val scope = channel.identityScope
        val countryScoped = scope.startsWith("country:")
        val nameKey = "$scope:${channel.name.lowercase(Locale.ROOT)}"
        val named = names[nameKey]?.let(output::get)
        val key = if (countryScoped && named != null && (channel.tvgId.isEmpty() || named.tvgId.isEmpty() || named.tvgId == channel.tvgId)) {
            requireNotNull(names[nameKey])
        } else {
            channel.directoryIdentity()
        }
        val existing = output[key]
        val added = channel.urls.filter { seenUrls.add(it) }
        if (added.isEmpty() && existing == null) continue
        if (existing == null) {
            val retained = added.take(32)
            output[key] = channel.copy(url = retained.first(), alternatives = retained.drop(1), origins = channel.origins.filter { it.url in retained })
            if (countryScoped) names.putIfAbsent(nameKey, key)
        } else {
            val urls = (existing.urls + added).distinct().take(32)
            output[key] = existing.copy(
                alternatives = urls.drop(1),
                logo = existing.logo ?: channel.logo,
                group = (existing.group.split(';') + channel.group.split(';')).map(String::trim).filter(String::isNotEmpty).distinct().joinToString("; ").take(128),
                tvgId = existing.tvgId.ifEmpty { channel.tvgId },
                origins = (existing.origins + channel.origins).filter { it.url in urls }.distinctBy { it.url }
            )
            if (countryScoped) names.putIfAbsent(nameKey, key)
        }
    }
    return output.values.toList()
}

/** Carry favorites across directory refreshes even when a broadcaster replaces its stream URL. */
internal fun TvLibrary.withPlaylist(playlist: TvPlaylist): TvLibrary {
    val old = playlists.firstOrNull {
        it.id == playlist.id || if (playlist.address == null) it.address == null && it.name == playlist.name else it.address == playlist.address
    }
    val updated = playlist.copy(id = if (playlist.id.startsWith("directory:")) playlist.id else old?.id ?: playlist.id)
    val next = playlists.filterNot { it.id == updated.id || it.id == old?.id } + updated
    val validUrls = next.flatMap { it.channels }.flatMap { it.urls }.toSet()
    val saved = old?.channels.orEmpty().filter { it.urls.any(favorites::contains) }.map { it.directoryIdentity() }.toSet()
    val retained = favorites.intersect(validUrls) + updated.channels.filter { it.directoryIdentity() in saved }.flatMap { it.urls }
    return copy(playlists = next, favorites = retained)
}
