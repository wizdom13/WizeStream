/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceHelper

/** One review and progress surface for manual checks, foreground prompts, and notifications. */
class PluginUpdateDialogFragment : DialogFragment() {
    private lateinit var status: TextView
    private lateinit var items: LinearLayout
    private val selected = linkedSetOf<String>()
    private val knownOffers = linkedSetOf<String>()
    private var current = PluginUpdateState()
    private var visibleOffers = emptyList<PluginUpdateOffer>()
    private var actionError: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selected += savedInstanceState?.getStringArrayList("selected").orEmpty()
        knownOffers += savedInstanceState?.getStringArrayList("known_offers").orEmpty()
        PluginUpdateCoordinator.observe(requireContext()).observe(this) { state ->
            current = state
            if (dialog?.isShowing == true) render()
        }
        if (savedInstanceState == null && arguments?.getBoolean("check") == true) {
            current = PluginUpdateCoordinator.state(requireContext())
            runCatching { startManualCheck() }
                .onFailure { actionError = it.message }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val padding = dp(24)
        status = TextView(context).apply {
            id = R.id.plugin_update_status
            setPadding(0, dp(12), 0, dp(12))
        }
        items = LinearLayout(context).apply {
            id = R.id.plugin_update_items
            orientation = LinearLayout.VERTICAL
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, 0, padding, 0)
            addView(status)
            addView(items)
        }
        val scroll = ScrollView(context).apply { addView(content) }
        return MaterialAlertDialogBuilder(context)
            .setTitle(R.string.plugin_updates_title)
            .setView(scroll)
            .setPositiveButton(R.string.plugin_updates_selected, null)
            .setNegativeButton(R.string.plugin_updates_later, null)
            .setNeutralButton(R.string.plugin_updates_check_now, null)
            .create()
    }

    override fun onStart() {
        super.onStart()
        PluginUpdateNotifications.dismiss(requireContext())
        current = PluginUpdateCoordinator.state(requireContext())
        val alert = dialog as AlertDialog
        alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (!canManage()) return@setOnClickListener
            runCatching {
                val batch = current.batch
                if (batch?.finished == true && batch.restartRequired) {
                    PluginUpdateCoordinator.dismissBatch(requireContext(), batch.id)
                    NavigationHelper.restartApp(requireActivity())
                } else if (batch == null && visibleOffers.isEmpty()) {
                    startManualCheck()
                } else if (batch == null && !current.checking) {
                    val accepted = visibleOffers.filter { it.id in selected }
                    if (accepted.isNotEmpty()) {
                        PluginUpdateCoordinator.acceptUpdates(requireContext(), accepted)
                        PluginUpdateCoordinator.remindLater(requireContext(), visibleOffers.filter { it.id !in selected })
                    }
                }
            }.onFailure { actionError = it.message }
            current = PluginUpdateCoordinator.state(requireContext())
            render()
        }
        alert.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            deferOrDismiss()
            dismiss()
        }
        alert.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            if (!canManage()) return@setOnClickListener
            runCatching {
                actionError = null
                val batch = current.batch
                if (batch != null && !batch.finished) {
                    PluginUpdateCoordinator.stopRemainingUpdates(requireContext(), batch.id)
                } else {
                    startManualCheck()
                }
            }.onFailure { actionError = it.message }
            current = PluginUpdateCoordinator.state(requireContext())
            render()
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        if (!canManage()) dismissAllowingStateLoss()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList("known_offers", ArrayList(knownOffers))
        outState.putStringArrayList("selected", ArrayList(selected))
    }

    override fun onCancel(dialog: DialogInterface) {
        deferOrDismiss()
        super.onCancel(dialog)
    }

    private fun deferOrDismiss() {
        if (!canManage()) return
        val batch = current.batch
        if (batch?.finished == true) {
            PluginUpdateCoordinator.dismissBatch(requireContext(), batch.id)
        } else if (batch == null) {
            PluginUpdateCoordinator.remindLater(requireContext(), visibleOffers)
        }
    }

    private fun startManualCheck() {
        if (current.checking || current.batch?.finished == false) return
        current.batch?.takeIf { it.finished }?.let { PluginUpdateCoordinator.dismissBatch(requireContext(), it.id) }
        arguments?.putBoolean("automatic", false)
        actionError = null
        PluginUpdateCoordinator.checkNow(requireContext())
    }

    private fun render() {
        val alert = dialog as? AlertDialog ?: return
        if (!canManage()) {
            dismissAllowingStateLoss()
            return
        }
        val batch = current.batch
        val offered = if (arguments?.getBoolean("automatic") == true) current.promptOffers else current.offers
        val onlyPlugin = arguments?.getString("plugin")
        visibleOffers = offered.filter { onlyPlugin == null || it.installed.pluginId == onlyPlugin }
        val visibleIds = visibleOffers.mapTo(linkedSetOf()) { it.id }
        // Select newly discovered offers, but retain deliberate deselections for unchanged offers.
        selected.retainAll(visibleIds)
        selected += visibleIds - knownOffers
        knownOffers.clear()
        knownOffers += visibleIds
        items.removeAllViews()
        status.text = buildString {
            append(
                getString(
                    when {
                        batch != null && !batch.finished -> R.string.plugin_updates_in_progress
                        batch != null -> R.string.plugin_updates_finished
                        current.checking -> R.string.plugin_updates_checking
                        visibleOffers.isEmpty() && current.checkFailures.isNotEmpty() -> R.string.plugin_updates_check_failures
                        visibleOffers.isEmpty() -> R.string.plugin_updates_none
                        else -> R.string.plugin_updates_prompt
                    }
                )
            )
            if (batch?.finished == true && batch.restartRequired) append("\n\n" + getString(R.string.plugin_updates_restart_message))
            if (batch == null && !current.checking && visibleOffers.isEmpty()) {
                append("\n\n" + getString(R.string.plugin_updates_no_offer_help))
            }
            if (current.checkFailures.isNotEmpty() && batch == null) {
                if (visibleOffers.isNotEmpty()) append("\n\n" + getString(R.string.plugin_updates_check_failures))
                current.checkFailures.forEach { (source, error) -> append("\n\n$source\n${error.take(300)}") }
            }
            actionError?.let { append("\n\n$it") }
        }
        if (batch == null) {
            visibleOffers.forEach { offer ->
                val check = MaterialCheckBox(requireContext()).apply {
                    text = offerLabel(offer)
                    isChecked = offer.id in selected
                    setPadding(0, dp(6), 0, dp(6))
                    isEnabled = !current.checking
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selected += offer.id else selected -= offer.id
                        alert.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = !current.checking && selected.isNotEmpty()
                    }
                }
                addRow(offer.installed.pluginId, check)
            }
        } else {
            batch.items.forEach { result ->
                val label = when (result.status) {
                    PluginUpdateStatus.PENDING -> getString(R.string.plugin_updates_pending)
                    PluginUpdateStatus.INSTALLING -> getString(R.string.plugin_updates_installing, result.offer.installed.name)
                    PluginUpdateStatus.UPDATED -> getString(if (batch.restartRequired) R.string.plugin_updates_installed else R.string.plugin_updates_updated)
                    PluginUpdateStatus.FAILED -> getString(R.string.plugin_updates_failed, result.error.orEmpty())
                    PluginUpdateStatus.SKIPPED -> getString(R.string.plugin_updates_skipped, result.error ?: getString(R.string.plugin_updates_canceled))
                }
                addRow(
                    result.offer.installed.pluginId,
                    TextView(requireContext()).apply {
                        text = offerLabel(result.offer) + "\n" + label
                        setPadding(0, dp(12), 0, dp(12))
                    }
                )
            }
        }
        alert.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            visibility = if (batch == null || batch.finished && batch.restartRequired) View.VISIBLE else View.GONE
            setText(
                when {
                    batch != null -> R.string.plugin_updates_restart_now
                    visibleOffers.isEmpty() -> R.string.plugin_updates_check_now
                    else -> R.string.plugin_updates_selected
                }
            )
            isEnabled = batch != null || !current.checking && (visibleOffers.isEmpty() || selected.isNotEmpty())
        }
        alert.getButton(AlertDialog.BUTTON_NEGATIVE).setText(
            if (batch?.finished == true && !batch.restartRequired) R.string.ok else R.string.plugin_updates_later
        )
        alert.getButton(AlertDialog.BUTTON_NEUTRAL).apply {
            visibility = if (batch == null && visibleOffers.isEmpty()) View.GONE else View.VISIBLE
            setText(if (batch == null || batch.finished) R.string.plugin_updates_check_now else R.string.plugin_updates_download_cancel)
            isEnabled = if (batch == null || batch.finished) !current.checking else !batch.stopRequested
        }
    }

    private fun offerLabel(offer: PluginUpdateOffer): String = offer.installed.name + "\n" +
        getString(R.string.plugin_updates_versions, offer.installed.versionName, offer.entry.versionName) + "\n" +
        getString(R.string.plugin_updates_source, offer.repositoryUrl)

    private fun addRow(pluginId: String, content: View) {
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        row.addView(
            ImageView(requireContext()).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                val serviceId = PluginManager.getServiceIdByPluginId(pluginId)
                if (serviceId == null) setImageResource(R.drawable.ic_extension) else setImageDrawable(ServiceHelper.getIconDrawable(context, serviceId))
            },
            LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(12) }
        )
        row.addView(content, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        items.addView(row)
    }

    private fun canManage(): Boolean = isAdded && PluginManager.isEnabled(requireContext()) && PluginManager.canManage(requireContext())

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val TAG = "PluginUpdateReview"

        fun show(manager: FragmentManager, checkNow: Boolean = false, pluginId: String? = null, automatic: Boolean = false) {
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            PluginUpdateDialogFragment().apply {
                arguments = Bundle().apply {
                    putBoolean("check", checkNow)
                    putBoolean("automatic", automatic)
                    putString("plugin", pluginId)
                }
            }.show(manager, TAG)
        }
    }
}
