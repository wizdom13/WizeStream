/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.radio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.util.Locale
import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** A bounded, immutable image supplied by the playing stream, never an artwork lookup URL. */
class RadioArtwork private constructor(private val encoded: ByteArray, val mimeType: String) {
    fun bytes(): ByteArray = encoded.copyOf()

    override fun equals(other: Any?): Boolean = other is RadioArtwork && mimeType == other.mimeType && encoded.contentEquals(other.encoded)

    override fun hashCode(): Int = 31 * mimeType.hashCode() + encoded.contentHashCode()

    companion object {
        const val MAX_BYTES = 256 * 1024

        internal fun read(data: ByteArray, suppliedMime: String): RadioArtwork? {
            if (data.isEmpty() || data.size > MAX_BYTES) return null
            val type = when {
                data.size >= 8 && data.copyOfRange(0, 8).contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)) -> "image/png"
                data.size >= 3 && data[0] == 0xff.toByte() && data[1] == 0xd8.toByte() && data[2] == 0xff.toByte() -> "image/jpeg"
                data.size >= 12 && String(data, 0, 4, Charsets.US_ASCII) == "RIFF" && String(data, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
                else -> return null
            }
            val declared = suppliedMime.lowercase(Locale.ROOT).trim().let { if (it == "image/jpg") "image/jpeg" else it }
            if (declared.isNotEmpty() && declared != type) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            if (bounds.outWidth !in 1..2048 || bounds.outHeight !in 1..2048 || bounds.outMimeType != type) return null
            // Timed metadata arrives on the app thread. Decode at most 512 x 512 pixels
            // (1 MiB ARGB), and retain at most MAX_BYTES of a normalized, decodable PNG.
            var sampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) > 512 * sampleSize) sampleSize *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
            }
            val bitmap = try {
                BitmapFactory.decodeByteArray(data, 0, data.size, options)
            } catch (_: IllegalArgumentException) {
                null
            } ?: return null
            return try {
                if (bitmap.width !in 1..512 || bitmap.height !in 1..512) return null
                val normalized = ByteArrayOutputStream().use { output ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) return null
                    if (output.size() > MAX_BYTES) return null
                    output.toByteArray()
                }
                RadioArtwork(normalized, "image/png")
            } finally {
                bitmap.recycle()
            }
        }
    }
}

data class RadioTrack(val title: String, val artist: String? = null, val album: String? = null, val artwork: RadioArtwork? = null) {
    val searchText: String get() = listOfNotNull(artist, title).distinct().joinToString(" - ")
}

/** Station identity remains separate from a transient song; none of this is persisted. */
data class RadioNowPlaying(val station: PlayQueueItem, val track: RadioTrack?)

internal data class RadioMetadataUpdate(
    val hasTitle: Boolean = false,
    val title: String? = null,
    val hasArtist: Boolean = false,
    val artist: String? = null,
    val hasAlbum: Boolean = false,
    val album: String? = null,
    val hasArtwork: Boolean = false,
    val artwork: RadioArtwork? = null
) {
    fun apply(previous: RadioTrack?): RadioTrack? {
        if (hasTitle && title == null) return null
        val name = if (hasTitle) title else previous?.title
        if (name == null) return null
        val sameTrack = previous?.takeIf { it.title == name }
        return RadioTrack(
            name,
            if (hasArtist) artist else sameTrack?.artist,
            if (hasAlbum) album else sameTrack?.album,
            if (hasArtwork) artwork else sameTrack?.artwork
        )
    }
}

/** Rejects metadata from an earlier station occurrence, source reload, or profile. */
internal class RadioNowPlayingState {
    private var item: PlayQueueItem? = null
    private var profile: String? = null
    private var source: String? = null
    var value: RadioNowPlaying? = null
        private set

    fun owns(selected: PlayQueueItem, profileId: String, sourceId: String?): Boolean = selected === item && profileId == profile && sourceId == source

    fun bind(selected: PlayQueueItem?, profileId: String, sourceId: String?): Boolean {
        val station = selected?.takeIf { it.isRadio }
        if (station === item && profile == profileId && source == sourceId) return false
        item = station
        profile = profileId
        source = sourceId
        val next = station?.let { RadioNowPlaying(it, null) }
        val changed = value != next
        value = next
        return changed
    }

    fun accept(station: PlayQueueItem, profileId: String, sourceId: String, update: RadioMetadataUpdate): Boolean {
        if (station !== item || profileId != profile || sourceId != source) return false
        val next = RadioNowPlaying(station, update.apply(value?.track))
        if (next == value) return false
        value = next
        return true
    }

    fun clearTrack(): Boolean {
        val current = value ?: return false
        if (current.track == null) return false
        value = current.copy(track = null)
        return true
    }
}
