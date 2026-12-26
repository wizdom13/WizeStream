package org.schabi.newpipe.util

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.local.subscription.PodcastUrlDialog
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.util.urlfinder.UrlFinder

/** Link entry for services that offer public browsing but no anonymous keyword search. */
class OpenServiceLinkDialog : DialogFragment() {
    private var input: EditText? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val serviceId = requireArguments().getInt(SERVICE_ID)
        val service = ServiceList.all().firstOrNull { it.serviceId == serviceId }
            ?: return MissingServiceHelper.createDialog(this)
        val builder = MaterialAlertDialogBuilder(requireContext())
        val content = LayoutInflater.from(builder.context).inflate(R.layout.dialog_service_link, null)
        val inputLayout = content.findViewById<TextInputLayout>(R.id.service_link_input_layout)
        val editText = content.findViewById<EditText>(R.id.dialogEditText).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setText(savedInstanceState?.getString(INPUT) ?: requireArguments().getString(INPUT, ""))
        }
        editText.doAfterTextChanged { inputLayout.error = null }
        input = editText
        return builder
            .setTitle(R.string.open_link)
            .setMessage(
                if (serviceId == ServiceList.Vimeo.serviceId) {
                    getString(R.string.vimeo_link_entry_message)
                } else {
                    getString(R.string.service_keyword_search_unavailable, service.serviceInfo.name)
                }
            )
            .setView(content)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.feed_preview_open, null)
            .create().apply {
                setOnShowListener {
                    getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val url = linkFromInput(serviceId, editText.text.toString())
                        if (url == null) {
                            inputLayout.error = getString(R.string.unsupported_url)
                        } else {
                            NavigationHelper.openRouterActivity(requireContext(), url)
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
        private const val TAG = "open_service_link"
        private const val SERVICE_ID = "service_id"
        private const val INPUT = "entered_link"

        @JvmStatic
        fun showIfSearchUnsupported(manager: FragmentManager, serviceId: Int, query: String): Boolean {
            if (MissingServiceHelper.showIfMissing(manager, serviceId)) return true
            if (VimeoSearchSetupDialog.showIfRequired(manager, serviceId, query)) return true
            if (ServiceSearchSupport.supportsSearch(serviceId)) return false
            showForService(manager, serviceId, query)
            return true
        }

        fun showForService(manager: FragmentManager, serviceId: Int, query: String) {
            if (MissingServiceHelper.showIfMissing(manager, serviceId)) return
            if (serviceId == ServiceList.Podcasts.serviceId) {
                PodcastUrlDialog.showDialog(manager, initialUrl = query)
                return
            }
            if (!manager.isStateSaved && manager.findFragmentByTag(TAG) == null) {
                OpenServiceLinkDialog().apply {
                    arguments = Bundle().apply {
                        putInt(SERVICE_ID, serviceId)
                        putString(INPUT, linkFromInput(serviceId, query).orEmpty())
                    }
                }.show(manager, TAG)
            }
        }

        /** Vimeo public links use the same router as Share, even without keyword search access. */
        @JvmStatic
        fun openVimeoLinkIfPresent(context: Context, serviceId: Int, query: String): Boolean {
            if (serviceId != ServiceList.Vimeo.serviceId || !KidsMode.isSearchAllowed(context, serviceId)) return false
            val url = linkFromInput(serviceId, query) ?: return false
            NavigationHelper.openRouterActivity(context, url)
            return true
        }

        private fun linkFromInput(serviceId: Int, query: String): String? {
            val text = query.trim()
            if (text.isEmpty()) return null
            val url = if (serviceId == ServiceList.Vimeo.serviceId && text.any { it.isWhitespace() }) {
                UrlFinder.firstUrlFromInput(text) ?: return null
            } else {
                text
            }
            return url.takeIf { acceptsLink(serviceId, it) }
        }

        internal fun acceptsLink(serviceId: Int, url: String): Boolean = runCatching {
            NewPipe.getService(serviceId).getLinkTypeByUrl(url) != StreamingService.LinkType.NONE
        }.getOrDefault(false)
    }
}
