// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.extractor.services.media_ccc

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.CancellableCall
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.services.media_ccc.extractors.MediaCCCConferenceKiosk

class MediaCCCConferenceKioskTest {
    @Test
    fun arrayOnlyResponsesRetainKioskIdentity() {
        val old = NewPipe.getDownloader()
        val localization = NewPipe.getPreferredLocalization()
        val country = NewPipe.getPreferredContentCountry()
        try {
            val url = "https://media.ccc.de/public/conferences"
            val handler = ListLinkHandler(url, url, "conferences", emptyList(), emptyList())
            for ((count, items) in listOf("[]", """[{"title":"Event","url":"https://media.ccc.de/c/event"}]""").withIndex()) {
                NewPipe.init(Fixture("""{"conferences":$items}"""))
                val kiosk = MediaCCCConferenceKiosk(MediaCCCService(2), handler, "conferences")
                kiosk.fetchPage()
                assertEquals("conferences", kiosk.name)
                assertEquals(count, kiosk.initialPage.items.size)
            }
        } finally {
            NewPipe.init(old, localization, country)
        }
    }

    private class Fixture(private val body: String) : Downloader() {
        override fun execute(request: Request) = Response(200, "OK", emptyMap(), body, body.toByteArray(), request.url())

        override fun executeAsync(request: Request, callback: AsyncCallback): CancellableCall = error("unexpected async request")
    }
}
