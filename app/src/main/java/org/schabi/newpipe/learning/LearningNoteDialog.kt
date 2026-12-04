/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.learning

import android.content.Context
import android.view.LayoutInflater
import android.view.WindowManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.function.LongConsumer
import org.schabi.newpipe.R
import org.schabi.newpipe.database.learning.model.LearningNoteEntity
import org.schabi.newpipe.databinding.DialogLearningNoteBinding

object LearningNoteDialog {
    @JvmStatic
    fun show(
        context: Context,
        initialTimestampMillis: Long,
        existing: LearningNoteEntity? = null,
        onSave: LearningNoteSaveListener
    ) = showWithSeek(context, initialTimestampMillis, existing, null, onSave)

    @JvmStatic
    fun showWithSeek(
        context: Context,
        initialTimestampMillis: Long,
        existing: LearningNoteEntity?,
        onSeek: LongConsumer?,
        onSave: LearningNoteSaveListener
    ) {
        val binding = DialogLearningNoteBinding.inflate(LayoutInflater.from(context))
        binding.learningNoteTimestamp.setText(
            LearningNoteTime.format(existing?.timestampMillis ?: initialTimestampMillis)
        )
        binding.learningNoteText.setText(existing?.noteText.orEmpty())
        NoteTextActions.install(binding.learningNoteText, onSeek, null)
        binding.learningNoteTimestamp.setOnLongClickListener {
            val time = LearningNoteTime.parse(binding.learningNoteTimestamp.text.toString())
            if (time == null || onSeek == null) {
                false
            } else {
                onSeek.accept(time)
                true
            }
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(if (existing == null) R.string.learning_note_add else R.string.learning_note_edit)
            .setView(binding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val timestamp = LearningNoteTime.parse(
                    binding.learningNoteTimestamp.text?.toString().orEmpty()
                )
                val text = binding.learningNoteText.text?.toString()?.trim().orEmpty()
                binding.learningNoteTimestampLayout.error = if (timestamp == null) {
                    context.getString(R.string.learning_note_timestamp_error)
                } else {
                    null
                }
                binding.learningNoteTextLayout.error = when {
                    text.isEmpty() -> context.getString(R.string.learning_note_empty_error)

                    text.length > LearningNoteManager.MAX_NOTE_LENGTH -> context.getString(
                        R.string.learning_note_too_long_error,
                        LearningNoteManager.MAX_NOTE_LENGTH
                    )

                    else -> null
                }
                if (timestamp != null && text.isNotEmpty() &&
                    text.length <= LearningNoteManager.MAX_NOTE_LENGTH
                ) {
                    onSave.onSave(timestamp, text)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
    }
}
