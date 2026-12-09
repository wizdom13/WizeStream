/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings.export

import android.content.Context
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.schabi.newpipe.local.radio.RadioArtworkFiles
import org.schabi.newpipe.local.radio.RadioArtworkNormalizer
import org.schabi.newpipe.local.radio.RadioPlaylistFiles
import org.schabi.newpipe.local.radio.RadioStation
import org.schabi.newpipe.local.radio.RadioStationStore
import org.schabi.newpipe.local.radio.canEditSavedMetadata
import org.schabi.newpipe.local.radio.secureRadioUrl
import org.schabi.newpipe.local.tv.TvChannel
import org.schabi.newpipe.local.tv.TvLibrary
import org.schabi.newpipe.local.tv.TvPlaylist
import org.schabi.newpipe.local.tv.TvPlaylistStore
import org.schabi.newpipe.local.tv.tvUrl
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.streams.io.SharpInputStream
import org.schabi.newpipe.streams.io.StoredFileHelper

/** Explicit metadata payloads; never copies arbitrary private files or credential stores. */
object RadioTvLibraryBackup {
    private const val VERSION = 1
    private const val MAX_LIBRARY_BYTES = 16 * 1024 * 1024
    private const val MAX_ARTWORK_RECORD_BYTES = 512 * 1024
    internal data class Limits(val recordBytes: Int = MAX_LIBRARY_BYTES + 512, val totalBytes: Long = 256L * 1024 * 1024, val profiles: Int = 256)

    internal enum class Kind(val entry: String) {
        RADIO(BackupFileLocator.FILE_NAME_RADIO_LIBRARIES),
        TV(BackupFileLocator.FILE_NAME_TV_LIBRARIES)
    }

    internal data class Row(val kind: Kind, val profile: String) {
        val filename: String get() = "${kind.name}-$profile.json"
    }

    /** Include empty libraries too, so restoring a new backup replaces their previous contents. */
    @JvmStatic
    fun export(context: Context, archive: ZipOutputStream) {
        val profiles = ProfileManager.getProfiles(context).map { it.id }
        val limits = Limits()
        if (profiles.size > limits.profiles) throw IOException("Too many radio/TV profiles to back up")
        var total = 0L
        fun writeRecord(json: JSONObject, limit: Int) {
            val record = json.toString().toByteArray(Charsets.UTF_8)
            total += record.size + 1L
            if (record.size > limit || total > limits.totalBytes) throw IOException("Radio/TV backup exceeds its size limit")
            archive.write(record)
            archive.write('\n'.code)
        }
        Kind.entries.forEach { kind ->
            archive.putNextEntry(ZipEntry(kind.entry))
            try {
                profiles.forEach { profile ->
                    val payload = current(context, Row(kind, profile))
                    val json = JSONObject().put("version", VERSION).put("profileId", profile)
                        .put("library", if (kind == Kind.RADIO) JSONArray(payload.toString(Charsets.UTF_8)) else JSONObject(payload.toString(Charsets.UTF_8)))
                    writeRecord(json, limits.recordBytes)
                }
            } finally {
                archive.closeEntry()
            }
        }
        // Separate bounded records avoid allocating a profile-sized base64 image array.
        archive.putNextEntry(ZipEntry(BackupFileLocator.FILE_NAME_RADIO_ARTWORK))
        try {
            profiles.forEach { profile ->
                fun record() = JSONObject().put("version", VERSION).put("profileId", profile)
                // An explicit empty profile replaces existing artwork; a missing entry in an old
                // backup leaves artwork unchanged.
                writeRecord(record(), MAX_ARTWORK_RECORD_BYTES)
                val files = RadioArtworkFiles(context, profile)
                decodeRadio(JSONArray(current(context, Row(Kind.RADIO, profile)).toString(Charsets.UTF_8)))
                    .filter { it.canEditSavedMetadata }.distinctBy { it.url }.forEach stationLoop@{ station ->
                        val bytes = files.read(station.url) ?: return@stationLoop
                        writeRecord(
                            record().put("stationUrl", station.url).put("png", Base64.encodeToString(bytes, Base64.NO_WRAP)),
                            MAX_ARTWORK_RECORD_BYTES
                        )
                    }
            }
        } finally {
            archive.closeEntry()
        }
    }

    @JvmStatic
    fun stage(context: Context, backup: StoredFileHelper): RestorePlan = stage(context, backup, Limits())

    /** Validate each bounded profile record before replacing the main database or preferences. */
    internal fun stage(context: Context, backup: StoredFileHelper, limits: Limits): RestorePlan {
        val application = context.applicationContext
        val directory = File.createTempFile("radio-tv-import-", ".staging", application.cacheDir)
        if (!directory.delete() || !directory.mkdir()) throw IOException("Could not stage radio/TV backup")
        val rows = linkedSetOf<Row>()
        val found = hashSetOf<Kind>()
        val artworkProfiles = linkedSetOf<String>()
        var foundArtwork = false
        var total = 0L
        try {
            ZipInputStream(SharpInputStream(backup.stream).buffered()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    if (entry.name == BackupFileLocator.FILE_NAME_RADIO_ARTWORK) {
                        if (entry.isDirectory || foundArtwork) throw IOException("Duplicate or invalid radio artwork backup entry")
                        foundArtwork = true
                        readRecords(input, minOf(limits.recordBytes, MAX_ARTWORK_RECORD_BYTES)) { bytes ->
                            total += bytes.size + 1L
                            if (total > limits.totalBytes) throw IOException("Radio/TV backup exceeds its size limit")
                            stageArtwork(directory, artworkProfiles, bytes, limits.profiles)
                        }
                        continue
                    }
                    val kind = Kind.entries.firstOrNull { it.entry == entry.name } ?: continue
                    if (entry.isDirectory || !found.add(kind)) throw IOException("Duplicate or invalid radio/TV backup entry")
                    readRecords(input, limits.recordBytes) { bytes ->
                        total += bytes.size + 1L
                        if (total > limits.totalBytes) throw IOException("Radio/TV backup exceeds its size limit")
                        val (row, payload) = decodeRecord(application, kind, bytes)
                        if (!rows.add(row)) throw IOException("Duplicate radio/TV profile in backup")
                        if (rows.count { it.kind == kind } > limits.profiles) throw IOException("Too many radio/TV profiles in backup")
                        File(directory, row.filename).writeBytes(payload)
                    }
                }
            }
            artworkProfiles.forEach { profile ->
                val row = Row(Kind.RADIO, profile)
                if (row !in rows) throw IOException("Radio artwork has no saved library in backup")
                val stations = decodeRadio(JSONArray(File(directory, row.filename).readText(Charsets.UTF_8)))
                RadioArtworkFiles(File(directory, "incoming-artwork"), profile)
                    .requireOnlyFor(stations.filter { it.canEditSavedMetadata }.map { it.url })
            }
            // Absent optional entries in old ZIPs leave existing radio/TV data unchanged.
            return RestorePlan(application, directory, rows.toList(), artworkProfiles.toList())
        } catch (error: Throwable) {
            directory.deleteRecursively()
            throw error
        }
    }

    private fun stageArtwork(directory: File, profiles: MutableSet<String>, bytes: ByteArray, maxProfiles: Int) {
        try {
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            if (json.getInt("version") != VERSION) throw IOException("Unsupported radio artwork backup version")
            val profile = json.getString("profileId")
            if (!ProfileManager.isCanonicalProfileId(profile)) throw IOException("Invalid radio artwork profile")
            if (!json.has("stationUrl")) {
                if (json.has("png") || !profiles.add(profile) || profiles.size > maxProfiles) throw IOException("Invalid radio artwork profile marker")
                return
            }
            if (profile !in profiles) throw IOException("Missing radio artwork profile marker")
            val url = secureRadioUrl(json.getString("stationUrl")) ?: throw IOException("Invalid radio artwork station")
            val encoded = json.getString("png")
            if (encoded.length > (RadioArtworkNormalizer.MAX_OUTPUT_BYTES + 2) / 3 * 4) throw IOException("Radio artwork is too large")
            val png = Base64.decode(encoded, Base64.NO_WRAP)
            if (png.size !in 8..RadioArtworkNormalizer.MAX_OUTPUT_BYTES ||
                !png.copyOfRange(0, 8).contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
            ) {
                throw IOException("Invalid radio artwork PNG")
            }
            val files = RadioArtworkFiles(File(directory, "incoming-artwork"), profile)
            if (files.existingFile(url) != null) throw IOException("Duplicate saved radio artwork")
            // Normalize and enforce the same per-file and per-profile quotas as normal saves.
            png.inputStream().use { files.replace(url, it) }
        } catch (error: JSONException) {
            throw IOException("Invalid radio artwork backup record", error)
        } catch (error: IllegalArgumentException) {
            throw IOException("Invalid radio artwork backup record", error)
        }
    }

    class RestorePlan internal constructor(
        private val context: Context,
        private val directory: File,
        private val rows: List<Row>,
        private val artworkProfiles: List<String>
    ) : AutoCloseable {
        private enum class State { STAGED, APPLIED, COMMITTED, ROLLED_BACK }
        private var state = State.STAGED
        private val applied = mutableListOf<Row>()
        private val appliedArtwork = mutableListOf<String>()

        fun apply() {
            check(state == State.STAGED) { "Radio/TV backup is no longer staged" }
            val profiles = ProfileManager.getProfiles(context).mapTo(hashSetOf()) { it.id }
            state = State.APPLIED
            rows.filter { it.profile in profiles }.forEach { row ->
                val exists = when (row.kind) {
                    Kind.RADIO -> RadioStationStore(context, row.profile).hasStoredLibrary()
                    Kind.TV -> TvPlaylistStore(context, row.profile).hasStoredLibrary()
                }
                if (exists) File(directory, row.filename + ".previous").writeBytes(current(context, row))
                // A failed SharedPreferences commit can already have changed memory.
                applied.add(row)
                install(context, row, File(directory, row.filename).readBytes())
            }
            artworkProfiles.filter { it in profiles }.forEach { profile ->
                val live = RadioArtworkFiles(context, profile)
                live.moveTo(RadioArtworkFiles(File(directory, "previous-artwork"), profile))
                appliedArtwork.add(profile)
                RadioArtworkFiles(File(directory, "incoming-artwork"), profile).moveTo(live)
            }
        }

        /** Commit only after the enclosing database/preferences import has succeeded. */
        fun commit() {
            check(state == State.APPLIED) { "Radio/TV backup is not applied" }
            state = State.COMMITTED
            directory.deleteRecursively()
        }

        fun rollback() {
            if (state != State.APPLIED) return
            var failure: Exception? = null
            appliedArtwork.asReversed().toList().forEach { profile ->
                try {
                    val live = RadioArtworkFiles(context, profile)
                    live.delete()
                    RadioArtworkFiles(File(directory, "previous-artwork"), profile).moveTo(live)
                    appliedArtwork.remove(profile)
                } catch (error: Exception) {
                    if (failure == null) failure = error else failure!!.addSuppressed(error)
                }
            }
            applied.asReversed().forEach { row ->
                try {
                    val previous = File(directory, row.filename + ".previous")
                    install(context, row, previous.takeIf(File::isFile)?.readBytes())
                } catch (error: Exception) {
                    if (failure == null) failure = error else failure!!.addSuppressed(error)
                }
            }
            failure?.let { throw it }
            state = State.ROLLED_BACK
            directory.deleteRecursively()
        }

        override fun close() {
            if (state == State.APPLIED) rollback()
            if (state == State.STAGED) state = State.ROLLED_BACK
            // Retain rollback data if rollback itself throws, rather than deleting the only copy.
            directory.deleteRecursively()
        }
    }

    private fun current(context: Context, row: Row): ByteArray = when (row.kind) {
        Kind.RADIO -> {
            val raw = RadioStationStore(context, row.profile).backupJson() ?: "[]"
            if (raw.length > MAX_LIBRARY_BYTES || raw.toByteArray(Charsets.UTF_8).size > MAX_LIBRARY_BYTES) throw IOException("Radio library exceeds backup size limit")
            encodeRadio(decodeRadio(JSONArray(raw)))
        }

        Kind.TV -> TvPlaylistStore(context, row.profile).let { it.encodeBackup(it.read()) }
    }

    private fun install(context: Context, row: Row, bytes: ByteArray?) {
        when (row.kind) {
            Kind.RADIO -> RadioStationStore(context, row.profile).replaceFromBackup(bytes?.let { decodeRadio(JSONArray(it.toString(Charsets.UTF_8))) })

            Kind.TV -> TvPlaylistStore(context, row.profile).let { store ->
                if (bytes == null) store.delete() else store.write(decodeTv(JSONObject(bytes.toString(Charsets.UTF_8))))
            }
        }
    }

    private fun decodeRecord(context: Context, kind: Kind, bytes: ByteArray): Pair<Row, ByteArray> = try {
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        if (json.getInt("version") != VERSION) throw IOException("Unsupported radio/TV backup version")
        val profile = json.getString("profileId")
        if (!ProfileManager.isCanonicalProfileId(profile)) throw IOException("Invalid radio/TV profile")
        val payload = when (kind) {
            Kind.RADIO -> encodeRadio(decodeRadio(json.getJSONArray("library")))
            Kind.TV -> TvPlaylistStore(context, profile).encodeBackup(decodeTv(json.getJSONObject("library")))
        }
        Row(kind, profile) to payload
    } catch (error: JSONException) {
        throw IOException("Invalid radio/TV backup record", error)
    }

    private fun encodeRadio(stations: List<RadioStation>): ByteArray {
        if (stations.size > RadioPlaylistFiles.MAX_STATIONS) throw IOException("Too many saved radio stations")
        return JSONArray().apply { stations.forEach { put(it.json()) } }.toString().toByteArray(Charsets.UTF_8).also {
            if (it.size > MAX_LIBRARY_BYTES) throw IOException("Radio library exceeds backup size limit")
        }
    }

    private fun decodeRadio(json: JSONArray): List<RadioStation> {
        if (json.length() > RadioPlaylistFiles.MAX_STATIONS) throw IOException("Too many saved radio stations")
        return List(json.length()) { index ->
            val station = json.getJSONObject(index)
            optionalUrl(station, "logoUrl", ::secureRadioUrl)
            optionalUrl(station, "websiteUrl", ::secureRadioUrl)
            RadioStation.fromJson(station) ?: throw IOException("Invalid saved radio station")
        }
    }

    private fun decodeTv(json: JSONObject): TvLibrary {
        val playlists = json.getJSONArray("playlists")
        val favorites = json.getJSONArray("favorites")
        if (playlists.length() > TvPlaylistStore.MAX_PLAYLISTS || favorites.length() > TvPlaylistStore.MAX_LIBRARY_STREAMS) throw IOException("TV library exceeds backup limits")
        var channels = 0
        val sources = List(playlists.length()) { index ->
            val source = playlists.getJSONObject(index)
            val rows = source.getJSONArray("channels")
            if (rows.length() > TvPlaylistStore.MAX_LIBRARY_STREAMS - channels) throw IOException("Too many TV channels")
            channels += rows.length()
            val address = optionalUrl(source, "address", { tvUrl(it) })
            TvPlaylist(
                source.getString("id"),
                source.getString("name"),
                address,
                List(rows.length()) { channelIndex ->
                    val channel = rows.getJSONObject(channelIndex)
                    optionalUrl(channel, "logo", { tvUrl(it) })
                    val alternatives = optionalArray(channel, "alternatives")
                    if (alternatives.length() > 31) throw IOException("Too many TV stream alternatives")
                    for (alternative in 0 until alternatives.length()) {
                        if (tvUrl(alternatives.getString(alternative)) == null) throw IOException("Invalid TV stream alternative")
                    }
                    val origins = optionalArray(channel, "origins")
                    if (origins.length() > 32) throw IOException("Too many TV stream origins")
                    for (originIndex in 0 until origins.length()) {
                        val origin = origins.getJSONObject(originIndex)
                        if (tvUrl(origin.getString("url")) == null) throw IOException("Invalid TV stream origin")
                        optionalUrl(origin, "sourceUrl", { tvUrl(it) })
                    }
                    TvChannel.parse(channel) ?: throw IOException("Invalid TV channel")
                },
                source.getLong("updatedAt")
            )
        }
        val favoriteUrls = List(favorites.length()) { index ->
            tvUrl(favorites.getString(index)) ?: throw IOException("Invalid TV favorite")
        }.toSet()
        return TvLibrary(sources, favoriteUrls)
    }

    private fun optionalUrl(json: JSONObject, field: String, parse: (String) -> String?): String? {
        if (!json.has(field) || json.isNull(field)) return null
        val value = json.getString(field)
        if (value.isEmpty()) return null
        return parse(value) ?: throw IOException("Invalid radio/TV metadata URL")
    }

    private fun optionalArray(json: JSONObject, field: String): JSONArray = if (!json.has(field) || json.isNull(field)) JSONArray() else json.getJSONArray(field)

    /** Avoid an unbounded readLine allocation on compressed or malformed input. */
    private fun readRecords(input: InputStream, limit: Int, consume: (ByteArray) -> Unit) {
        val buffer = ByteArray(8192)
        val record = ByteArrayOutputStream()
        fun append(offset: Int, length: Int) {
            if (length > limit - record.size()) throw IOException("Radio/TV backup record is too large")
            record.write(buffer, offset, length)
        }
        while (true) {
            val size = input.read(buffer)
            if (size < 0) break
            var start = 0
            for (index in 0 until size) {
                if (buffer[index] == '\n'.code.toByte()) {
                    append(start, index - start)
                    consume(record.toByteArray())
                    record.reset()
                    start = index + 1
                }
            }
            append(start, size - start)
        }
        if (record.size() > 0) consume(record.toByteArray())
    }
}
