/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.radio

import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.flac.PictureFrame
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.ApicFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import java.util.Locale
import org.schabi.newpipe.local.radio.RadioTrackMetadata

/** Only explicit timed fields are used. An ICY title is not guessed to be an artist/title pair. */
internal object RadioNowPlayingParser {
    fun read(metadata: Metadata): RadioMetadataUpdate? {
        var result = RadioMetadataUpdate()
        var supplied = false
        for (index in 0 until metadata.length()) {
            when (val entry = metadata[index]) {
                is IcyInfo -> {
                    // Media3 uses null when StreamTitle is absent, and "" for an explicit clear.
                    if (entry.title != null) {
                        result = result.copy(hasTitle = true, title = clean(entry.title))
                        supplied = true
                    }
                }

                is TextInformationFrame -> when (entry.id) {
                    "TIT2", "TT2" -> {
                        result = result.copy(hasTitle = true, title = clean(entry.values.firstOrNull()))
                        supplied = true
                    }

                    "TPE1", "TP1" -> {
                        result = result.copy(hasArtist = true, artist = clean(entry.values.firstOrNull()))
                        supplied = true
                    }

                    "TALB", "TAL" -> {
                        result = result.copy(hasAlbum = true, album = clean(entry.values.firstOrNull()))
                        supplied = true
                    }
                }

                is VorbisComment -> when (entry.key.uppercase(Locale.ROOT)) {
                    "TITLE" -> {
                        result = result.copy(hasTitle = true, title = clean(entry.value))
                        supplied = true
                    }

                    "ARTIST" -> {
                        result = result.copy(hasArtist = true, artist = clean(entry.value))
                        supplied = true
                    }

                    "ALBUM" -> {
                        result = result.copy(hasAlbum = true, album = clean(entry.value))
                        supplied = true
                    }
                }

                is ApicFrame -> {
                    result = result.copy(hasArtwork = true, artwork = RadioArtwork.read(entry.pictureData, entry.mimeType))
                    supplied = true
                }

                is PictureFrame -> {
                    result = result.copy(hasArtwork = true, artwork = RadioArtwork.read(entry.pictureData, entry.mimeType))
                    supplied = true
                }
            }
        }
        return result.takeIf { supplied }
    }

    private fun clean(value: String?): String? = RadioTrackMetadata.clean(value)
}
