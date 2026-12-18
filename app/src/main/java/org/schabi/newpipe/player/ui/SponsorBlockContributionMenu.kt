package org.schabi.newpipe.player.ui

import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.RangeSlider
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.Locale
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.sponsorblock.ContributionDraft
import org.schabi.newpipe.sponsorblock.ContributionSegment
import org.schabi.newpipe.sponsorblock.SponsorBlockContributions

object SponsorBlockContributionMenu {
    @JvmStatic
    fun bind(button: View, player: Player) {
        val info = player.currentStreamInfo.orElse(null)
        val available = SponsorBlockContributions.eligible(button.context, info)
        inlineHost(button)?.let { host ->
            (host.tag as? InlineSession)?.let {
                if (!available || !it.current()) it.close()
            }
        }
        button.visibility = if (available) View.VISIBLE else View.GONE
        button.setOnClickListener(if (available) View.OnClickListener { show(button, player) } else null)
    }

    @JvmStatic
    fun bindDetails(button: View, player: Player?, info: StreamInfo?) {
        val playing = player?.currentStreamInfo?.orElse(null)
        if (player == null || info == null || playing == null || info.serviceId != playing.serviceId ||
            info.url != playing.url || !SponsorBlockContributions.eligible(button.context, playing)
        ) {
            button.visibility = View.GONE
            button.setOnClickListener(null)
            (inlineHost(button)?.tag as? InlineSession)?.close?.invoke()
            return
        }
        bind(button, player)
    }

    private fun show(anchor: View, player: Player) {
        val info = player.currentStreamInfo.orElse(null) ?: return
        if (!SponsorBlockContributions.eligible(anchor.context, info)) return
        val dialog = MaterialAlertDialogBuilder(PlayerPopupMenu.dialogContext(anchor))
            .setTitle(R.string.sb_contribute_title)
            .setItems(arrayOf(anchor.context.getString(R.string.sb_contribute_create), anchor.context.getString(R.string.sb_contribute_vote))) { _, which ->
                if (which == 0) create(anchor, player, info) else chooseVote(anchor, info)
            }.setNegativeButton(android.R.string.cancel, null).create()
        AnchoredPlaybackDialog.show(anchor, dialog)
    }

    private class InlineSession(val current: () -> Boolean, val close: () -> Unit)

    private fun inlineHost(anchor: View): LinearLayout? {
        var parent: View? = anchor
        while (parent != null) {
            if (parent.id == R.id.video_item_detail) {
                return parent.findViewById(R.id.sponsorblock_inline_editor)
            }
            parent = parent.parent as? View
        }
        return null
    }

    private fun create(anchor: View, player: Player, info: StreamInfo) {
        val owner = player.currentItem ?: return
        val duration = info.duration.toDouble()
        fun current(): Boolean {
            val playing = player.currentStreamInfo.orElse(null) ?: return false
            return anchor.isAttachedToWindow && player.currentItem === owner &&
                player.playQueue?.item === owner && playing.serviceId == info.serviceId &&
                playing.url == info.url && SponsorBlockContributions.eligible(anchor.context, playing)
        }
        if (!current()) return
        // The fullscreen player may still be attached to an off-screen detail panel.
        val host = inlineHost(anchor)?.takeIf {
            anchor.id == R.id.detail_controls_sponsor && (it.parent as? View)?.isShown == true
        }
        val builder = MaterialAlertDialogBuilder(PlayerPopupMenu.dialogContext(anchor))
        val context = host?.context ?: builder.context
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        fun field(label: Int): TextInputEditText {
            val layout = TextInputLayout(context).apply { setHint(label) }
            val edit = TextInputEditText(context).apply { inputType = InputType.TYPE_CLASS_TEXT }
            layout.addView(edit)
            content.addView(layout)
            return edit
        }
        fun position(): Double? {
            if (!current() || player.exoPlayerIsNull()) return null
            return player.exoPlayer.currentPosition.coerceAtLeast(0) / 1000.0
        }
        fun changedMedia() = Toast.makeText(context, R.string.sb_contribute_media_changed, Toast.LENGTH_SHORT).show()
        fun write(edit: TextInputEditText, value: Double) {
            edit.setText(String.format(Locale.ROOT, "%.3f", value))
        }
        val start = field(R.string.sb_contribute_start)
        val end = field(R.string.sb_contribute_end)
        val initial = SponsorBlockSegmentRange.initial(position() ?: 0.0, duration)
        write(start, initial.first)
        write(end, initial.second)
        val range = RangeSlider(context).apply {
            valueFrom = 0f
            valueTo = duration.toFloat()
            setValues(initial.first.toFloat(), initial.second.toFloat())
            contentDescription = context.getString(R.string.sb_contribute_range)
        }
        content.addView(range)
        var syncing = false
        range.addOnChangeListener { slider, _, fromUser ->
            if (fromUser && !syncing) {
                syncing = true
                write(start, slider.values.first().toDouble().coerceIn(0.0, duration))
                write(end, slider.values.last().toDouble().coerceIn(0.0, duration))
                syncing = false
            }
        }
        fun syncRange() {
            if (syncing) return
            val first = parseTimestamp(start.text.toString()) ?: return
            val last = parseTimestamp(end.text.toString()) ?: return
            if (!SponsorBlockSegmentRange.validBounds(first, last, duration)) return
            syncing = true
            range.setValues(first.toFloat(), last.toFloat())
            syncing = false
        }
        start.doAfterTextChanged { syncRange() }
        end.doAfterTextChanged { syncRange() }
        fun action(label: Int, onClick: () -> Unit) {
            content.addView(
                MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                    setText(label)
                    setOnClickListener { onClick() }
                }
            )
        }
        listOf(R.string.sb_contribute_start_here to start, R.string.sb_contribute_end_here to end).forEach { (label, edit) ->
            action(label) {
                val now = position()
                if (now == null) changedMedia() else write(edit, now.coerceIn(0.0, duration))
            }
        }
        fun preview(edit: TextInputEditText) {
            if (!current() || !player.canSeekCurrentWindow()) {
                changedMedia()
                return
            }
            val target = SponsorBlockSegmentRange.previewMillis(parseTimestamp(edit.text.toString()), duration)
            if (target == null) {
                edit.error = context.getString(R.string.sb_contribute_invalid_times)
                return
            }
            player.seekTo(target)
            player.triggerProgressUpdate()
        }
        action(R.string.sb_contribute_preview_start) { preview(start) }
        action(R.string.sb_contribute_preview_end) { preview(end) }
        val labels = context.resources.getStringArray(R.array.sb_contribution_categories)
        val category = MaterialAutoCompleteTextView(context).apply {
            inputType = InputType.TYPE_NULL
            setAdapter(ArrayAdapter(context, android.R.layout.simple_list_item_1, labels))
            setText(labels[0], false)
        }
        content.addView(
            TextInputLayout(context).apply {
                setHint(R.string.sb_contribute_category)
                addView(category)
            }
        )
        var pending: Disposable? = null
        var closeEditor: () -> Unit = {}
        fun submit(button: View) {
            if (pending?.isDisposed == false) return
            if (!current()) {
                changedMedia()
                return
            }
            val chosen = labels.indexOf(category.text.toString())
            val startTime = parseTimestamp(start.text.toString())
            val endTime = if (chosen == 8) startTime else parseTimestamp(end.text.toString())
            val draft = if (chosen in SponsorBlockContributions.CATEGORIES.indices &&
                startTime != null && endTime != null
            ) {
                ContributionDraft(SponsorBlockContributions.CATEGORIES[chosen], startTime, endTime, duration)
            } else {
                null
            }
            try {
                requireNotNull(draft).validate()
            } catch (_: IllegalArgumentException) {
                start.error = context.getString(R.string.sb_contribute_invalid_times)
                return
            }
            button.isEnabled = false
            pending = SponsorBlockContributions.submit(SponsorBlockContributions.videoId(info), SponsorBlockContributions.identity(context), draft)
                .subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread()).subscribe(
                    {
                        Toast.makeText(context, R.string.sb_contribute_submitted, Toast.LENGTH_LONG).show()
                        closeEditor()
                    },
                    {
                        button.isEnabled = true
                        Toast.makeText(context, R.string.sb_contribute_unconfirmed, Toast.LENGTH_LONG).show()
                    }
                )
        }
        if (host != null) {
            (host.tag as? InlineSession)?.close()
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit
                override fun onViewDetachedFromWindow(view: View) = closeEditor()
            }
            closeEditor = {
                pending?.dispose()
                anchor.removeOnAttachStateChangeListener(listener)
                host.removeOnAttachStateChangeListener(listener)
                host.removeAllViews()
                host.tag = null
                host.visibility = View.GONE
            }
            content.addView(TextView(context).apply { setText(R.string.sb_contribute_review) })
            val submitButton = MaterialButton(context).apply {
                setText(R.string.sb_contribute_submit)
                setOnClickListener { submit(this) }
            }
            content.addView(submitButton)
            action(android.R.string.cancel) { closeEditor() }
            host.tag = InlineSession(::current, closeEditor)
            host.addView(content)
            anchor.addOnAttachStateChangeListener(listener)
            host.addOnAttachStateChangeListener(listener)
            host.visibility = View.VISIBLE
            host.requestFocus()
        } else {
            val dialog = builder.setTitle(R.string.sb_contribute_create)
                .setView(ScrollView(context).apply { addView(content) })
                .setMessage(R.string.sb_contribute_review)
                .setPositiveButton(R.string.sb_contribute_submit, null)
                .setNegativeButton(android.R.string.cancel, null).create()
            closeEditor = dialog::dismiss
            dialog.setOnShowListener {
                val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                button.setOnClickListener { submit(button) }
            }
            AnchoredPlaybackDialog.show(anchor, dialog) { pending?.dispose() }
        }
    }

    private fun chooseVote(anchor: View, info: StreamInfo) {
        val builder = MaterialAlertDialogBuilder(PlayerPopupMenu.dialogContext(anchor))
        val dialog = builder.setTitle(R.string.sb_contribute_vote).setMessage(R.string.sb_contribute_loading)
            .setNegativeButton(android.R.string.cancel, null).create()
        var pending: Disposable? = null
        AnchoredPlaybackDialog.show(anchor, dialog) { pending?.dispose() }
        if (!dialog.isShowing) return
        pending = SponsorBlockContributions.segments(SponsorBlockContributions.videoId(info)).subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread()).subscribe(
                { segments ->
                    dialog.dismiss()
                    if (segments.isEmpty()) {
                        Toast.makeText(anchor.context, R.string.sb_contribute_no_segments, Toast.LENGTH_LONG).show()
                    } else {
                        val labels = anchor.resources.getStringArray(R.array.sb_contribution_categories)
                        val names = segments.map { "${labels[SponsorBlockContributions.CATEGORIES.indexOf(it.category)]} · ${format(it.start)}–${format(it.end)}" }.toTypedArray()
                        val choices = MaterialAlertDialogBuilder(PlayerPopupMenu.dialogContext(anchor)).setTitle(R.string.sb_contribute_vote)
                            .setItems(names) { _, index -> vote(anchor, info, segments[index]) }.setNegativeButton(android.R.string.cancel, null).create()
                        AnchoredPlaybackDialog.show(anchor, choices)
                    }
                },
                {
                    dialog.dismiss()
                    Toast.makeText(anchor.context, R.string.sb_contribute_load_failed, Toast.LENGTH_LONG).show()
                }
            )
    }

    private fun vote(anchor: View, info: StreamInfo, segment: ContributionSegment) {
        val builder = MaterialAlertDialogBuilder(PlayerPopupMenu.dialogContext(anchor))
        val options = arrayOf(anchor.context.getString(R.string.sb_contribute_upvote), anchor.context.getString(R.string.sb_contribute_downvote), anchor.context.getString(R.string.sb_contribute_undo))
        var selected = 0
        var pending: Disposable? = null
        val dialog = builder.setTitle(R.string.sb_contribute_vote).setSingleChoiceItems(options, 0) { _, index -> selected = index }
            .setPositiveButton(R.string.sb_contribute_send_vote, null).setNegativeButton(android.R.string.cancel, null).create()
        dialog.setOnShowListener {
            val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            button.setOnClickListener {
                if (!button.isEnabled || !SponsorBlockContributions.eligible(anchor.context, info)) return@setOnClickListener
                button.isEnabled = false
                pending = SponsorBlockContributions.vote(segment.uuid, SponsorBlockContributions.identity(anchor.context), listOf(1, 0, 20)[selected])
                    .subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread()).subscribe(
                        {
                            Toast.makeText(anchor.context, R.string.sb_contribute_vote_sent, Toast.LENGTH_LONG).show()
                            dialog.dismiss()
                        },
                        {
                            button.isEnabled = true
                            Toast.makeText(anchor.context, R.string.sb_contribute_unconfirmed, Toast.LENGTH_LONG).show()
                        }
                    )
            }
        }
        AnchoredPlaybackDialog.show(anchor, dialog) { pending?.dispose() }
    }

    internal fun parseTimestamp(value: String): Double? {
        val parts = value.trim().split(":")
        if (parts.size !in 1..3) return null
        val numbers = parts.map { it.toDoubleOrNull()?.takeIf { n -> n.isFinite() && n >= 0 } ?: return null }
        if (numbers.dropLast(1).any { it % 1 != 0.0 } || numbers.drop(1).any { it >= 60 }) return null
        return numbers.fold(0.0) { total, part -> total * 60 + part }.takeIf { it.isFinite() }
    }

    private fun format(seconds: Double): String = String.format(Locale.ROOT, "%d:%06.3f", (seconds / 60).toInt(), seconds % 60)
}
