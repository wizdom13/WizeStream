/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.content.Context
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * App-owned artwork files, scoped to a profile and the canonical saved station URL.
 * Call on a worker. The library owner must check the active profile and station before writing.
 * Kept outside automatic Android backup; explicit library backup stages only owned artwork.
 */
internal class RadioArtworkFiles internal constructor(root: File, profileId: String) {
    constructor(context: Context, profileId: String) : this(
        File(context.applicationContext.noBackupFilesDir, "radio-artwork"),
        profileId
    )

    private val directory = File(root, key(profileId.also { require(it.isNotBlank()) }))

    /** Normalize before touching the previous artwork. The caller retains ownership of the input. */
    fun replace(stationUrl: String, input: InputStream, canWrite: () -> Boolean = { true }): Unit = synchronized(lock) {
        val target = file(stationUrl)
        val bytes = RadioArtworkNormalizer.normalize(input)
        if (!canWrite()) throw IOException("Radio artwork target changed")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create artwork directory")
        val others = directory.listFiles()?.filter { it != target }
            ?: throw IOException("Could not list artwork directory")
        if (others.size >= MAX_FILES || others.sumOf { it.length() } > MAX_PROFILE_BYTES - bytes.size) {
            throw IOException("Radio artwork storage limit reached")
        }
        val atomic = AtomicFile(target)
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (error: IOException) {
            atomic.failWrite(output)
            throw error
        }
        // AtomicFile may log a failed rename instead of throwing.
        if (readLocked(target)?.contentEquals(bytes) != true) throw IOException("Could not verify saved artwork")
    }

    fun read(stationUrl: String): ByteArray? = synchronized(lock) { readLocked(file(stationUrl)) }

    /** The adapter uses bounded app-owned files, never a persisted external content URI. */
    fun existingFile(stationUrl: String): File? = synchronized(lock) {
        file(stationUrl).takeIf { it.isFile && it.length() in 1L..RadioArtworkNormalizer.MAX_OUTPUT_BYTES.toLong() }
    }

    fun remove(stationUrl: String): Unit = synchronized(lock) {
        val target = file(stationUrl)
        AtomicFile(target).delete()
        if (target.exists() || File(target.path + ".bak").exists() || File(target.path + ".new").exists()) {
            throw IOException("Could not remove radio artwork")
        }
    }

    /** Remove only this profile's files. Missing directories are already clean. */
    fun delete(): Unit = synchronized(lock) {
        if (directory.exists() && (!directory.deleteRecursively() || directory.exists())) {
            throw IOException("Could not remove profile radio artwork")
        }
    }

    /** Validate the staged filenames against the imported custom stations, without loading images. */
    internal fun requireOnlyFor(stationUrls: Collection<String>) = synchronized(lock) {
        val allowed = stationUrls.mapTo(hashSetOf()) { file(it).name }
        val entries = directory.listFiles() ?: if (!directory.exists()) emptyArray() else throw IOException("Could not list radio artwork")
        if (entries.any { !it.isFile || it.name !in allowed }) throw IOException("Radio artwork has no matching saved station")
    }

    /**
     * Move a complete profile directory between private staging and live storage.
     * No archive-provided filesystem path is used. A failed move leaves the source intact.
     */
    internal fun moveTo(destination: RadioArtworkFiles): Unit = synchronized(lock) {
        require(directory.name == destination.directory.name)
        if (!directory.exists()) return
        if (!directory.isDirectory || destination.directory.exists()) throw IOException("Invalid radio artwork restore directory")
        val parent = requireNotNull(destination.directory.parentFile)
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Could not create radio artwork restore directory")
        if (!directory.renameTo(destination.directory)) throw IOException("Could not move radio artwork directory")
    }

    private fun file(stationUrl: String): File {
        val canonical = requireNotNull(secureRadioUrl(stationUrl))
        return File(directory, key(canonical) + ".png")
    }

    private fun readLocked(target: File): ByteArray? {
        val input = try {
            AtomicFile(target).openRead()
        } catch (error: FileNotFoundException) {
            if (target.exists() || File(target.path + ".bak").exists()) throw error
            return null
        }
        return input.use {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = it.read(buffer, 0, minOf(buffer.size, RadioArtworkNormalizer.MAX_OUTPUT_BYTES - output.size() + 1))
                if (count < 0) break
                if (count == 0 || count > RadioArtworkNormalizer.MAX_OUTPUT_BYTES - output.size()) {
                    throw IOException("Invalid stored radio artwork size")
                }
                output.write(buffer, 0, count)
            }
            if (output.size() == 0) throw IOException("Empty stored radio artwork")
            output.toByteArray()
        }
    }

    companion object {
        private val lock = Any()
        private const val MAX_FILES = 512
        private const val MAX_PROFILE_BYTES = 32L * 1024 * 1024

        private fun key(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
