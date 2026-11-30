/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.get

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.postprocessing.Postprocessing
import us.shandian.giga.service.DownloadManagerService

/** Exercises the desugared FileChannel path on the real API 23 and modern-device CI lanes. */
@RunWith(AndroidJUnit4::class)
class InlineCaptionDownloadInstrumentedTest {
    @Test
    fun exportsDirectFileWithExactUtf8Bytes() {
        val caption = "\uFEFFWEBVTT\r\n\r\n00:00:01.000 --> 00:00:02.000\r\nCafé 日本語 😀\r\n"
        export(caption, convert = false, expected = caption)
    }

    @Test
    fun convertsStagedTtmlToSrtThroughTheSameDirectFilePath() {
        export(
            "<tt><body><div><p begin=\"00:00:01.000\" end=\"00:00:03.000\">Café &amp; 日本語<br/>Second line</p></div></body></tt>",
            convert = true,
            expected = "1\r\n00:00:01,000 --> 00:00:03,000\r\nCafé & 日本語\r\nSecond line\r\n\r\n"
        )
    }

    private fun export(caption: String, convert: Boolean, expected: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "inline-caption-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val stagingContext = object : ContextWrapper(context) {
            override fun getFilesDir(): File = directory
        }
        val output = File(directory, if (convert) "caption.srt" else "caption.vtt").apply { check(createNewFile()) }
        val metadata = File(directory, "pending").apply { check(createNewFile()) }
        val input = AtomicReference<File>()
        val mission = AtomicReference<InlineCaptionDownloadMission>()
        val failure = AtomicReference<Throwable>()
        val completed = CountDownLatch(1)
        val handler = Handler(Looper.getMainLooper()) { message ->
            val finished = message.obj as DownloadMission
            when (message.what) {
                DownloadManagerService.MESSAGE_FINISHED -> {
                    InlineCaptionInputs.completed(finished)
                    completed.countDown()
                }

                DownloadManagerService.MESSAGE_ERROR -> {
                    failure.set(AssertionError("Caption export failed with ${finished.errCode}", finished.errObject))
                    completed.countDown()
                }
            }
            true
        }
        val prepare = Thread({
            try {
                val staged = InlineCaptionInputs.stage(stagingContext, caption.toByteArray(Charsets.UTF_8))
                input.set(staged)
                val conversion = if (convert) {
                    Postprocessing.getAlgorithm(Postprocessing.ALGORITHM_TTML_CONVERTER, arrayOf("ttml", "false"), null).apply { setTemporalDir(directory) }
                } else {
                    null
                }
                val storage = StoredFileHelper(context, null, Uri.fromFile(output), "video")
                val exporting = InlineCaptionDownloadMission(staged, storage, conversion)
                mission.set(exporting)
                exporting.mHandler = handler
                exporting.metadata = metadata
                exporting.start()
            } catch (error: Throwable) {
                failure.set(error)
                completed.countDown()
            }
        }, "caption-instrumentation-input")
        try {
            prepare.start()
            assertTrue("Caption export timed out", completed.await(15, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("Caption export failed", it) }
            assertArrayEquals(expected.toByteArray(Charsets.UTF_8), output.readBytes())
            assertEquals(DownloadMission.ERROR_NOTHING, mission.get().errCode)
            assertTrue(mission.get().isFinished)
            assertFalse("Finished input was not released", input.get().exists())
            assertFalse("Finished pending record was not removed", metadata.exists())
        } finally {
            prepare.interrupt()
            prepare.join(5_000)
            mission.get()?.let { exporting ->
                if (!exporting.isFinished) exporting.cancel(true)
                exporting.threads.orEmpty().forEach { it.join(5_000) }
            }
            input.get()?.delete()
            directory.deleteRecursively()
        }
    }
}
