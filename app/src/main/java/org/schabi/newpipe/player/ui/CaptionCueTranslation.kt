/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import org.schabi.newpipe.util.RealtimeTranslationSession

/** Translates only current text cues. The media clock and stored caption sources stay unchanged. */
@UnstableApi
internal class CaptionCueTranslation(
    private val enabled: () -> Boolean,
    private val ownerKey: () -> String,
    private val createSession: (Runnable) -> RealtimeTranslationSession,
    private val now: () -> Long,
    private val onChanged: Runnable
) : AutoCloseable {
    enum class Track { PRIMARY, SECONDARY }

    private val current = mutableMapOf<Track, List<Cue>>()
    private var session: RealtimeTranslationSession? = null
    private var owner: String? = null
    private var closed = false

    fun render(track: Track, cues: List<Cue>): List<Cue> {
        if (closed || !enabled()) {
            reset()
            return cues
        }
        val key = ownerKey()
        if (owner != key) {
            reset()
            owner = key
            session = createSession(onChanged)
        }
        val active = session ?: return cues
        if (current[track] != cues) {
            current[track] = cues.toList()
            retainVisibleTexts(active)
            val deadline = now() + RealtimeTranslationSession.MAX_REQUEST_MS
            cues.forEach { cue ->
                cue.text?.toString()?.let { active.offer(it, deadline) }
            }
        }
        return cues.map { cue ->
            val source = cue.text?.toString() ?: return@map cue
            val translated = active.displayText(source)
            // Do not rebuild an unchanged cue; preserve its original styling and bitmap data.
            if (translated == source) cue else cue.buildUpon().setText(translated).build()
        }
    }

    fun clearTrack(track: Track) {
        current.remove(track)
        session?.let(::retainVisibleTexts)
    }

    private fun retainVisibleTexts(active: RealtimeTranslationSession) {
        val texts = current.values.asSequence().flatten().mapNotNull { it.text?.toString() }.toSet()
        active.retainPendingTexts(texts)
    }

    fun reset() {
        val previous = session
        session = null
        owner = null
        current.clear()
        previous?.close()
    }

    override fun close() {
        closed = true
        reset()
    }
}
