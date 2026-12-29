// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.info_list.holder

import android.view.View
import android.widget.Button
import android.widget.Toast
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.util.Localization

internal object CommentPosition {
    internal fun matches(item: CommentsInfoItem, serviceId: Int, url: String?): Boolean = item.serviceId == ServiceList.SoundCloud.serviceId && item.serviceId == serviceId &&
        !url.isNullOrBlank() && url.trimEnd('/') == item.url?.trimEnd('/')

    @JvmStatic
    fun bind(button: Button, item: CommentsInfoItem?) {
        button.setOnClickListener(null)
        button.visibility = View.GONE
        if (item == null || item.serviceId != ServiceList.SoundCloud.serviceId || item.streamPosition < 0) return
        val time = Localization.getDurationString(item.streamPosition.toLong())
        button.text = time
        button.contentDescription = button.context.getString(R.string.comment_position_seek, time)
        button.visibility = View.VISIBLE
        button.setOnClickListener {
            val player = PlayerHolder.getInstance().player.orElse(null)
            val active = player?.currentItem
            val engine = player?.getExoPlayer()
            val offset = item.streamPosition * 1000L
            if (player != null && active != null && matches(item, active.serviceId, active.url) &&
                engine != null && engine.isCurrentMediaItemSeekable && (engine.duration < 0 || offset <= engine.duration)
            ) {
                player.seekTo(offset)
            } else {
                Toast.makeText(it.context, R.string.comment_position_inactive, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
