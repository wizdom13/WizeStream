/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.get

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.download.InlineCaptionSource
import org.schabi.newpipe.streams.io.SharpStream
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.io.FileStream
import us.shandian.giga.postprocessing.Postprocessing
import us.shandian.giga.service.DownloadManagerService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class InlineCaptionDownloadMissionTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun writesAnExactUtf8SnapshotAndPublishesAnOrdinaryFinishedSubtitle() {
        val original = "\uFEFFWEBVTT\r\n\r\n00:00:01.000 --> 00:00:02.000\r\nCafé 日本語 😀\r\n"
        val bytes = original.toByteArray(Charsets.UTF_8)
        val fixture = fixture(bytes)
        bytes.fill(0)
        fixture.mission.source = "https://provider.example/watch"
        fixture.mission.title = "Caption fixture"
        fixture.mission.start()
        awaitStopped(fixture.mission)

        assertArrayEquals(original.toByteArray(Charsets.UTF_8), fixture.output.readBytes())
        assertEquals(original.toByteArray(Charsets.UTF_8).size.toLong(), fixture.mission.length)
        assertFalse(fixture.mission.requiresNetwork())
        assertEquals(listOf(DownloadManagerService.MESSAGE_RUNNING, DownloadManagerService.MESSAGE_FINISHED), fixture.events)
        val finished = FinishedMission(fixture.mission)
        assertEquals('s', finished.kind)
        assertEquals("Caption fixture", finished.title)
        assertEquals("https://provider.example/watch", finished.source)
        assertEquals(fixture.output.length(), finished.length)
    }

    @Test
    fun usesTheExistingTtmlConverterForRealSrtOutput() {
        val fixture = fixture(TTML.toByteArray(), convert = true)
        fixture.mission.start()
        awaitStopped(fixture.mission)

        assertEquals("1\r\n00:00:01,000 --> 00:00:03,000\r\nCafé & 日本語\r\nSecond line\r\n\r\n", fixture.output.readText(Charsets.UTF_8))
        assertEquals(2, fixture.mission.psState)
        assertEquals(fixture.output.length(), fixture.mission.length)
        assertTrue(fixture.events.contains(DownloadManagerService.MESSAGE_FINISHED))
    }

    @Test
    fun emptyConversionFailsWithoutPublishingAFinishedFile() {
        val fixture = fixture("<tt><body>invalid caption document</body></tt>".toByteArray(), convert = true)
        fixture.mission.start()
        awaitStopped(fixture.mission)

        assertEquals(DownloadMission.ERROR_POSTPROCESSING, fixture.mission.errCode)
        assertFalse(fixture.mission.isFinished)
        assertFalse(fixture.events.contains(DownloadManagerService.MESSAGE_FINISHED))
        assertTrue(fixture.events.contains(DownloadManagerService.MESSAGE_ERROR))
    }

    @Test
    fun writeFailureKeepsTheInputForRetryAndReplacesPartialBytes() {
        val bytes = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nRetry me\n".toByteArray()
        val fixture = fixture(bytes)
        fixture.mission.failWrites = true
        fixture.mission.start()
        awaitStopped(fixture.mission)
        assertEquals(DownloadMission.ERROR_UNKNOWN_EXCEPTION, fixture.mission.errCode)
        assertFalse(fixture.mission.isFinished)
        assertFalse(fixture.events.contains(DownloadManagerService.MESSAGE_FINISHED))

        fixture.mission.failWrites = false
        fixture.mission.start()
        awaitStopped(fixture.mission)
        assertArrayEquals(bytes, fixture.output.readBytes())
        assertEquals(1, fixture.events.count { it == DownloadManagerService.MESSAGE_FINISHED })
    }

    @Test
    fun persistedPendingInputCanResumeWithoutAProviderUrl() {
        val bytes = "1\n00:00:01,000 --> 00:00:02,000\nOffline résumé\n".toByteArray(Charsets.UTF_8)
        val fixture = fixture(bytes)
        val serialized = ByteArrayOutputStream().also { output ->
            ObjectOutputStream(output).use { it.writeObject(fixture.mission) }
        }.toByteArray()
        val restored = ObjectInputStream(ByteArrayInputStream(serialized)).use { it.readObject() as InlineCaptionDownloadMission }
        restored.storage = StoredFileHelper.deserialize(restored.storage, RuntimeEnvironment.getApplication())
        restored.start()
        awaitStopped(restored)

        assertArrayEquals(bytes, fixture.output.readBytes())
        assertEquals(arrayOf(InlineCaptionSource.SOURCE_ID).toList(), restored.urls.toList())
        assertTrue(restored.isFinished)
    }

    @Test
    fun pauseAndRapidResumeWaitForTheOldWriterAndOnlyFinishOnce() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val opens = AtomicInteger()
        val bytes = ByteArray(32 * 1024) { (it % 127).toByte() }
        val fixture = fixture(bytes)
        fixture.mission.beforeOpen = {
            if (opens.incrementAndGet() == 1) {
                started.countDown()
                awaitIgnoringInterrupt(release)
            }
        }
        fixture.mission.start()
        await(started)
        fixture.mission.threads = emptyArray() // The service's force-pause clears this field.
        fixture.mission.pause()
        fixture.mission.start()
        fixture.mission.pause()
        fixture.mission.start()
        assertEquals(1, opens.get())
        release.countDown()
        awaitStopped(fixture.mission)

        assertArrayEquals(bytes, fixture.output.readBytes())
        assertEquals(2, opens.get())
        assertEquals(1, fixture.events.count { it == DownloadManagerService.MESSAGE_FINISHED })
    }

    @Test
    fun cancellationDeletesALateOpenedFileAndDoesNotPublishSuccess() {
        val opening = CountDownLatch(1)
        val release = CountDownLatch(1)
        val fixture = fixture("Cancelled caption".toByteArray())
        fixture.mission.beforeOpen = {
            opening.countDown()
            awaitIgnoringInterrupt(release)
        }
        fixture.mission.start()
        await(opening)
        val worker = fixture.mission.threads.single()
        fixture.mission.cancel(true)
        assertFalse(fixture.output.exists())
        assertFalse(fixture.mission.inputFile.exists())
        release.countDown()
        worker.join(5_000)
        awaitCondition { !fixture.output.exists() }
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(worker.isAlive)
        assertFalse(fixture.events.contains(DownloadManagerService.MESSAGE_FINISHED))
        assertFalse(fixture.events.contains(DownloadManagerService.MESSAGE_ERROR))
    }

    @Test
    fun cancelledLateOpenCannotDeleteOrTruncateAReplacementAtTheSamePath() {
        val opening = CountDownLatch(1)
        val release = CountDownLatch(1)
        val fixture = fixture("Old caption".toByteArray())
        fixture.mission.beforeOpen = {
            opening.countDown()
            awaitIgnoringInterrupt(release)
        }
        fixture.mission.start()
        await(opening)
        val worker = fixture.mission.threads.single()
        fixture.mission.cancel(true)
        fixture.output.writeText("replacement caption")
        release.countDown()
        worker.join(5_000)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(worker.isAlive)
        assertEquals("replacement caption", fixture.output.readText())
        assertFalse(fixture.events.contains(DownloadManagerService.MESSAGE_FINISHED))
        assertFalse(fixture.events.contains(DownloadManagerService.MESSAGE_ERROR))
    }

    @Test
    fun pausingAMaximumSizeInputPersistsOnlyASmallDescriptor() {
        val opening = CountDownLatch(1)
        val release = CountDownLatch(1)
        val fixture = fixture(ByteArray(InlineCaptionSource.MAX_BYTES) { 'x'.code.toByte() })
        val metadata = temporary.newFile()
        fixture.mission.metadata = metadata
        fixture.mission.beforeOpen = {
            opening.countDown()
            awaitIgnoringInterrupt(release)
        }
        fixture.mission.start()
        await(opening)
        val worker = fixture.mission.threads.single()
        try {
            fixture.mission.pause()
            assertTrue("Caption text must not be serialized on pause", metadata.length() in 1 until 16 * 1024)
            assertEquals(InlineCaptionSource.MAX_BYTES.toLong(), fixture.mission.inputFile.length())
        } finally {
            release.countDown()
            worker.join(5_000)
        }
    }

    @Test
    fun restoredConversionUsesTheManagersCurrentTemporaryDirectory() {
        val fixture = fixture(TTML.toByteArray(), convert = true)
        val unavailable = temporary.newFolder()
        fixture.mission.psAlgorithm.setTemporalDir(unavailable)
        val serialized = ByteArrayOutputStream().also { output ->
            ObjectOutputStream(output).use { it.writeObject(fixture.mission) }
        }.toByteArray()
        assertTrue(unavailable.delete())
        val restored = ObjectInputStream(ByteArrayInputStream(serialized)).use { it.readObject() as InlineCaptionDownloadMission }
        restored.storage = StoredFileHelper.deserialize(restored.storage, RuntimeEnvironment.getApplication())
        restored.psAlgorithm.setTemporalDir(temporary.newFolder())
        restored.start()
        awaitStopped(restored)
        assertTrue(restored.isFinished)
        assertTrue(fixture.output.readText().contains("00:00:01,000 --> 00:00:03,000"))
        assertFalse(unavailable.exists())
    }

    @Test
    fun cancellationWithoutDeletionKeepsTheDestination() {
        val fixture = fixture("Caption".toByteArray())
        fixture.output.writeText("existing file")
        fixture.mission.cancel(false)
        fixture.mission.start()
        assertEquals("existing file", fixture.output.readText())
        assertFalse(fixture.mission.running)
    }

    @Test
    fun oversizedOrEmptyInputIsRejectedBeforeWriting() {
        val output = temporary.newFile().apply { writeText("existing file") }
        val storage = StoredFileHelper(RuntimeEnvironment.getApplication(), null, Uri.fromFile(output), "video")
        val input = temporary.newFile()
        listOf(0L, InlineCaptionSource.MAX_BYTES + 1L).forEach { size ->
            RandomAccessFile(input, "rw").use { it.setLength(size) }
            assertThrows(IllegalArgumentException::class.java) {
                InlineCaptionDownloadMission(input, storage, null)
            }
        }
        assertEquals("existing file", output.readText())
    }

    private fun fixture(bytes: ByteArray, convert: Boolean = false): Fixture {
        val output = temporary.newFile()
        val storage = StoredFileHelper(RuntimeEnvironment.getApplication(), null, Uri.fromFile(output), "video")
        val conversion = if (convert) {
            Postprocessing.getAlgorithm(Postprocessing.ALGORITHM_TTML_CONVERTER, arrayOf("ttml", "false"), null).apply { setTemporalDir(temporary.root) }
        } else {
            null
        }
        val input = temporary.newFile().apply { writeBytes(bytes) }
        val mission = ControlledMission(input, output, storage, conversion)
        val events = mutableListOf<Int>()
        mission.mHandler = Handler(Looper.getMainLooper()) { message ->
            events += message.what
            true
        }
        return Fixture(output, storage, mission, events)
    }

    private data class Fixture(val output: File, val storage: StoredFileHelper, val mission: ControlledMission, val events: List<Int>)

    private class ControlledMission(input: File, private val file: File, storage: StoredFileHelper, postprocessing: Postprocessing?) : InlineCaptionDownloadMission(input, storage, postprocessing) {
        @Transient var beforeOpen: (() -> Unit)? = null

        @Volatile var failWrites = false

        override fun openStorageStream(): SharpStream {
            beforeOpen?.invoke()
            if (!failWrites) return super.openStorageStream()
            return object : FileStream(file) {
                override fun write(buffer: ByteArray, offset: Int, count: Int) {
                    if (failWrites) {
                        super.write(buffer, offset, minOf(count, 4))
                        throw IOException("Fixture write failure")
                    }
                    super.write(buffer, offset, count)
                }
            }
        }
    }

    private companion object {
        const val TTML = "<tt><body><div><p begin=\"00:00:01.000\" end=\"00:00:03.000\">Café &amp; 日本語<br/>Second line</p></div></body></tt>"

        fun awaitStopped(mission: DownloadMission) {
            awaitCondition { !mission.running }
            mission.threads.orEmpty().forEach { it.join(5_000) }
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(mission.running)
        }

        fun awaitCondition(condition: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!condition() && System.nanoTime() < deadline) Thread.sleep(5)
            assertTrue("Fixture worker timed out", condition())
        }

        fun await(latch: CountDownLatch) = assertTrue("Fixture worker timed out", latch.await(5, TimeUnit.SECONDS))

        fun awaitIgnoringInterrupt(latch: CountDownLatch) {
            while (true) {
                try {
                    latch.await()
                    return
                } catch (_: InterruptedException) {
                    // Exercise a storage provider which returns after it was cancelled.
                }
            }
        }
    }
}
