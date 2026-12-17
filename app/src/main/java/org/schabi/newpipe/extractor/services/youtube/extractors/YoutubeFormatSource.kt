package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import java.net.URI
import org.schabi.newpipe.extractor.utils.Parser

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
                Parser.compatParseMap(value)
            } catch (_: IllegalArgumentException) {
                return null
            } catch (_: IndexOutOfBoundsException) {
                return null
            }
            val url = mediaUrl(fields["url"]) ?: return null
            val signature = fields["s"]?.takeIf { it.isNotBlank() } ?: return null
            val parameter = fields["sp"]?.takeIf { it.isNotBlank() } ?: return null
            return YoutubeFormatSource("$url&$parameter=SIGNATURE_PLACEHOLDER", signature)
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
