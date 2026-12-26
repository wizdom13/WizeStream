/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.profiles.ProfileManager

/** A shared row can represent two independent YouTube subscriptions in one profile. */
internal object SubscriptionRemoval {
    fun needsChoice(serviceId: Int, modes: Int): Boolean = serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID && modes == SubscriptionEntity.YOUTUBE_MODE_ALL

    fun remove(
        fragment: Fragment,
        manager: SubscriptionManager,
        profileId: String,
        serviceId: Int,
        url: String,
        wholeLibrary: Boolean = false
    ): Maybe<Int> {
        fun stillActive() = fragment.view != null &&
            fragment.context?.let { ProfileManager.getActiveProfileId(it) == profileId } == true

        return manager.getSubscriptionFlowable(serviceId, url)
            .firstElement()
            .subscribeOn(Schedulers.io())
            .flatMap { rows -> Maybe.fromCallable { rows.firstOrNull { it.url == url } } }
            .observeOn(AndroidSchedulers.mainThread())
            .filter { stillActive() && (wholeLibrary || manager.isSubscribedInCurrentMode(it)) }
            .flatMap { row ->
                if (needsChoice(serviceId, row.youtubeModeMask)) {
                    choose(fragment, row.name.orEmpty().ifBlank { url }, manager.currentYoutubeModeMask, wholeLibrary)
                } else {
                    Maybe.just(if (wholeLibrary) SubscriptionEntity.YOUTUBE_MODE_ALL else manager.currentYoutubeModeMask)
                }
            }
            .filter { stillActive() }
            .flatMap { modes ->
                val task = when {
                    modes == SubscriptionEntity.YOUTUBE_MODE_ALL -> manager.deleteLibrarySubscription(serviceId, url)
                    serviceId == SubscriptionEntity.YOUTUBE_SERVICE_ID -> manager.removeYoutubeMode(url, modes)
                    else -> manager.deleteSubscription(serviceId, url)
                }
                task.andThen(Maybe.just(R.string.channel_unsubscribed))
            }
    }

    private fun choose(fragment: Fragment, name: String, current: Int, wholeLibrary: Boolean): Maybe<Int> = Maybe.create { result ->
        val options = buildList {
            if (wholeLibrary || current == SubscriptionEntity.YOUTUBE_MODE_REGULAR) {
                add(R.string.unsubscribe_youtube_only to SubscriptionEntity.YOUTUBE_MODE_REGULAR)
            }
            if (wholeLibrary || current == SubscriptionEntity.YOUTUBE_MODE_MUSIC) {
                add(R.string.unsubscribe_music_only to SubscriptionEntity.YOUTUBE_MODE_MUSIC)
            }
            add(R.string.unsubscribe_youtube_both to SubscriptionEntity.YOUTUBE_MODE_ALL)
        }
        val dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(fragment.getString(R.string.unsubscribe_youtube_title, name))
            .setItems(options.map { fragment.getString(it.first) }.toTypedArray()) { _, which ->
                result.onSuccess(options[which].second)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { result.onComplete() }
            .show()
        result.setCancellable { dialog.dismiss() }
    }
}
