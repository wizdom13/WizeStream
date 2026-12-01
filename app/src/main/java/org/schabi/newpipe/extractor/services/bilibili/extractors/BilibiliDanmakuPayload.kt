/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.extractor.services.bilibili.extractors

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.time.Duration
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.schabi.newpipe.extractor.exceptions.ParsingException

/** Accepts the XML after HTTP decoding as well as BiliBili's compressed response variants. */
object BilibiliDanmakuPayload {
    private const val MAX_BYTES = 8 * 1024 * 1024

    @JvmStatic
    @Throws(ParsingException::class)
    fun parse(data: ByteArray): Document {
        try {
            if (data.isEmpty() || data.size > MAX_BYTES) throw IOException("Invalid danmaku response size")
            val bytes = when {
                isXml(data) -> data

                data.size >= 2 && data[0] == 0x1f.toByte() && data[1] == 0x8b.toByte() ->
                    GZIPInputStream(ByteArrayInputStream(data)).use(::readBounded)

                else -> inflate(data)
            }
            val document = Jsoup.parse(bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"), "", Parser.xmlParser())
            if (document.selectFirst("i") == null) throw IOException("Danmaku response is not XML")
            return document
        } catch (error: IOException) {
            throw ParsingException("Could not decode BiliBili danmaku", error)
        }
    }

    private fun isXml(data: ByteArray): Boolean {
        val start = if (data.size >= 3 && data[0] == 0xef.toByte() &&
            data[1] == 0xbb.toByte() && data[2] == 0xbf.toByte()
        ) {
            3
        } else {
            0
        }
        for (index in start until data.size) {
            val byte = data[index].toInt() and 0xff
            if (byte != 9 && byte != 10 && byte != 13 && byte != 32) return byte == '<'.code
        }
        return false
    }

    private fun inflate(data: ByteArray): ByteArray {
        var firstFailure: IOException? = null
        for (raw in listOf(true, false)) {
            val inflater = Inflater(raw)
            try {
                return InflaterInputStream(ByteArrayInputStream(data), inflater).use(::readBounded)
            } catch (error: IOException) {
                if (error is InterruptedIOException) throw error
                if (firstFailure == null) firstFailure = error
            } finally {
                inflater.end()
            }
        }
        throw firstFailure ?: IOException("Invalid compressed danmaku")
    }

    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Danmaku request cancelled")
            val count = input.read(buffer)
            if (count == -1) return output.toByteArray()
            if (count == 0) throw IOException("Danmaku decompression made no progress")
            if (output.size() + count > MAX_BYTES) throw IOException("Danmaku response exceeds size limit")
            output.write(buffer, 0, count)
        }
    }

    @JvmStatic
    fun isRenderable(element: Element): Boolean {
        val fields = element.attr("p").split(',')
        if (fields.size < 6 || fields[5].toIntOrNull() == null || fields[5].toIntOrNull() == 3) return false
        return runCatching {
            duration(fields[0])
            fields[1].toInt() in 1..9 &&
                fields[2].toInt() > 0 && fields[3].toLong() in 0L..0xffffffL
        }.getOrDefault(false)
    }

    /** The first XML field is the exact video timestamp in seconds, without a display offset. */
    @JvmStatic
    @Throws(ParsingException::class)
    fun duration(seconds: String): Duration {
        try {
            if (seconds.length !in 1..32) throw NumberFormatException("Invalid timestamp length")
            val fields = seconds.split('.', limit = 2)
            val whole = fields[0]
            val fraction = fields.getOrElse(1) { "" }
            if (whole.length > 16 || fraction.length > 9 ||
                whole.isEmpty() && fraction.isEmpty() ||
                !whole.all { it in '0'..'9' } || !fraction.all { it in '0'..'9' }
            ) {
                throw NumberFormatException("Invalid decimal timestamp")
            }
            val wholeMillis = Math.multiplyExact(whole.ifEmpty { "0" }.toLong(), 1000L)
            val fractionalMillis = fraction.take(3).padEnd(3, '0').toLong()
            return Duration.ofMillis(Math.addExact(wholeMillis, fractionalMillis))
        } catch (error: RuntimeException) {
            throw ParsingException("Invalid BiliBili danmaku timestamp", error)
        }
    }
}
