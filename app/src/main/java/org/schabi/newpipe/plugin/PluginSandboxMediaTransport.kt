/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.os.SystemClock
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Call
import okhttp3.Request

/**
 * Every manifest, segment and subtitle is opened through the same HTTP-only session guard.
 * No DefaultDataSource, persistent cache, plugin credentials or arbitrary local URI is accepted.
 */
internal object PluginSandboxMediaTransport {
    fun factory(
        allows: (String, String) -> Boolean,
        create: (Request) -> Call,
        release: (Call) -> Unit,
        elapsed: () -> Long = SystemClock::elapsedRealtime,
        retired: () -> Boolean = { false }
    ): DataSource.Factory = DataSource.Factory {
        val active = AtomicReference<Call?>()
        val calls = Call.Factory { request ->
            if (retired() || !allows(request.method, request.url.toString())) throw IOException("Plugin media request denied")
            create(request).also { call -> active.getAndSet(call)?.let(release) }
        }
        val delegate = OkHttpDataSource.Factory(calls).createDataSource()
        GuardedSource(delegate, active, allows, release, elapsed, retired)
    }

    private class GuardedSource(
        private val delegate: DataSource,
        private val active: AtomicReference<Call?>,
        private val allows: (String, String) -> Boolean,
        private val release: (Call) -> Unit,
        private val elapsed: () -> Long,
        private val retired: () -> Boolean
    ) : DataSource by delegate {
        private var opened: DataSpec? = null
        private var checkedAt = 0L

        override fun open(dataSpec: DataSpec): Long {
            check(opened == null)
            val url = dataSpec.uri.toString()
            val method = method(dataSpec)
            if (retired() || !allows(method, url) || !safeHeaders(dataSpec)) throw IOException("Plugin media request denied")
            opened = dataSpec
            checkedAt = elapsed()
            return try {
                val length = delegate.open(dataSpec)
                verify(force = true)
                length
            } catch (error: Exception) {
                runCatching { close() }
                throw error
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            verify(force = false)
            val count = delegate.read(buffer, offset, length)
            verify(force = false)
            return count
        }

        private fun verify(force: Boolean) {
            val spec = opened ?: throw IOException("Plugin media source closed")
            if (retired()) {
                close()
                throw IOException("Plugin media session retired")
            }
            val now = elapsed()
            // Preference changes also cancel owned calls. Recheck the durable grant periodically
            // without reading the consent file for every small decoder buffer.
            if (force || now - checkedAt !in 0 until RECHECK_MILLIS) {
                if (!allows(method(spec), spec.uri.toString())) {
                    close()
                    throw IOException("Plugin media session retired")
                }
                checkedAt = now
            }
        }

        override fun close() {
            opened = null
            try {
                delegate.close()
            } finally {
                active.getAndSet(null)?.let(release)
            }
        }
    }

    internal fun safeHeaders(spec: DataSpec): Boolean = spec.httpBody == null && spec.httpRequestHeaders.keys.all {
        it.equals("Range", true) || it.equals("Accept", true) ||
            it.equals("Accept-Encoding", true) || it.equals("User-Agent", true) ||
            it.equals("Icy-MetaData", true)
    }

    private fun method(spec: DataSpec): String = when (spec.httpMethod) {
        DataSpec.HTTP_METHOD_GET -> "GET"
        DataSpec.HTTP_METHOD_HEAD -> "HEAD"
        else -> throw IOException("Unsupported plugin media method")
    }

    private const val RECHECK_MILLIS = 250L
}
