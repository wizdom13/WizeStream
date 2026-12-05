/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.channel

import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.disposables.SerialDisposable

/** Read requests and observers belong to the current view, not the retained channel fragment. */
class ChannelViewWork {
    val observations = CompositeDisposable()
    private val load = SerialDisposable()
    private val subscribeButton = SerialDisposable()

    fun replaceLoad(disposable: Disposable) {
        load.set(disposable)
    }

    fun replaceSubscribeButton(disposable: Disposable) {
        subscribeButton.set(disposable)
    }

    fun cancelSubscribeButton() {
        subscribeButton.set(null)
    }

    fun clearObservers() {
        observations.clear()
        cancelSubscribeButton()
    }

    fun clear() {
        load.set(null)
        clearObservers()
    }
}
