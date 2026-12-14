package org.schabi.newpipe.extractor.services.soundcloud.extractors

import org.schabi.newpipe.extractor.stream.DeliveryMethod

/** Never infer progressive delivery from a codec or an unknown protocol. */
object SoundCloudTranscodingPolicy {
    @JvmStatic
    fun deliveryMethod(preset: String?, protocol: String?): DeliveryMethod? {
        if (preset == null || listOf("mp3", "opus", "aac_160k", "aac_96k")
                .none(preset::contains)
        ) {
            return null
        }
        return when (protocol) {
            "progressive" -> DeliveryMethod.PROGRESSIVE_HTTP
            "hls" -> DeliveryMethod.HLS
            else -> null
        }
    }
}
