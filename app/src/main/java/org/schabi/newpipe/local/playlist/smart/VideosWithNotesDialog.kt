/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.playlist.smart

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.stream.StreamWithState
import org.schabi.newpipe.database.stream.model.StreamStateEntity
import org.schabi.newpipe.learning.LearningMode
import org.schabi.newpipe.local.dialog.PlaylistDialog
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ContentBlockingHelper
import org.schabi.newpipe.util.NavigationHelper

/** A read-only collection. Only a deliberate copy creates playlist entries. */
class VideosWithNotesDialog : DialogFragment() {
    private val work = CompositeDisposable()
    private val profile get() = requireArguments().getString("profile")!!
    private lateinit var rows: ArrayAdapter<String>
    private var videos = emptyList<StreamWithState>()

    private fun valid() = isAdded && profile == ProfileManager.getActiveProfileId(requireContext()) && available(requireContext())

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        rows = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, mutableListOf())
        return MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.videos_with_notes)
            .setAdapter(rows, null)
            .setPositiveButton(R.string.smart_playlist_play, null)
            .setNeutralButton(R.string.videos_with_notes_copy, null)
            .setNegativeButton(R.string.close, null)
            .create()
    }

    override fun onStart() {
        super.onStart()
        if (!valid()) {
            dismiss()
            return
        }
        val context = requireContext()
        val dialog = requireDialog() as AlertDialog
        val play = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val copy = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        play.isEnabled = false
        copy.isEnabled = false
        play.setOnClickListener { playFrom(0) }
        copy.setOnClickListener { copyToPlaylist(videos) }
        dialog.listView.setOnItemClickListener { _, _, index, _ -> playFrom(index) }
        dialog.listView.setOnItemLongClickListener { _, _, index, _ ->
            videos.getOrNull(index)?.let { copyToPlaylist(listOf(it)) }
            true
        }
        val personal = ProfileManager.hasOnlyOriginalProfile(context)
        val results = NewPipeDatabase.getInstance(context).smartPlaylistDAO().videosWithNotes(profile, personal)
        work.add(
            results.subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread()).subscribe({ found ->
                if (!valid() || personal && !ProfileManager.hasOnlyOriginalProfile(context)) {
                    dismissAllowingStateLoss()
                    return@subscribe
                }
                val blocking = ContentBlockingHelper.getRules(context, ContentBlockingHelper.Target.REMOTE_PLAYLISTS)
                videos = found.filterNot { blocking.isBlocked(it.stream.toStreamInfoItem()) }
                rows.clear()
                rows.addAll(videos.map { "${it.stream.title}\n${it.stream.uploader}" })
                dialog.setTitle(
                    if (videos.isEmpty()) {
                        getString(R.string.videos_with_notes_empty)
                    } else {
                        getString(R.string.smart_playlist_count, getString(R.string.videos_with_notes), videos.size)
                    }
                )
                play.isEnabled = videos.isNotEmpty()
                copy.isEnabled = videos.isNotEmpty()
            }, {
                Toast.makeText(context, R.string.general_error, Toast.LENGTH_LONG).show()
                dismissAllowingStateLoss()
            })
        )
    }

    private fun playFrom(index: Int) {
        if (!valid()) return
        val selected = videos.getOrNull(index) ?: return
        val queue = LocalMediaPlayQueue(videos.map { it.stream.toPlayQueueItem() }, index, true)
        selected.stateProgressMillis?.let {
            if (!StreamStateEntity(selected.stream.uid, it, profile).isFinished(selected.stream.duration)) {
                queue.setRecovery(index, it)
            }
        }
        NavigationHelper.playOnMainPlayer(requireActivity() as AppCompatActivity, queue)
        dismiss()
    }

    private fun copyToPlaylist(selection: List<StreamWithState>) {
        if (!valid() || selection.isEmpty()) return
        work.add(
            PlaylistDialog.createCorrespondingDialog(requireContext(), selection.map { it.stream.copy() }) { picker ->
                if (valid() && !parentFragmentManager.isStateSaved) picker.show(parentFragmentManager, "PlaylistDialog")
            }
        )
    }

    override fun onStop() {
        work.clear()
        rows.clear()
        videos = emptyList()
        super.onStop()
    }

    companion object {
        private const val TAG = "videos-with-notes"

        @JvmStatic
        fun available(context: Context) = LearningMode.areNotesEnabled(context) && !KidsMode.requiresParentAccess(context) &&
            !IncognitoMode.isEnabled(context) && LearningMode.showsNoteCollection(context, ProfileManager.getActiveProfileId(context))

        @JvmStatic
        fun show(manager: FragmentManager, context: Context) {
            if (!available(context) || manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            VideosWithNotesDialog().apply { arguments = bundleOf("profile" to ProfileManager.getActiveProfileId(context)) }.show(manager, TAG)
        }
    }
}
