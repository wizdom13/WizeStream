/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.voiceover

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class YandexVoiceOverProtocolTest {
    @Test
    fun sessionBodyAndItsSignatureMatchIndependentReferenceBytes() {
        val body = YandexVoiceOverProtocol.sessionRequest(YandexVoiceOverFixtures.string("uuid"))
        assertArrayEquals(YandexVoiceOverFixtures.bytes("session_request"), body)
        assertEquals(YandexVoiceOverFixtures.string("session_signature"), YandexVoiceOverProtocol.signature(body))
        assertEquals(YandexVoiceOverFixtures.string("token"), YandexVoiceOverProtocol.token(YandexVoiceOverFixtures.string("uuid")))
    }

    @Test
    fun manualAutoAndPollingRequestsMatchThePinnedProtobufWireFormat() {
        val first = YandexVoiceOverProtocol.translationRequest(YandexVoiceOverFixtures.request, true)
        assertArrayEquals(YandexVoiceOverFixtures.bytes("manual_first_request"), first)
        assertEquals(YandexVoiceOverFixtures.string("manual_first_signature"), YandexVoiceOverProtocol.signature(first))
        assertArrayEquals(
            YandexVoiceOverFixtures.bytes("auto_first_request"),
            YandexVoiceOverProtocol.translationRequest(
                YandexVoiceOverFixtures.request.copy(sourceLanguage = "auto", targetLanguage = "kk"),
                true
            )
        )
        val poll = YandexVoiceOverProtocol.translationRequest(YandexVoiceOverFixtures.request, false)
        assertArrayEquals(YandexVoiceOverFixtures.bytes("poll_request"), poll)
        assertEquals(YandexVoiceOverFixtures.string("poll_signature"), YandexVoiceOverProtocol.signature(poll))
    }

    @Test
    fun decodesRepresentativeRepliesAndProto3DefaultFailure() {
        assertEquals(
            YandexVoiceOverProtocol.Session("fixture-session-key", 3600),
            YandexVoiceOverProtocol.sessionResponse(YandexVoiceOverFixtures.bytes("session_response"))
        )
        val success = YandexVoiceOverProtocol.translationResponse(YandexVoiceOverFixtures.bytes("finished_response"))
        assertEquals(1, success.status)
        assertEquals(YandexVoiceOverFixtures.string("audio_url"), success.audioUrl)
        assertFalse(success.shouldRetry)
        val waiting = YandexVoiceOverProtocol.translationResponse(YandexVoiceOverFixtures.bytes("waiting_response"))
        assertEquals(2, waiting.status)
        assertEquals(12, waiting.remainingSeconds)
        val failed = YandexVoiceOverProtocol.translationResponse(YandexVoiceOverFixtures.bytes("failed_response"))
        assertEquals(0, failed.status)
        assertTrue(failed.shouldRetry)
    }

    @Test
    fun forwardCompatibleUnknownFieldsDoNotReplaceKnownValues() {
        val unknownField = YandexVoiceOverFixtures.hex("a00601")
        assertEquals(
            YandexVoiceOverProtocol.Session("fixture-session-key", 3600),
            YandexVoiceOverProtocol.sessionResponse(YandexVoiceOverFixtures.bytes("session_response") + unknownField)
        )
        val result = YandexVoiceOverProtocol.translationResponse(YandexVoiceOverFixtures.bytes("finished_response") + unknownField)
        assertEquals(1, result.status)
        assertEquals(YandexVoiceOverFixtures.string("audio_url"), result.audioUrl)
    }

    @Test
    fun rejectsTruncationWrongWireTypesInvalidUtf8AndUnknownOnlyReplies() {
        listOf("", "80", "20010a05ff", "220100", "0801", "2c", "0a01ff", "200111000000000000f87f", "a00601").forEach { value ->
            assertThrows("Malformed fixture $value", VoiceOverProtocolException::class.java) {
                YandexVoiceOverProtocol.translationResponse(YandexVoiceOverFixtures.hex(value))
            }
        }
        assertThrows(VoiceOverProtocolException::class.java) {
            YandexVoiceOverProtocol.translationResponse(ByteArray(YandexVoiceOverProtocol.MAX_RESPONSE_BYTES + 1))
        }
    }

    @Test
    fun sessionCannotInstallAnEmptyExpiredOrHeaderInjectingSecret() {
        listOf("", "0a0161", "0a01611000", "0a03610a6210901c", "0a016110ffffffffffffffffff01", "080110901c").forEach { value ->
            assertThrows("Malformed session fixture $value", VoiceOverProtocolException::class.java) {
                YandexVoiceOverProtocol.sessionResponse(YandexVoiceOverFixtures.hex(value))
            }
        }
    }
}

internal object YandexVoiceOverFixtures {
    private val data = requireNotNull(javaClass.getResourceAsStream("/voiceover/yandex-vot-reference.json")).use {
        JsonParser.`object`().from(it)
    }

    val request = VoiceOverRequest(string("video_id"), data.getLong("duration_seconds"), "en", "ru")

    fun string(name: String): String = data.getString(name)
    fun bytes(name: String): ByteArray = hex(string(name))
    fun hex(value: String): ByteArray = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
