/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.postprocessing

import java.io.OutputStream
import org.schabi.newpipe.download.OfflineDownloadMetadata
import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Newly transcoded MP3s share the same explicit music metadata as the MP4 muxer. */
internal object Mp3DownloadTags {
    @JvmStatic
    fun write(output: OutputStream, info: StreamInfo?, snapshot: OfflineDownloadMetadata?) {
        val music = if (info != null) {
            ProviderMusicMetadata.forStream(info)
        } else {
            snapshot?.sourceMusicMetadata
        }
        Id3MetadataWriter.write(
            output,
            info?.name ?: snapshot?.title,
            music?.artist ?: info?.uploaderName ?: snapshot?.uploader,
            info?.url ?: snapshot?.source,
            music
        )
    }
}
