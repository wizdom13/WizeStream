/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.local.feed.FeedAttention
import org.schabi.newpipe.local.feed.service.ChannelFeedRefreshRequest
import org.schabi.newpipe.local.feed.service.FeedLoadManager
import org.schabi.newpipe.local.subscription.SubscriptionViewModel.AttentionTarget
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.NavigationHelper

/** View-scoped actions. A failed or abandoned retry must never remove a subscription. */
internal class SubscriptionAttentionActions(
    private val fragment: Fragment,
    private val profile: String,
    private val subscriptions: SubscriptionManager,
    private val busy: (Boolean) -> Unit
) {
    private val app = fragment.requireContext().applicationContext
    private val details = FeedAttention(app, profile)
    private val work = CompositeDisposable()
    private var retry: Disposable? = null
    private var dialog: AlertDialog? = null

    private fun current() = fragment.view != null && fragment.isAdded && ProfileManager.getActiveProfileId(app) == profile

    fun show(target: AttentionTarget) {
        val channel = target.channel
        if (!current() || channel.profileId != profile) return
        val context = fragment.requireContext()
        val modes = listOf(SubscriptionEntity.YOUTUBE_MODE_REGULAR, SubscriptionEntity.YOUTUBE_MODE_MUSIC)
            .filter { target.modeMask and it != 0 }
        val message = modes.joinToString("\n\n") { mode ->
            val detail = details.read(channel.uid, mode)
            val last = detail.lastSuccess?.let {
                context.getString(R.string.feed_attention_previous, Localization.relativeTime(it))
            } ?: context.getString(R.string.feed_attention_unknown)
            val prefix = if (channel.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID && channel.youtubeModeMask == SubscriptionEntity.YOUTUBE_MODE_ALL) {
                (if (mode == SubscriptionEntity.YOUTUBE_MODE_MUSIC) context.getString(R.string.youtube_music) else "YouTube") + "\n"
            } else {
                ""
            }
            prefix + context.getString(detail.reason.label) + "\n" + last
        }
        dialog?.dismiss()
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(channel.name ?: channel.url)
            .setMessage(message)
            .setPositiveButton(R.string.retry) { _, _ -> retry(listOf(target)) }
            .setNeutralButton(R.string.feed_attention_open) { _, _ ->
                if (current()) {
                    NavigationHelper.openChannelFragment(
                        fragment.requireActivity().supportFragmentManager,
                        channel.serviceId,
                        channel.url.orEmpty(),
                        channel.name.orEmpty()
                    )
                }
            }
            .setNegativeButton(R.string.unsubscribe) { _, _ -> confirmRemoval(channel) }
            .show().also { it.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = retry?.isDisposed != false }
    }

    private fun confirmRemoval(channel: SubscriptionEntity) {
        if (!current()) return
        val bothModes = channel.serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID && channel.youtubeModeMask == SubscriptionEntity.YOUTUBE_MODE_ALL
        val prompt = if (bothModes) R.string.feed_attention_remove_both else R.string.feed_attention_unsubscribe
        dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setMessage(fragment.getString(prompt, channel.name ?: channel.url))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.unsubscribe) { _, _ ->
                if (current()) {
                    work.add(
                        subscriptions.deleteSubscriptions(listOf(channel.uid)).subscribe(
                            { if (current()) Toast.makeText(app, R.string.channel_unsubscribed, Toast.LENGTH_SHORT).show() },
                            { if (current()) ErrorUtil.showUiErrorSnackbar(fragment, "Removing subscription", it) }
                        )
                    )
                }
            }
            .show()
    }

    fun retry(targets: Collection<AttentionTarget>) {
        if (!current() || retry?.isDisposed == false || targets.isEmpty()) return
        val requests = targets.filter { it.channel.profileId == profile && !it.channel.url.isNullOrBlank() }
            .map { ChannelFeedRefreshRequest.from(it.channel).copy(retryMask = it.modeMask) }
        if (requests.isEmpty()) return
        busy(true)
        Toast.makeText(app, R.string.feed_attention_retrying, Toast.LENGTH_SHORT).show()
        // Check again when each queued request begins. A regular feed refresh may
        // have repaired some entries since the user pressed Retry all.
        retry = Observable.fromIterable(requests)
            .takeWhile { ProfileManager.getActiveProfileId(app) == profile }
            .concatMapSingle { request ->
                Single.defer {
                    val dao = NewPipeDatabase.getInstance(app).feedDAO()
                    val mask = dao.getRefreshUpdates(profile, request.subscriptionId, request.updateMode)
                        .filter { it.lastUpdated == null }
                        .fold(0) { result, row -> result or row.youtubeModeMask }
                    if (mask == 0) {
                        Single.just(false)
                    } else {
                        FeedLoadManager(app, profile).startLoadingSubscription(request.copy(retryMask = mask))
                            .map { results -> results.any { it.isOnNext && it.value?.errors?.isEmpty() == true } }
                    }
                }.subscribeOn(Schedulers.io()).onErrorReturnItem(false)
            }
            .filter { it }
            .count()
            .observeOn(AndroidSchedulers.mainThread())
            .doFinally { if (current()) busy(false) }
            .subscribe(
                { count ->
                    if (current()) {
                        Toast.makeText(app, app.getString(R.string.feed_attention_done, count, requests.size), Toast.LENGTH_SHORT).show()
                    }
                },
                { if (current()) ErrorUtil.showUiErrorSnackbar(fragment, "Retrying subscriptions", it) }
            )
    }

    fun close() {
        dialog?.dismiss()
        dialog = null
        retry?.dispose()
        work.clear()
    }
}
