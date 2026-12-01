/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import android.app.Application
import android.net.Uri
import android.widget.ImageView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.get.FinishedMission
import us.shandian.giga.get.MetadataOnlyFinishedMission

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DownloadedThumbnailSourceTest {
    @Test
    fun metadataOnlyAndMissingStorageRowsKeepArtworkWithoutResolvingALocalUri() {
        val context = RuntimeEnvironment.getApplication()
        val image = ImageView(context)
        val metadata = MetadataOnlyFinishedMission("synced", "https://example.com/video", "video.mp4", "video/mp4", 20, 1, 'v')
        val missing = FinishedMission().apply { kind = 'v' }
        listOf(metadata, missing).forEach { mission ->
            assertNull(VideoFrameThumbnails.downloadUri(mission))
            var fallbackCalls = 0
            VideoFrameThumbnails.loadDownload(image, mission) { fallbackCalls++ }
            assertEquals(1, fallbackCalls)
            assertNull(image.getTag(R.id.video_frame_thumbnail_request))
        }
    }

    @Test
    fun aFinishedLocalVideoProvidesItsResolvedUriButAudioDoesNot() {
        val context = RuntimeEnvironment.getApplication()
        val file = File.createTempFile("thumbnail-source", ".mp4", context.cacheDir)
        try {
            val mission = FinishedMission().apply {
                kind = 'v'
                storage = StoredFileHelper(context, null, Uri.fromFile(file), "test")
            }
            assertEquals(Uri.fromFile(file).toString(), VideoFrameThumbnails.downloadUri(mission))
            mission.kind = 'a'
            assertNull(VideoFrameThumbnails.downloadUri(mission))
        } finally {
            file.delete()
        }
    }
}
