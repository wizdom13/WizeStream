/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import java.io.IOException
import java.io.InputStream
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.local.tv.M3uParser
import org.schabi.newpipe.local.tv.TvPlaylistLimitException
import org.schabi.newpipe.local.tv.TvPlaylistLoader
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor

internal enum class RadioPlaylistFormat(val extension: String, val mimeType: String) {
    M3U("m3u", "audio/x-mpegurl"),
    PLS("pls", "audio/x-scpls")
}

internal data class RadioPlaylistImport(val stations: List<RadioStation>, val skipped: Int)

/** Local station interchange only: playlist entries never trigger network requests. */
internal object RadioPlaylistFiles {
    const val MAX_BYTES = M3uParser.MAX_BYTES
    const val MAX_STATIONS = M3uParser.MAX_CHANNELS
    private val plsEntry = Regex("(file|title|length)([1-9][0-9]*)", RegexOption.IGNORE_CASE)

    fun read(input: InputStream): RadioPlaylistImport = parse(TvPlaylistLoader.read(input))

    fun parse(text: String): RadioPlaylistImport {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) throw TvPlaylistLimitException()
        val first = text.removePrefix("\uFEFF").lineSequence().map(String::trim)
            .firstOrNull { it.isNotEmpty() && !it.startsWith(';') && !it.startsWith('#') }
        return if (first.equals("[playlist]", ignoreCase = true)) parsePls(text) else parseM3u(text)
    }

    private fun parseM3u(text: String): RadioPlaylistImport {
        // HLS media/master manifests contain segments or variants, not saved stations.
        if (text.removePrefix("\uFEFF").lineSequence().any { it.trim().startsWith("#EXT-X-", ignoreCase = true) }) {
            throw IOException("Expected a station playlist")
        }
        val parsed = M3uParser.parse(text)
        return RadioPlaylistImport(
            parsed.channels.map {
                station(it.name, it.url).copy(details = it.group, logoUrl = it.logo)
            },
            parsed.skipped
        )
    }

    private fun parsePls(text: String): RadioPlaylistImport {
        data class Entry(var address: String? = null, var title: String = "")
        val entries = sortedMapOf<Int, Entry>()
        var inPlaylist = false
        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith(';') || line.startsWith('#')) continue
            if (line.startsWith('[')) {
                inPlaylist = line.equals("[playlist]", ignoreCase = true)
                continue
            }
            if (!inPlaylist || '=' !in line) continue
            val key = line.substringBefore('=').trim()
            val match = plsEntry.matchEntire(key) ?: continue
            val index = match.groupValues[2].toIntOrNull() ?: throw TvPlaylistLimitException()
            if (index > MAX_STATIONS || entries.size >= MAX_STATIONS && index !in entries) throw TvPlaylistLimitException()
            val entry = entries.getOrPut(index) { Entry() }
            val value = line.substringAfter('=').trim()
            when (match.groupValues[1].lowercase(Locale.ROOT)) {
                "file" -> if (entry.address == null) entry.address = value
                "title" -> if (entry.title.isEmpty()) entry.title = value.take(256)
            }
        }
        val stations = linkedMapOf<String, RadioStation>()
        var skipped = 0
        for (entry in entries.values) {
            val address = entry.address
            val url = address?.takeIf { it.length <= 8192 }?.let(::secureRadioUrl)?.takeIf { it.length <= 8192 }
            if (url == null) {
                skipped++
            } else {
                stations.putIfAbsent(url, station(entry.title, url))
            }
        }
        if (stations.isEmpty()) throw IOException("No supported stations")
        return RadioPlaylistImport(stations.values.toList(), skipped)
    }

    private fun station(name: String, url: String) = RadioStation(
        name = cleanTitle(name).ifEmpty { requireNotNull(url.toHttpUrlOrNull()).host },
        url = url,
        hls = isRadioHls(url),
        source = DirectStreamDescriptor.Source.CUSTOM
    )

    fun encode(stations: List<RadioStation>, format: RadioPlaylistFormat): ByteArray {
        if (stations.isEmpty()) throw IOException("No saved stations")
        if (stations.size > MAX_STATIONS) throw TvPlaylistLimitException()
        val output = StringBuilder(if (format == RadioPlaylistFormat.M3U) "#EXTM3U\n" else "[playlist]\n")
        var bytes = output.length
        stations.forEachIndexed { index, station ->
            val url = secureRadioUrl(station.url)?.takeIf { it.length <= 8192 } ?: throw IOException("Unsupported station URL")
            val name = cleanTitle(station.name).ifEmpty { requireNotNull(url.toHttpUrlOrNull()).host }
            val entry = when (format) {
                RadioPlaylistFormat.M3U -> "#EXTINF:-1,$name\n$url\n"
                RadioPlaylistFormat.PLS -> "File${index + 1}=$url\nTitle${index + 1}=$name\nLength${index + 1}=-1\n"
            }
            bytes += entry.toByteArray(Charsets.UTF_8).size
            if (bytes > MAX_BYTES) throw TvPlaylistLimitException()
            output.append(entry)
        }
        if (format == RadioPlaylistFormat.PLS) output.append("NumberOfEntries=${stations.size}\nVersion=2\n")
        return output.toString().toByteArray(Charsets.UTF_8).also {
            if (it.size > MAX_BYTES) throw TvPlaylistLimitException()
        }
    }

    private fun cleanTitle(value: String): String = value.map {
        if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it
    }.joinToString("").trim().take(256)
}
