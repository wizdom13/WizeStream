/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.app.Application
import android.net.Uri
import android.view.View
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.PopupMenu
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.preference.PreferenceManager
import java.util.Optional
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.ui.DirectMediaPresentation
import org.schabi.newpipe.player.ui.LiveQualityMenu

/** Parses local manifests and runs Media3's real selector; no extractor or network is involved. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DirectLiveQualityTest {
    @Test
    fun directHlsAndDashSupportManualAndAdaptiveSelectionWithoutStreamInfo() {
        for (formats in listOf(hlsFormats(), dashFormats())) {
            Fixture(formats).use { fixture ->
                fixture.load()
                val controller = fixture.controller
                assertTrue(fixture.player.currentStreamInfo.isEmpty)
                assertTrue(controller.isLivePlayback)
                assertTrue(controller.hasSelectableOptions())
                assertEquals(listOf(1080, 720, 480), controller.options.map { it.height })
                assertEquals(3, fixture.selectTracks()!!.length())

                assertEquals("720p · H264", controller.select(2))
                val manual = fixture.selectTracks()!!
                assertEquals(1, manual.length())
                assertEquals(720, manual.selectedFormat.height)

                fixture.renderedFormat = formats.first { it.height == 480 }
                controller.select(0)
                assertTrue(controller.isAutoSelected)
                assertEquals(3, fixture.selectTracks()!!.length())
                assertTrue(fixture.selector.parameters.overrides.isEmpty())
                assertEquals("${fixture.context.getString(R.string.auto)} · 480p · H264", controller.currentLabel)
            }
        }
    }

    @Test
    fun supportedManifestOptionsExcludeUnsupportedAndUnknownSizesAndDeduplicateVariants() {
        val formats = hlsFormats().toMutableList()
        val better720 = formats.first { it.height == 720 }.buildUpon().setId("720-better").setAverageBitrate(3_000_000).build()
        formats.add(better720)
        formats.add(Format.Builder().setId("unknown-size").setSampleMimeType(MimeTypes.VIDEO_H264).setCodecs("avc1.64001f").build())
        Fixture(formats, unsupportedHeight = 1080).use { fixture ->
            fixture.load()
            assertEquals(listOf(720, 480), fixture.controller.options.map { it.height })
            fixture.controller.select(1)
            val selected = fixture.selectTracks()!!
            assertEquals(1, selected.length())
            assertEquals(better720, selected.selectedFormat)
            val parameters = fixture.selector.parameters
            assertNull(fixture.controller.select(-1))
            assertNull(fixture.controller.select(20))
            assertEquals(parameters, fixture.selector.parameters)
        }
    }

    @Test
    fun manualQualityRebindsAfterManifestRefreshAndMissingRepresentationFallsBackToAuto() {
        Fixture(hlsFormats()).use { fixture ->
            fixture.load()
            fixture.controller.select(2)
            assertEquals(720, fixture.selectTracks()!!.selectedFormat.height)

            fixture.replaceGroup("refreshed", hlsFormats())
            fixture.controller.onTracksChanged(fixture.tracks)
            assertEquals(720, fixture.selectTracks()!!.selectedFormat.height)
            assertEquals(fixture.group, fixture.selector.parameters.overrides.keys.single())
            // A new tag for the same station (for example returning from popup) keeps the choice.
            fixture.setItem(tvItem())
            fixture.controller.onItemLoaded()
            assertEquals(720, fixture.selectTracks()!!.selectedFormat.height)

            fixture.replaceGroup("720-removed", hlsFormats().filter { it.height != 720 })
            fixture.controller.onTracksChanged(fixture.tracks)
            assertTrue(fixture.controller.isAutoSelected)
            assertTrue(fixture.selector.parameters.overrides.isEmpty())
            assertEquals(2, fixture.selectTracks()!!.length())
        }
    }

    @Test
    fun nextStationTracksCannotInheritThePreviousStationOverrideBeforeMetadataArrives() {
        Fixture(hlsFormats()).use { fixture ->
            fixture.load()
            fixture.controller.select(2)
            assertEquals(720, fixture.selectTracks()!!.selectedFormat.height)

            val next = LocalMediaItemTag.of(tvItem("https://streams.example/station-b.m3u8"))
            fixture.playingItem = next.asMediaItem()
            fixture.replaceGroup("next-station", hlsFormats())
            fixture.controller.onTracksChanged(fixture.tracks)
            assertTrue(fixture.selector.parameters.overrides.isEmpty())
            assertFalse(fixture.controller.isLivePlayback)
            assertFalse(fixture.controller.hasSelectableOptions())
            assertNull(fixture.controller.select(1))

            fixture.metadata = next
            fixture.controller.onItemLoaded()
            assertTrue(fixture.controller.isAutoSelected)
            assertEquals(3, fixture.selectTracks()!!.length())
            fixture.controller.select(1)
            assertEquals(1080, fixture.selectTracks()!!.selectedFormat.height)

            // Replacing the current channel at the same queue index has no index discontinuity.
            fixture.setItem(tvItem("https://streams.example/station-c.m3u8"))
            fixture.controller.onItemLoaded()
            assertTrue(fixture.controller.isAutoSelected)
            assertTrue(fixture.selector.parameters.overrides.isEmpty())
        }
    }

    @Test
    fun listeningClearsConcreteOverridesAndReturningToVideoRestoresTheStationChoice() {
        Fixture(hlsFormats()).use { fixture ->
            fixture.load()
            fixture.controller.select(2)
            assertEquals(720, fixture.selectTracks()!!.selectedFormat.height)
            fixture.selector.setParameters(fixture.selector.buildUponParameters().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true))
            assertNull(fixture.selectTracks())
            fixture.controller.onTracksChanged(fixture.tracks)
            assertTrue(fixture.selector.parameters.overrides.isEmpty())
            assertFalse(fixture.controller.isAutoSelected)
            assertNull(fixture.controller.select(1))

            fixture.selector.setParameters(fixture.selector.buildUponParameters().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false))
            fixture.selectTracks()
            fixture.controller.onTracksChanged(fixture.tracks)
            assertEquals(720, fixture.selectTracks()!!.selectedFormat.height)
            assertEquals(1, fixture.selectTracks()!!.length())
        }
    }

    @Test
    fun radioLocalVideoAndSingleVariantTvDoNotOfferInventedQualityChoices() {
        Fixture(hlsFormats()).use { fixture ->
            fixture.load()
            fixture.controller.select(2)
            val excluded = listOf(
                PlayQueueItem.radioStation("Radio", "https://streams.example/radio", null, false, null),
                PlayQueueItem.localMedia("Local", "content://media/video/1", 60, null, null, null, "video/mp4", 1, true, null)
            )
            for (item in excluded) {
                fixture.setItem(item)
                fixture.controller.onItemLoaded()
                fixture.controller.onTracksChanged(fixture.tracks)
                assertFalse(fixture.controller.isLivePlayback)
                assertFalse(fixture.controller.hasSelectableOptions())
                assertTrue(fixture.selector.parameters.overrides.isEmpty())
            }
            fixture.setItem(tvItem())
            fixture.replaceGroup("single-quality", hlsFormats().take(1))
            fixture.controller.onItemLoaded()
            assertTrue(fixture.controller.isLivePlayback)
            assertFalse(fixture.controller.hasSelectableOptions())
        }
    }

    @Test
    fun directQualityControlUsesActualTrackStateAndCannotReappearInAudioPresentation() {
        Fixture(hlsFormats()).use { fixture ->
            fixture.load()
            val label = TextView(fixture.context)
            fixture.renderedFormat = hlsFormats().first { it.height == 480 }
            assertTrue(DirectMediaPresentation.updateQuality(label, fixture.player))
            assertEquals(View.VISIBLE, label.visibility)
            assertEquals("${fixture.context.getString(R.string.auto)} · 480p · H264", label.text.toString())

            fixture.controller.select(2)
            DirectMediaPresentation.updateQuality(label, fixture.player)
            assertEquals("720p · H264", label.text.toString())
            for (mode in listOf(PlaybackPresentationMode.LISTEN_VISUALIZER, PlaybackPresentationMode.AUDIO_BACKGROUND, PlaybackPresentationMode.CAR_AUDIO)) {
                fixture.mode = mode
                DirectMediaPresentation.updateQuality(label, fixture.player)
                assertEquals(View.GONE, label.visibility)
            }
            fixture.mode = PlaybackPresentationMode.VIDEO
            DirectMediaPresentation.updateQuality(label, fixture.player)
            assertEquals(View.VISIBLE, label.visibility)
            fixture.replaceGroup("one", hlsFormats().take(1))
            fixture.controller.onTracksChanged(fixture.tracks)
            DirectMediaPresentation.updateQuality(label, fixture.player)
            assertEquals(View.GONE, label.visibility)
        }
    }

    @Test
    fun openQualityMenuUsesItsDisplayedOptionAndRejectsAReplacementStation() {
        Fixture(hlsFormats()).use { fixture ->
            fixture.load()
            val label = TextView(ContextThemeWrapper(fixture.context, R.style.LightTheme))
            val menu = PopupMenu(label.context, label)
            var selections = 0
            fun bind() = LiveQualityMenu.bind(menu, 400, fixture.player, label, Runnable { selections++ }) { }
            bind()
            assertEquals(4, menu.menu.size())
            // After 1080p disappears, the menu's old 720p item must not select its new index (480p).
            fixture.replaceGroup("without-1080", hlsFormats().filter { it.height != 1080 })
            fixture.controller.onTracksChanged(fixture.tracks)
            assertTrue(menu.menu.performIdentifierAction(2, 0))
            assertEquals(720, fixture.selectTracks()!!.selectedFormat.height)
            assertEquals(1, selections)

            bind()
            fixture.setItem(tvItem("https://streams.example/replacement.m3u8"))
            fixture.controller.onItemLoaded()
            assertTrue(menu.menu.performIdentifierAction(1, 0))
            assertTrue(fixture.controller.isAutoSelected)
            assertTrue(fixture.selector.parameters.overrides.isEmpty())
            assertEquals(1, selections)
        }
    }

    private class Fixture(formats: List<Format>, unsupportedHeight: Int? = null) : AutoCloseable {
        val context: Application = RuntimeEnvironment.getApplication()
        val player = mock(Player::class.java)
        val engine = mock(ExoPlayer::class.java)
        val selector = DefaultTrackSelector(context)
        val controller = LiveQualityController(player)
        var metadata: MediaItemTag = LocalMediaItemTag.of(tvItem())
        var playingItem: MediaItem = metadata.asMediaItem()
        var mode = PlaybackPresentationMode.VIDEO
        var renderedFormat: Format? = null
        var tracks = Tracks.EMPTY
        var group = TrackGroup("initial", *formats.toTypedArray())
        private val renderer = object : RendererCapabilities {
            override fun getName() = "FixtureVideoRenderer"
            override fun getTrackType() = C.TRACK_TYPE_VIDEO
            override fun supportsMixedMimeTypeAdaptation() = RendererCapabilities.ADAPTIVE_SEAMLESS
            override fun supportsFormat(format: Format): Int = RendererCapabilities.create(
                if (format.height == unsupportedHeight) C.FORMAT_UNSUPPORTED_SUBTYPE else C.FORMAT_HANDLED,
                RendererCapabilities.ADAPTIVE_SEAMLESS,
                RendererCapabilities.TUNNELING_NOT_SUPPORTED
            )
        }

        init {
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putString(context.getString(R.string.default_resolution_key), context.getString(R.string.auto_resolution_key))
                .putString(context.getString(R.string.default_popup_resolution_key), context.getString(R.string.auto_resolution_key))
                .putString(context.getString(R.string.limit_mobile_data_usage_key), context.getString(R.string.limit_data_usage_none_key))
                .commit()
            // Media3 1.11 keeps application and playback parameters separate. Emulate ExoPlayer's
            // invalidation handoff so real selections activate updated constraints and overrides.
            selector.init({ parameters -> selector.onParametersActivated(parameters) }, DefaultBandwidthMeter.Builder(context).build())
            selector.setParameters(selector.buildUponParameters().setViewportSize(Int.MAX_VALUE, Int.MAX_VALUE, false))
            `when`(player.context).thenReturn(context)
            `when`(player.exoPlayer).thenReturn(engine)
            `when`(player.trackSelector).thenReturn(selector)
            `when`(player.currentStreamInfo).thenReturn(Optional.empty())
            `when`(player.currentMetadata).thenAnswer { metadata }
            `when`(player.playbackPresentationMode).thenAnswer { mode }
            `when`(player.videoPlayerSelected()).thenReturn(true)
            `when`(player.liveQualityController).thenReturn(controller)
            `when`(engine.currentMediaItem).thenAnswer { playingItem }
            `when`(engine.currentTracks).thenAnswer { tracks }
            `when`(engine.videoFormat).thenAnswer { renderedFormat }
        }

        fun load() {
            selectTracks()
            controller.onItemLoaded()
        }

        fun selectTracks(): ExoTrackSelection? {
            val result = selector.selectTracks(arrayOf(renderer), TrackGroupArray(group), MediaPeriodId("station"), Timeline.EMPTY)
            selector.onSelectionActivated(result.info)
            tracks = result.tracks
            return result.selections[0]
        }

        fun replaceGroup(id: String, formats: List<Format>) {
            group = TrackGroup(id, *formats.toTypedArray())
            selectTracks()
        }

        fun setItem(item: PlayQueueItem) {
            metadata = LocalMediaItemTag.of(item)
            playingItem = metadata.asMediaItem()
        }

        override fun close() {
            controller.resetForNewItem()
            selector.release()
        }
    }

    companion object {
        private fun tvItem(url: String = "https://streams.example/station.m3u8") = PlayQueueItem.liveTv("Station", url, "News", MimeTypes.APPLICATION_M3U8, null)

        private fun hlsFormats(): List<Format> {
            val manifest = "#EXTM3U\n" + listOf(1080, 720, 480).joinToString("\n") { height ->
                "#EXT-X-STREAM-INF:BANDWIDTH=${height * 2000},RESOLUTION=${height * 16 / 9}x$height,FRAME-RATE=30,CODECS=\"avc1.64001f\"\n$height.m3u8"
            }
            val playlist = HlsPlaylistParser().parse(Uri.parse("https://streams.example/station.m3u8"), manifest.byteInputStream()) as HlsMultivariantPlaylist
            return playlist.variants.map { it.format.buildUpon().setSampleMimeType(MimeTypes.getVideoMediaMimeType(it.format.codecs)).build() }
        }

        private fun dashFormats(): List<Format> {
            val representations = listOf(1080, 720, 480).joinToString("\n") { height ->
                """<Representation id="$height" bandwidth="${height * 2000}" width="${height * 16 / 9}" height="$height"><BaseURL>$height.mp4</BaseURL></Representation>"""
            }
            val manifest = """
                <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT10S" minBufferTime="PT1S">
                  <Period><AdaptationSet mimeType="video/mp4" codecs="avc1.64001f" frameRate="30">$representations</AdaptationSet></Period>
                </MPD>
            """.trimIndent()
            return DashManifestParser().parse(Uri.parse("https://streams.example/station.mpd"), manifest.byteInputStream())
                .getPeriod(0).adaptationSets.single().representations.map { it.format }
        }
    }
}
