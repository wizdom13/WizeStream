package org.schabi.newpipe.player.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.RelativeLayout
import androidx.appcompat.widget.AppCompatImageButton
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.isVisible
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.PlaybackPresentationMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.util.StreamTypeUtil

/** Compact listening surface. Tapping outside still reveals the full video toolbar and seekbar. */
internal class NowPlayingPanel(
    private val binding: PlayerBinding,
    private val player: Player,
    private val ui: MainPlayerUi
) : ViewTreeObserver.OnGlobalLayoutListener, View.OnAttachStateChangeListener {
    private val parent = binding.playerVideoContent
    private val context = parent.context
    private fun dp(size: Int) = (size * context.resources.displayMetrics.density).toInt()

    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(10), dp(12), dp(6))
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(0xD91B1B20.toInt())
        }
        visibility = View.GONE
    }

    private fun label(size: Float) = AppCompatTextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        panel.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    private val title = label(18f).apply { setTypeface(typeface, Typeface.BOLD) }
    private val artist = label(14f).apply { alpha = 0.82f }
    private val transport = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        panel.addView(this)
    }

    private fun button(icon: Int, description: Int, size: Int, action: () -> Unit) = AppCompatImageButton(context).apply {
        val selector = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, selector, true)
        setBackgroundResource(selector.resourceId)
        setImageResource(icon)
        contentDescription = context.getString(description)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        isFocusable = true
        setOnClickListener { if (!ui.isTouchLocked) action() }
        transport.addView(this, LinearLayout.LayoutParams(dp(size), dp(size)))
    }

    private val previous = button(R.drawable.ic_previous, R.string.previous_stream, 52) { player.playPrevious() }
    private val toggle = button(R.drawable.ic_play_arrow, R.string.play, 60) { player.playPause() }
    private val next = button(R.drawable.ic_next, R.string.next_stream, 52) { player.playNext() }
    private var playing: Boolean? = null

    init {
        val params = RelativeLayout.LayoutParams(-1, -2).apply {
            addRule(RelativeLayout.CENTER_IN_PARENT)
            setMargins(dp(18), 0, dp(18), 0)
        }
        parent.addView(panel, parent.indexOfChild(binding.playbackControlsShadow), params)
        parent.addOnAttachStateChangeListener(this)
        if (parent.isAttachedToWindow) onViewAttachedToWindow(parent)
    }

    override fun onViewAttachedToWindow(view: View) {
        view.viewTreeObserver.addOnGlobalLayoutListener(this)
    }

    override fun onViewDetachedFromWindow(view: View) {
        view.viewTreeObserver.removeOnGlobalLayoutListener(this)
    }

    fun destroy() {
        parent.removeOnAttachStateChangeListener(this)
        onViewDetachedFromWindow(parent)
        arrange(null)
        parent.removeView(panel)
    }

    override fun onGlobalLayout() = refresh()

    private var arrangement: CoverSpace? = null

    private fun arrange(space: CoverSpace?) {
        if (space == arrangement) return
        arrangement = space
        val side = space?.side ?: 0
        val gap = dp(12)
        val stacked = space?.stacked == true
        // Change the view bounds so ImageView recomputes its drawable matrix on every
        // transition. Changing only the padding can leave a full-size bitmap behind controls.
        binding.endScreen.layoutParams = if (space == null) {
            RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT)
        } else {
            RelativeLayout.LayoutParams(side, side).apply {
                marginStart = if (stacked) (space.width - side) / 2 else gap
                topMargin = if (stacked) gap else (space.height - side) / 2
                addRule(RelativeLayout.ALIGN_PARENT_START)
            }
        }
        val params = panel.layoutParams as RelativeLayout.LayoutParams
        params.removeRule(RelativeLayout.CENTER_IN_PARENT)
        params.removeRule(RelativeLayout.CENTER_VERTICAL)
        params.removeRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
        params.marginStart = if (space != null && !stacked) side + 2 * gap else dp(18)
        params.marginEnd = dp(18)
        params.bottomMargin = if (stacked) gap else 0
        params.addRule(if (stacked) RelativeLayout.ALIGN_PARENT_BOTTOM else RelativeLayout.CENTER_VERTICAL)
        panel.layoutParams = params
    }

    fun refresh() {
        val tag = player.presentationMetadata
        panel.isVisible = tag != null && show(tag.streamType, player.playbackPresentationMode) &&
            !binding.playbackControlRoot.isVisible && !binding.videoSurfaceContainer.miniPlayerMode &&
            !ui.isTouchLocked && !ui.isAnyListViewOpen && parent.width >= dp(232) && parent.height >= dp(144)
        arrange(
            if (panel.isVisible && binding.endScreen.isVisible && binding.endScreen.drawable != null) {
                coverSpace(parent.width, parent.height, maxOf(panel.measuredHeight, dp(120)), dp(12), dp(196))
            } else {
                null
            }
        )
        if (!panel.isVisible || tag == null) return
        if (title.text != tag.title) title.text = tag.title
        val subtitle = tag.uploaderName.orEmpty()
        if (artist.text != subtitle) artist.text = subtitle
        artist.isVisible = subtitle.isNotBlank()
        val queue = player.playQueue
        previous.isEnabled = queue != null && queue.index > 0
        next.isEnabled = queue != null && queue.index + 1 < queue.streams.size
        previous.alpha = if (previous.isEnabled) 1f else 0.35f
        next.alpha = if (next.isEnabled) 1f else 0.35f
        val active = player.playWhenReady
        if (playing != active) {
            playing = active
            toggle.setImageResource(if (active) R.drawable.ic_pause else R.drawable.ic_play_arrow)
            toggle.contentDescription = context.getString(if (active) R.string.pause else R.string.play)
        }
    }

    internal data class CoverSpace(val width: Int, val height: Int, val side: Int, val stacked: Boolean)

    companion object {
        internal fun coverSpace(width: Int, height: Int, controlsHeight: Int, gap: Int, controlsWidth: Int): CoverSpace? {
            val horizontal = minOf(height - 2 * gap, width - controlsWidth - 4 * gap, width * 2 / 5)
            val vertical = minOf(width - 2 * gap, height - controlsHeight - 3 * gap)
            val size = maxOf(horizontal, vertical)
            return if (size >= 6 * gap) CoverSpace(width, height, size, vertical > horizontal) else null
        }

        fun show(type: StreamType, mode: PlaybackPresentationMode): Boolean = mode == PlaybackPresentationMode.LISTEN_VISUALIZER ||
            mode == PlaybackPresentationMode.VIDEO && StreamTypeUtil.isAudio(type)
    }
}
