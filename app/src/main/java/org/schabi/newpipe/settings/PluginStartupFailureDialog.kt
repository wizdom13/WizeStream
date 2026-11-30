/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.util.external_communication.ShareUtils

internal object PluginStartupFailureDialog {
    fun show(fragment: Fragment, report: String): AlertDialog? {
        val context = fragment.context ?: return null
        val owner = fragment.viewLifecycleOwnerLiveData.value ?: return null
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || !PluginManager.canManage(context)) return null
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.plugin_startup_details)
            .setMessage(report)
            .setPositiveButton(R.string.ok, null)
            .setNeutralButton(R.string.plugins_error_copy, null)
            .create()
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = dialog.dismiss()
        }
        owner.lifecycle.addObserver(observer)
        dialog.setOnDismissListener { owner.lifecycle.removeObserver(observer) }
        dialog.show()
        dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            if (PluginManager.canManage(context)) ShareUtils.copyToClipboard(context, report)
        }
        return dialog
    }
}
