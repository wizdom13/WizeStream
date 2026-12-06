package org.schabi.newpipe.local.tv

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class TvLibrary(val playlists: List<TvPlaylist> = emptyList(), val favorites: Set<String> = emptySet())

/** Private, profile-scoped cached playlists. File writes must run off the UI thread. */
internal class TvPlaylistStore(context: Context, private val profile: String) {
    private val context = context.applicationContext
    private val file = AtomicFile(
        File(context.filesDir, "live-tv/${MessageDigest.getInstance("SHA-256").digest(profile.toByteArray()).joinToString("") { "%02x".format(it) }}.json")
    )

    fun read(): TvLibrary = synchronized(lock) {
        if (!file.baseFile.exists()) return TvLibrary()
        return try {
            if (file.baseFile.length() > MAX_LIBRARY_BYTES) throw TvPlaylistLimitException()
            val data = file.openRead().use { it.readBytes() }
            if (data.size > MAX_LIBRARY_BYTES) throw TvPlaylistLimitException()
            val root = JSONObject(data.toString(Charsets.UTF_8))
            val sources = root.optJSONArray("playlists") ?: JSONArray()
            if (sources.length() > MAX_PLAYLISTS) throw TvPlaylistLimitException()
            var streamCount = 0
            val playlists = (0 until sources.length()).mapNotNull { index ->
                val source = sources.optJSONObject(index) ?: return@mapNotNull null
                val id = source.getString("id")
                val address = tvUrl(source.optString("address"))
                val limit = streamLimit(id, address)
                val rows = source.optJSONArray("channels") ?: JSONArray()
                if (rows.length() > limit || rows.length() > MAX_LIBRARY_STREAMS - streamCount) throw TvPlaylistLimitException()
                val channels = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.let(TvChannel::parse) }
                val playlist = TvPlaylist(id, source.getString("name"), address, channels, source.optLong("updatedAt"))
                if (playlist.streamCount > limit) throw TvPlaylistLimitException()
                streamCount += playlist.streamCount
                if (streamCount > MAX_LIBRARY_STREAMS) throw TvPlaylistLimitException()
                playlist
            }
            val favorites = root.optJSONArray("favorites") ?: JSONArray()
            if (favorites.length() > MAX_LIBRARY_STREAMS) throw TvPlaylistLimitException()
            TvLibrary(playlists, (0 until favorites.length()).mapNotNull { tvUrl(favorites.optString(it)) }.toSet())
        } catch (error: JSONException) {
            throw IOException("Invalid TV library", error)
        }
    }

    fun write(library: TvLibrary): Unit = synchronized(lock) {
        val data = encodeBackup(library)
        file.baseFile.parentFile?.mkdirs()
        val output = file.startWrite()
        try {
            output.write(data)
            file.finishWrite(output)
            updates.tryEmit(profile)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    /** Validate staged backups against the same limits as ordinary library writes. */
    internal fun encodeBackup(library: TvLibrary): ByteArray {
        if (library.playlists.size > MAX_PLAYLISTS || library.playlists.sumOf { it.streamCount } > MAX_LIBRARY_STREAMS ||
            library.favorites.size > MAX_LIBRARY_STREAMS || library.playlists.any { it.streamCount > streamLimit(it.id, it.address) }
        ) {
            throw TvPlaylistLimitException()
        }
        val data = JSONObject().put("playlists", JSONArray().apply { library.playlists.forEach { put(it.json()) } })
            .put("favorites", JSONArray(library.favorites.toList())).toString().toByteArray(Charsets.UTF_8)
        if (data.size > MAX_LIBRARY_BYTES) throw TvPlaylistLimitException()
        return data
    }

    fun update(transform: (TvLibrary) -> TvLibrary): TvLibrary = synchronized(lock) {
        val current = read()
        val next = transform(current)
        if (next != current) write(next)
        next
    }

    fun delete(): Unit = synchronized(lock) {
        file.delete()
        check(!file.baseFile.exists()) { "Unable to delete saved TV library" }
        updates.tryEmit(profile)
    }

    internal fun hasStoredLibrary(): Boolean = synchronized(lock) { file.baseFile.exists() }

    private fun streamLimit(id: String, address: String?): Int = if (TvDirectory.selection(context, id, address) != null) {
        TvPlaylistLimits.DIRECTORY.maxStreams
    } else {
        TvPlaylistLimits.IMPORT.maxStreams
    }

    companion object {
        private val lock = Any()
        private val updates = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val changes = updates.asSharedFlow()
        const val MAX_PLAYLISTS = 10
        const val MAX_LIBRARY_STREAMS = 30000

        // Worldwide currently serializes to about 4.8 MB. Leave room for growth and other areas,
        // while retaining independent byte, playlist and stream limits on reads and writes.
        const val MAX_LIBRARY_BYTES = 16 * 1024 * 1024
    }
}
