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
            if (sources.length() > 10) throw TvPlaylistLimitException()
            val playlists = (0 until sources.length()).mapNotNull { index ->
                val source = sources.optJSONObject(index) ?: return@mapNotNull null
                val rows = source.optJSONArray("channels") ?: JSONArray()
                if (rows.length() > M3uParser.MAX_CHANNELS) throw TvPlaylistLimitException()
                val channels = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.let(TvChannel::parse) }
                TvPlaylist(source.getString("id"), source.getString("name"), source.optString("address").let { tvUrl(it) }, channels, source.optLong("updatedAt"))
            }
            if (playlists.sumOf { it.streamCount } > M3uParser.MAX_CHANNELS) throw TvPlaylistLimitException()
            val favorites = root.optJSONArray("favorites") ?: JSONArray()
            TvLibrary(playlists, (0 until favorites.length()).mapNotNull { tvUrl(favorites.optString(it)) }.toSet())
        } catch (error: JSONException) {
            throw IOException("Invalid TV library", error)
        }
    }

    fun write(library: TvLibrary): Unit = synchronized(lock) {
        if (library.playlists.size > 10 || library.playlists.sumOf { it.streamCount } > M3uParser.MAX_CHANNELS) throw TvPlaylistLimitException()
        val data = JSONObject().put("playlists", JSONArray().apply { library.playlists.forEach { put(it.json()) } })
            .put("favorites", JSONArray(library.favorites.toList())).toString().toByteArray(Charsets.UTF_8)
        if (data.size > MAX_LIBRARY_BYTES) throw TvPlaylistLimitException()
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

    fun update(transform: (TvLibrary) -> TvLibrary): TvLibrary = synchronized(lock) {
        val current = read()
        val next = transform(current)
        if (next != current) write(next)
        next
    }

    fun delete(): Unit = synchronized(lock) {
        file.delete()
        updates.tryEmit(profile)
    }

    companion object {
        private val lock = Any()
        private val updates = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val changes = updates.asSharedFlow()
        const val MAX_LIBRARY_BYTES = 8 * 1024 * 1024
    }
}
