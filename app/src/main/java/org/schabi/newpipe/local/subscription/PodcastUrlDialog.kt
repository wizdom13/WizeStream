/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.app.Dialog
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper

/** Explicit feed entry leaves discovery and subscription decisions on the normal channel page. */
class PodcastUrlDialog : DialogFragment() {
    private var input: EditText? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val profile = requireArguments().getString(PROFILE) ?: ProfileManager.getActiveProfileId(requireContext()).also {
            requireArguments().putString(PROFILE, it)
        }
        val builder = MaterialAlertDialogBuilder(requireContext())
        val content = LayoutInflater.from(builder.context).inflate(R.layout.dialog_podcast_url, null)
        val inputLayout = content.findViewById<TextInputLayout>(R.id.podcast_url_input_layout)
        val field = content.findViewById<EditText>(R.id.dialogEditText).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setText(savedInstanceState?.getString(INPUT) ?: requireArguments().getString(INPUT).orEmpty())
        }
        field.doAfterTextChanged { inputLayout.error = null }
        input = field
        return builder
            .setTitle(R.string.podcast_add)
            .setMessage(R.string.podcast_add_message)
            .setView(content)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.feed_preview_open, null)
            .create().apply {
                setOnShowListener {
                    getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val context = requireContext()
                        if (profile != ProfileManager.getActiveProfileId(context) || ProfileManager.getProfile(context, profile) == null) {
                            Toast.makeText(context, R.string.podcast_profile_changed, Toast.LENGTH_LONG).show()
                            dismiss()
                            return@setOnClickListener
                        }
                        if (!KidsMode.isSubscriptionAllowed(context, ServiceList.Podcasts.serviceId)) return@setOnClickListener
                        val channelUrl = runCatching { RssLinks.channelUrl(field.text.toString().trim()) }.getOrNull()
                        if (channelUrl == null) {
                            inputLayout.error = getString(R.string.podcast_feed_url_invalid)
                        } else {
                            NavigationHelper.openChannelFragment(parentFragmentManager, ServiceList.Podcasts.serviceId, channelUrl, "")
                            dismiss()
                        }
                    }
                }
            }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(INPUT, input?.text?.toString().orEmpty())
    }

    override fun onDestroyView() {
        input = null
        super.onDestroyView()
    }

    companion object {
        private const val TAG = "podcast_url"
        private const val INPUT = "feed_url"
        private const val PROFILE = "profile_id"

        @JvmStatic
        @JvmOverloads
        fun showDialog(manager: FragmentManager, profileId: String? = null, initialUrl: String = "") {
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            val value = runCatching { RssLinks.feedUrl(initialUrl) }.getOrDefault(initialUrl)
            PodcastUrlDialog().apply { arguments = bundleOf(PROFILE to profileId, INPUT to value) }.show(manager, TAG)
        }
    }
}
