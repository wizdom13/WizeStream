/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Application
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import io.reactivex.rxjava3.disposables.Disposable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.util.RealtimeTranslationSession

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@UnstableApi
class CaptionCueTranslationTest {
    private class Fixture {
        var enabled = true
        var owner = "first"
        var time = 0L
        val requests = mutableListOf<Pair<String, (String?) -> Unit>>()
        val controller = CaptionCueTranslation(
            { enabled },
            { owner },
            { changed ->
                RealtimeTranslationSession(
                    { text, result ->
                        requests.add(text to result)
                        Disposable.empty()
                    },
                    { time },
                    { _, _ -> Disposable.empty() },
                    { "en" },
                    changed
                )
            },
            { time },
            Runnable {}
        )

        fun cue(text: String) = Cue.Builder().setText(text).setLine(0.25f, Cue.LINE_TYPE_FRACTION).build()
    }

    @Test
    fun originalCueIsImmediateAndTranslationKeepsItsPlacementWithoutMutatingIt() {
        val f = Fixture()
        val cue = f.cue("original")
        assertSame(cue, f.controller.render(CaptionCueTranslation.Track.PRIMARY, listOf(cue)).single())
        f.requests.single().second("translated")
        val displayed = f.controller.render(CaptionCueTranslation.Track.PRIMARY, listOf(cue)).single()
        assertEquals("translated", displayed.text.toString())
        assertEquals(cue.line, displayed.line)
        assertEquals(cue.lineType, displayed.lineType)
        assertEquals("original", cue.text.toString())
        assertEquals(1, f.requests.size)
    }

    @Test
    fun lateResultCannotReplaceANewCueOrResurrectAnEmptyTrack() {
        val f = Fixture()
        val first = f.cue("first")
        val second = f.cue("second")
        f.controller.render(CaptionCueTranslation.Track.PRIMARY, listOf(first))
        f.controller.render(CaptionCueTranslation.Track.PRIMARY, listOf(second))
        f.requests.first().second("old translation")
        assertSame(second, f.controller.render(CaptionCueTranslation.Track.PRIMARY, listOf(second)).single())
        assertTrue(f.controller.render(CaptionCueTranslation.Track.PRIMARY, emptyList()).isEmpty())
        f.requests.last().second("second translation")
        assertTrue(f.controller.render(CaptionCueTranslation.Track.PRIMARY, emptyList()).isEmpty())
    }

    @Test
    fun obsoleteCaptionDoesNotDelayTheNewTrackAndSharedTextRemainsEligible() {
        val f = Fixture()
        val old = f.cue("old")
        val shared = f.cue("shared")
        val current = f.cue("current")
        f.controller.render(CaptionCueTranslation.Track.PRIMARY, listOf(old))
        val late = f.requests.single().second
        f.controller.render(CaptionCueTranslation.Track.SECONDARY, listOf(shared))
        f.controller.render(CaptionCueTranslation.Track.PRIMARY, listOf(current))
        assertEquals("shared", f.requests.last().first)
        late("retired")
        f.requests.last().second("translated shared")
        assertEquals("current", f.requests.last().first)
        assertEquals("translated shared", f.controller.render(CaptionCueTranslation.Track.SECONDARY, listOf(shared)).single().text.toString())
        f.controller.clearTrack(CaptionCueTranslation.Track.PRIMARY)
        f.requests.last().second("retired current")
        assertEquals(3, f.requests.size)
    }

    @Test
    fun seekAndProfileChangeRetirePreviousRequestsAndDisableUsesOriginal() {
        val f = Fixture()
        val cue = f.cue("source")
        f.controller.render(CaptionCueTranslation.Track.SECONDARY, listOf(cue))
        val late = f.requests.single().second
        f.controller.reset()
        late("stale")
        assertSame(cue, f.controller.render(CaptionCueTranslation.Track.SECONDARY, listOf(cue)).single())
        f.requests.last().second("translated")
        f.owner = "second"
        assertSame(cue, f.controller.render(CaptionCueTranslation.Track.SECONDARY, listOf(cue)).single())
        f.enabled = false
        assertSame(cue, f.controller.render(CaptionCueTranslation.Track.SECONDARY, listOf(cue)).single())
        f.controller.close()
    }
}
