/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.bandcamp.extractors

import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonParserException
import java.io.IOException
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/**
 * Resolve provider IDs without guessing artist or release slugs.
 * Try the newer mobile endpoint only when the legacy endpoint is missing or returns HTML.
 */
internal object BandcampTralbumResolver {
    class RateLimited : ParsingException("Bandcamp release details returned HTTP 429")

    @JvmStatic
    @Throws(ParsingException::class)
    fun resolve(bandId: Long, itemId: Long, itemType: String): String {
        if (bandId <= 0 || itemId <= 0 || itemType !in setOf("a", "t", "album", "track")) {
            throw ParsingException("Invalid Bandcamp album or track ID")
        }
        val query = "band_id=$bandId&tralbum_id=$itemId&tralbum_type=${itemType.first()}"
        try {
            val legacy = request(22, query)
            val response = if (legacy.responseCode() in setOf(404, 410) ||
                (legacy.responseCode() in 200..299 && legacy.responseBody().trimStart().startsWith("<"))
            ) {
                request(25, query)
            } else {
                legacy
            }
            if (response.responseCode() == 429) throw RateLimited()
            if (response.responseCode() !in 200..299) {
                throw ParsingException("Bandcamp release details returned HTTP ${response.responseCode()}")
            }
            if (response.responseBody().trimStart().startsWith("<")) {
                throw ParsingException("Bandcamp release details returned HTML instead of JSON")
            }
            val url = JsonParser.`object`().from(response.responseBody()).getString("bandcamp_url")
            if (url.isNullOrBlank()) {
                throw ParsingException("Bandcamp response did not contain an album or track URL")
            }
            return url.replace("http://", "https://")
        } catch (error: JsonParserException) {
            throw ParsingException("Ids could not be translated to URL", error)
        } catch (error: ReCaptchaException) {
            throw ParsingException("Ids could not be translated to URL", error)
        } catch (error: IOException) {
            throw ParsingException("Ids could not be translated to URL", error)
        }
    }

    private fun request(version: Int, query: String): Response = NewPipe.getDownloader().get(
        "${BandcampExtractorHelper.BASE_API_URL}/mobile/$version/tralbum_details?$query",
        mapOf("Accept" to listOf("application/json"))
    )
}
