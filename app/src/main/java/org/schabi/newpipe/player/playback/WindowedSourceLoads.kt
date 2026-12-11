/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.playback

import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.functions.Consumer
import java.util.IdentityHashMap

/** Owns in-flight requests by queue-item identity, not by a mutable queue index. */
internal class WindowedSourceLoads<K : Any, T : Any> {
    private val active = IdentityHashMap<K, CompositeDisposable>()
    private var disposed = false

    @Synchronized
    fun contains(key: K): Boolean = active.containsKey(key)

    @Synchronized
    fun size(): Int = active.size

    fun subscribe(key: K, source: Single<T>, success: Consumer<T>, failure: Consumer<Throwable>): Boolean {
        val owner = synchronized(this) {
            if (disposed || active.containsKey(key)) return false
            CompositeDisposable().also { active[key] = it }
        }
        try {
            val accepted = SourceLoadSubscriptions.subscribe(
                owner,
                source,
                { value -> if (retire(key, owner)) success.accept(value) },
                { error -> if (retire(key, owner)) failure.accept(error) }
            )
            if (!accepted) retire(key, owner)
            return accepted
        } catch (error: Throwable) {
            retire(key, owner)
            owner.dispose()
            throw error
        }
    }

    fun retainWindow(center: K, neighbors: Collection<K>) {
        val retired = synchronized(this) {
            val owners = mutableListOf<CompositeDisposable>()
            val iterator = active.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.key !== center && neighbors.none { it === entry.key }) {
                    owners.add(entry.value)
                    iterator.remove()
                }
            }
            owners
        }
        retired.forEach { it.dispose() }
    }

    @Synchronized
    private fun retire(key: K, owner: CompositeDisposable): Boolean {
        if (active[key] !== owner) return false
        active.remove(key)
        return true
    }

    fun clear() = retireAll(false)

    fun dispose() = retireAll(true)

    private fun retireAll(shutdown: Boolean) {
        val retired = synchronized(this) {
            if (shutdown) disposed = true
            active.values.toList().also { active.clear() }
        }
        retired.forEach { it.dispose() }
    }
}
