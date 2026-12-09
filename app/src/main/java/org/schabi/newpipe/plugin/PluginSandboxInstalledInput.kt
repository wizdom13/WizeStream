/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.Context
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.PluginPackage

/** A signed, private package snapshot. Reading it never initializes a plugin class in the host. */
internal class PluginSandboxInstalledInput private constructor(
    val manifest: PluginManifest,
    val manifestText: String,
    val dex: ByteArray,
    val digest: ByteArray
) {
    companion object {
        fun read(context: Context, installed: PluginManager.InstalledPlugin): PluginSandboxInstalledInput {
            require(PluginManager.getInstalled(context).singleOrNull { it.pluginId == installed.pluginId } == installed)
            require(PluginManager.trustedPublisher(context, installed.pluginId) == installed.publicKey)
            val directory = File(context.filesDir, "plugins").canonicalFile
            val source = File(directory, installed.fileName).canonicalFile
            require(source.parentFile == directory && source.isFile)
            // Verify and extract from the same bounded, read-only snapshot, not a live path
            // which could have been replaced by an update between verification and extraction.
            return source.inputStream().use { input ->
                PluginLocalSources.preparePackage(context, input).use { snapshot ->
                    PluginPackage.verify(snapshot.file, installed.sha256, installed.signature, installed.publicKey)
                    val manifest = snapshot.manifest
                    PluginInstallPolicy.requireCompatible(manifest, installed.sha256, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)
                    require(
                        manifest.pluginId == installed.pluginId && manifest.name == installed.name &&
                            manifest.versionCode == installed.versionCode && manifest.host == installed.host
                    )
                    require(PluginManager.builtInServiceName(manifest.pluginId, manifest.name) == null)
                    ZipFile(snapshot.file).use { zip ->
                        val entries = zip.entries().asSequence().toList()
                        require(entries.count { it.name == PluginManifest.FILE_NAME } == 1)
                        require(entries.count { it.name == PluginPackage.DEX_ENTRY } == 1)
                        require(
                            entries.none {
                                it.name != PluginPackage.DEX_ENTRY && it.name.matches(Regex("classes[0-9]+\\.dex"))
                            }
                        )
                        val text = readEntry(zip, PluginManifest.FILE_NAME, 64 * 1024)
                        val json = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(text)).toString()
                        val dex = readEntry(zip, PluginPackage.DEX_ENTRY, PluginSandboxDexInput.MAX_BYTES)
                        require(dex.size >= 112)
                        val digest = MessageDigest.getInstance("SHA-256").digest(dex)
                        require(PluginManager.getInstalled(context).singleOrNull { it.pluginId == installed.pluginId } == installed)
                        require(PluginManager.trustedPublisher(context, installed.pluginId) == installed.publicKey)
                        PluginSandboxInstalledInput(manifest, json, dex, digest)
                    }
                }
            }
        }

        private fun readEntry(zip: ZipFile, name: String, limit: Int): ByteArray {
            val entry = zip.getEntry(name) ?: throw IOException("Missing isolated package entry")
            require(!entry.isDirectory && entry.size in 1L..limit.toLong())
            return ByteArrayOutputStream().use { output ->
                zip.getInputStream(entry).use { input ->
                    val count = PluginLocalSources.copyLimited(input, output, limit.toLong(), "Isolated package entry")
                    require(count == entry.size)
                }
                output.toByteArray()
            }
        }
    }
}
