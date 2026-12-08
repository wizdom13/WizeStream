/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.local.media.Mp3MetadataCopy
import org.schabi.newpipe.local.media.Mp3MetadataExport
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

/** The document picker returns a new destination; the original is never edited in place. */
internal class LocalMp3MetadataEditor(
    private val fragment: Fragment,
    private val item: () -> PlayQueueItem
) {
    private var pending: Array<String>? = null
    private var dialog: AlertDialog? = null
    private var job: Job? = null
    private val createDocument = fragment.registerForActivityResult(
        ActivityResultContracts.CreateDocument("audio/mpeg")
    ) { destination ->
        val values = pending
        pending = null
        if (destination != null && values?.size == 7) export(destination, values)
    }

    fun restore(state: Bundle?) {
        pending = state?.getStringArray(STATE_KEY)?.takeIf { it.size == 7 }
    }

    fun save(state: Bundle) {
        pending?.let { state.putStringArray(STATE_KEY, it) }
    }

    fun closeDialog() {
        dialog?.dismiss()
        dialog = null
    }

    fun add(parent: LinearLayout, metadata: LocalMediaTechnicalMetadata, identity: String, profileId: String) {
        val sourceItem = item()
        if (identity.isBlank() || sourceItem.mimeType?.lowercase() !in setOf("audio/mpeg", "audio/mp3")) return
        parent.addView(
            MaterialButton(parent.context).apply {
                setText(R.string.local_mp3_edit_copy)
                setOnClickListener {
                    if (pending == null && job?.isActive != true &&
                        ProfileManager.getActiveProfileId(context) == profileId
                    ) {
                        show(sourceItem, metadata, identity, profileId)
                    }
                }
            }
        )
    }

    private fun show(sourceItem: PlayQueueItem, metadata: LocalMediaTechnicalMetadata, identity: String, profileId: String) {
        val context = fragment.requireContext()
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
        }
        val fields = listOf(
            R.string.local_mp3_edit_title to sourceItem.title,
            R.string.local_mp3_edit_artist to metadata.artist,
            R.string.local_mp3_edit_album to metadata.album,
            R.string.local_mp3_edit_genre to metadata.genre
        ).map { (label, value) ->
            EditText(context).apply {
                hint = context.getString(label)
                setSingleLine(true)
                filters = arrayOf(InputFilter.LengthFilter(Mp3MetadataCopy.MAX_FIELD_LENGTH))
                if (value.isNotBlank()) hint = "${context.getString(label)}: ${value.take(100)}"
                form.addView(this)
            }
        }
        closeDialog()
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.local_mp3_edit_copy)
            .setMessage(R.string.local_mp3_edit_message)
            .setView(ScrollView(context).apply { addView(form) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.local_mp3_edit_save) { _, _ ->
                val values = fields.map { it.text.toString().trim() }
                if (values.any { it.isNotEmpty() }) {
                    pending = (values + listOf(identity, profileId, sourceItem.url)).toTypedArray()
                    try {
                        createDocument.launch("edited-audio.mp3")
                    } catch (_: Exception) {
                        pending = null
                        Toast.makeText(context, R.string.local_mp3_edit_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun export(destination: Uri, values: Array<String>) {
        val context = fragment.context?.applicationContext ?: return
        // The picker may return after the player has advanced to a different item.
        val source = Uri.parse(values[6])
        val profileId = values[5]
        job = fragment.lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    require(ProfileManager.getActiveProfileId(context) == profileId)
                    Mp3MetadataExport.saveCopy(
                        context,
                        source,
                        destination,
                        values[4],
                        Mp3MetadataCopy.Changes(values[0], values[1], values[2], values[3])
                    ) {
                        ensureActive()
                        require(ProfileManager.getActiveProfileId(context) == profileId)
                    }
                }
                R.string.local_mp3_edit_saved
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                R.string.local_mp3_edit_failed
            }
            Toast.makeText(context, result, Toast.LENGTH_LONG).show()
        }
    }

    private companion object {
        const val STATE_KEY = "pending_mp3_metadata_copy"
    }
}
