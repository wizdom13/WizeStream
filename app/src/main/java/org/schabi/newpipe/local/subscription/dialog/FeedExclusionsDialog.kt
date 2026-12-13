/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription.dialog

import android.app.Dialog
import android.content.SharedPreferences
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckedTextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.databinding.DialogFeedExclusionsBinding
import org.schabi.newpipe.local.feed.FeedAllExclusions
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.subscription.FeedExclusionActions
import org.schabi.newpipe.local.subscription.FeedExclusionSelection
import org.schabi.newpipe.local.subscription.SubscriptionManager
import org.schabi.newpipe.local.subscription.SubscriptionServiceFilter
import org.schabi.newpipe.profiles.ProfileManager

class FeedExclusionsDialog : DialogFragment() {
    private val subscriptions = CompositeDisposable()
    private var binding: DialogFeedExclusionsBinding? = null
    private var loaded = false
    private var applying = false
    private val mutedMode get() = requireArguments().getBoolean(MUTED_MODE)
    private lateinit var selection: FeedExclusionSelection
    private lateinit var actions: FeedExclusionActions
    private lateinit var preferences: SharedPreferences
    private val rows = ChannelAdapter()
    private val profileId get() = requireArguments().getString(PROFILE)!!
    private val profileListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if ((key == null || key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY) && !actions.canEdit()) dismissAllowingStateLoss()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selection = FeedExclusionSelection(profileId, savedInstanceState?.getStringArrayList(SELECTED).orEmpty().toSet())
        selection.query = savedInstanceState?.getString(QUERY).orEmpty()
        actions = FeedExclusionActions(requireContext(), profileId)
        preferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext())
        val views = DialogFeedExclusionsBinding.inflate(LayoutInflater.from(builder.context))
        binding = views
        if (mutedMode) {
            views.excludedChannelsSummary.setText(R.string.muted_feed_channels_summary)
            views.excludedChannelsSearchLayout.hint = getString(R.string.muted_feed_channels_search)
        }
        views.excludedChannelsList.layoutManager = LinearLayoutManager(context)
        views.excludedChannelsList.adapter = rows
        views.excludedChannelsQuery.setText(selection.query)
        views.excludedChannelsQuery.doAfterTextChanged {
            selection.query = it?.toString().orEmpty()
            render()
        }
        return builder.setTitle(if (mutedMode) R.string.muted_feed_channels_title else R.string.feed_exclusions_title).setView(views.root)
            .setPositiveButton(if (mutedMode) R.string.feed_unmute_selected else R.string.feed_exclusions_restore, null)
            .setNeutralButton(R.string.subscription_select_all, null)
            .setNegativeButton(R.string.close, null).create()
    }

    override fun onStart() {
        super.onStart()
        if (!actions.canEdit()) {
            dismissAllowingStateLoss()
            return
        }
        preferences.registerOnSharedPreferenceChangeListener(profileListener)
        val dialog = requireDialog() as AlertDialog
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            selection.toggleVisible()
            render()
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { restoreSelection() }
        render()
        val channels = SubscriptionManager(requireContext(), profileId).getSubscriptionsForScope(FeedScope(FeedScope.ALL_SERVICES, 0))
        val updates = if (mutedMode) {
            channels.map { it to emptySet<String>() }
        } else {
            Flowable.combineLatest(channels, FeedAllExclusions.changes(requireContext(), profileId)) { rows, excluded -> rows to excluded }
        }
        subscriptions.add(
            updates.subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread())
                .subscribe({ (rows, excluded) ->
                    if (!actions.canEdit()) {
                        dismissAllowingStateLoss()
                    } else {
                        if (mutedMode) selection.updateMuted(rows) else selection.update(rows, excluded)
                        loaded = true
                        render()
                    }
                }, {
                    Toast.makeText(context, R.string.subscription_order_load_failed, Toast.LENGTH_LONG).show()
                })
        )
    }

    private fun render() {
        val views = binding ?: return
        val visible = selection.visible
        rows.update(visible)
        views.excludedChannelsList.isVisible = loaded && visible.isNotEmpty()
        views.excludedChannelsEmpty.isVisible = !loaded || visible.isEmpty()
        views.excludedChannelsEmpty.setText(
            when {
                !loaded -> if (mutedMode) R.string.muted_feed_channels_loading else R.string.feed_exclusions_loading
                selection.channels.isEmpty() -> if (mutedMode) R.string.muted_feed_channels_empty else R.string.feed_exclusions_empty
                else -> if (mutedMode) R.string.muted_feed_channels_no_matches else R.string.feed_exclusions_no_matches
            }
        )
        val count = selection.selectedKeys.size
        views.excludedChannelsSelection.text = resources.getQuantityString(R.plurals.feed_exclusions_selected, count, count)
        val dialog = dialog as? AlertDialog ?: return
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = loaded && count > 0 && !applying
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.apply {
            isEnabled = loaded && visible.isNotEmpty() && !applying
            setText(
                when {
                    selection.allVisibleSelected() && selection.query.isNotBlank() -> R.string.feed_exclusions_clear_matching
                    selection.allVisibleSelected() -> R.string.subscription_clear_selection
                    selection.query.isNotBlank() -> R.string.feed_exclusions_select_matching
                    else -> R.string.subscription_select_all
                }
            )
        }
    }

    private fun restoreSelection() {
        if (mutedMode) {
            unmuteSelection()
            return
        }
        val removed = actions.reinclude(selection.selectedKeys)
        if (removed.isEmpty()) return
        val host = activity?.findViewById<View>(android.R.id.content)
        val undo = actions
        val message = resources.getQuantityString(R.plurals.feed_exclusions_restored, removed.size, removed.size)
        dismiss()
        if (host != null) Snackbar.make(host, message, Snackbar.LENGTH_LONG).setAction(R.string.undo) { undo.undo(removed) }.show()
    }

    private fun unmuteSelection() {
        if (applying || !actions.canEdit()) return
        val ids = selection.channels.filter(selection::isSelected).map { it.uid }
        if (ids.isEmpty()) return
        applying = true
        render()
        subscriptions.add(
            SubscriptionManager(requireContext(), profileId).setFeedMuted(ids, false)
                .subscribe({
                    applying = false
                    if (isAdded && actions.canEdit()) {
                        dismiss()
                    }
                }, {
                    applying = false
                    if (isAdded && actions.canEdit()) {
                        render()
                        MaterialAlertDialogBuilder(requireContext())
                            .setMessage(R.string.muted_feed_channels_failed)
                            .setPositiveButton(R.string.ok, null)
                            .show()
                    }
                })
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(SELECTED, ArrayList(selection.selectedKeys))
        outState.putString(QUERY, selection.query)
    }

    override fun onStop() {
        preferences.unregisterOnSharedPreferenceChangeListener(profileListener)
        subscriptions.clear()
        super.onStop()
    }

    override fun onDestroyView() {
        binding?.excludedChannelsList?.adapter = null
        binding = null
        super.onDestroyView()
    }

    private inner class ChannelAdapter : RecyclerView.Adapter<ChannelHolder>() {
        private var channels: List<SubscriptionEntity> = emptyList()

        fun update(updated: List<SubscriptionEntity>) {
            channels = updated
            notifyDataSetChanged()
        }

        override fun getItemCount() = channels.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChannelHolder {
            val label = LayoutInflater.from(parent.context).inflate(android.R.layout.simple_list_item_multiple_choice, parent, false) as CheckedTextView
            val holder = ChannelHolder(label)
            label.setOnClickListener {
                channels.getOrNull(holder.bindingAdapterPosition)?.let(selection::toggle)
                render()
            }
            return holder
        }

        override fun onBindViewHolder(holder: ChannelHolder, position: Int) {
            val channel = channels[position]
            holder.label.text = getString(R.string.subscription_bulk_channel, channel.name ?: channel.url.orEmpty(), SubscriptionServiceFilter.name(holder.label.context, channel.serviceId))
            holder.label.isChecked = selection.isSelected(channel)
        }
    }

    private class ChannelHolder(val label: CheckedTextView) : RecyclerView.ViewHolder(label)

    companion object {
        private const val PROFILE = "profileId"
        private const val SELECTED = "selected"
        private const val QUERY = "query"
        private const val MUTED_MODE = "mutedMode"

        fun newInstance(profileId: String) = FeedExclusionsDialog().apply { arguments = bundleOf(PROFILE to profileId) }

        fun newMutedInstance(profileId: String) = FeedExclusionsDialog().apply {
            arguments = bundleOf(PROFILE to profileId, MUTED_MODE to true)
        }
    }
}
