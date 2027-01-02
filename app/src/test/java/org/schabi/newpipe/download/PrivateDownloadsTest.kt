package org.schabi.newpipe.download

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PrivateDownloadsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun onlyFilesInDedicatedDirectoriesCanBeExported() {
        val root = temp.newFolder()
        assertTrue(PrivateDownloads.owns(root, File(root, "private-audio/news.mp3")))
        assertFalse(PrivateDownloads.owns(root, File(root, "private-video/../../other.mp4")))
        assertFalse(PrivateDownloads.owns(root, File(root, "public/news.mp3")))
        assertFalse(PrivateDownloads.owns(root, File(temp.root, "private-video/movie.mp4")))
    }

    @Test
    fun unknownSizesNeedFreeSpaceAndExistingTransfersRetainTheirTags() {
        assertFalse(PrivateDownloads.hasSpace(1024, 0))
        assertFalse(PrivateDownloads.hasSpace(10000000, 11000000))
        assertTrue(PrivateDownloads.hasSpace(10000000, 0))
        assertTrue(PrivateDownloads.privateTag("private-video"))
        assertFalse(PrivateDownloads.privateTag("video"))
    }
}
