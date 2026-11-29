/*
 * Protocol definitions and signing adapted from FOSWLY/vot.js at 990c9c1:
 * packages/core/src/protobuf.ts, packages/shared/src/protos/yandex.proto,
 * packages/shared/src/secure.ts and packages/shared/src/data/config.ts.
 * https://github.com/FOSWLY/vot.js/tree/990c9c1
 *
 * MIT License
 *
 * Copyright (c) 2024 FOSWLY
 * Copyright (c) 2026 WizeStream contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 *
 * SPDX-License-Identifier: MIT
 */
package org.schabi.newpipe.player.voiceover

import com.google.protobuf.CodedInputStream
import com.google.protobuf.CodedOutputStream
import com.google.protobuf.WireFormat
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object YandexVoiceOverProtocol {
    const val HOST = "api.browser.yandex.ru"
    const val SESSION_PATH = "/session/create"
    const val TRANSLATE_PATH = "/video-translation/translate"
    const val COMPONENT_VERSION = "26.11.1.1124"
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/154.0.0.0 YaBrowser/26.11.0.0 Safari/537.36"
    const val MAX_RESPONSE_BYTES = 65_536
    private const val HMAC_KEY = "bt8xH3VOlb4mqf0nqAibnDOoiPlXsisf"
    private val SESSION_FIELDS = setOf(1, 2)
    private val TRANSLATION_FIELDS = setOf(1, 2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13)

    enum class Status(val value: Int) {
        FAILED(0),
        FINISHED(1),
        WAITING(2),
        LONG_WAITING(3),
        PART_CONTENT(5),
        AUDIO_REQUESTED(6),
        SESSION_REQUIRED(7)
    }

    data class Session(val secretKey: String, val expiresSeconds: Int)

    data class Translation(
        val status: Int,
        val audioUrl: String?,
        val remainingSeconds: Int?,
        val shouldRetry: Boolean
    )

    fun sessionRequest(uuid: String): ByteArray = message {
        writeString(1, uuid)
        writeString(2, "video-translation")
    }

    fun translationRequest(request: VoiceOverRequest, firstRequest: Boolean): ByteArray = message {
        writeString(3, "https://youtu.be/${request.videoId}")
        if (firstRequest) writeBool(5, true)
        writeDouble(6, request.durationSeconds.toDouble())
        writeBool(7, true)
        writeString(8, request.sourceLanguage)
        if (request.sourceLanguage != VoiceOverLanguages.AUTO) writeBool(9, true)
        writeString(14, request.targetLanguage)
        writeBool(15, true)
        writeInt32(16, 2)
        // Proto3 omits false/empty defaults. No device ID, title, translationHelp,
        // source-media URL, live flag, cache bypass, or account-only voice is sent.
    }

    fun signature(body: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(HMAC_KEY.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digits = "0123456789abcdef"
        return buildString(64) {
            mac.doFinal(body).forEach { byte ->
                val value = byte.toInt() and 0xff
                append(digits[value ushr 4])
                append(digits[value and 0xf])
            }
        }
    }

    fun token(uuid: String): String {
        val value = "$uuid:$TRANSLATE_PATH:$COMPONENT_VERSION"
        return "${signature(value.toByteArray(Charsets.UTF_8))}:$value"
    }

    fun sessionResponse(bytes: ByteArray): Session {
        var key: String? = null
        var expires = 0
        readMessage(bytes) { input, tag ->
            when (tag) {
                10 -> key = input.readStringRequireUtf8()
                16 -> expires = input.readInt32()
                else -> skipUnknown(input, tag, SESSION_FIELDS)
            }
        }
        val secretKey = key
        if (secretKey.isNullOrEmpty() || secretKey.length > 4096 ||
            secretKey.any { it.code !in 33..126 } || expires <= 0
        ) {
            throw VoiceOverProtocolException("Invalid translation session")
        }
        return Session(secretKey, expires)
    }

    fun translationResponse(bytes: ByteArray): Translation {
        var status = 0 // FAILED is the proto3 default and may be omitted.
        var url: String? = null
        var remaining: Int? = null
        var shouldRetry = false
        var recognized = false
        readMessage(bytes) { input, tag ->
            when (tag) {
                10 -> url = input.readStringRequireUtf8()

                17 -> {
                    val duration = input.readDouble()
                    if (!duration.isFinite() || duration < 0) throw VoiceOverProtocolException("Invalid audio duration")
                }

                32 -> status = input.readInt32()

                40 -> remaining = input.readInt32()

                48, 88, 104 -> input.readInt32()

                58, 66, 74 -> input.readStringRequireUtf8()

                80 -> input.readBool()

                96 -> shouldRetry = input.readInt32() == 1

                else -> {
                    skipUnknown(input, tag, TRANSLATION_FIELDS)
                    return@readMessage
                }
            }
            recognized = true
        }
        if (!recognized) throw VoiceOverProtocolException("Missing translation response")
        return Translation(status, url, remaining, shouldRetry)
    }

    private inline fun readMessage(bytes: ByteArray, read: (CodedInputStream, Int) -> Unit) {
        if (bytes.isEmpty() || bytes.size > MAX_RESPONSE_BYTES) throw VoiceOverProtocolException("Invalid response size")
        try {
            val input = CodedInputStream.newInstance(bytes)
            input.setRecursionLimit(16)
            while (true) {
                val tag = input.readTag()
                if (tag == 0) break
                read(input, tag)
            }
            input.checkLastTagWas(0)
        } catch (error: IOException) {
            throw VoiceOverProtocolException("Invalid translation protocol response", error)
        }
    }

    private fun skipUnknown(input: CodedInputStream, tag: Int, knownFields: Set<Int>) {
        if (WireFormat.getTagFieldNumber(tag) in knownFields || !input.skipField(tag)) {
            throw VoiceOverProtocolException("Invalid translation field")
        }
    }

    private inline fun message(write: CodedOutputStream.() -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        val output = CodedOutputStream.newInstance(bytes)
        output.write()
        output.flush()
        return bytes.toByteArray()
    }
}

internal class VoiceOverProtocolException(message: String, cause: Throwable? = null) : IOException(message, cause)
