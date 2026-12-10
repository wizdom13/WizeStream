/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TagIndexDatabaseTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<android.content.Context>(),
        TagIndexDatabase::class.java
    ).allowMainThreadQueries().build()
    private val dao = db.observations()

    @After fun close() = db.close()

    private fun row(
        profile: String,
        tag: String,
        item: String,
        seen: Long = 10,
        service: String = "youtube",
        instance: String = "main"
    ) = TagObservation(
        profile,
        service,
        instance,
        tag,
        item,
        tag,
        "Title",
        "https://example.invalid/video",
        null,
        null,
        null,
        null,
        null,
        null,
        seen,
        seen
    )

    @Test
    fun repeatedContentDoesNotInflateCountsAndProfilesAreIsolated() {
        dao.observe(listOf(row("a", "physics", "one"), row("a", "physics", "two")), 0, 50)
        dao.observe(listOf(row("a", "physics", "one", 20)), 0, 50)
        dao.observe(listOf(row("b", "physics", "one")), 0, 50)
        dao.observe(listOf(row("a", "physics", "one", service = "other")), 0, 50)
        dao.observe(listOf(row("a", "physics", "one", instance = "other")), 0, 50)
        val tag = dao.readPage("a", "youtube", "main", "", null, 100).single()
        assertEquals(2L, tag.occurrences)
        assertEquals(10L, tag.firstSeen)
        assertEquals(20L, tag.lastSeen)
        dao.deleteProfile("a")
        assertEquals(0L, dao.observationCount("a"))
        assertEquals(1L, dao.observationCount("b"))
    }

    @Test
    fun keysetPagesAndRetentionAreBounded() {
        for (batch in (0 until 205).chunked(100)) {
            dao.observe(batch.map { row("a", "%03d".format(it), "$it", it.toLong()) }, 0, 300)
        }
        val first = dao.readPage("a", "youtube", "main", "", null, 100)
        val second = dao.readPage("a", "youtube", "main", "", first.last().tagKey, 100)
        val last = dao.readPage("a", "youtube", "main", "", second.last().tagKey, 100)
        assertEquals(listOf(100, 100, 5), listOf(first.size, second.size, last.size))
        assertEquals(205, (first + second + last).map { it.tagKey }.distinct().size)
        dao.observe(listOf(row("a", "new", "new", 300)), 200, 3)
        assertEquals(3L, dao.observationCount("a"))
    }
}
