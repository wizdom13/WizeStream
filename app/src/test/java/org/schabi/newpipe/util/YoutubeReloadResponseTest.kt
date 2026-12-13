package org.schabi.newpipe.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException

class YoutubeReloadResponseTest {
    @Test
    fun recognizesBothExactReloadMessages() {
        assertTrue(
            YoutubeReloadResponse.isTransient(
                ContentNotAvailableException("The page needs to be reloaded.")
            )
        )
        assertTrue(
            YoutubeReloadResponse.isTransient(
                ContentNotAvailableException("Got error: \"The page needs to be reloaded.\"")
            )
        )
    }

    @Test
    fun rejectsRestrictionsAndUnrelatedFailures() {
        assertFalse(YoutubeReloadResponse.isTransient(null))
        assertFalse(
            YoutubeReloadResponse.isTransient(
                ContentNotAvailableException("Login required")
            )
        )
        assertFalse(
            YoutubeReloadResponse.isTransient(
                ContentNotAvailableException("The page needs to be reloaded.", SecurityException())
            )
        )
        assertFalse(
            YoutubeReloadResponse.isTransient(
                object : ContentNotAvailableException("The page needs to be reloaded.") {}
            )
        )
    }
}
