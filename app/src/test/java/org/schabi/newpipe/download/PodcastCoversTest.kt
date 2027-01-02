package org.schabi.newpipe.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PodcastCoversTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun aSharedCoverSurvivesUntilLastRemovalAndIsPrivateToItsProfile() {
        val files = CoverFiles(folder.root)
        assertTrue(
            files.save("one", "a", "show") {
                it.writeText("image")
                true
            }
        )
        assertTrue(files.save("one", "b", "show") { error("already downloaded") })
        assertNull(files.find("two", "a"))
        files.remove("a")
        assertEquals("image", files.find("one", "b")?.readText())
        files.remove("b")
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test
    fun failedOrOversizedArtworkLeavesNoPartialFile() {
        val files = CoverFiles(folder.root)
        assertFalse(files.save("one", "a", "episode") { false })
        assertFalse(
            files.save("one", "a", "show") {
                it.writeBytes(ByteArray(524289))
                true
            }
        )
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
}
