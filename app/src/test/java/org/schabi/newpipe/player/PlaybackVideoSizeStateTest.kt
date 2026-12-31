/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.player

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.VideoSize
import java.util.Optional
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.mediasource.LoadedMediaSource
import org.schabi.newpipe.player.playqueue.PlayQueueItem

class PlaybackVideoSizeStateTest {
    private val state = PlaybackVideoSizeState()
    private val portrait = VideoSize(720, 1280)
    private val landscape = VideoSize(1280, 720)

    @Test
    fun firstFrameRecoversEarlyLandscapeGeometryAndRejectsThePreviousPortraitItem() {
        val item = queueItem(0, "landscape")
        val media = mediaItem(0, "landscape")
        state.onVideoSizeChanged(mediaItem(0, "portrait"), portrait)
        assertNull(state.firstFrameSize(mediaItem(0, "portrait"), item, portrait))
        assertNull(state.firstFrameSize(media, item, VideoSize.UNKNOWN))
        state.onVideoSizeChanged(null, landscape)
        assertSame(landscape, state.firstFrameSize(media, item, landscape))
        state.onVideoSizeChanged(media, landscape)
        assertSame(landscape, state.firstFrameSize(media, item, VideoSize.UNKNOWN))
    }

    @Test
    fun dimensionsArrivingBeforeQueueSynchronizationCanBeRestoredForTheirOwnItem() {
        val media = mediaItem(0, "portrait")
        state.onVideoSizeChanged(media, portrait)

        assertNull(state.forCurrentItem(media, null))
        assertSame(portrait, state.forCurrentItem(media, queueItem(0, "portrait")))
        assertNull(state.forCurrentItem(media, queueItem(0, "another")))
        assertNull(state.forCurrentItem(media, queueItem(1, "portrait")))
    }

    @Test
    fun replacingMetadataForTheSameStreamKeepsItsDecodedSize() {
        state.onVideoSizeChanged(mediaItem(0, "portrait"), portrait)

        val refreshed = mediaItem(0, "portrait")
        state.onMediaItemChanged(refreshed)

        assertSame(portrait, state.forCurrentItem(refreshed, queueItem(0, "portrait")))
    }

    @Test
    fun changingStreamsDropsOldDimensionsUntilTheNextValidSizeCallback() {
        val first = mediaItem(0, "portrait")
        val next = mediaItem(0, "landscape")
        state.onVideoSizeChanged(first, portrait)

        // Reading the new active item must itself reject a stale cache, even before onEvents.
        assertNull(state.forCurrentItem(next, queueItem(0, "landscape")))
        state.onVideoSizeChanged(next, VideoSize.UNKNOWN)
        assertNull(state.forCurrentItem(next, queueItem(0, "landscape")))
        state.onVideoSizeChanged(next, landscape)
        assertSame(landscape, state.forCurrentItem(next, queueItem(0, "landscape")))

        // This is a single-current-item cache, not retained geometry for previously played URLs.
        assertNull(state.forCurrentItem(first, queueItem(0, "portrait")))
    }

    @Test
    fun screenOffUnknownSizePreservesOnlyTheCurrentStreamsDimensions() {
        val media = mediaItem(0, "portrait")
        state.onVideoSizeChanged(media, portrait)
        state.onVideoSizeChanged(media, VideoSize.UNKNOWN)

        assertSame(portrait, state.forCurrentItem(media, queueItem(0, "portrait")))

        val anotherService = mediaItem(1, "portrait")
        state.onVideoSizeChanged(anotherService, VideoSize.UNKNOWN)
        assertNull(state.forCurrentItem(anotherService, queueItem(1, "portrait")))
    }

    @Test
    fun canonicalMetadataUsesTheLoadedSourcesAuthoritativeQueueOwner() {
        val item = queueItem(0, "original")
        val source = mock(LoadedMediaSource::class.java)
        given(source.stream).willReturn(item)
        val tag = mock(MediaItemTag::class.java)
        given(tag.serviceId).willReturn(0)
        given(tag.streamUrl).willReturn("canonical")
        given(tag.getMaybeExtras(Any::class.java)).willReturn(Optional.of(source as Any))
        val media = MediaItem.Builder().setUri(mock(Uri::class.java)).setTag(tag).build()
        state.onVideoSizeChanged(media, portrait)

        assertSame(portrait, state.forCurrentItem(media, item, "0:canonical"))
        assertSame(portrait, state.forCurrentItem(media, item, "0:original"))
        assertNull(state.forCurrentItem(media, item, "0:unrelated"))
        assertNull(state.forCurrentItem(media, queueItem(0, "another"), "0:canonical"))
    }

    @Test
    fun releasingTheEngineOrLosingTaggedMetadataClearsKnownDimensions() {
        val media = mediaItem(0, "portrait")
        val item = queueItem(0, "portrait")
        state.onVideoSizeChanged(media, portrait)
        state.clear()
        assertNull(state.forCurrentItem(media, item))

        state.onVideoSizeChanged(media, portrait)
        state.onMediaItemChanged(null)
        assertNull(state.forCurrentItem(media, item))

        state.onVideoSizeChanged(MediaItem.EMPTY, portrait)
        assertNull(state.forCurrentItem(MediaItem.EMPTY, item))
    }

    private fun mediaItem(serviceId: Int, url: String): MediaItem {
        val tag = mock(MediaItemTag::class.java)
        `when`(tag.serviceId).thenReturn(serviceId)
        `when`(tag.streamUrl).thenReturn(url)
        return MediaItem.Builder().setUri(mock(Uri::class.java)).setTag(tag).build()
    }

    private fun queueItem(serviceId: Int, url: String): PlayQueueItem = mock(PlayQueueItem::class.java).also {
        `when`(it.serviceId).thenReturn(serviceId)
        `when`(it.url).thenReturn(url)
    }
}
