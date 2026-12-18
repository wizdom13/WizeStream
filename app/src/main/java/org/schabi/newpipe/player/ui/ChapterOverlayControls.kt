/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.content.SharedPreferences
import android.view.View
import androidx.preference.PreferenceManager
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.download.ChapterTimes
import org.schabi.newpipe.extractor.stream.StreamSegment
import org.schabi.newpipe.player.Player

/** Independent chapter actions: never change queue navigation or the existing chapter panel. */
internal class ChapterOverlayControls(private val binding: PlayerBinding, private val player: Player) {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(binding.root.context)
    private var starts = LongArray(0)
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == UnifiedPlayerActions.LEGACY_CHAPTER_KEY ||
            key == UnifiedPlayerActions.CHAPTER_HIDDEN_KEY
        ) {
            update()
        }
    }

    init {
        preferences.registerOnSharedPreferenceChangeListener(listener)
        binding.previousChapterButton.setOnClickListener { seek(true) }
        binding.nextChapterButton.setOnClickListener { seek(false) }
        update()
    }

    fun setChapters(chapters: List<StreamSegment>) {
        starts = chapters.asSequence().map(ChapterTimes::startMillis).filter { it >= 0 }
            .distinct().sorted().toList().toLongArray()
        update()
    }

    private fun currentTargets(): ChapterOverlayTargets? {
        if (starts.isEmpty() || !player.canSeekCurrentWindow()) return null
        val engine = player.getExoPlayer() ?: return null
        val item = player.currentItem ?: return null
        if (engine.isCurrentMediaItemLive || item !== player.playQueue?.item) return null
        return ChapterOverlayTargets.at(starts, engine.currentPosition)
    }

    fun update() {
        val targets = currentTargets()
        val hidden = PlayerLayoutEditor.session(binding.secondaryControls)?.hidden ?: UnifiedPlayerActions.chapterHidden(binding.root.context)
        fun bind(view: View, position: Long?, key: String) {
            val visible = targets != null && key !in hidden
            if (!visible && view.hasFocus()) binding.playPauseButton.requestFocus()
            view.visibility = if (visible) View.VISIBLE else View.GONE
            view.isEnabled = position != null
            view.alpha = if (view.isEnabled) 1f else 0.35f
        }
        bind(binding.previousChapterButton, targets?.previous, "previous_chapter")
        bind(binding.nextChapterButton, targets?.next, "next_chapter")
    }

    private fun seek(previous: Boolean) {
        val key = if (previous) "previous_chapter" else "next_chapter"
        if (key in UnifiedPlayerActions.chapterHidden(binding.root.context)) return
        val targets = currentTargets() ?: return
        val target = (if (previous) targets.previous else targets.next) ?: return
        player.seekTo(target)
        player.triggerProgressUpdate()
        update()
    }

    fun clear() {
        starts = LongArray(0)
        update()
    }

    fun close() {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
        binding.previousChapterButton.setOnClickListener(null)
        binding.nextChapterButton.setOnClickListener(null)
        clear()
    }
}

/** Sorted distinct millisecond boundaries, with a five-second previous-chapter threshold. */
internal data class ChapterOverlayTargets(val previous: Long?, val next: Long?) {
    companion object {
        fun at(starts: LongArray, position: Long): ChapterOverlayTargets {
            val index = starts.binarySearch(position)
            val current = if (index >= 0) index else -index - 2
            val start = starts.getOrNull(current)
            val previous = when {
                start == null -> null
                position - start >= 5_000L -> start
                current > 0 -> starts[current - 1]
                position > start -> start
                else -> null
            }
            return ChapterOverlayTargets(previous, starts.getOrNull(current + 1))
        }
    }
}
