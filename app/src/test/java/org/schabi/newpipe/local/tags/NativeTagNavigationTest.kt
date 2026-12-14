/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class NativeTagNavigationTest {
    @Test
    fun keepsOnlyValidatedServiceOwnedNavigationAndDetachesLabels() {
        val service = ServiceList.YouTube
        val url = "https://www.youtube.com/watch?v=abcdefghijk"
        fun item(id: Int, target: String, name: String) = StreamInfoItem(id, target, name, StreamType.VIDEO_STREAM)
        val valid = item(service.serviceId, url, "Fixture")
        val rows = NativeTagNavigation.rows(
            service,
            listOf(
                valid,
                item(service.serviceId, url, "Duplicate"),
                item(service.serviceId + 1, url, "Wrong service"),
                item(service.serviceId, "file:///fixture.mp4", "Local file"),
                item(service.serviceId, "https://user@example.invalid/fixture", "Credentials"),
                item(service.serviceId, url + "#fragment", "Fragment"),
                item(service.serviceId, url, "bad\nlabel")
            )
        )
        assertEquals(1, rows.size)
        assertEquals("Fixture", rows.single().title)
        assertEquals(url, rows.single().url)
    }
}
