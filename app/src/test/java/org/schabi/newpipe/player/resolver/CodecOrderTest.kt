// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.resolver

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodecOrderTest {
    @Test
    fun honorOrderAndAv1ExclusionWithoutAcceptingPartialSettings() {
        val order = "av1,avc,vp9,hevc"
        val expected = listOf(MimeTypes.VIDEO_AV1, MimeTypes.VIDEO_H264, MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_H265)
        assertEquals(expected, CodecOrder.parse(order, true))
        assertEquals(expected.drop(1), CodecOrder.parse(order, false))
        assertTrue(CodecOrder.parse("auto", true).isEmpty())
        assertTrue(CodecOrder.parse("av1,avc,avc,hevc", true).isEmpty())
    }
}
