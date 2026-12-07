/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

class QueueMediaSourcePreparationTest {
    @Test
    fun explicitResumeUsesSelectedWindowBeforePreparingAndRemainsAvailableToSynchronizer() {
        val engine = mock(ExoPlayer::class.java)
        val source = mock(MediaSource::class.java)
        val queue = queue(1)
        queue.setRecovery(1, 87_654L)
        prepareQueueMediaSource(engine, source, queue)
        inOrder(engine).apply {
            verify(engine).setMediaSources(listOf(source), 1, 87_654L)
            verify(engine).prepare()
            verifyNoMoreInteractions()
        }
        assertEquals(87_654L, queue.item!!.recoveryPosition)
    }

    @Test
    fun absentResumeRetainsExistingMediaSourcePositionPolicy() {
        val engine = mock(ExoPlayer::class.java)
        val source = mock(MediaSource::class.java)
        prepareQueueMediaSource(engine, source, queue(0))
        inOrder(engine).apply {
            verify(engine).setMediaSource(source, false)
            verify(engine).prepare()
            verifyNoMoreInteractions()
        }
    }

    private fun queue(index: Int) = LocalMediaPlayQueue(
        (1..2).map { PlayQueueItem.localMedia("Track $it", "content://media/$it", 300, null, null, null, "audio/mpeg", it.toLong(), false, null) },
        index
    )
}
