package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import java.net.URI
import java.net.URLDecoder

/** A conventional stream candidate. Signature decoding and playback can still fail. */
internal class YoutubeFormatSource private constructor(val url: String, val signature: String?) {
    companion object {
        @JvmStatic
        fun from(format: JsonObject?): YoutubeFormatSource? {
            if (format == null) return null
            mediaUrl(format.getString("url"))?.let { return YoutubeFormatSource(it, null) }
            return cipherSource(format.getString("cipher"))
                ?: cipherSource(format.getString("signatureCipher"))
        }

        private fun mediaUrl(value: String?): String? {
            if (value.isNullOrBlank()) return null
            val uri = try {
                URI.create(value)
            } catch (_: IllegalArgumentException) {
                return null
            }
            return value.takeIf {
                !uri.host.isNullOrEmpty() && (uri.scheme.equals("https", true) || uri.scheme.equals("http", true))
            }
        }

        private fun cipherSource(value: String?): YoutubeFormatSource? {
            if (value.isNullOrBlank()) return null
            val fields = try {
                // Split only the outer fields. Padding and query values can contain '='.
                value.splitToSequence('&').associate { field ->
                    field.substringBefore('=') to URLDecoder.decode(field.substringAfter('=', ""), "UTF-8")
                }
            } catch (_: IllegalArgumentException) {
                return null
            }
            val url = mediaUrl(fields["url"]) ?: return null
            val signature = fields["s"]?.takeIf { it.isNotBlank() } ?: return null
            val parameter = fields["sp"]?.takeIf { it.isNotBlank() } ?: return null
            val base = url.substringBefore('#')
            val separator = when {
                base.endsWith('?') || base.endsWith('&') -> ""
                '?' in base -> "&"
                else -> "?"
            }
            return YoutubeFormatSource("$base$separator$parameter=SIGNATURE_PLACEHOLDER" + url.removePrefix(base), signature)
        }

        @JvmStatic
        fun describe(formats: JsonArray?, adaptive: JsonArray?): String {
            var direct = 0
            var cipher = 0
            for (array in listOfNotNull(formats, adaptive)) {
                for (entry in array) {
                    val source = from(entry as? JsonObject) ?: continue
                    if (source.signature == null) direct++ else cipher++
                }
            }
            return ",directUrls=$direct,cipherUrls=$cipher"
        }
    }
}
