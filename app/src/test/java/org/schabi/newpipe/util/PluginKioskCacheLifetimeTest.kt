/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType

class PluginKioskCacheLifetimeTest {
    @Test
    fun pluginKioskCannotInheritLongMediaMetadataLifetime() {
        val info = kiosk(ServiceList.FIRST_DYNAMIC_PLUGIN_ID)
        assertEquals(60_000L, StreamCacheLifetime.expiration(info, 300_000L))
        assertEquals(60_000L, StreamCacheLifetime.expiration(info, 3_600_000L))
        assertEquals(15_000L, StreamCacheLifetime.expiration(info, 15_000L))
        assertEquals(0L, StreamCacheLifetime.expiration(info, 0L))
    }

    @Test
    fun builtInKiosksAndOrdinaryPluginStreamsKeepTheirExistingLifetime() {
        assertEquals(3_600_000L, StreamCacheLifetime.expiration(kiosk(ServiceList.YouTube.serviceId), 3_600_000L))
        val stream = StreamInfo(ServiceList.FIRST_DYNAMIC_PLUGIN_ID, "fixture", "https://example.test/video", "Fixture").apply {
            streamType = StreamType.VIDEO_STREAM
        }
        assertEquals(300_000L, StreamCacheLifetime.expiration(stream, 300_000L))
    }

    private fun kiosk(serviceId: Int): KioskInfo = mock(KioskInfo::class.java).also {
        `when`(it.serviceId).thenReturn(serviceId)
    }
}
