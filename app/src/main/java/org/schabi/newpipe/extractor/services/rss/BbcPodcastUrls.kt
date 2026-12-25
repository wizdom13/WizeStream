// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.extractor.services.rss

/** Only change transport URLs. The original enclosure may also be the episode's stable ID. */
object BbcPodcastUrls {
    private const val ORIGIN = "open.live.bbc.co.uk"
    private const val DISTRIBUTOR = "bbc.pdn.tritondigital.com"

    @JvmStatic
    fun isMediaHost(host: String): Boolean = host.equals(ORIGIN, true) || host.equals(DISTRIBUTOR, true)

    @JvmStatic
    fun media(url: String): String = upgrade(url, ::isMediaHost)

    fun artwork(url: String?): String? = url?.let { upgrade(it) { host -> host.equals("ichef.bbci.co.uk", true) } }

    private inline fun upgrade(url: String, allowed: (String) -> Boolean): String {
        if (!url.startsWith("http://", ignoreCase = true)) return url
        val end = url.indexOfAny(charArrayOf('/', '?', '#'), 7).let { if (it < 0) url.length else it }
        val host = url.substring(7, end).removeSuffix(":80")
        if (!allowed(host)) return url
        return "https://$host" + url.substring(end)
    }
}
