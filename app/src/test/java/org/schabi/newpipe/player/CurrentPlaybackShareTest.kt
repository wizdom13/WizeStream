/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.common.Player as Media3Player
import androidx.media3.exoplayer.ExoPlayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.framework
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CurrentPlaybackShareTest {
    private val url = "https://youtu.be/example"
    private val service = ServiceList.YouTube.serviceId
    private val player = mock(Player::class.java)
    private val queue = mock(PlayQueue::class.java)
    private val item = mock(PlayQueueItem::class.java)
    private val engine = mock(ExoPlayer::class.java)
    private val tag = mock(MediaItemTag::class.java)

    @Before
    fun setup() {
        `when`(player.currentItem).thenReturn(item)
        `when`(player.playQueue).thenReturn(queue)
        `when`(player.getExoPlayer()).thenReturn(engine)
        `when`(player.currentMetadata).thenReturn(tag)
        `when`(queue.item).thenReturn(item)
        `when`(item.serviceId).thenReturn(service)
        `when`(item.url).thenReturn(url)
        `when`(tag.serviceId).thenReturn(service)
        `when`(tag.streamUrl).thenReturn(url)
        `when`(tag.streamType).thenReturn(StreamType.VIDEO_STREAM)
        `when`(engine.currentMediaItem).thenReturn(MediaItem.Builder().setUri(url).setTag(tag).build())
        `when`(engine.playbackState).thenReturn(Media3Player.STATE_READY)
        `when`(engine.contentPosition).thenReturn(42_999L)
    }

    @After
    fun cleanup() {
        framework().clearInlineMocks()
    }

    @Test
    fun matchingPlaybackUsesTheCurrentPositionAndCorrectUrlDelimiter() {
        assertEquals("$url?t=42", CurrentPlaybackShare.timestampedUrlForItem(player, item))
        `when`(engine.contentPosition).thenReturn(50_000L)
        assertEquals("$url?t=50", CurrentPlaybackShare.timestampedUrlForItem(player, item))
    }

    @Test
    fun staleMetadataQueueAndDifferentDetailsCannotShareAnotherItemsPosition() {
        assertNull(CurrentPlaybackShare.timestampedUrl(player, "https://youtu.be/other", service))
        `when`(queue.index).thenReturn(1)
        assertNull(CurrentPlaybackShare.timestampedUrlForItem(player, item))
        `when`(queue.index).thenReturn(0)
        `when`(player.currentMetadata).thenReturn(mock(MediaItemTag::class.java))
        assertNull(CurrentPlaybackShare.timestampedUrlForItem(player, item))
    }

    @Test
    fun retiredItemAndUnavailableOrLivePlaybackDoNotOfferATimestamp() {
        `when`(player.currentItem).thenReturn(mock(PlayQueueItem::class.java))
        assertNull(CurrentPlaybackShare.timestampedUrlForItem(player, item))
        `when`(player.currentItem).thenReturn(item)
        `when`(engine.isCurrentMediaItemLive).thenReturn(true)
        assertNull(CurrentPlaybackShare.timestampedUrlForItem(player, item))
        `when`(engine.isCurrentMediaItemLive).thenReturn(false)
        `when`(player.getExoPlayer()).thenReturn(null)
        assertNull(CurrentPlaybackShare.timestampedUrlForItem(player, item))
        assertNull(CurrentPlaybackShare.timestampedUrl(player, url, ServiceList.SoundCloud.serviceId))
    }
}
