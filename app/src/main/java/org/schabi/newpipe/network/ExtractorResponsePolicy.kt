/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/** Provider APIs must receive their own HTTP errors instead of a YouTube challenge. */
object ExtractorResponsePolicy {
    private val youtubeHosts = setOf(
        "youtube.com",
        "youtu.be",
        "youtube-nocookie.com",
        "youtubei.googleapis.com",
        "youtube.googleapis.com"
    )

    @JvmStatic
    @Throws(ReCaptchaException::class)
    fun checkResponseCode(response: Response, originalUrl: String) {
        if (response.code != 429) return
        val destination = response.request.url
        // Use the response's destination: an unrelated host reached by a redirect can rate-limit
        // without offering YouTube's solvable challenge. Google's /sorry/ redirect is an exception
        // only when the original request belonged to YouTube.
        val redirectedChallenge = destination.isHttps &&
            destination.host.trimEnd('.') in setOf("google.com", "www.google.com") &&
            destination.encodedPath.startsWith("/sorry/") &&
            originalUrl.toHttpUrlOrNull()?.host?.let(::isYoutubeHost) == true
        if (isYoutubeHost(destination.host) || redirectedChallenge) {
            throw ReCaptchaException("reCaptcha Challenge requested", originalUrl)
        }
    }

    private fun isYoutubeHost(host: String): Boolean {
        val normalized = host.trimEnd('.')
        return youtubeHosts.any { normalized == it || normalized.endsWith(".$it") }
    }
}
