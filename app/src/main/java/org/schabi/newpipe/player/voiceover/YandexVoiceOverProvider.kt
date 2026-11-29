/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.voiceover

import android.content.Context
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.schabi.newpipe.player.voiceover.YandexVoiceOverProtocol.Status

/**
 * Anonymous, on-demand translation of an already validated public YouTube item.
 *
 * Sessions exist only for this invocation. Neither application cookies nor account credentials
 * enter this client. Audio-upload/account-required responses are terminal, not fallback paths.
 */
class YandexVoiceOverProvider internal constructor(
    private val calls: Call.Factory,
    private val clockMillis: () -> Long,
    private val pause: suspend (Long) -> Unit,
    private val newUuid: () -> String,
    private val timeoutMillis: Long = TRANSLATION_TIMEOUT_MILLIS
) : VoiceOverProvider {
    constructor() : this(
        newHttpClient(),
        { System.nanoTime() / 1_000_000 },
        { delay(it) },
        { UUID.randomUUID().toString().replace("-", "").uppercase(Locale.ROOT) }
    )

    constructor(context: Context) : this(
        newHttpClient(context),
        { System.nanoTime() / 1_000_000 },
        { delay(it) },
        { UUID.randomUUID().toString().replace("-", "").uppercase(Locale.ROOT) }
    )

    override suspend fun translate(
        request: VoiceOverRequest,
        onProgress: (VoiceOverProgress) -> Unit
    ): VoiceOverResult {
        currentCoroutineContext().ensureActive()
        invalidRequest(request)?.let { return VoiceOverResult.Unsupported(it) }
        return try {
            withTimeoutOrNull(timeoutMillis) {
                translateWithinDeadline(request, onProgress)
            } ?: timeout()
        } catch (error: CancellationException) {
            throw error
        } catch (error: VoiceOverProtocolException) {
            VoiceOverResult.Failure("protocol_error")
        } catch (error: IOException) {
            VoiceOverResult.Failure("network_error", retryable = true)
        }
    }

    private suspend fun translateWithinDeadline(
        request: VoiceOverRequest,
        onProgress: (VoiceOverProgress) -> Unit
    ): VoiceOverResult {
        val started = clockMillis()
        var session: Session? = null
        var sessionsCreated = 0
        onProgress(VoiceOverProgress(VoiceOverProgress.Phase.STARTING))
        repeat(MAX_POLL_ATTEMPTS) { attempt ->
            currentCoroutineContext().ensureActive()
            if (remainingMillis(started) <= 0) return timeout()
            val previousSession = session
            if (previousSession == null || clockMillis() >= previousSession.expiresAtMillis) {
                if (sessionsCreated >= MAX_SESSION_CREATIONS) {
                    return VoiceOverResult.Failure("session_expired", retryable = true)
                }
                val uuid = newUuid()
                val body = YandexVoiceOverProtocol.sessionRequest(uuid)
                val response = post(YandexVoiceOverProtocol.SESSION_PATH, body)
                httpFailure(response)?.let { return it }
                val decoded = YandexVoiceOverProtocol.sessionResponse(response.body)
                session = Session(uuid, decoded.secretKey, clockMillis() + decoded.expiresSeconds.toLong() * 1000)
                sessionsCreated++
            }
            currentCoroutineContext().ensureActive()
            if (remainingMillis(started) <= 0) return timeout()
            val body = YandexVoiceOverProtocol.translationRequest(request, firstRequest = attempt == 0)
            val response = post(YandexVoiceOverProtocol.TRANSLATE_PATH, body, requireNotNull(session))
            currentCoroutineContext().ensureActive()
            if (remainingMillis(started) <= 0) return timeout()
            httpFailure(response)?.let { return it }
            val translation = YandexVoiceOverProtocol.translationResponse(response.body)
            when (translation.status) {
                Status.FAILED.value -> return VoiceOverResult.Failure("translation_failed", translation.shouldRetry)

                Status.FINISHED.value -> {
                    val url = validatedAudioUrl(translation.audioUrl)
                        ?: return VoiceOverResult.Failure("invalid_audio_url")
                    return VoiceOverResult.Success(url)
                }

                Status.AUDIO_REQUESTED.value -> return VoiceOverResult.NeedsAudioUpload

                Status.SESSION_REQUIRED.value -> return VoiceOverResult.NeedsLogin

                Status.PART_CONTENT.value -> {
                    // The URL covers only the first part. Wait for FINISHED so seeking never
                    // silently enters untranslated audio, and do not fetch this partial URL.
                    if (validatedAudioUrl(translation.audioUrl) == null) {
                        return VoiceOverResult.Failure("invalid_audio_url")
                    }
                }

                Status.WAITING.value, Status.LONG_WAITING.value -> Unit

                else -> return VoiceOverResult.Failure("protocol_error")
            }
            val estimate = translation.remainingSeconds?.takeIf { it >= 0 }?.toLong()
            val phase = if (translation.status == Status.LONG_WAITING.value) {
                VoiceOverProgress.Phase.QUEUED
            } else {
                VoiceOverProgress.Phase.TRANSLATING
            }
            currentCoroutineContext().ensureActive()
            onProgress(VoiceOverProgress(phase, estimate))
            val remaining = remainingMillis(started)
            if (remaining <= 0) return timeout()
            val waitMillis = (estimate ?: DEFAULT_POLL_SECONDS).coerceIn(MIN_POLL_SECONDS, MAX_POLL_SECONDS) * 1000
            pause(minOf(waitMillis, remaining))
        }
        return timeout()
    }

    private fun remainingMillis(started: Long): Long = timeoutMillis - (clockMillis() - started).coerceAtLeast(0)

    private fun invalidRequest(request: VoiceOverRequest): String? = when {
        !VIDEO_ID.matches(request.videoId) -> "invalid_video_id"
        request.durationSeconds !in 1..MAX_DURATION_SECONDS -> "invalid_duration"
        request.sourceLanguage !in VoiceOverLanguages.sourceLanguages -> "unsupported_source_language"
        request.targetLanguage !in VoiceOverLanguages.targetLanguages -> "unsupported_target_language"
        else -> null
    }

    private suspend fun post(path: String, body: ByteArray, session: Session? = null): HttpReply {
        currentCoroutineContext().ensureActive()
        val request = Request.Builder()
            .url("https://${YandexVoiceOverProtocol.HOST}$path")
            .header("User-Agent", YandexVoiceOverProtocol.USER_AGENT)
            .header("Accept", "application/x-protobuf")
            .header("Content-Type", "application/x-protobuf")
            .header("Accept-Language", "en")
            .header("Cache-Control", "no-cache")
            .header("Pragma", "no-cache")
            .header("Vtrans-Signature", YandexVoiceOverProtocol.signature(body))
            .apply {
                if (session != null) {
                    header("Sec-Vtrans-Sk", session.secretKey)
                    header("Sec-Vtrans-Token", YandexVoiceOverProtocol.token(session.uuid))
                }
            }
            .post(body.toRequestBody(PROTOBUF))
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = calls.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            if (!continuation.isActive) return@suspendCancellableCoroutine
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val reply = response.use {
                            if (response.request.url != request.url) {
                                throw VoiceOverProtocolException("Unexpected translation response origin")
                            }
                            HttpReply(response.code, if (response.code == 200) readBody(response) else byteArrayOf())
                        }
                        if (continuation.isActive) continuation.resume(reply)
                    } catch (error: Exception) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(
                                if (error is IOException) error else VoiceOverProtocolException("Invalid translation body", error)
                            )
                        }
                    }
                }
            })
        }
    }

    private fun readBody(response: Response): ByteArray {
        val body = response.body ?: throw VoiceOverProtocolException("Missing translation body")
        if (body.contentLength() > YandexVoiceOverProtocol.MAX_RESPONSE_BYTES) {
            throw VoiceOverProtocolException("Translation response too large")
        }
        val source = body.source()
        if (source.request(YandexVoiceOverProtocol.MAX_RESPONSE_BYTES.toLong() + 1)) {
            throw VoiceOverProtocolException("Translation response too large")
        }
        return source.readByteArray()
    }

    private fun httpFailure(response: HttpReply): VoiceOverResult? = when (response.code) {
        200 -> null
        401, 403 -> VoiceOverResult.NeedsLogin
        else -> VoiceOverResult.Failure("http_error", response.code == 408 || response.code == 429 || response.code in 500..599)
    }

    private data class HttpReply(val code: Int, val body: ByteArray)
    private data class Session(val uuid: String, val secretKey: String, val expiresAtMillis: Long)

    companion object {
        const val MAX_DURATION_SECONDS = 14_400L
        private const val TRANSLATION_TIMEOUT_MILLIS = 10 * 60 * 1000L
        private const val MAX_POLL_ATTEMPTS = 120
        private const val MAX_SESSION_CREATIONS = 3
        private const val MIN_POLL_SECONDS = 5L
        private const val MAX_POLL_SECONDS = 30L
        private const val DEFAULT_POLL_SECONDS = 10L
        private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
        private val PROTOBUF = "application/x-protobuf".toMediaType()

        internal fun newHttpClient(context: Context? = null): OkHttpClient = VoiceOverHttpClient.builder(context)
            .callTimeout(30, TimeUnit.SECONDS)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        internal fun validatedAudioUrl(value: String?): String? {
            if (value == null || value.length > 16_384 || !value.startsWith("https://", ignoreCase = true) ||
                value.any { it.isWhitespace() || it.isISOControl() || it == '\\' }
            ) {
                return null
            }
            val url = value.toHttpUrlOrNull() ?: return null
            // Direct audio origin used by the upstream extension at b2210b7:
            // src/videoHandler/modules/proxyShared.ts. No third-party proxy is used.
            return value.takeIf {
                url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
                    url.fragment == null && url.host == "vtrans.s3-private.mds.yandex.net" &&
                    url.encodedPath.startsWith("/tts/prod/")
            }
        }

        private fun timeout() = VoiceOverResult.Failure("timeout", retryable = true)
    }
}
