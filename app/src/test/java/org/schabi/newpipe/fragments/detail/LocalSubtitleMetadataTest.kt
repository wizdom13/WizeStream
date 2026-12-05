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
