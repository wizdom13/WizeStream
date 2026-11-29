/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.DialogVoiceOverBinding
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.voiceover.VoiceOverLanguages
import org.schabi.newpipe.player.voiceover.VoiceOverPhase
import org.schabi.newpipe.player.voiceover.VoiceOverState
import org.schabi.newpipe.util.AppFonts
import org.schabi.newpipe.util.Localization

internal object VoiceOverDialog {
    fun showConfiguration(anchor: View, player: Player) {
        val target = player.voiceOver.currentTarget() ?: return
        if (!anchor.isAttachedToWindow) return
        val builder = MaterialAlertDialogBuilder(PlayerPopupMenu.dialogContext(anchor))
        val context = builder.context
        val binding = DialogVoiceOverBinding.inflate(LayoutInflater.from(context))
        binding.voiceOverVideoUrl.text = "https://www.youtube.com/watch?v=${target.video.id}"
        val sources = VoiceOverLanguages.sourceLanguages
        val targets = VoiceOverLanguages.targetLanguages
        var source = player.voiceOver.state.value.request?.sourceLanguage
            ?.takeIf { it in sources } ?: target.video.sourceLanguage
        var output = player.voiceOver.state.value.request?.targetLanguage
            ?.takeIf { it in targets }
            ?: Localization.getPreferredLocale(context).language.takeIf { it in targets }
            ?: "en"
        val sourceLabels = sources.map {
            if (it == VoiceOverLanguages.AUTO) {
                context.getString(R.string.voice_over_detect_language)
            } else {
                VoiceOverMenu.languageName(it)
            }
        }
        val targetLabels = targets.map(VoiceOverMenu::languageName)
        binding.voiceOverSourceLanguage.apply {
            setSimpleItems(sourceLabels.toTypedArray())
            setText(sourceLabels[sources.indexOf(source)], false)
            setOnItemClickListener { _, _, position, _ -> source = sources[position] }
        }
        binding.voiceOverTargetLanguage.apply {
            setSimpleItems(targetLabels.toTypedArray())
            setText(targetLabels[targets.indexOf(output)], false)
            setOnItemClickListener { _, _, position, _ -> output = targets[position] }
        }
        val dialog = builder.setTitle(R.string.voice_over_title)
            .setView(binding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.voice_over_translate) { _, _ ->
                if (player.voiceOver.start(target, source, output)) {
                    showStatus(anchor, player)
                } else {
                    Toast.makeText(context, R.string.voice_over_video_changed, Toast.LENGTH_LONG).show()
                }
            }.create()
        AnchoredPlaybackDialog.show(anchor, dialog)
        if (dialog.isShowing) AppFonts.observeDialog(dialog)
    }

    fun showStatus(anchor: View, player: Player) {
        if (!anchor.isAttachedToWindow || !player.voiceOver.hasSession) return
        val builder = MaterialAlertDialogBuilder(PlayerPopupMenu.dialogContext(anchor))
        val context = builder.context
        val dialog = builder.setTitle(R.string.voice_over_title)
            .setMessage(message(context, player.voiceOver.state.value))
            .setNegativeButton(R.string.voice_over_stop) { _, _ -> player.voiceOver.stop() }
            .setPositiveButton(R.string.retry) { _, _ -> showConfiguration(anchor, player) }
            .setNeutralButton(R.string.close, null)
            .create()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var observer: Job? = null
        dialog.setOnShowListener {
            AppFonts.observeDialog(dialog)
            observer = scope.launch {
                player.voiceOver.state.collect { state ->
                    if (!state.hasSession) {
                        dialog.dismiss()
                        return@collect
                    }
                    dialog.setMessage(message(context, state))
                    val running = state.isRequesting || player.voiceOver.isPlaybackActive
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).apply {
                        visibility = if (running) View.VISIBLE else View.GONE
                        setText(if (state.isRequesting) R.string.cancel else R.string.voice_over_stop)
                    }
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).visibility = if (running) View.GONE else View.VISIBLE
                }
            }
        }
        AnchoredPlaybackDialog.show(anchor, dialog) {
            observer?.cancel()
            scope.cancel()
        }
        if (!dialog.isShowing) scope.cancel()
    }

    private fun message(context: android.content.Context, state: VoiceOverState): String {
        val text = when (state.phase) {
            VoiceOverPhase.IDLE -> R.string.voice_over_stopped

            VoiceOverPhase.STARTING -> R.string.voice_over_starting

            VoiceOverPhase.QUEUED -> R.string.voice_over_queued

            VoiceOverPhase.TRANSLATING -> R.string.voice_over_translating

            VoiceOverPhase.PREPARING -> R.string.voice_over_preparing

            VoiceOverPhase.PLAYING -> R.string.voice_over_playing

            VoiceOverPhase.PAUSED -> R.string.voice_over_paused

            VoiceOverPhase.BUFFERING -> R.string.voice_over_buffering

            VoiceOverPhase.ENDED -> R.string.voice_over_ended

            VoiceOverPhase.NEEDS_AUDIO_UPLOAD -> R.string.voice_over_needs_upload

            VoiceOverPhase.NEEDS_LOGIN -> R.string.voice_over_needs_login

            VoiceOverPhase.FAILED -> when (state.failure) {
                "network_error", "http_error" -> R.string.voice_over_network_error
                "timeout" -> R.string.voice_over_timeout
                "audio_playback_error", "invalid_audio_url" -> R.string.voice_over_audio_error
                "invalid_video_id", "invalid_duration", "unsupported_source_language", "unsupported_target_language" -> R.string.voice_over_unsupported
                else -> R.string.voice_over_provider_error
            }
        }
        val language = state.request?.targetLanguage?.let(VoiceOverMenu::languageName).orEmpty()
        val estimate = state.estimatedRemainingSeconds?.takeIf { state.isRequesting && it > 0 }
            ?.let { context.getString(R.string.voice_over_estimate, Localization.getDurationString(it)) }
            .orEmpty()
        return listOf(language, context.getString(text), estimate).filter(String::isNotBlank).joinToString("\n\n")
    }
}
