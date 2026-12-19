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
    fun facetFiltersAndFrequencyCursorUseTheSameScopedObservations() {
        val scope = TagScope("a", 0, "youtube", "main")
        dao.observe(
            listOf(
                row("a", "physics", "one").copy(contentLanguage = "en", category = "Science", publicationMillis = 100),
                row("a", "physics", "two").copy(contentLanguage = "en", category = "Science", publicationMillis = 110),
                row("a", "music", "one").copy(contentLanguage = "fr")
            ),
            0,
            100
        )
        dao.observe(
            listOf(row("b", "hidden", "one").copy(contentLanguage = "en", category = "Science")),
            0,
            100
        )
        val spec = TagBrowseSpec(facets = mapOf(TagFacet.CONTENT_LANGUAGE to setOf("en")), sort = TagSort.MOST_OBSERVED)
        val result = dao.filteredPage(TagQueries.page(scope, spec, null)).single()
        assertEquals("physics", result.tagKey)
        assertEquals(2L, result.occurrences)
        assertEquals(emptyList<CollectedTag>(), dao.filteredPage(TagQueries.page(scope, spec, result)))
        assertEquals(listOf("Science"), dao.facetValues(TagQueries.facet(scope, spec, TagFacet.CATEGORY)).map { it.value })
        val unknown = TagBrowseSpec(facets = mapOf(TagFacet.CATEGORY to setOf(null)))
        assertEquals(listOf("music"), dao.filteredPage(TagQueries.page(scope, unknown, null)).map { it.tagKey })
    }

    @Test
    fun exactTagContentAndRelatedTagsRespectAllAnyAndExclusions() {
        val scope = TagScope("a", 0, "youtube", "main")
        dao.observe(
            listOf(
                row("a", "physics", "one"),
                row("a", "science", "one"),
                row("a", "physics", "two"),
                row("a", "music", "two"),
                row("a", "science", "three")
            ),
            0,
            100
        )
        dao.observe(listOf(row("b", "physics", "private")), 0, 100)
        val all = LocalTagSelection(setOf("physics", "science"))
        assertEquals(listOf("one"), dao.contentPage(TagContentQueries.content(scope, TagBrowseSpec(), all, null)).map { it.contentKey })
        val any = all.copy(requireAll = false, exclude = setOf("music"))
        assertEquals(listOf("one", "three"), dao.contentPage(TagContentQueries.content(scope, TagBrowseSpec(), any, null)).map { it.contentKey })
        val related = dao.filteredPage(TagContentQueries.related(scope, TagBrowseSpec(), LocalTagSelection(setOf("physics"))))
        assertEquals(setOf("music", "science"), related.map { it.tagKey }.toSet())
    }

    @Test
    fun collectedAndRelatedTagsPageAtTheRequestedSizeWithoutDuplicatesOrAncestors() {
        val scope = TagScope("a", 0, "youtube", "main")
        val tags = (0 until 60).map { "tag-%02d".format(it) }
        dao.insert(tags.map { row("a", it, "shared") } + row("a", "topic", "shared") + row("b", "foreign", "shared"))
        dao.insert(listOf(row("a", "topic", "popular"), row("a", tags.last(), "popular")))

        val spec = TagBrowseSpec()
        val first = dao.filteredPage(TagQueries.page(scope, spec, null, 25))
        val second = dao.filteredPage(TagQueries.page(scope, spec, first.last(), 25))
        assertEquals(tags.take(50), (first + second).map { it.tagKey })

        val selection = LocalTagSelection(setOf("topic"))
        val trail = listOf(tags.first(), "topic")
        val related = dao.filteredPage(TagContentQueries.related(scope, spec, selection, limit = 25, trail = trail))
        val more = dao.filteredPage(TagContentQueries.related(scope, spec, selection, related.last(), 25, trail))
        val tail = dao.filteredPage(TagContentQueries.related(scope, spec, selection, more.last(), 25, trail))
        assertEquals(25, related.size)
        assertEquals(25, more.size)
        assertEquals(9, tail.size)
        assertEquals(listOf(tags.last()) + tags.drop(1).dropLast(1), (related + more + tail).map { it.tagKey })
    }

    @Test
    fun largeCatalogRetainsOnlyBoundedHydratedPagesAndUsesStableCursors() {
        val scope = TagScope("large", 0, "youtube", "main")
        for (batch in (0 until 50_000).chunked(100)) {
            dao.insert(batch.map { row("large", "%05d".format(it), "$it", it.toLong()) })
        }
        assertEquals(50_000L, dao.observationCount("large"))
        val window = TagPageWindow()
        repeat(5) { page ->
            val rows = dao.filteredPage(TagQueries.page(scope, TagBrowseSpec(), window.after(page)))
            assertEquals(100, rows.size)
            org.junit.Assert.assertTrue(window.accept(page, rows))
        }
        assertEquals(500, window.size)
        assertEquals(3, window.retainedPages)
        val end = CollectedTag("49899", "49899", 1, 0, 0)
        val last = dao.filteredPage(TagQueries.page(scope, TagBrowseSpec(), end))
        assertEquals(100, last.size)
        assertEquals("49999", last.last().tagKey)
        assertEquals(emptyList<CollectedTag>(), dao.filteredPage(TagQueries.page(scope, TagBrowseSpec(), last.last())))
    }

    @Test
    fun typeDurationAndCustomPublicationRangeCombineWithoutTreatingUnknownAsZero() {
        val scope = TagScope("a", 0, "youtube", "main")
        val rows = listOf(
            row("a", "long", "one").copy(contentType = "VIDEO", durationSeconds = 600, publicationMillis = 100),
            row("a", "short", "two").copy(contentType = "SHORT", durationSeconds = 30, publicationMillis = 110),
            row("a", "live", "three").copy(contentType = "LIVE", publicationMillis = 120),
            row("a", "unknown", "four"),
            row("b", "other", "one").copy(contentType = "VIDEO", durationSeconds = 600, publicationMillis = 100)
        )
        rows.groupBy { it.profileId }.values.forEach { dao.observe(it, 0, 100) }
        val spec = TagBrowseSpec(
            facets = mapOf(TagFacet.CONTENT_TYPE to setOf("VIDEO", "SHORT")),
            publicationFrom = 100,
            publicationUntil = 111,
            durationFrom = 60,
            durationThrough = 900
        )
        assertEquals(listOf("long"), dao.filteredPage(TagQueries.page(scope, spec, null)).map { it.tagKey })
        val unknown = TagBrowseSpec(unknownDuration = true)
        assertEquals(listOf("live", "unknown"), dao.filteredPage(TagQueries.page(scope, unknown, null)).map { it.tagKey })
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
