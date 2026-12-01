/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.util.Optional
import java.util.function.Supplier
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.util.NavigationHelper

/** Opens the displayed uploader in the browsing pane without issuing a playback command. */
internal class PlayerChannelNavigation @JvmOverloads constructor(
    private val binding: PlayerBinding,
    private val player: Player,
    private val activity: Supplier<Optional<AppCompatActivity>>,
    private val exitFullscreen: Runnable,
    private val navigate: (AppCompatActivity, Target) -> Unit = { host, target ->
        NavigationHelper.openChannelFragment(host.supportFragmentManager, target.serviceId, target.channelUrl, target.channelName)
    }
) : AutoCloseable {
    private val views = listOf<View>(binding.channelTextView, binding.channelAvatarView)
    private var target: Target? = null

    init {
        update(player.currentStreamInfo.orElse(null))
    }

    fun update(info: StreamInfo?) {
        target = Target.from(info)
        views.forEach { view ->
            view.setOnClickListener(if (target == null) null else View.OnClickListener { open() })
            view.isClickable = target != null
            view.isFocusable = target != null
            if (target == null) {
                ViewCompat.removeAccessibilityAction(view, AccessibilityActionCompat.ACTION_CLICK.id)
            } else {
                ViewCompat.replaceAccessibilityAction(view, AccessibilityActionCompat.ACTION_CLICK, view.context.getString(R.string.player_open_channel)) { clicked, _ ->
                    clicked.isEnabled && open()
                }
            }
        }
    }

    private fun open(): Boolean {
        val selected = target ?: return false
        // A queued metadata callback must not make an old channel label navigate for a new item.
        if (selected != Target.from(player.currentStreamInfo.orElse(null))) return false
        val host = activity.get().orElse(null) ?: return false
        val manager = host.supportFragmentManager
        if (host.isFinishing || host.isDestroyed || manager.isStateSaved || manager.isDestroyed) return false
        val holder = host.findViewById<View>(R.id.fragment_player_holder) ?: return false
        val sheet = runCatching { BottomSheetBehavior.from(holder) }.getOrNull() ?: return false
        navigate(host, selected)
        exitFullscreen.run()
        sheet.state = BottomSheetBehavior.STATE_COLLAPSED
        return true
    }

    override fun close() = update(null)

    internal data class Target(val serviceId: Int, val streamUrl: String, val channelUrl: String, val channelName: String) {
        companion object {
            fun from(info: StreamInfo?): Target? {
                if (info == null || info.serviceId < 0) return null
                val url = info.uploaderUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                return Target(info.serviceId, info.url, url, info.uploaderName.orEmpty())
            }
        }
    }
}
