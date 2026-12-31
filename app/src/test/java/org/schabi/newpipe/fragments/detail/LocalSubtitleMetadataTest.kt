/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LocalSubtitleMetadataTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun sidecarMetadataOnlyUsesExactBasenameAndRecognizedLanguageSuffixes() {
        assertEquals(LocalSubtitleTrack("", "SRT", external = true), LocalSubtitleMetadata.match("Film.mkv", "Film.srt"))
        assertEquals(LocalSubtitleTrack("pt-BR", "WebVTT", external = true, forced = true), LocalSubtitleMetadata.match("Film.mkv", "Film.pt-BR.forced.vtt"))
        assertNull(LocalSubtitleMetadata.match("Film.mkv", "Film2.en.srt"))
        assertNull(LocalSubtitleMetadata.match("Film.mkv", "Film.other-movie.srt"))
        assertNull(LocalSubtitleMetadata.match("Film.mkv", "Film.en.txt"))
    }

    @Test
    fun sidecarFlagsDoNotRequireALanguageOrChangeTheMediaBasename() {
        val media = "Film.Part.1.mkv"
        val forced = LocalSubtitleTrack("", "SRT", external = true, forced = true)
        assertEquals(forced, LocalSubtitleMetadata.match(media, "Film.Part.1.FORCED.srt"))
        assertEquals(forced.copy(forced = false, default = true), LocalSubtitleMetadata.match(media, "Film.Part.1.default.srt"))
        for (flags in listOf("default.forced", "Forced.DEFAULT")) {
            assertEquals(
                forced.copy(language = "zh-Hant", default = true),
                LocalSubtitleMetadata.match(media, "Film.Part.1.zh_Hant.$flags.srt")
            )
        }
        for (suffix in listOf("en.forced.forced", "en..default", "default.fr", "en.extras", "forced.")) {
            assertNull(LocalSubtitleMetadata.match(media, "Film.Part.1.$suffix.srt"))
        }
    }

    @Test
    fun restoredVideoFindsPlayableCaptionsWithoutDownloadRecords() {
        val folder = temporary.newFolder()
        val media = folder.resolve("Film.mp4").apply { writeText("fixture") }
        val srt = folder.resolve("Film.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHello") }
        val vtt = folder.resolve("Film.fr.vtt").apply { writeText("WEBVTT") }
        folder.resolve("Film.ru.srt").createNewFile()
        folder.resolve("Film.ja.ass").writeText("unsupported")
        folder.resolve("Film trailer.srt").writeText("unrelated")
        val tracks = LocalSubtitleMetadata.playableSidecars(RuntimeEnvironment.getApplication(), Uri.fromFile(media).toString())
        assertEquals(setOf(srt, vtt).map { Uri.fromFile(it).toString() }.toSet(), tracks.map { it.content }.toSet())
        assertEquals(setOf("text/vtt", "application/x-subrip"), tracks.map { it.format?.mimeType }.toSet())
        assertEquals(emptyList<Any>(), LocalSubtitleMetadata.playableSidecars(RuntimeEnvironment.getApplication(), "content://other/video"))
    }

    @Test
    fun localFileSiblingsExcludePreviouslyVerifiedAndUnrelatedCaptions() {
        val folder = temporary.newFolder()
        val media = folder.resolve("Film.mkv").apply { writeText("fixture") }
        val known = folder.resolve("Film.en.srt").apply { writeText("fixture") }
        folder.resolve("Film.ja.ass").writeText("fixture")
        folder.resolve("Other.en.srt").writeText("fixture")
        folder.resolve("Film.fr.srt").mkdir()
        assertEquals(
            listOf(LocalSubtitleTrack("ja", "ASS", external = true)),
            LocalSubtitleMetadata.localSidecars(RuntimeEnvironment.getApplication(), Uri.fromFile(media).toString(), setOf(Uri.fromFile(known).toString()))
        )
    }
}
