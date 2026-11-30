/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import org.schabi.newpipe.extractor.services.rss.RssEpisodeSnapshot
import org.schabi.newpipe.extractor.services.rss.RssEpisodeStore
import org.schabi.newpipe.extractor.services.rss.RssFeed

/** Stable episode URLs resolve through profile-owned snapshots, including episodes no longer in RSS. */
class PodcastSnapshotFiles internal constructor(
    private val root: File,
    private val profileExists: (String) -> Boolean
) {
    data class BackupRow(val profileId: String, val snapshot: RssEpisodeSnapshot)

    private val lock = Any()
    private var generation = 0L
    private var activeRestore: RestorePlan? = null
    private val previous = File(root.parentFile, "${root.name}.previous")
    private val stagingPrefix = "${root.name}.import-"

    init {
        // A process may have stopped between the two directory renames during full restore.
        if (!root.exists() && previous.exists() && !previous.renameTo(root)) {
            throw IOException("Could not recover podcast metadata")
        }
        // A complete live directory wins after a restart, as it did before staged restore.
        // Remove abandoned staging data without ever collecting its episode models in memory.
        if (root.exists()) previous.deleteRecursively()
        forEachFile(checkNotNull(root.parentFile)) { file ->
            if (file.isDirectory && file.name.startsWith(stagingPrefix)) file.deleteRecursively()
        }
    }

    fun capture(profileId: String): RssEpisodeStore = synchronized(lock) {
        requireProfileId(profileId)
        val capturedGeneration = generation
        object : RssEpisodeStore {
            override fun load(feedUrl: String, episodeId: String): RssEpisodeSnapshot? = synchronized(lock) {
                if (generation != capturedGeneration || !profileExists(profileId)) return@synchronized null
                val file = fileFor(root, profileId, feedUrl, episodeId)
                if (!file.isFile) return@synchronized null
                val snapshot = read(file)
                snapshot.takeIf { it.feed.url == feedUrl && it.episode.id == episodeId }
            }

            override fun save(feed: RssFeed): Unit = synchronized(lock) {
                if (generation != capturedGeneration || activeRestore != null || !profileExists(profileId)) return@synchronized
                feed.episodes.forEach { episode ->
                    val snapshot = RssEpisodeSnapshot(feed.metadata, episode)
                    val file = fileFor(root, profileId, feed.metadata.url, episode.id)
                    write(file, PodcastSnapshotCodec.encode(snapshot))
                }
            }
        }
    }

    fun forgetProfile(profileId: String): Unit = synchronized(lock) {
        requireProfileId(profileId)
        if (!File(root, profileId).deleteRecursively()) throw IOException("Could not remove podcast metadata")
    }

    /** Hold one stable generation while the caller streams each row directly to its backup. */
    internal fun forEachRow(consume: (BackupRow) -> Unit): Unit = synchronized(lock) {
        if (activeRestore != null) throw IOException("Podcast metadata is being restored")
        forEachFile(root) { profile ->
            if (profile.isDirectory && validProfileId(profile.name) && profileExists(profile.name)) {
                forEachFile(profile) { file ->
                    if (file.isFile && file.extension == "json") consume(BackupRow(profile.name, read(file)))
                }
            }
        }
    }

    /** Validate and stage one record at a time before any live database or preferences change. */
    internal fun stageRestore(produce: ((BackupRow) -> Unit) -> Unit): RestorePlan {
        val staged = File(root.parentFile, "$stagingPrefix${UUID.randomUUID()}")
        if (!staged.mkdirs()) throw IOException("Could not create podcast import directory")
        try {
            produce { row ->
                requireProfileId(row.profileId)
                write(fileFor(staged, row.profileId, row.snapshot.feed.url, row.snapshot.episode.id), PodcastSnapshotCodec.encode(row.snapshot))
            }
            return RestorePlan(staged)
        } catch (error: Throwable) {
            staged.deleteRecursively()
            throw error
        }
    }

    /** Retains the old directory until the enclosing database/preferences restore succeeds. */
    inner class RestorePlan internal constructor(private val staged: File) : AutoCloseable {
        private var state = RestoreState.STAGED
        private var hadPrevious = false

        fun apply(): Unit = synchronized(lock) {
            check(state == RestoreState.STAGED) { "Podcast restore is no longer staged" }
            check(activeRestore == null) { "Another podcast restore is active" }
            // Preferences have now been restored. Profiles absent from them must not acquire data.
            forEachFile(staged) { profile ->
                if (!profileExists(profile.name) && !profile.deleteRecursively()) {
                    throw IOException("Could not discard unknown podcast profile")
                }
            }
            if (!previous.deleteRecursively()) throw IOException("Could not prepare podcast rollback")
            hadPrevious = root.exists()
            if (hadPrevious && !root.renameTo(previous)) throw IOException("Could not preserve podcast metadata")
            activeRestore = this
            state = RestoreState.APPLIED
            generation++
            if (!staged.renameTo(root)) {
                val error = IOException("Could not install podcast metadata")
                try {
                    rollback()
                } catch (rollbackError: IOException) {
                    error.addSuppressed(rollbackError)
                }
                throw error
            }
        }

        /** Only cleanup remains after the main database's rollback copy has been committed. */
        fun commit(): Unit = synchronized(lock) {
            check(state == RestoreState.APPLIED && activeRestore === this) { "Podcast restore is not applied" }
            state = RestoreState.COMMITTED
            activeRestore = null
            // Cleanup failure must not turn a committed database restore into a failed import.
            previous.deleteRecursively()
        }

        fun rollback(): Unit = synchronized(lock) {
            if (state != RestoreState.APPLIED) return@synchronized
            check(activeRestore === this) { "Podcast restore ownership changed" }
            val installed = root.exists()
            if (installed && !root.renameTo(staged)) throw IOException("Could not remove imported podcast metadata")
            if (hadPrevious && !previous.renameTo(root)) {
                if (installed) staged.renameTo(root)
                throw IOException("Could not restore previous podcast metadata")
            }
            generation++
            state = RestoreState.ROLLED_BACK
            activeRestore = null
            staged.deleteRecursively()
        }

        override fun close(): Unit = synchronized(lock) {
            if (state == RestoreState.APPLIED) rollback()
            if (state == RestoreState.STAGED) state = RestoreState.ROLLED_BACK
            staged.deleteRecursively()
        }
    }

    private enum class RestoreState { STAGED, APPLIED, COMMITTED, ROLLED_BACK }

    private fun read(file: File): RssEpisodeSnapshot {
        if (file.length() > PodcastSnapshotCodec.MAX_BYTES) throw IOException("Podcast episode metadata is too large")
        return file.inputStream().use { input ->
            val bytes = input.readBytes()
            PodcastSnapshotCodec.decode(bytes)
        }
    }

    private fun write(file: File, bytes: ByteArray) {
        if (file.isFile && file.length() == bytes.size.toLong() && file.readBytes().contentEquals(bytes)) return
        val parent = checkNotNull(file.parentFile)
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Could not create podcast metadata directory")
        val pending = File(parent, "${file.name}.pending")
        try {
            FileOutputStream(pending).use {
                it.write(bytes)
                it.fd.sync()
            }
            if (!pending.renameTo(file)) throw IOException("Could not save podcast episode metadata")
        } finally {
            pending.delete()
        }
    }

    private fun fileFor(directory: File, profileId: String, feedUrl: String, episodeId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest("$feedUrl\u0000$episodeId".toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) }
        return File(File(directory, profileId), "$name.json")
    }

    private fun forEachFile(directory: File, consume: (File) -> Unit) {
        if (!directory.isDirectory) return
        Files.newDirectoryStream(directory.toPath()).use { entries -> entries.forEach { consume(it.toFile()) } }
    }

    companion object {
        internal fun validProfileId(profileId: String): Boolean = profileId.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))
        private fun requireProfileId(profileId: String) {
            if (!validProfileId(profileId)) throw IOException("Invalid podcast profile")
        }
    }
}
