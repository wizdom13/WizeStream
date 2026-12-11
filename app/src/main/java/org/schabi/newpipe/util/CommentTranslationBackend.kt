/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.Context
import android.icu.util.ULocale
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import android.view.translation.TranslationCapability
import android.view.translation.TranslationContext
import android.view.translation.TranslationManager
import android.view.translation.TranslationRequest
import android.view.translation.TranslationRequestValue
import android.view.translation.TranslationResponse
import android.view.translation.TranslationResponseValue
import android.view.translation.TranslationSpec
import android.view.translation.Translator
import androidx.annotation.RequiresApi
import io.reactivex.rxjava3.disposables.Disposable
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import org.schabi.newpipe.util.CommentTranslationProvider.AvailabilityCallback
import org.schabi.newpipe.util.CommentTranslationProvider.Callback
import org.schabi.newpipe.util.CommentTranslationProvider.Failure

/** Loaded only after the Java facade has checked the platform version. */
@RequiresApi(Build.VERSION_CODES.S)
object CommentTranslationBackend {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val admission = TranslationAdmission()
    private val scheduler = CommentTranslationScheduler(
        object : CommentTranslationScheduler.Delivery {
            override fun post(runnable: Runnable) {
                mainHandler.post(runnable)
            }

            override fun remove(runnable: Runnable) {
                mainHandler.removeCallbacks(runnable)
            }
        }
    )

    // Platform callbacks only process a result or release a Translator. They must never be
    // rejected by the bounded classifier queue, including callbacks for canceled requests.
    private val completionExecutor = Executor { it.run() }

    @JvmStatic
    fun checkAvailability(context: Context, text: String, callback: AvailabilityCallback): Disposable {
        val applicationContext = context.applicationContext
        return scheduler.submit(text, callback, { it.onResult(false) }) { request ->
            val preparation = prepare(applicationContext, request) ?: return@submit
            val available = preparation is Preparation.Ready
            request.deliver { it.onResult(available) }
        }
    }

    @JvmStatic
    fun translate(context: Context, text: String, callback: Callback): Disposable {
        val applicationContext = context.applicationContext
        return scheduler.submit(text, callback, { it.onFailure(Failure.TRANSLATION_FAILED) }) { request ->
            when (val preparation = prepare(applicationContext, request)) {
                null -> Unit

                is Preparation.Unavailable -> fail(request, preparation.failure)

                is Preparation.Ready -> {
                    val translationContext = TranslationContext.Builder(
                        preparation.capability.sourceSpec,
                        preparation.capability.targetSpec
                    ).build()
                    if (request.isDisposed()) return@submit
                    val lease = admission.tryAcquire()
                    if (lease == null) {
                        fail(request, Failure.TRANSLATION_FAILED)
                        return@submit
                    }
                    // Creation has no cancellation handle. Keep its lease until the platform
                    // returns a translator (even when the original UI request is already gone).
                    try {
                        preparation.manager.createOnDeviceTranslator(
                            translationContext,
                            completionExecutor
                        ) { translator -> translateWithSession(translator, request, lease) }
                    } catch (_: RuntimeException) {
                        lease.close()
                        fail(request, Failure.TRANSLATION_FAILED)
                    }
                }
            }
        }
    }

    private sealed interface Preparation {
        data class Ready(
            val manager: TranslationManager,
            val capability: TranslationCapability
        ) : Preparation

        data class Unavailable(val failure: Failure) : Preparation
    }

    private fun prepare(context: Context, request: CommentTranslationRequest<*>): Preparation? {
        val text = request.text ?: return null
        val sourceLocale = detectSourceLocale(context, text)
        // Language detection is a synchronous platform call and may outlive cancellation.
        // Stop before additional platform work, and never retain the UI callback on its stack.
        if (request.isDisposed()) {
            return null
        }
        if (sourceLocale == null) {
            return Preparation.Unavailable(Failure.LANGUAGE_UNDETECTED)
        }
        val targetLocale = ULocale.forLocale(context.resources.configuration.locales[0])
        if (CommentTranslationPolicy.isSameLanguage(sourceLocale.toLanguageTag(), targetLocale.toLanguageTag())) {
            return Preparation.Unavailable(Failure.ALREADY_TARGET_LANGUAGE)
        }
        val manager = context.getSystemService(TranslationManager::class.java)
            ?: return Preparation.Unavailable(Failure.ON_DEVICE_UNAVAILABLE)
        if (request.isDisposed()) {
            return null
        }
        val capability = findOnDeviceCapability(manager, sourceLocale, targetLocale)
            ?: return Preparation.Unavailable(Failure.ON_DEVICE_UNAVAILABLE)
        return if (request.isDisposed()) null else Preparation.Ready(manager, capability)
    }

    private fun detectSourceLocale(context: Context, text: String): ULocale? {
        val manager = context.getSystemService(TextClassificationManager::class.java) ?: return null
        val language = manager.textClassifier.detectLanguage(TextLanguage.Request.Builder(text).build())
        return if (language.localeHypothesisCount > 0) language.getLocale(0) else null
    }

    private fun findOnDeviceCapability(
        manager: TranslationManager,
        sourceLocale: ULocale,
        targetLocale: ULocale
    ): TranslationCapability? = manager.getOnDeviceTranslationCapabilities(
        TranslationSpec.DATA_FORMAT_TEXT,
        TranslationSpec.DATA_FORMAT_TEXT
    ).firstOrNull { capability ->
        capability.state == TranslationCapability.STATE_ON_DEVICE &&
            CommentTranslationPolicy.capabilityMatches(capability.sourceSpec.locale.toLanguageTag(), sourceLocale.toLanguageTag()) &&
            CommentTranslationPolicy.capabilityMatches(capability.targetSpec.locale.toLanguageTag(), targetLocale.toLanguageTag())
    }

    private fun translateWithSession(
        translator: Translator?,
        request: CommentTranslationRequest<Callback>,
        lease: TranslationAdmission.Lease
    ) {
        if (translator == null) {
            lease.close()
            fail(request, Failure.ON_DEVICE_UNAVAILABLE)
            return
        }
        val session = TranslationSession(translator, lease)
        request.onCancel(session::cancel)
        val text = request.text
        if (text == null || request.isDisposed()) {
            session.destroy()
            return
        }
        try {
            val translationRequest = TranslationRequest.Builder()
                .setTranslationRequestValues(listOf(TranslationRequestValue.forText(text)))
                .build()
            translator.translate(
                translationRequest,
                session.cancellationSignal,
                completionExecutor
            ) responseCallback@{ response ->
                try {
                    if (request.isDisposed()) {
                        return@responseCallback
                    }
                    if (response.translationStatus != TranslationResponse.TRANSLATION_STATUS_SUCCESS) {
                        fail(request, Failure.TRANSLATION_FAILED)
                        return@responseCallback
                    }
                    val value = response.translationResponseValues[0]
                    val translatedText = value?.text?.toString()
                    if (value?.statusCode != TranslationResponseValue.STATUS_SUCCESS || translatedText.isNullOrBlank()) {
                        fail(request, Failure.TRANSLATION_FAILED)
                    } else {
                        request.deliver { it.onSuccess(translatedText) }
                    }
                } finally {
                    session.destroy()
                }
            }
        } catch (_: RuntimeException) {
            session.destroy()
            fail(request, Failure.TRANSLATION_FAILED)
        }
    }

    private fun fail(request: CommentTranslationRequest<Callback>, failure: Failure) {
        request.deliver { it.onFailure(failure) }
    }

    private class TranslationSession(private val translator: Translator, private val lease: TranslationAdmission.Lease) {
        val cancellationSignal = CancellationSignal()
        private val destroyed = AtomicBoolean()

        fun cancel() {
            try {
                cancellationSignal.cancel()
            } catch (_: RuntimeException) {
                // Still destroy the session if a platform cancellation listener throws.
            } finally {
                destroy()
            }
        }

        fun destroy() {
            if (destroyed.compareAndSet(false, true)) {
                try {
                    translator.destroy()
                } catch (_: RuntimeException) {
                    // A dead platform service must not prevent cancellation of other requests.
                } finally {
                    lease.close()
                }
            }
        }
    }
}
