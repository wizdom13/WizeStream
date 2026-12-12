/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeChannelContinuationItemsTest {
    @Test
    fun explicitEmptyContinuationIsATerminalPage() {
        val response = JsonParser.`object`().from(
            """
            {
              "onResponseReceivedActions": [
                {
                  "appendContinuationItemsAction": {
                    "targetId": "videos",
                    "continuationItems": []
                  }
                }
              ]
            }
            """
        )

        val selection = YoutubeChannelContinuationItems.select(
            response,
            "appendContinuationItemsAction",
            "videos"
        )

        assertTrue(selection.items.isEmpty())
        assertEquals("videos", selection.targetId)
    }
}
