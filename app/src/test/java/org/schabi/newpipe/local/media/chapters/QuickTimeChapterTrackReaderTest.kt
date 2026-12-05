/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media.chapters

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.local.media.chapters.ChapterFixtures.MemorySource

class QuickTimeChapterTrackReaderTest {
    @Test
    fun readsRealM4aWithoutNeroChapterAtom() {
        val data = ChapterFixtures.real("quicktime.m4a")
        val source = MemorySource(data)
        assertEquals(ChapterFixtures.expected, EmbeddedChapterParser.read(source, 4000))
        assertTrue(source.bytesRead < 4 * 1024 * 1024)
        assertEquals(ChapterFixtures.expected.take(2), EmbeddedChapterParser.read(MemorySource(data), 3500))
    }

    @Test
    fun ignoresTextTracksWithoutExplicitChapterReferences() {
        val data = ChapterFixtures.real("quicktime.m4a")
        val reference = find(data, "chap").single()
        "free".toByteArray().copyInto(data, reference)
        assertTrue(EmbeddedChapterParser.read(MemorySource(data), 4000).isEmpty())
    }

    @Test
    fun rejectsExternalDataReferencesAndOffsetsOutsideMediaPayload() {
        val external = ChapterFixtures.real("quicktime.m4a")
        val reference = find(external, "url ").last()
        external[reference + 7] = 0
        assertTrue(EmbeddedChapterParser.read(MemorySource(external), 4000).isEmpty())
        val invalidOffset = ChapterFixtures.real("quicktime.m4a")
        val table = find(invalidOffset, "stco").last()
        ByteBuffer.wrap(invalidOffset).putInt(table + 12, 1)
        assertTrue(EmbeddedChapterParser.read(MemorySource(invalidOffset), 4000).isEmpty())
    }

    @Test
    fun oversizedCountsInvalidTitlesAndTruncatedTablesFailSoftly() {
        val data = ChapterFixtures.real("quicktime.m4a")
        val samples = find(data, "stsz").last()
        val oversized = data.copyOf()
        ByteBuffer.wrap(oversized).putInt(samples + 12, 513)
        assertTrue(EmbeddedChapterParser.read(MemorySource(oversized), 4000).isEmpty())
        val invalidTitle = data.copyOf()
        invalidTitle[44] = 0x7f
        assertTrue(EmbeddedChapterParser.read(MemorySource(invalidTitle), 4000).isEmpty())
        assertTrue(EmbeddedChapterParser.read(MemorySource(data.copyOf(data.size - 1)), 4000).isEmpty())
        assertTrue(EmbeddedChapterParser.read(MemorySource(data, knownLength = false), 4000).isEmpty())
    }

    private fun find(data: ByteArray, name: String): List<Int> {
        val pattern = name.toByteArray()
        return (0..data.size - pattern.size).filter { offset ->
            pattern.indices.all { data[offset + it] == pattern[it] }
        }
    }
}
