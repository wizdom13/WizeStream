/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.app.Dialog
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.plugin.PluginNsfwPreferences
import org.schabi.newpipe.profiles.ProfileManager

/** The switch remains off until this dialog's explicit adult confirmation is accepted. */
class PluginNsfwConsentDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog = MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.plugins_nsfw_warning_title)
        .setMessage(R.string.plugins_nsfw_warning_message)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.plugins_nsfw_warning_accept) { _, _ ->
            if (!isAdded || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@setPositiveButton
            arguments?.getString(PROFILE)?.let { PluginNsfwPreferences.confirmAdult(requireContext(), it) }
            parentFragmentManager.setFragmentResult(TAG, Bundle.EMPTY)
        }
        .create()

    companion object {
        const val TAG = "plugins-nsfw-age-confirmation"
        private const val PROFILE = "profile"

        fun show(fragment: Fragment) {
            val context = fragment.context ?: return
            if (!PluginNsfwPreferences.canEnable(context)) return
            val manager = fragment.childFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            PluginNsfwConsentDialog().apply {
                arguments = Bundle().apply { putString(PROFILE, ProfileManager.getActiveProfileId(context)) }
            }.showNow(manager, TAG)
        }
    }
}
