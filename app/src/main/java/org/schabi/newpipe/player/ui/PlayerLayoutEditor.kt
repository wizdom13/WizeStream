package org.schabi.newpipe.player.ui

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.view.isVisible
import androidx.preference.PreferenceManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlayerBinding

internal object PlayerLayoutOptions {
    val top = linkedMapOf(
        "audio_track" to R.string.audio_track,
        "quality" to R.string.player_layout_quality,
        "speed" to R.string.player_layout_speed,
        "queue" to R.string.open_play_queue,
        "comments" to R.string.comments_tab_description,
        "notes" to R.string.playlist_video_notes,
        "segments" to R.string.chapters
    )
    val bottom = linkedMapOf(
        "bottom_mute" to R.string.player_layout_mute,
        "expand" to R.string.player_layout_expand,
        "seek" to R.string.player_layout_seek
    )

    fun label(context: Context, key: String) = top[key]?.let { context.getString(it) } ?: key

    fun normalize(value: String?): List<String> {
        val selected = value.orEmpty().split(',').filter { it in top }.distinct()
        return selected + top.keys.filterNot(selected::contains)
    }
}

internal data class PlayerLayoutDraft(
    val top: MutableList<String>,
    val expanded: MutableList<String>,
    val hidden: MutableSet<String>
) {
    companion object {
        private const val ORDER = "player_top_action_order"
        private const val HIDDEN = "player_layout_hidden"

        fun defaults() = PlayerLayoutDraft(
            PlayerLayoutOptions.normalize(null).toMutableList(),
            PortraitPlayerActions.normalize(null).toMutableList(),
            (UnifiedPlayerActions.chapterKeys + "bottom_mute").toMutableSet()
        )

        fun read(context: Context): PlayerLayoutDraft {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            val hidden = prefs.getStringSet(HIDDEN, setOf("bottom_mute")).orEmpty()
            return PlayerLayoutDraft(
                PlayerLayoutOptions.normalize(prefs.getString(ORDER, null)).toMutableList(),
                PortraitPlayerActions.keys(context).toMutableList(),
                (UnifiedPlayerActions.hidden(context) + hidden).toMutableSet()
            )
        }
    }

    fun menuOrder() = expanded.filterNot { it == "mute" || it == "fullscreen" }.toMutableList()

    fun updateMenu(order: List<String>) {
        val updated = order.iterator()
        expanded.indices.forEach { index ->
            if (expanded[index] in order) expanded[index] = updated.next()
        }
    }

    fun copyForEditing() = PlayerLayoutDraft(top.toMutableList(), expanded.toMutableList(), hidden.toMutableSet())

    fun save(context: Context) {
        UnifiedPlayerActions.save(context, expanded, hidden)
        val local = hidden.intersect(PlayerLayoutOptions.top.keys + PlayerLayoutOptions.bottom.keys)
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(ORDER, top.joinToString(","))
            .putStringSet(HIDDEN, local)
            .apply()
    }
}

/** Session overrides belong only to this main player, never to a shared preference or a popup. */
internal class PlayerLayoutEditor(
    private val binding: PlayerBinding,
    onOpen: Runnable,
    private val refresh: Runnable
) {
    private val context = binding.root.context
    private val primary = binding.primaryActionsScroll.getChildAt(0) as LinearLayout
    private val secondary = binding.secondaryControls.getChildAt(0) as LinearLayout
    private val topViews = mapOf<String, View>(
        "audio_track" to binding.audioTrackContainer,
        "quality" to binding.qualityTextView,
        "speed" to binding.playbackSpeed,
        "queue" to binding.queueButton,
        "comments" to binding.commentsButton,
        "notes" to binding.learningNoteButton,
        "segments" to binding.segmentsButton
    )
    private val parked = LinearLayout(context).apply { visibility = View.GONE }
    private val edit = AppCompatImageButton(context).apply {
        id = R.id.customize_player_button
        contentDescription = context.getString(R.string.player_layout_edit)
        setImageResource(R.drawable.ic_settings)
        setColorFilter(Color.WHITE)
        setBackgroundResource(android.R.color.transparent)
        setOnClickListener { onOpen.run() }
    }
    private var dialog: BottomSheetDialog? = null
    private var expand = true

    init {
        val size = (48 * context.resources.displayMetrics.density + 0.5f).toInt()
        secondary.addView(edit, size, size)
        primary.addView(parked)
        render(PlayerLayoutDraft.read(context), false)
    }

    fun showExpand() = expand

    fun show(activity: Context) {
        if (dialog?.isShowing == true) return
        val draft = session(binding.secondaryControls)?.copyForEditing() ?: PlayerLayoutDraft.read(context)
        dialog = PlayerLayoutSheet.show(activity, draft) { selection, temporary ->
            if (!temporary) selection.save(context)
            render(selection, temporary)
            refresh.run()
        }
    }

    private fun render(draft: PlayerLayoutDraft, temporary: Boolean) {
        val sessionDraft = draft.takeIf { temporary }
        binding.secondaryControls.setTag(R.id.player_layout_session, sessionDraft)
        // Park hidden controls inside the hierarchy so feature-specific visibility updates survive.
        var index = 0
        draft.top.forEach { key ->
            val view = topViews.getValue(key)
            if (key in draft.hidden) move(view, parked, 0) else move(view, primary, index++)
        }
        val bottom = binding.bottomControls
        if ("bottom_mute" !in draft.hidden) {
            if (binding.switchMute.parent !== bottom) move(binding.switchMute, bottom, bottom.indexOfChild(binding.screenRotationButton))
        } else if (binding.switchMute.parent !== secondary) {
            move(binding.switchMute, secondary, 0)
        }
        expand = "expand" !in draft.hidden
        val timeline = binding.playbackSeekBar.parent.parent as View
        timeline.isVisible = "seek" !in draft.hidden
        PlayerActionVisibility.actions.forEach { action ->
            when (val view = secondary.findViewById<View>(action.views.first())) {
                is PlayerActionImageButton -> view.useSession(sessionDraft?.hidden)
                is PlayerActionTextView -> view.useSession(sessionDraft?.hidden)
            }
        }
        binding.shareShortcut.useSession(sessionDraft?.hidden)
        PortraitPlayerActions.apply(binding.secondaryControls)
    }

    private fun move(view: View, target: LinearLayout, index: Int) {
        if (view.parent === target && target.indexOfChild(view) == index) return
        (view.parent as ViewGroup).removeView(view)
        target.addView(view, index)
    }

    fun close() {
        dialog?.dismiss()
        dialog = null
        render(PlayerLayoutDraft.defaults(), false)
        primary.removeView(parked)
        secondary.removeView(edit)
    }

    companion object {
        fun session(controls: HorizontalScrollView) = controls.getTag(R.id.player_layout_session) as? PlayerLayoutDraft
    }
}
