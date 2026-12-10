/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playback

import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.exceptions.CompositeException
import io.reactivex.rxjava3.exceptions.Exceptions
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.observers.DisposableSingleObserver
import io.reactivex.rxjava3.plugins.RxJavaPlugins

/** Track only in-flight source loads; terminal observers must not keep their queue items alive. */
internal object SourceLoadSubscriptions {
    @JvmStatic
    fun <T : Any> subscribe(
        owner: CompositeDisposable,
        source: Single<T>,
        success: Consumer<T>,
        failure: Consumer<Throwable>
    ): Boolean {
        val observer = object : DisposableSingleObserver<T>() {
            override fun onSuccess(value: T) {
                owner.delete(this)
                try {
                    success.accept(value)
                } catch (error: Throwable) {
                    Exceptions.throwIfFatal(error)
                    RxJavaPlugins.onError(error)
                }
            }

            override fun onError(error: Throwable) {
                owner.delete(this)
                try {
                    failure.accept(error)
                } catch (callbackError: Throwable) {
                    Exceptions.throwIfFatal(callbackError)
                    RxJavaPlugins.onError(CompositeException(error, callbackError))
                }
            }
        }
        // Register before subscribing: a cached source can terminate synchronously.
        if (!owner.add(observer)) return false
        try {
            source.subscribe(observer)
        } catch (error: Throwable) {
            owner.remove(observer)
            throw error
        }
        return true
    }
}
