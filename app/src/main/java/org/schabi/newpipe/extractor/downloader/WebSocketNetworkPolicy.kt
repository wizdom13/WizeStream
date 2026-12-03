/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.downloader

import org.java_websocket.client.WebSocketClient

/** Optional host networking adapter; standalone extractor users retain the library defaults. */
object WebSocketNetworkPolicy {
    interface Connection : AutoCloseable {
        fun isCurrent(): Boolean
        override fun close()
    }

    fun interface Adapter {
        fun attach(client: WebSocketClient): Connection
    }

    private val unrestricted = object : Connection {
        override fun isCurrent() = true
        override fun close() = Unit
    }

    @Volatile private var adapter: Adapter? = null

    @JvmStatic
    fun setAdapter(adapter: Adapter?) {
        this.adapter = adapter
    }

    @JvmStatic
    fun attach(client: WebSocketClient): Connection = adapter?.attach(client) ?: unrestricted
}
