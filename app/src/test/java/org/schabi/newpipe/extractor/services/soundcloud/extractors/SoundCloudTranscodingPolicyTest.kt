package org.schabi.newpipe.extractor.services.soundcloud.extractors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.stream.DeliveryMethod

class SoundCloudTranscodingPolicyTest {
    @Test
    fun codecDoesNotOverrideDelivery() {
        for (preset in listOf("opus_0_0", "mp3_0_1", "aac_160k", "aac_96k")) {
            assertEquals(
                DeliveryMethod.PROGRESSIVE_HTTP,
                SoundCloudTranscodingPolicy.deliveryMethod(preset, "progressive")
            )
            assertEquals(
                DeliveryMethod.HLS,
                SoundCloudTranscodingPolicy.deliveryMethod(preset, "hls")
            )
        }
    }

    @Test
    fun unknownAndEncryptedProtocolsAreRejected() {
        for (protocol in listOf(null, "", "encrypted-hls", "dash", "unknown")) {
            assertNull(SoundCloudTranscodingPolicy.deliveryMethod("opus_0_0", protocol))
        }
        assertNull(SoundCloudTranscodingPolicy.deliveryMethod("unknown", "progressive"))
    }
}
