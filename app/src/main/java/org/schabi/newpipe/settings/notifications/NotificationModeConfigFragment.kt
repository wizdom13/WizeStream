package org.schabi.newpipe.settings.notifications

import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.databinding.FragmentChannelsNotificationsBinding
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.local.feed.notifications.NotificationHelper
import org.schabi.newpipe.local.feed.notifications.NotificationWorker
import org.schabi.newpipe.local.feed.notifications.StickyNotificationSettings
import org.schabi.newpipe.local.subscription.SubscriptionManager
import org.schabi.newpipe.profiles.ProfileManager

/**
 * [NotificationModeConfigFragment] is a settings fragment
 * which allows changing the [NotificationMode] of all subscribed channels.
 * The [NotificationMode] can either be changed one by one or toggled for all channels.
 */
class NotificationModeConfigFragment : Fragment() {
    private var _binding: FragmentChannelsNotificationsBinding? = null
    private val binding get() = _binding!!

    private val disposables = CompositeDisposable()
    private var loader: Disposable? = null
    private var owner: String? = null
    private var confirmation: AlertDialog? = null
    private var bulkUpdating = false
    private lateinit var adapter: NotificationModeConfigAdapter
    private lateinit var subscriptionManager: SubscriptionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentChannelsNotificationsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        val profile = ProfileManager.getActiveProfileId(requireContext())
        if (owner != profile) {
            owner = profile
            subscriptionManager = SubscriptionManager(requireContext(), profile)
            binding.recyclerView.layoutManager = LinearLayoutManager(requireContext())
            adapter = NotificationModeConfigAdapter(::showNotificationConfigDialog)
            binding.recyclerView.adapter = adapter
            binding.recyclerView.isVisible = false
        }
        loadChannels()
    }

    private fun loadChannels() {
        loader?.dispose()
        binding.loading.isVisible = true
        binding.status.isVisible = false
        loader = subscriptionManager.subscriptions()
            .observeOn(Schedulers.computation())
            .map(::notificationRows)
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ rows ->
                adapter.submitList(rows)
                binding.loading.isVisible = false
                binding.recyclerView.isVisible = rows.isNotEmpty()
                binding.status.setText(R.string.no_channel_subscribed_yet)
                binding.status.setOnClickListener(null)
                binding.status.isClickable = false
                binding.status.isVisible = rows.isEmpty()
            }, { error ->
                Log.e("NotificationModeConfig", "Unable to load channel notifications", error)
                binding.loading.isVisible = false
                binding.recyclerView.isVisible = false
                binding.status.setText(R.string.channel_notification_load_error)
                binding.status.setOnClickListener { loadChannels() }
                binding.status.isVisible = true
            })
    }

    override fun onStop() {
        confirmation?.dismiss()
        confirmation = null
        loader?.dispose()
        loader = null
        super.onStop()
    }

    override fun onDestroyView() {
        owner = null
        binding.recyclerView.adapter = null
        _binding = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        disposables.dispose()
        super.onDestroy()
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        inflater.inflate(R.menu.menu_notifications_channels, menu)
    }

    private fun masterEnabled() = PreferenceManager.getDefaultSharedPreferences(requireContext())
        .getBoolean(getString(R.string.enable_streams_notifications), false)

    override fun onPrepareOptionsMenu(menu: Menu) {
        super.onPrepareOptionsMenu(menu)
        menu.findItem(R.id.action_pause_channel_notifications)?.setTitle(
            if (masterEnabled()) R.string.pause_channel_notifications else R.string.resume_channel_notifications
        )
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_pause_channel_notifications -> {
                val context = requireContext()
                val resume = !masterEnabled()
                if (resume && !NotificationHelper.areNotificationsEnabledOnDevice(context)) {
                    NotificationHelper.openSystemNotificationSettings(context)
                    return true
                }
                StickyNotificationSettings.setMasterEnabled(context, resume)
                if (resume) NotificationWorker.schedule(context) else NotificationWorker.cancel(context)
                val message = if (resume) R.string.channel_notifications_resumed else R.string.channel_notifications_paused
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                requireActivity().invalidateOptionsMenu()
                true
            }

            R.id.action_toggle_all -> {
                toggleAll()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun toggleAll() {
        if (bulkUpdating || !::adapter.isInitialized || !binding.recyclerView.isVisible) return
        if (confirmation?.isShowing == true) return
        val profile = owner ?: return
        val rows = adapter.currentList
        val newMode = NotificationModeBulkPolicy.nextMode(rows.map { it.notificationMode }) ?: return
        val ids = rows.filter { it.notificationMode != newMode }.map { it.id }.toSet()
        confirmation = confirmChannelModes(requireContext(), newMode, ids.size) {
            if (isResumed && !bulkUpdating && owner == profile && ProfileManager.getActiveProfileId(requireContext()) == profile &&
                rows == adapter.currentList
            ) {
                applyBulkChange(ids, newMode)
            }
        }
    }

    private fun applyBulkChange(ids: Set<Long>, @NotificationMode newMode: Int) {
        bulkUpdating = true
        disposables.add(
            subscriptionManager.updateSelectedNotificationModes(ids, newMode)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .doFinally { bulkUpdating = false }
                .subscribe({}, { error ->
                    Log.e("NotificationModeConfig", "Unable to update channel notifications", error)
                    if (isAdded) {
                        ErrorUtil.showSnackbar(
                            this,
                            ErrorInfo(error, UserAction.SOMETHING_ELSE, "Bulk notification settings")
                        )
                    }
                })
        )
    }

    private fun showNotificationConfigDialog(item: SubscriptionItem) {
        val dialogOwner = owner
        NotificationConfigDialog.show(
            this,
            item.title,
            item.notificationMode,
            item.notificationKeywords
        ) { mode, keywords ->
            if (owner == dialogOwner && view != null) updateNotificationSettings(item, mode, keywords)
        }
    }
    private fun updateNotificationSettings(
        item: SubscriptionItem,
        @NotificationMode mode: Int,
        keywords: String
    ) {
        disposables.add(
            subscriptionManager.updateNotificationSettings(
                item.serviceId,
                item.url,
                mode,
                keywords
            )
                .subscribeOn(Schedulers.io())
                .subscribe()
        )
    }
}

internal fun confirmChannelModes(
    context: android.content.Context,
    @NotificationMode mode: Int,
    count: Int,
    applyChange: () -> Unit
): AlertDialog {
    val enable = mode == NotificationMode.ENABLED
    val target = context.getString(if (enable) R.string.notification_mode_all_uploads else R.string.notification_mode_disabled)
    return MaterialAlertDialogBuilder(context)
        .setTitle(R.string.channel_notification_bulk_title)
        .setMessage(context.resources.getQuantityString(R.plurals.channel_notification_bulk_message, count, count, target))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(if (enable) R.string.channel_notification_bulk_enable else R.string.channel_notification_bulk_disable) { _, _ ->
            applyChange()
        }
        .show()
}
