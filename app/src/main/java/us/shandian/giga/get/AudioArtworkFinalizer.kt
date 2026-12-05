/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.get

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.security.MessageDigest
import org.schabi.newpipe.download.artwork.AudioArtworkTags
import org.schabi.newpipe.download.artwork.DirectMp3Tags
import org.schabi.newpipe.download.artwork.DownloadArtworkDiagnostics
import org.schabi.newpipe.download.artwork.DownloadArtworkImages
import org.schabi.newpipe.streams.io.SharpStream

/** Optional final stage for every supported audio route, including files that need no conversion. */
object AudioArtworkFinalizer {
    @JvmStatic
    fun captureSourceCover(mission: DownloadMission) {
        val request = mission.artworkRequest ?: return
        if (request.includeArtwork == false || request.capturedSourceCover || mission.isCancellationRequested) return
        request.sourceCover = runCatching {
            openDestination(mission).use { source ->
                val input = SharpSource(source, mission.offsets.firstOrNull() ?: 0)
                AudioArtworkTags.detectFormat(input)?.let { AudioArtworkTags.readCover(input, it) }
            }
        }.onFailure {
            if (!mission.isCancellationRequested) DownloadArtworkDiagnostics.report("source_cover_read_failed", it)
        }.getOrNull()?.takeIf {
            (DownloadArtworkImages.dimensions(it) != null).also { valid ->
                if (!valid) DownloadArtworkDiagnostics.report("source_cover_invalid")
            }
        }
        request.capturedSourceCover = true
        if (!mission.deleted) mission.writeThisToFile()
    }

    @JvmStatic
    fun finish(mission: DownloadMission) {
        try {
            apply(mission)
            if (mission.isCancellationRequested) return
            mission.artworkRequest?.completed = true
            mission.length = mission.storage.length()
            mission.done = mission.length
            mission.writeThisToFile()
            mission.notifyFinished()
        } catch (_: InterruptedIOException) {
            // The normal pause/cancel operation persists the mission. No completion is published.
        } catch (error: IOException) {
            // Only a failed output restoration reaches here. Keep its durable backup for retry.
            if (!mission.deleted) mission.notifyError(DownloadMission.ERROR_FILE_CREATION, error)
        }
    }

    private fun apply(mission: DownloadMission) {
        val request = mission.artworkRequest ?: return
        val metadata = mission.metadata ?: run {
            DownloadArtworkDiagnostics.report("download_metadata_unavailable")
            return
        }
        val directory = File(metadata.parentFile, "artwork").apply { mkdirs() }
        if (!directory.isDirectory) {
            DownloadArtworkDiagnostics.report("staging_directory_unavailable")
            return
        }
        val original = File(directory, metadata.name + ".original")
        val tagged = File(directory, metadata.name + ".tagged")
        val musicTagged = File(directory, metadata.name + ".music")
        val journal = File(directory, metadata.name + ".writing")
        try {
            if (mission.deleted && mission.deleteFileOnCancel) throw InterruptedIOException()
            if (journal.exists()) {
                if (!original.isFile || journal.readText() != mission.storage.uri.toString()) throw IOException("Audio artwork recovery is unavailable")
                restore(mission, original)
                if (!journal.delete()) throw IOException("Cannot finish audio artwork recovery")
            }
            if (mission.isCancellationRequested) throw InterruptedIOException()
            val tags = request.musicTags.orEmpty()
            val needsText = request.format == "mp3" && tags.isNotEmpty() && runCatching {
                openDestination(mission).use { DirectMp3Tags.needsUpdate(SharpSource(it), tags) }
            }.onFailure {
                if (!mission.isCancellationRequested) DownloadArtworkDiagnostics.report("music_tags_read_failed", it)
            }.getOrDefault(false)
            val artwork = if (request.includeArtwork != false) {
                val cover = runCatching { openDestination(mission).use { AudioArtworkTags.readCover(SharpSource(it), request.format) } }
                    .onFailure {
                        if (!mission.isCancellationRequested) DownloadArtworkDiagnostics.report("existing_cover_read_failed", it)
                    }.getOrNull()
                if (cover == null) {
                    request.sourceCover ?: DownloadArtworkImages.fetch(request, mission::isCancellationRequested)
                } else {
                    null
                }
            } else {
                null
            }
            if (mission.isCancellationRequested) throw InterruptedIOException()
            if (!needsText && artwork == null) return
            val length = mission.storage.length()
            if (length <= 0) {
                DownloadArtworkDiagnostics.report("audio_file_empty")
                return
            }
            val copies = if (needsText && artwork != null) 3 else 2
            val extra = (artwork?.bytes?.size ?: 0).toLong() + DirectMp3Tags.MAX_ADDED_BYTES
            if (length > (directory.usableSpace - extra) / copies) {
                DownloadArtworkDiagnostics.report("insufficient_staging_space")
                return
            }

            // Before touching the destination, stage a full original and a validated result.
            var preparationStage = "original_copy"
            var preparedFile = original
            val prepared = runCatching {
                openDestination(mission).use { source ->
                    FileOutputStream(original).use { target ->
                        copy(source, target, mission::isCancellationRequested)
                        target.fd.sync()
                    }
                }
                if (needsText) {
                    val textReady = runCatching {
                        DirectMp3Tags.fillMissing(original, musicTagged, tags, mission::isCancellationRequested)
                    }.onFailure {
                        if (!mission.isCancellationRequested) DownloadArtworkDiagnostics.report("music_tags_write_failed", it)
                    }.getOrDefault(false)
                    if (textReady) preparedFile = musicTagged
                }
                if (mission.isCancellationRequested) throw InterruptedIOException()
                if (artwork != null) {
                    val coverReady = runCatching {
                        if (!AudioArtworkTags.embed(preparedFile, tagged, request.format, artwork, mission::isCancellationRequested)) {
                            return@runCatching false
                        }
                        val writtenCover = java.io.RandomAccessFile(tagged, "r").use { source ->
                            AudioArtworkTags.readCover(
                                object : AudioArtworkTags.Source {
                                    override val length: Long get() = source.length()
                                    override fun read(position: Long, size: Int): ByteArray = ByteArray(size).also {
                                        source.seek(position)
                                        source.readFully(it)
                                    }
                                },
                                request.format
                            )
                        }
                        writtenCover?.bytes?.contentEquals(artwork.bytes) == true && writtenCover.mimeType == artwork.mimeType
                    }.onFailure {
                        if (!mission.isCancellationRequested) DownloadArtworkDiagnostics.report("embedded_cover_verification_failed", it)
                    }.getOrDefault(false)
                    if (coverReady) {
                        preparedFile = tagged
                    } else if (!mission.isCancellationRequested) {
                        DownloadArtworkDiagnostics.report("embedding_rejected")
                    }
                }
                if (preparedFile == original) return@runCatching false
                preparationStage = "original_file_verification"
                require(original.length() == length)
                // A document edited externally while artwork was prepared is left alone.
                openDestination(mission).use { source ->
                    require(digest(source, mission::isCancellationRequested).contentEquals(digest(original, mission::isCancellationRequested)))
                }
                true
            }.onFailure {
                if (!mission.isCancellationRequested) DownloadArtworkDiagnostics.report("${preparationStage}_failed", it)
            }.getOrDefault(false)
            if (mission.isCancellationRequested) throw InterruptedIOException()
            if (!prepared) return

            val journalReady = runCatching {
                FileOutputStream(journal).use {
                    it.write(mission.storage.uri.toString().toByteArray())
                    it.fd.sync()
                }
                true
            }.onFailure {
                if (!mission.isCancellationRequested) DownloadArtworkDiagnostics.report("recovery_journal_failed", it)
            }.getOrDefault(false)
            if (!journalReady) {
                journal.delete()
                return
            }
            try {
                writeDestination(mission, preparedFile, honourCancellation = true)
                openDestination(mission).use { source ->
                    check(digest(source, mission::isCancellationRequested).contentEquals(digest(preparedFile, mission::isCancellationRequested)))
                }
                if (!journal.delete()) throw IOException("Cannot finalize audio artwork")
            } catch (failure: Exception) {
                if (!mission.deleted || !mission.deleteFileOnCancel) restore(mission, original)
                if (journal.exists() && !journal.delete()) throw IOException("Cannot finish audio artwork rollback", failure)
                if (mission.isCancellationRequested) throw InterruptedIOException()
                // The original is restored. Artwork failure alone must not fail the audio download.
                DownloadArtworkDiagnostics.report("output_write_failed_original_restored", failure)
            }
        } finally {
            if (!journal.exists() || mission.deleted && mission.deleteFileOnCancel) {
                original.delete()
                tagged.delete()
                musicTagged.delete()
                journal.delete()
            }
        }
    }

    private fun restore(mission: DownloadMission, original: File) {
        try {
            writeDestination(mission, original, honourCancellation = false)
            openDestination(mission, honourCancellation = false).use { if (!digest(it).contentEquals(digest(original))) throw IOException("Audio artwork rollback verification failed") }
        } catch (failure: Exception) {
            throw IOException("Audio artwork output could not be restored; original retained for retry", failure)
        }
    }

    private fun writeDestination(mission: DownloadMission, source: File, honourCancellation: Boolean) {
        if (honourCancellation && mission.isCancellationRequested) throw InterruptedIOException()
        FileInputStream(source).use { input ->
            openDestination(mission, truncate = true, honourCancellation = honourCancellation).use { target ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    if (honourCancellation && mission.isCancellationRequested) throw InterruptedIOException()
                    val read = input.read(buffer)
                    if (read < 0) break
                    target.write(buffer, 0, read)
                }
                target.flush()
            }
        }
    }

    private fun openDestination(mission: DownloadMission, truncate: Boolean = false, honourCancellation: Boolean = true): SharpStream = synchronized(mission) {
        // FileStream opens in read/write mode even for reads. Serialize every open with cancel()
        // so a verification or rollback cannot recreate a file after the user deletes it.
        // Keep the actual copy outside this short transition so cancellation remains responsive.
        if (mission.deleted && mission.deleteFileOnCancel || honourCancellation && mission.isCancellationRequested) throw InterruptedIOException()
        if (truncate) mission.storage.openAndTruncateStream() else mission.storage.stream
    }

    private class SharpSource(private val stream: SharpStream, private val offset: Long = 0) : AudioArtworkTags.Source {
        override val length: Long get() = stream.length() - offset
        override fun read(position: Long, size: Int): ByteArray {
            require(position >= 0 && size >= 0 && position <= length - size)
            stream.seek(position + offset)
            val bytes = ByteArray(size)
            var count = 0
            while (count < size) {
                val read = stream.read(bytes, count, size - count)
                require(read > 0)
                count += read
            }
            return bytes
        }
    }

    private fun copy(source: SharpStream, target: FileOutputStream, cancelled: () -> Boolean) {
        val buffer = ByteArray(128 * 1024)
        while (true) {
            if (cancelled()) throw InterruptedIOException()
            val count = source.read(buffer)
            if (count < 0) return
            target.write(buffer, 0, count)
        }
    }

    private fun digest(source: SharpStream, cancelled: () -> Boolean = { false }): ByteArray = digestBytes(source::read, cancelled)

    private fun digest(source: File, cancelled: () -> Boolean = { false }): ByteArray = FileInputStream(source).use { input ->
        digestBytes(input::read, cancelled)
    }

    // Normal verification must stop promptly after cancellation. Rollback callers
    // deliberately use the non-cancellable default to verify the restored original.
    private fun digestBytes(read: (ByteArray) -> Int, cancelled: () -> Boolean): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        while (true) {
            if (cancelled()) throw InterruptedIOException()
            val count = read(buffer)
            if (cancelled()) throw InterruptedIOException()
            if (count < 0) return digest.digest()
            if (count == 0) throw IOException("Audio artwork verification made no progress")
            digest.update(buffer, 0, count)
        }
    }
}
