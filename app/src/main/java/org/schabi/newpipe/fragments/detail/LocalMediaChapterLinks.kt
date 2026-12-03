/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.ItemMetadataBinding
import org.schabi.newpipe.download.ChapterTimes
import org.schabi.newpipe.download.ResolvedOfflineMedia
import org.schabi.newpipe.extractor.stream.StreamSegment
import org.schabi.newpipe.learning.LearningNoteTime
import org.schabi.newpipe.player.TimestampChangeData
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper

/** Reuse the verified local timestamp route rather than seeking whichever item happens to play. */
internal object LocalMediaChapterLinks {
    internal fun target(
        item: PlayQueueItem,
        media: ResolvedOfflineMedia,
        profileId: String,
        chapter: StreamSegment
    ): TimestampChangeData? {
        val millis = ChapterTimes.startMillis(chapter)
        if (!item.isLocalMedia || media.identity.isBlank() || profileId.isBlank() ||
            millis < 0 || media.durationMillis > 0 && millis >= media.durationMillis
        ) {
            return null
        }
        return TimestampChangeData(
            PlayQueueItem.LOCAL_SERVICE_ID,
            item.url,
            (millis / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            item.url,
            media.identity,
            profileId,
            millis
        )
    }

    fun add(
        parent: LinearLayout,
        fragment: Fragment,
        item: PlayQueueItem,
        media: ResolvedOfflineMedia,
        profileId: String
    ) {
        val chapters = media.chapters.take(1000)
        if (chapters.isEmpty()) return
        val owner = fragment.viewLifecycleOwner
        val binding = ItemMetadataBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.metadataTypeView.setText(R.string.chapters)
        val text = SpannableStringBuilder()
        chapters.forEachIndexed { index, chapter ->
            if (index > 0) text.append('\n')
            val start = text.length
            text.append(LearningNoteTime.format(ChapterTimes.startMillis(chapter)))
            text.append("  ")
            text.append(chapter.title.orEmpty())
            val data = target(item, media, profileId, chapter)
            if (data != null) {
                text.setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) {
                            if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
                            val context = fragment.context ?: return
                            if (ProfileManager.getActiveProfileId(context) != profileId) return
                            context.startService(NavigationHelper.getPlayerTimestampIntent(context, data))
                        }
                    },
                    start,
                    text.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        binding.metadataContentView.text = text
        binding.metadataContentView.movementMethod = LinkMovementMethod.getInstance()
        parent.addView(binding.root)
    }
}
