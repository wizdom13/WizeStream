package org.schabi.newpipe.local.subscription

import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceHelper

internal class SubscriptionBulkActions(
    private val fragment: Fragment,
    private val manager: SubscriptionManager
) {
    private val disposables = CompositeDisposable()
    private var dialog: AlertDialog? = null
    private var busy = false
    private var generation = 0
    private val profileId = ProfileManager.getActiveProfileId(fragment.requireContext())

    fun show(query: String, serviceId: Int = SubscriptionServiceFilter.FOLLOW_SELECTED) {
        if (busy || fragment.view == null) return
        close()
        val request = request(serviceId)
        busy = true
        disposables.add(
            manager.getSubscriptionsForScope(request.scope, filterQuery = query)
                .firstOrError()
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ channels ->
                    if (request.generation != generation) return@subscribe
                    busy = false
                    if (isCurrent(request)) {
                        showPicker(channels.sortedBy { it.name.orEmpty().lowercase() }, request)
                    }
                }, { error ->
                    if (request.generation != generation) return@subscribe
                    busy = false
                    if (isCurrent(request)) showError(error)
                })
        )
    }

    private fun showPicker(channels: List<SubscriptionEntity>, request: Request) {
        if (channels.isEmpty()) {
            Toast.makeText(fragment.requireContext(), R.string.subscription_bulk_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = channels.map {
            fragment.getString(
                R.string.subscription_bulk_channel,
                it.name ?: it.url.orEmpty(),
                ServiceHelper.getNameOfServiceById(it.serviceId)
            )
        }.toTypedArray()
        dialog?.dismiss()
        val picker = SubscriptionSelectionDialog.create(fragment.requireContext(), labels) { selected ->
            confirm(channels.filterIndexed { index, _ -> selected[index] }, request)
        }
        dialog = picker
        picker.show()
    }

    fun confirm(channels: List<SubscriptionEntity>, serviceId: Int = SubscriptionServiceFilter.FOLLOW_SELECTED) {
        if (busy || channels.isEmpty() || fragment.view == null) return
        close()
        confirm(channels, request(serviceId))
    }

    private fun confirm(channels: List<SubscriptionEntity>, request: Request) {
        if (busy || channels.isEmpty() || !isCurrent(request)) return
        val ids = channels.filter { it.profileId == profileId }.map { it.uid }.distinct()
        if (ids.isEmpty()) return
        dialog?.dismiss()
        dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(R.string.subscription_bulk_unsubscribe)
            .setMessage(
                fragment.resources.getQuantityString(
                    R.plurals.subscription_bulk_confirm,
                    ids.size,
                    ids.size
                )
            )
            .setPositiveButton(R.string.unsubscribe) { _, _ ->
                if (!isCurrent(request)) return@setPositiveButton
                busy = true
                disposables.add(
                    manager.deleteSubscriptions(ids)
                        .subscribe({
                            if (request.generation != generation) return@subscribe
                            busy = false
                            if (isCurrent(request)) {
                                Toast.makeText(
                                    fragment.requireContext(),
                                    R.string.subscription_bulk_done,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }, { error ->
                            if (request.generation != generation) return@subscribe
                            busy = false
                            if (isCurrent(request)) showError(error)
                        })
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun request(serviceId: Int) = Request(
        generation,
        fragment.requireView(),
        serviceId,
        SubscriptionServiceFilter.scope(fragment.requireContext(), serviceId)
    )

    private fun isCurrent(request: Request): Boolean = request.generation == generation &&
        fragment.view === request.view &&
        ProfileManager.getActiveProfileId(fragment.requireContext()) == profileId &&
        SubscriptionServiceFilter.scope(fragment.requireContext(), request.serviceId) == request.scope &&
        !fragment.parentFragmentManager.isStateSaved

    private fun showError(error: Throwable) {
        if (fragment.view != null) {
            ErrorUtil.showSnackbar(
                fragment,
                ErrorInfo(error, UserAction.SUBSCRIPTION_CHANGE, "Removing selected subscriptions")
            )
        }
    }

    fun close() {
        generation++
        dialog?.dismiss()
        dialog = null
        disposables.clear()
        busy = false
    }

    private data class Request(val generation: Int, val view: View, val serviceId: Int, val scope: FeedScope)
}
