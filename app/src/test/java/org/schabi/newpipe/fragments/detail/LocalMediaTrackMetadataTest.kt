/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.media.MediaFormat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
class LocalMediaTrackMetadataTest {
    @Test
    fun readsIndependentTrackMetadataWithoutInferringBitDepthOrHdr10() {
        val audio = MediaFormat.createAudioFormat("audio/flac", 96_000, 2).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 2_304_000)
            setInteger("bits-per-sample", 24)
        }
        val video = MediaFormat.createVideoFormat("video/hevc", 3840, 2160).apply {
            setFloat(MediaFormat.KEY_FRAME_RATE, 59.94f)
            setInteger("color-transfer", 6)
            setInteger("color-standard", 6)
        }
        val result = LocalMediaMetadataReader.fromTracks(listOf(video, audio))
        assertEquals("audio/flac", result.audioCodec)
        assertEquals(96_000, result.audioSampleRate)
        assertEquals(24, result.audioBitDepth)
        assertEquals("video/hevc", result.videoCodec)
        assertEquals(59.94f, result.frameRate, 0.001f)
        assertEquals("PQ (HDR)", result.dynamicRange)
        assertEquals("BT.2020", result.colorStandard)
        assertEquals(0, result.videoBitDepth)
    }

    @Test
    fun missingAndMalformedTrackValuesRemainUnknown() {
        val audio = MediaFormat.createAudioFormat("audio/opus", 48_000, 2).apply {
            setString("bits-per-sample", "unknown")
        }
        val video = MediaFormat.createVideoFormat("video/avc", 1280, 720).apply {
            setInteger("bit-depth", -1)
            setInteger("color-transfer", 99)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
        }
        val result = LocalMediaMetadataReader.fromTracks(listOf(audio, video))
        assertEquals("", result.dynamicRange)
        assertEquals("", result.colorStandard)
        assertEquals(0, result.audioBitDepth)
        assertEquals(0, result.videoBitDepth)
        assertEquals(30f, result.frameRate, 0.01f)
        assertEquals(LocalMediaTechnicalMetadata(), LocalMediaMetadataReader.fromTracks(emptyList()))
    }

    @Test
    fun subtitleTracksKeepLanguageMimeAndExplicitFlagsWithoutTreatingOtherApplicationTracksAsCaptions() {
        val forced = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, "application/x-subrip")
            setString(MediaFormat.KEY_LANGUAGE, "jpn")
            setInteger("is-forced-subtitle", 1)
        }
        val pgs = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, "application/pgs")
            setInteger("is-default", 1)
        }
        val metadata = MediaFormat().apply { setString(MediaFormat.KEY_MIME, "application/id3") }
        assertEquals(
            listOf(
                LocalSubtitleTrack("jpn", "application/x-subrip", forced = true),
                LocalSubtitleTrack("", "application/pgs", default = true)
            ),
            LocalMediaMetadataReader.fromTracks(listOf(forced, pgs, metadata)).subtitleTracks
        )
    }

    @Test
    fun distinguishesHlgAndDolbyVisionWhenExplicitlyReported() {
        val hlg = MediaFormat.createVideoFormat("video/hevc", 1920, 1080).apply {
            setInteger("color-transfer", 7)
        }
        val dolby = MediaFormat.createVideoFormat("video/dolby-vision", 1920, 1080)
        assertEquals("HLG (HDR)", LocalMediaMetadataReader.fromTracks(listOf(hlg)).dynamicRange)
        assertEquals("Dolby Vision", LocalMediaMetadataReader.fromTracks(listOf(dolby)).dynamicRange)
    }
}
