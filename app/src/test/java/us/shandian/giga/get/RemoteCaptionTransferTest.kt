/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.get

import android.app.Application
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.streams.io.StoredDirectoryHelper
import org.schabi.newpipe.streams.io.StoredFileHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RemoteCaptionTransferTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun queuedCaptionUsesOneUnrangedGetAndReplacesStalePartialBytes() {
        val directory = temporary.newFolder()
        val storage = requireNotNull(StoredDirectoryHelper(RuntimeEnvironment.getApplication(), Uri.fromFile(directory), "video").createFile("Lesson.en.vtt", "text/vtt"))
        storage.stream.use { it.write("obsolete partial caption with trailing bytes".toByteArray()) }
        val text = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHi\n"
        val mission = Fixture(storage, text)
        mission.length = 999
        mission.done = 20
        mission.fallbackResumeOffset = 20
        mission.start()
        mission.threads.single().join(5000)
        assertFalse(mission.running)
        assertTrue(mission.isFinished)
        assertEquals(listOf(Triple(false, -1L, -1L)), mission.requests)
        assertEquals(text, directory.resolve("Lesson.en.vtt").readText())
        assertEquals(text.toByteArray().size.toLong(), mission.length)
    }

    @Test
    fun incompleteResponseIsNotPublishedAsASuccessfulCaption() {
        val directory = temporary.newFolder()
        val storage = requireNotNull(StoredDirectoryHelper(RuntimeEnvironment.getApplication(), Uri.fromFile(directory), "video").createFile("Lesson.en.vtt", "text/vtt"))
        val mission = Fixture(storage, "", 206)
        mission.maxRetry = 0
        mission.start()
        mission.threads.single().join(5000)
        assertFalse(mission.isFinished)
        assertEquals(206, mission.errCode)
        assertEquals(listOf(Triple(false, -1L, -1L)), mission.requests)
    }

    @Test
    fun failedConnectionBeforeOpeningTheResponseDoesNotHideTheOriginalError() {
        val directory = temporary.newFolder()
        val storage = requireNotNull(StoredDirectoryHelper(RuntimeEnvironment.getApplication(), Uri.fromFile(directory), "video").createFile("Lesson.en.vtt", "text/vtt"))
        val mission = Fixture(storage, "", failure = true)
        mission.maxRetry = 0
        mission.start()
        mission.threads.single().join(5000)
        assertFalse(mission.isFinished)
        assertEquals(DownloadMission.ERROR_UNKNOWN_EXCEPTION, mission.errCode)
    }

    private class Fixture(storage: StoredFileHelper, private val text: String, private val code: Int = 200, private val failure: Boolean = false) :
        DownloadMission(arrayOf("https://example.org/captions"), storage, 's', null) {
        val requests = mutableListOf<Triple<Boolean, Long, Long>>()

        override fun openConnection(headRequest: Boolean, rangeStart: Long, rangeEnd: Long): HttpURLConnection {
            requests += Triple(headRequest, rangeStart, rangeEnd)
            if (failure) throw IOException()
            return mock(HttpURLConnection::class.java).also {
                `when`(it.responseCode).thenReturn(code)
                `when`(it.inputStream).thenReturn(ByteArrayInputStream(text.toByteArray()))
            }
        }
    }
}
