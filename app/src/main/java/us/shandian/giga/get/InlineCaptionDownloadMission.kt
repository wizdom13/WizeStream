/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.get

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URI
import java.nio.file.Paths
import org.schabi.newpipe.download.InlineCaptionSource
import org.schabi.newpipe.streams.io.SharpStream
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.io.ExistingFileStream
import us.shandian.giga.postprocessing.Postprocessing
import us.shandian.giga.service.DownloadManagerService

/** A saved inline input uses the ordinary download queue, storage and completion notifications. */
internal open class InlineCaptionDownloadMission(
    val inputFile: File,
    storage: StoredFileHelper,
    postprocessing: Postprocessing?
) : DownloadMission(arrayOf(InlineCaptionSource.SOURCE_ID), storage, 's', postprocessing) {
    @Transient private var generation = 0L

    @Transient private var activeRun: Run? = null

    @Transient private var conversionDirectory: File? = null

    init {
        require(inputFile.length() in 1..InlineCaptionSource.MAX_BYTES.toLong()) { "Inline captions must contain at most 4 MiB" }
        threadCount = 1
    }

    override fun requiresNetwork(): Boolean = false

    override fun isInitialized(): Boolean = true

    // The immutable input survives a failed conversion, so the normal Retry action can rewrite it.
    override fun isPsFailed(): Boolean = false

    override fun openStorageStream(): SharpStream = if (storage.isDirect) {
        ExistingFileStream(Paths.get(URI(storage.uri.toString())))
    } else {
        storage.stream
    }

    @Synchronized
    override fun start() {
        if (deleted || running || isFinished) return
        if (hasInvalidStorage()) {
            notifyError(ERROR_FILE_CREATION, null)
            return
        }
        psAlgorithm?.let { algorithm ->
            // The manager supplies the current available directory when restoring a mission.
            conversionDirectory = algorithm.temporalDirectory ?: conversionDirectory
            val directory = conversionDirectory
            if (directory == null) {
                notifyError(ERROR_POSTPROCESSING, IOException("Caption conversion directory is unavailable"))
                return
            }
            algorithm.setTemporalDir(directory)
        }
        val previous = (threads.orEmpty().toList() + listOfNotNull(activeRun?.thread)).distinct()
        previous.forEach(Thread::interrupt)
        val run = Run(++generation)
        activeRun = run
        running = true
        errCode = ERROR_NOTHING
        errObject = null
        current = 0
        psState = 0
        done = 0
        length = inputFile.length()
        nearLength = 0
        unknownLength = false
        init = null
        run.thread = Thread({ writeCaption(run, previous) }, "WizeStream-inline-caption")
        threads = arrayOf(run.thread)
        mHandler?.obtainMessage(DownloadManagerService.MESSAGE_RUNNING, this)?.sendToTarget()
        run.thread.start()
    }

    @Synchronized
    override fun pause() {
        if (!isPsRunning) {
            generation++
            activeRun?.thread?.interrupt()
        }
        super.pause()
    }

    @Synchronized
    override fun cancel(alsoDeleteFile: Boolean): Boolean {
        generation++
        activeRun?.thread?.interrupt()
        val result = super.cancel(alsoDeleteFile)
        inputFile.delete()
        return result
    }

    @Synchronized
    override fun resetState(rollback: Boolean, persistChanges: Boolean, errorCode: Int) {
        generation++
        activeRun?.thread?.interrupt()
        super.resetState(rollback, false, errorCode)
        if (rollback) psState = 0
        if (persistChanges) writeThisToFile()
    }

    @Synchronized
    override fun notifyFinished() {
        if (deleted) return
        if (psAlgorithm != null && psState == 2) {
            val outputSize = storage.length()
            if (outputSize !in 1..InlineCaptionSource.MAX_BYTES.toLong()) {
                current = 0
                psState = 0
                notifyError(ERROR_POSTPROCESSING, IOException("Converted captions are empty or exceed 4 MiB"))
                return
            }
            length = outputSize
            done = outputSize
        }
        super.notifyFinished()
    }

    private fun writeCaption(run: Run, previous: List<Thread>) {
        try {
            awaitPrevious(previous)
            ensureCurrent(run)
            val expectedSize = inputFile.length()
            if (expectedSize !in 1..InlineCaptionSource.MAX_BYTES.toLong()) throw IOException("Inline caption input is missing or exceeds the supported size")
            inputFile.inputStream().use { input ->
                openStorageStream().use { output ->
                    ensureCurrent(run)
                    output.setLength(0)
                    output.seek(0)
                    val buffer = ByteArray(8 * 1024)
                    var written = 0L
                    while (true) {
                        ensureCurrent(run)
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        if (written + count > expectedSize) throw IOException("Inline caption input changed")
                        output.write(buffer, 0, count)
                        written += count
                        synchronized(this) {
                            ensureCurrent(run)
                            done = written
                        }
                    }
                    if (written != expectedSize) throw IOException("Inline caption input changed")
                    output.flush()
                }
            }
            synchronized(this) {
                ensureCurrent(run)
                current = urls.size
                writeThisToFile()
                notifyFinished()
            }
        } catch (error: Exception) {
            synchronized(this) {
                if (isCurrent(run) && error !is InterruptedException) notifyError(error)
            }
        } finally {
            synchronized(this) {
                if (activeRun === run) activeRun = null
            }
        }
    }

    @Synchronized
    private fun isCurrent(run: Run): Boolean = activeRun === run && generation == run.generation && running && !deleted && !Thread.currentThread().isInterrupted

    private fun ensureCurrent(run: Run) {
        if (!isCurrent(run)) throw InterruptedIOException("Inline caption export was cancelled")
    }

    private fun awaitPrevious(previous: List<Thread>) {
        var interrupted = false
        previous.filter { it !== Thread.currentThread() }.forEach { thread ->
            while (thread.isAlive) {
                try {
                    thread.join()
                } catch (_: InterruptedException) {
                    // Preserve the predecessor chain when the user quickly pauses and resumes.
                    interrupted = true
                }
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    private class Run(val generation: Long) {
        lateinit var thread: Thread
    }

    companion object {
        private const val serialVersionUID = 1L
    }
}
