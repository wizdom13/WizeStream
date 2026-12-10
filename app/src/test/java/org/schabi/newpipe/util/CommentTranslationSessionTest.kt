/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import android.os.CancellationSignal
import android.view.translation.TranslationRequest
import android.view.translation.TranslationResponse
import android.view.translation.TranslationResponseValue
import android.view.translation.Translator
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.nullable
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.framework
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.util.CommentTranslationProvider.Callback
import org.schabi.newpipe.util.CommentTranslationProvider.Failure

/** Exercises real backend session ownership after the platform creates a Translator. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CommentTranslationSessionTest {
    private lateinit var translator: Translator
    private val calls = mutableListOf<TranslationCall>()
    private val requests = mutableListOf<CommentTranslationRequest<Callback>>()
    private val delivery = QueuedDelivery()
    private val results = Results()

    @Before
    fun setUp() {
        translator = mock(Translator::class.java)
        doAnswer { invocation ->
            calls += TranslationCall(
                invocation.getArgument(0),
                invocation.getArgument(1),
                invocation.getArgument(2),
                invocation.getArgument(3)
            )
            null
        }.`when`(translator).translate(
            any(TranslationRequest::class.java),
            nullable(CancellationSignal::class.java),
            any(Executor::class.java),
            any<Consumer<TranslationResponse>>()
        )
    }

    @After
    fun tearDown() {
        requests.forEach { it.dispose() }
        delivery.runAll()
        framework().clearInlineMocks()
    }

    @Test
    fun aTranslatorCreatedAfterCancellationIsDestroyedWithoutStartingTranslation() {
        val request = request()
        request.dispose()

        createSession(request)

        assertTrue(calls.isEmpty())
        verify(translator, times(1)).destroy()
        verifyNoMoreInteractions(translator)
        assertEquals(0, delivery.size)
        assertNoUiResults()
    }

    @Test
    fun cancellationSignalsThePlatformAndLateCompletionDoesNotDeliverOrDestroyTwice() {
        val request = request()
        createSession(request)
        val call = calls.single()
        val cancellation = requireNotNull(call.cancellation)
        assertFalse(cancellation.isCanceled)
        assertEquals("Original comment", call.request.translationRequestValues.single().text.toString())

        request.dispose()
        assertTrue(cancellation.isCanceled)
        verify(translator, times(1)).destroy()

        completeThroughPlatformExecutor(call, successResponse())

        assertEquals(0, delivery.size)
        delivery.runAll()
        assertNoUiResults()
        verify(translator).translate(call.request, cancellation, call.executor, call.callback)
        verify(translator, times(1)).destroy()
        verifyNoMoreInteractions(translator)
    }

    @Test
    fun aSuccessfulResponseReleasesItsSessionBeforeItsQueuedUiResultCanBeCancelled() {
        val request = request()
        createSession(request)
        val call = calls.single()

        completeThroughPlatformExecutor(call, successResponse())

        verify(translator, times(1)).destroy()
        assertEquals(1, delivery.size)
        assertNull(request.text)
        assertNoUiResults()

        request.dispose()

        assertTrue(requireNotNull(call.cancellation).isCanceled)
        assertEquals(0, delivery.size)
        delivery.runAll()
        assertNoUiResults()
        verify(translator).translate(call.request, call.cancellation, call.executor, call.callback)
        verify(translator, times(1)).destroy()
        verifyNoMoreInteractions(translator)
    }

    private fun request(): CommentTranslationRequest<Callback> = CommentTranslationRequest<Callback>(
        "Original comment",
        results,
        delivery
    ).also(requests::add)

    private fun createSession(request: CommentTranslationRequest<Callback>) {
        val method = CommentTranslationBackend::class.java.getDeclaredMethod(
            "translateWithSession",
            Translator::class.java,
            CommentTranslationRequest::class.java,
            TranslationAdmission.Lease::class.java
        ).apply { isAccessible = true }
        val lease = checkNotNull(TranslationAdmission().tryAcquire())
        try {
            method.invoke(CommentTranslationBackend, translator, request, lease)
        } catch (failure: InvocationTargetException) {
            throw failure.targetException
        }
    }

    private fun completeThroughPlatformExecutor(call: TranslationCall, response: TranslationResponse) {
        val completed = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        call.executor.execute {
            try {
                call.callback.accept(response)
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                completed.countDown()
            }
        }
        assertTrue("Platform completion must still execute for a retired request", completed.await(5, TimeUnit.SECONDS))
        failure.get()?.let { throw it }
    }

    private fun successResponse(): TranslationResponse = TranslationResponse.Builder(
        TranslationResponse.TRANSLATION_STATUS_SUCCESS
    ).setTranslationResponseValue(
        0,
        TranslationResponseValue.Builder(TranslationResponseValue.STATUS_SUCCESS)
            .setText("Translated comment")
            .build()
    ).setFinalResponse(true).build()

    private fun assertNoUiResults() {
        assertTrue(results.translations.isEmpty())
        assertTrue(results.failures.isEmpty())
    }

    private data class TranslationCall(
        val request: TranslationRequest,
        val cancellation: CancellationSignal?,
        val executor: Executor,
        val callback: Consumer<TranslationResponse>
    )

    private class Results : Callback {
        val translations = mutableListOf<String>()
        val failures = mutableListOf<Failure>()

        override fun onSuccess(translatedText: String) {
            translations += translatedText
        }

        override fun onFailure(failure: Failure) {
            failures += failure
        }
    }

    private class QueuedDelivery : CommentTranslationScheduler.Delivery {
        private val tasks = ConcurrentLinkedQueue<Runnable>()

        val size: Int get() = tasks.size

        override fun post(runnable: Runnable) {
            tasks.add(runnable)
        }

        override fun remove(runnable: Runnable) {
            tasks.remove(runnable)
        }

        fun runAll() {
            while (true) {
                val runnable = tasks.poll() ?: return
                runnable.run()
            }
        }
    }
}
