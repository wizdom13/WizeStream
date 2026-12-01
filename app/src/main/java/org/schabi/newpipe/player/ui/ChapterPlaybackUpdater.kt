/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.view.View
import androidx.media3.common.Player
import java.util.function.LongConsumer
import kotlin.math.ceil
import org.schabi.newpipe.download.ChapterTimes
import org.schabi.newpipe.extractor.stream.StreamSegment

/** Updates an open chapter panel at the next boundary, independently of history/progress polling. */
internal class ChapterPlaybackUpdater(private val anchor: View, private val onPosition: LongConsumer) : Player.Listener, View.OnAttachStateChangeListener {
    private var player: Player? = null
    private var chapters: List<StreamSegment> = emptyList()
    private var generation = 0L
    private val boundary = Runnable { update() }

    fun start(player: Player, chapters: List<StreamSegment>) {
        stop()
        this.player = player
        this.chapters = chapters.toList()
        player.addListener(this)
        anchor.addOnAttachStateChangeListener(this)
        update()
    }

    fun stop() {
        generation++
        anchor.removeCallbacks(boundary)
        anchor.removeOnAttachStateChangeListener(this)
        player?.removeListener(this)
        player = null
        chapters = emptyList()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (player === this.player) update()
    }

    override fun onViewAttachedToWindow(view: View) = update()
    override fun onViewDetachedFromWindow(view: View) {
        anchor.removeCallbacks(boundary)
    }

    private fun update() {
        anchor.removeCallbacks(boundary)
        val engine = player ?: return
        val currentGeneration = generation
        if (!anchor.isAttachedToWindow || !anchor.isShown) return
        val position = engine.currentPosition
        onPosition.accept(position)
        if (currentGeneration != generation) return
        if (!engine.isPlaying) return
        val next = chapters.asSequence().map(ChapterTimes::startMillis).filter { it > position }.minOrNull() ?: return
        val speed = engine.playbackParameters.speed
        if (speed <= 0 || !speed.isFinite()) return
        val delay = ceil((next - position).toDouble() / speed).toLong().coerceAtLeast(1)
        anchor.postDelayed(boundary, delay)
    }
}
