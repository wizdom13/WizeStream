// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.extractor.services.peertube

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.services.peertube.extractors.PeertubePlaylistInfoItemExtractor
import org.schabi.newpipe.extractor.services.peertube.extractors.PeertubeStreamInfoItemExtractor

class PeertubeImagesTest {
    private val base = "https://instance.example"

    @Test
    fun modernFramesWorkWithoutLegacyPathsAndStaySeparateFromAvatars() {
        val video = JsonParser.`object`().from(
            """
            {
              "thumbnailPath":null,"previewPath":null,
              "thumbnails":[
                {"width":1920,"height":1080,"fileUrl":"https://cdn.example/full.jpg"},
                {"width":850,"height":850,"fileUrl":"/square.jpg"},
                {"width":280,"height":157,"fileUrl":"//cdn.example/small.jpg"},
                {"width":850,"height":480,"fileUrl":"https://cdn.example/preview.jpg"}
              ],
              "account":{"avatars":[{"width":120,"fileUrl":"/actor.jpg"}]}
            }
            """.trimIndent()
        )
        val item = PeertubeStreamInfoItemExtractor(video, base)
        assertEquals("https://cdn.example/small.jpg", item.thumbnailUrl)
        assertEquals("https://cdn.example/small.jpg", PeertubePlaylistInfoItemExtractor(video, base).thumbnailUrl)
        assertEquals("https://cdn.example/preview.jpg", PeertubeImages.preview(video, base))
        assertEquals("$base/actor.jpg", item.uploaderAvatarUrl)
    }

    @Test
    fun malformedCandidatesFallBackToLegacyImages() {
        val item = JsonParser.`object`().from(
            """
            {
              "thumbnails":[null,{},{"fileUrl":"file:///private"},{"fileUrl":"https://bad host/image"}],
              "thumbnailPath":"/thumb.jpg","previewPath":"https://cdn.example/preview.jpg"
            }
            """.trimIndent()
        )
        assertEquals("$base/thumb.jpg", PeertubeImages.thumbnail(item, base))
        assertEquals("https://cdn.example/preview.jpg", PeertubeImages.preview(item, base))
        item.remove("previewPath")
        assertEquals("$base/thumb.jpg", PeertubeImages.preview(item, base))
        item.remove("thumbnailPath")
        assertEquals("", PeertubeImages.thumbnail(item, base))
    }
}
