/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediasession

import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.FutureTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSelectionTest {
    @Test
    fun activeSessionRoutesBrowserIdsAndKeepsLocalPlaybackOnTheEngine() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val checkPlayback = FutureTask<Unit> {
            val engine = ExoPlayer.Builder(instrumentation.targetContext).build()
            val requests = mutableListOf<String>()
            val browser = object : ForwardingPlayer(engine) {
                var requestedPlay = false

                override fun setPlayWhenReady(playWhenReady: Boolean) {
                    requestedPlay = playWhenReady
                }

                override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
                    requests.add(mediaItems[startIndex].mediaId)
                }
            }
            val session = MetadataSessionPlayer(engine, browser) { it }
            try {
                val local = MediaItem.fromUri("file:///queue.mp4")
                session.setMediaItem(local)
                assertEquals(local, engine.currentMediaItem)
                val first = MediaItem.Builder().setMediaId("history").build()
                val second = MediaItem.Builder().setMediaId("playlist").build()
                session.setMediaItem(first)
                session.setMediaItems(listOf(first, second), 1, C.TIME_UNSET)
                assertTrue(browser.requestedPlay)
                assertEquals(listOf("history", "playlist"), requests)
                assertEquals(local, engine.currentMediaItem)
                session.setMediaItems(emptyList())
                assertEquals(0, engine.mediaItemCount)
            } finally {
                session.close()
                engine.release()
            }
        }
        instrumentation.runOnMainSync(checkPlayback)
        checkPlayback.get()
    }
}
