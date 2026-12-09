/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.Context
import android.os.Build
import android.os.Process
import androidx.annotation.RequiresApi
import dalvik.system.InMemoryDexClassLoader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginApi

/** Only callable inside the isolated process; never extracts executable files to app storage. */
@RequiresApi(Build.VERSION_CODES.R)
internal object PluginSandboxInMemoryLoader {
    private const val MAX_RUNTIME_BYTES = 16 * 1024 * 1024
    private const val MAX_DEX_FILES = 8
    private const val RUNTIME = "plugin-runtime/desugar-api24.zip"
    private const val HASH = "plugin-runtime/desugar-api24.sha256"

    fun create(context: Context, manifest: PluginManifest, dex: ByteBuffer): ClassLoader {
        check(Process.isIsolated())
        val host = requireNotNull(javaClass.classLoader)
        val parent = if (manifest.host == WizeStreamPluginApi.HOST) host else legacyParent(context, host)
        val loader = InMemoryDexClassLoader(directCopy(dex), parent)
        // Parent-first lookup must not mistake a host class for a verified package entry point.
        val entry = Class.forName(manifest.entryClass, false, loader)
        check(entry.classLoader === loader)
        return loader
    }

    private fun legacyParent(context: Context, host: ClassLoader): ClassLoader {
        val expected = context.assets.open(HASH).bufferedReader().use { it.readText().trim() }
        val archive = context.assets.open(RUNTIME).use { readLimited(it, MAX_RUNTIME_BYTES) }
        val digest = MessageDigest.getInstance("SHA-256").digest(archive).joinToString("") { "%02x".format(it) }
        check(digest == expected)
        val dex = linkedMapOf<String, ByteBuffer>()
        var remaining = MAX_RUNTIME_BYTES
        ZipInputStream(archive.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                check(!entry.isDirectory && entry.name.matches(Regex("classes(?:[0-9]+)?\\.dex")))
                check(dex.size < MAX_DEX_FILES && entry.name !in dex)
                val bytes = readLimited(zip, remaining)
                require(bytes.isNotEmpty())
                remaining -= bytes.size
                dex[entry.name] = directCopy(ByteBuffer.wrap(bytes))
                zip.closeEntry()
            }
        }
        check("classes.dex" in dex)
        // API-24 utility classes must resolve from the bundled runtime, not the API-23 host.
        val filteredParent = object : ClassLoader(host) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                if (PluginRuntimeLoader.ownsClassName(name)) throw ClassNotFoundException(name)
                return super.loadClass(name, resolve)
            }
        }
        val runtime = InMemoryDexClassLoader(dex.toSortedMap().values.toTypedArray(), filteredParent)
        return object : ClassLoader(host) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> = if (PluginRuntimeLoader.ownsClassName(name)) {
                runtime.loadClass(name)
            } else {
                super.loadClass(name, resolve)
            }
        }
    }

    private fun directCopy(source: ByteBuffer): ByteBuffer = ByteBuffer.allocateDirect(source.remaining()).apply {
        put(source.duplicate())
        flip()
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, limit - output.size() + 1))
            if (count < 0) return output.toByteArray()
            if (count == 0 || count > limit - output.size()) throw IOException("Plugin runtime asset exceeds limit")
            output.write(buffer, 0, count)
        }
    }
}
