/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.app.Application
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Detail
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Item
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Kind
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Media
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.MediaKind
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Operation
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Result

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PluginSandboxStreamSessionTest {
    private class Fixture {
        val item = Item(
            Kind.STREAM, "https://example.invalid/watch/one", "Title",
            "https://example.invalid/image", "Channel", StreamType.VIDEO_STREAM, 42, 12,
            membershipRequired = true, shortForm = false
        )
        val detail = Detail(
            "one", item, "<b>Description</b>", "https://media.example.invalid/live.m3u8", null, false,
            listOf(
                media(MediaKind.VIDEO_ONLY, "video"),
                media(MediaKind.AUDIO, "audio"),
                media(MediaKind.VIDEO, "combined"),
                media(MediaKind.VIDEO, "headers").copy(requiresHeaders = true),
                media(MediaKind.VIDEO, "denied").copy(url = "https://unapproved.invalid/video")
            ),
            tags = listOf("Science"),
            ageLimit = 18
        )
        var current = true
        var returned = detail
        var transportRequests = 0
        var sourceFactory = DataSource.Factory { mock(DataSource::class.java) }
        val session = PluginSandboxStreamSession(
            123,
            { current },
            { operation, value ->
                assertEquals(Operation.STREAM, operation)
                assertEquals(item.url, value)
                Result(listOf(item), detail = returned)
            },
            {
                transportRequests++
                PluginSandboxPlayback(sourceFactory) {
                    it.startsWith("https://media.example.invalid/")
                }
            }
        )

        private fun media(kind: MediaKind, id: String) = Media(
            kind,
            id,
            "https://media.example.invalid/$id",
            DeliveryMethod.PROGRESSIVE_HTTP,
            MediaFormat.MPEG_4,
            id,
            100,
            false
        )
    }

    @Test
    fun metadataNeverContainsUnbrokeredMediaOrImagesAndPreservesContentPolicy() {
        val fixture = Fixture()
        val prepared = fixture.session.open(fixture.item.url)
        val info = prepared.info
        assertEquals(123, info.serviceId)
        assertEquals(18, info.ageLimit)
        assertTrue(info.requiresMembership())
        assertEquals(listOf("Science"), info.tags)
        assertEquals(Description.PLAIN_TEXT, info.description.type)
        assertTrue(info.videoStreams.isEmpty() && info.audioStreams.isEmpty() && info.videoOnlyStreams.isEmpty())
        assertTrue(info.hlsUrl.isNullOrEmpty() && info.dashMpdUrl.isNullOrEmpty())
        assertTrue(info.thumbnailUrl.isNullOrEmpty())
        assertNull(info.relatedItems.single().thumbnailUrl)
        assertFalse(info.isSupportComments)
        assertFalse(info.isSupportBulletComments)
        assertTrue(prepared.hasHls)
        assertEquals(listOf(0, 1, 2, 4), prepared.choices.map { it.index })
        assertEquals(0, fixture.transportRequests)
    }

    @Test
    fun selectedSourcesUseGuardedTransportAndRetiredSessionsCannotResolveAgain() {
        val fixture = Fixture()
        val prepared = fixture.session.open(fixture.item.url)
        assertTrue(prepared.source(0, 1) is MergingMediaSource)
        assertTrue(prepared.source(2) is ProgressiveMediaSource)
        assertThrows(IllegalArgumentException::class.java) { prepared.source(3) }
        assertThrows(IllegalArgumentException::class.java) { prepared.source(2, 1) }
        assertThrows(IOException::class.java) { prepared.source(4) }
        fixture.current = false
        val requests = fixture.transportRequests
        assertThrows(IOException::class.java) { prepared.source(2) }
        assertThrows(IOException::class.java) { prepared.live(true) }
        assertEquals(requests, fixture.transportRequests)
    }

    @Test
    fun progressiveTransferUsesBrokerAndRejectsUnsupportedOrRetiredChoices() {
        val fixture = Fixture()
        fixture.returned = fixture.detail.copy(ageLimit = 0, item = fixture.item.copy(membershipRequired = false))
        fixture.sourceFactory = DataSource.Factory { ByteArrayDataSource(byteArrayOf(1, 2, 3)) }
        val prepared = fixture.session.open(fixture.item.url)
        val output = ByteArrayOutputStream()
        assertEquals(3L, prepared.copyProgressive(2, output, 3) { false })
        assertEquals(listOf<Byte>(1, 2, 3), output.toByteArray().toList())
        assertThrows(IOException::class.java) { prepared.copyProgressive(2, ByteArrayOutputStream(), 2) { false } }
        assertThrows(IllegalArgumentException::class.java) { prepared.copyProgressive(0, ByteArrayOutputStream(), 10) { false } }
        assertThrows(IllegalArgumentException::class.java) { prepared.copyProgressive(3, ByteArrayOutputStream(), 10) { false } }
        assertThrows(IOException::class.java) { prepared.copyProgressive(4, ByteArrayOutputStream(), 10) { false } }
        assertThrows(IOException::class.java) { prepared.copyProgressive(2, ByteArrayOutputStream(), 10) { true } }
        fixture.current = false
        assertThrows(IOException::class.java) { prepared.copyProgressive(2, ByteArrayOutputStream(), 10) { false } }
    }

    @Test
    fun restrictedMediaCannotBecomeADownload() {
        val fixture = Fixture()
        val prepared = fixture.session.open(fixture.item.url)
        assertThrows(IllegalArgumentException::class.java) {
            prepared.copyProgressive(2, ByteArrayOutputStream(), 10) { false }
        }
        assertEquals(0, fixture.transportRequests)
    }

    @Test
    fun unknownContentPolicyCannotBecomePublicMetadata() {
        val fixture = Fixture()
        fixture.returned = fixture.detail.copy(ageLimit = null)
        assertThrows(IllegalArgumentException::class.java) { fixture.session.open(fixture.item.url) }
        fixture.returned = fixture.detail.copy(item = fixture.item.copy(membershipRequired = null))
        assertThrows(IllegalArgumentException::class.java) { fixture.session.open(fixture.item.url) }
    }
}
