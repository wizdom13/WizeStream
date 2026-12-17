package org.schabi.newpipe.extractor.services.youtube

import java.io.IOException
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.localization.Localization

object YoutubeChannelHandleFallback {
    private const val YOUTUBE_URL = "https://www.youtube.com/"

    private val channelIdPatterns = listOf(
        Regex(
            """itemprop=["']channelId["'][^>]*content=["'](UC[A-Za-z0-9_-]{22})["']""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """content=["'](UC[A-Za-z0-9_-]{22})["'][^>]*itemprop=["']channelId["']""",
            RegexOption.IGNORE_CASE
        ),
        Regex(""""externalId"\s*:\s*"(UC[A-Za-z0-9_-]{22})""""),
        Regex(""""channelId"\s*:\s*"(UC[A-Za-z0-9_-]{22})""""),
        Regex("""https://www\.youtube\.com/channel/(UC[A-Za-z0-9_-]{22})""")
    )

    @JvmStatic
    @Throws(IOException::class, ExtractionException::class)
    fun resolve(
        downloader: Downloader,
        idOrPath: String,
        localization: Localization
    ): String? {
        val path = idOrPath.removePrefix("/")
        if (!path.startsWith("@")) {
            return null
        }

        val headers = YoutubeParsingHelper.getOriginReferrerHeaders(YOUTUBE_URL).toMutableMap()
        headers["Cookie"] = listOf(YoutubeParsingHelper.generateConsentCookie())

        val response = downloader.get(YOUTUBE_URL + path, headers, localization)
        if (response.responseCode() !in 200..299) {
            return null
        }

        return extractChannelId(response.responseBody())
    }

    @JvmStatic
    internal fun extractChannelId(page: String): String? = channelIdPatterns
        .asSequence()
        .mapNotNull { pattern -> pattern.find(page)?.groupValues?.getOrNull(1) }
        .firstOrNull()
}
