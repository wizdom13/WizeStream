// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.extractor.services.rss

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.schabi.newpipe.player.datasource.ManagedMediaHttp

class BbcPodcastUrlsTest {
    private val origin = "https://open.live.bbc.co.uk/podcast.mp3"
    private val location = "http://bbc.pdn.tritondigital.com/a%2Fb.mp3?one=%26+&two=2"

    @Test
    fun upgradesOnlyKnownHostsAndDefaultPorts() {
        assertEquals(origin, BbcPodcastUrls.media("http://open.live.bbc.co.uk:80/podcast.mp3"))
        assertEquals("https://ichef.bbci.co.uk/a.jpg", BbcPodcastUrls.artwork("http://ichef.bbci.co.uk/a.jpg"))
        for (url in listOf(origin, "http://other.example/p", "http://open.live.bbc.co.uk.evil.example/p", "http://open.live.bbc.co.uk@other.example/p", "http://open.live.bbc.co.uk:8080/p")) {
            assertEquals(url, BbcPodcastUrls.media(url))
            assertEquals(url, BbcPodcastUrls.artwork(url))
        }
        assertEquals(location, BbcPodcastUrls.artwork(location))
        assertEquals("http://ichef.bbci.co.uk/a", BbcPodcastUrls.media("http://ichef.bbci.co.uk/a"))
    }

    @Test
    fun upgradesSecondHopBeforeOkHttpFollowsItAndLeavesOtherRedirectsAlone() {
        fun redirect(from: String, target: String, code: Int = 302) = Response.Builder()
            .request(Request.Builder().url(from).header("Range", "bytes=10-").build())
            .protocol(Protocol.HTTP_1_1).message("Found").code(code).header("Location", target).build()
        val response = redirect(origin, location)
        val upgraded = ManagedMediaHttp.upgradeBbcRedirect(response)
        assertEquals(location.replaceFirst("http:", "https:"), upgraded.header("Location"))
        assertSame(response.request, upgraded.request)
        for (other in listOf(
            redirect("https://other.example/", location),
            redirect(origin, "http://other.example/a"),
            redirect(origin, location, 200),
            redirect(origin, "/relative")
        )) {
            assertSame(other, ManagedMediaHttp.upgradeBbcRedirect(other))
        }
    }
}
