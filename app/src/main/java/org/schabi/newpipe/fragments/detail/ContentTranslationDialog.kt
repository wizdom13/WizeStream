/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.disposables.Disposable
import org.schabi.newpipe.R
import org.schabi.newpipe.util.CommentTranslationProvider
import org.schabi.newpipe.util.CommentTranslationProvider.Failure
import org.schabi.newpipe.util.OfflineTranslator

/** User-initiated, service-independent translation. Never replaces the source text or links. */
class ContentTranslationDialog : DialogFragment() {
    private var request: Disposable? = null
    private var generation = 0L
    private var result: CharSequence? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog = MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.comment_show_translation)
        .setMessage(R.string.comment_translating)
        .setPositiveButton(android.R.string.ok, null)
        .create()

    override fun onStart() {
        super.onStart()
        val currentDialog = dialog as? AlertDialog ?: return
        result?.let {
            render(currentDialog, it)
            return
        }
        val text = requireArguments().getString(ARG_TEXT).orEmpty()
        if (text.length > MAX_TEXT_LENGTH) {
            render(currentDialog, getString(R.string.content_translation_too_long))
            return
        }
        if (text.isBlank()) {
            render(currentDialog, getString(R.string.content_translation_language_undetected))
            return
        }
        val token = ++generation
        request = CommentTranslationProvider.requestTranslation(
            requireContext(),
            text,
            object : CommentTranslationProvider.Callback {
                override fun onSuccess(translatedText: String) {
                    complete(token, translatedText)
                }

                override fun onFailure(failure: Failure) {
                    complete(token, getString(failureMessage(failure)))
                }
            }
        )
    }

    private fun complete(token: Long, text: CharSequence) {
        if (token != generation || !isAdded) return
        val currentDialog = dialog as? AlertDialog ?: return
        result = text
        render(currentDialog, text)
    }

    private fun render(currentDialog: AlertDialog, text: CharSequence) {
        currentDialog.setMessage(text)
        currentDialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    private fun cancelRequest() {
        generation++
        request?.dispose()
        request = null
    }

    override fun onStop() {
        cancelRequest()
        super.onStop()
    }

    override fun onDismiss(dialog: DialogInterface) {
        cancelRequest()
        super.onDismiss(dialog)
    }

    companion object {
        private const val ARG_TEXT = "text"
        private const val TAG = "content_translation"
        internal const val MAX_TEXT_LENGTH = 16_000

        @JvmStatic
        fun isAvailable(context: Context?): Boolean = CommentTranslationProvider.isAvailableOnPlatform() ||
            (context != null && OfflineTranslator.enabled(context))

        @JvmStatic
        fun show(owner: Fragment, text: String) {
            if (!isAvailable(owner.context) || !owner.isAdded) return
            // A DialogFragment may own a visible dialog without an inflated Fragment view.
            if (owner.view == null && (owner as? DialogFragment)?.dialog?.isShowing != true) return
            val manager = owner.childFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            ContentTranslationDialog().apply {
                // Keep even oversized input bounded in saved fragment arguments.
                arguments = bundleOf(ARG_TEXT to text.take(MAX_TEXT_LENGTH + 1))
            }.showNow(manager, TAG)
        }

        internal fun dismissForOwner(owner: Fragment) {
            if (!owner.isAdded) return
            (owner.childFragmentManager.findFragmentByTag(TAG) as? ContentTranslationDialog)?.dismissAllowingStateLoss()
        }

        internal fun failureMessage(failure: Failure): Int = when (failure) {
            Failure.LANGUAGE_UNDETECTED -> R.string.content_translation_language_undetected
            Failure.ALREADY_TARGET_LANGUAGE -> R.string.content_translation_same_language
            Failure.ON_DEVICE_UNAVAILABLE -> R.string.comment_translation_unavailable
            Failure.TRANSLATION_FAILED -> R.string.content_translation_failed
        }
    }
}
