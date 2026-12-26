/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.content.Context
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.util.external_communication.ShareUtils

/** Reusable, explicit text actions for metadata and list headers. */
object ContentTextActions {
    @JvmStatic
    fun canTranslate(text: String?, context: Context? = null): Boolean = ContentTranslationDialog.isAvailable(context) && !text.isNullOrBlank()

    @JvmStatic
    fun bindLongPress(owner: Fragment, view: TextView) {
        view.setOnLongClickListener { show(owner, view.text.toString()) }
    }

    @JvmStatic
    fun show(owner: Fragment, text: String?): Boolean {
        if (text.isNullOrBlank() || !owner.isAdded || owner.view == null) return false
        val context = owner.requireContext()
        if (!canTranslate(text, owner.context)) {
            ShareUtils.copyToClipboard(context, text)
            return true
        }
        val lifecycle = owner.viewLifecycleOwner.lifecycle
        val dialog = MaterialAlertDialogBuilder(context)
            .setItems(arrayOf(context.getString(R.string.content_copy_text), context.getString(R.string.comment_translate))) { _, index ->
                if (!owner.isAdded || owner.view == null) return@setItems
                if (index == 0) {
                    ShareUtils.copyToClipboard(owner.requireContext(), text)
                } else {
                    ContentTranslationDialog.show(owner, text)
                }
            }
            .create()
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                dialog.dismiss()
            }
        }
        lifecycle.addObserver(observer)
        dialog.setOnDismissListener { lifecycle.removeObserver(observer) }
        dialog.show()
        return true
    }
}
