/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.content.Context
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Device-local endpoint metadata. Active routing and the legacy configuration are not modified. */
internal class SavedProxyEndpointStore internal constructor(file: File) {
    constructor(context: Context) : this(File(context.applicationContext.noBackupFilesDir, FILE_NAME))

    private val storage = AtomicFile(file)

    fun read(): List<SavedProxyEndpoint> = synchronized(lock) { readLocked() }

    /** A new endpoint always has a fresh credential identity, even at an existing host. */
    fun add(name: String, protocol: SavedProxyEndpoint.Protocol, host: String, port: Int, username: String = ""): SavedProxyEndpoint = synchronized(lock) {
        val current = readLocked()
        check(current.size < MAX_ENDPOINTS) { "Too many saved proxies" }
        val endpoint = SavedProxyEndpoint.new(name, protocol, host, port, username)
        writeLocked(current + endpoint)
        endpoint
    }

    /** Renaming changes only the label and cannot move an existing password to a different host. */
    fun rename(id: String, name: String): Boolean = synchronized(lock) {
        val current = readLocked()
        val index = current.indexOfFirst { it.id == id }
        if (index < 0) return false
        val renamed = current[index].renamed(name)
        if (renamed.name != current[index].name) {
            writeLocked(current.toMutableList().apply { set(index, renamed) })
        }
        true
    }

    /** Keep order, but give changed connection details a new, empty credential identity. */
    fun replaceConnection(
        id: String,
        protocol: SavedProxyEndpoint.Protocol,
        host: String,
        port: Int,
        username: String
    ): SavedProxyEndpoint? = synchronized(lock) {
        val current = readLocked()
        val index = current.indexOfFirst { it.id == id }
        if (index < 0) return null
        val old = current[index]
        val replacement = SavedProxyEndpoint.new(old.name, protocol, host, port, username)
        if (old.protocol == replacement.protocol && old.host == replacement.host &&
            old.port == replacement.port && old.username == replacement.username
        ) {
            return old
        }
        writeLocked(current.toMutableList().apply { set(index, replacement) })
        replacement
    }

    // Endpoint removal and credential cleanup are coordinated by the manager before this method
    // is exposed to users. Never recycle an old endpoint ID or modify the legacy password here.
    fun remove(id: String): Boolean = synchronized(lock) {
        val current = readLocked()
        val remaining = current.filterNot { it.id == id }
        if (remaining.size == current.size) return false
        writeLocked(remaining)
        true
    }

    private fun readLocked(): List<SavedProxyEndpoint> {
        val input = try {
            storage.openRead()
        } catch (error: FileNotFoundException) {
            if (storage.baseFile.exists()) throw IOException("Saved proxy registry is unavailable", error)
            return emptyList()
        }
        val bytes = input.use {
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = it.read(buffer, 0, minOf(buffer.size, MAX_FILE_BYTES - result.size() + 1))
                if (count < 0) break
                if (count == 0 || count > MAX_FILE_BYTES - result.size()) throw IOException("Saved proxy registry exceeds its limit")
                result.write(buffer, 0, count)
            }
            result.toByteArray()
        }
        return decode(bytes)
    }

    private fun writeLocked(endpoints: List<SavedProxyEndpoint>) {
        val bytes = encode(endpoints)
        val output = storage.startWrite()
        try {
            output.write(bytes)
            storage.finishWrite(output)
        } catch (error: Exception) {
            storage.failWrite(output)
            throw error
        }
    }

    companion object {
        private const val FILE_NAME = "saved_proxy_endpoints_v1.json"
        private const val VERSION = 1
        internal const val MAX_ENDPOINTS = 32
        private const val MAX_FILE_BYTES = 128 * 1024
        private val lock = Any()

        private fun encode(endpoints: List<SavedProxyEndpoint>): ByteArray {
            require(endpoints.size <= MAX_ENDPOINTS && endpoints.map { it.id }.toSet().size == endpoints.size)
            val entries = JSONArray()
            endpoints.forEach { endpoint ->
                entries.put(
                    JSONObject().put("id", endpoint.id).put("name", endpoint.name)
                        .put("protocol", endpoint.protocol.name).put("host", endpoint.host)
                        .put("port", endpoint.port).put("username", endpoint.username)
                )
            }
            return JSONObject().put("version", VERSION).put("endpoints", entries).toString().toByteArray(Charsets.UTF_8).also {
                if (it.size > MAX_FILE_BYTES) throw IOException("Saved proxy registry exceeds its limit")
            }
        }

        private fun decode(bytes: ByteArray): List<SavedProxyEndpoint> {
            try {
                val root = JSONObject(bytes.toString(Charsets.UTF_8))
                require(root.getInt("version") == VERSION)
                val entries = root.getJSONArray("endpoints")
                require(entries.length() <= MAX_ENDPOINTS)
                val endpoints = List(entries.length()) { index ->
                    val entry = entries.getJSONObject(index)
                    SavedProxyEndpoint.create(
                        entry.getString("id"),
                        entry.getString("name"),
                        SavedProxyEndpoint.Protocol.valueOf(entry.getString("protocol")),
                        entry.getString("host"),
                        entry.getInt("port"),
                        entry.getString("username")
                    )
                }
                require(endpoints.map { it.id }.toSet().size == endpoints.size)
                return endpoints
            } catch (error: JSONException) {
                throw IOException("Invalid saved proxy registry", error)
            } catch (error: IllegalArgumentException) {
                throw IOException("Invalid saved proxy registry", error)
            }
        }
    }
}
