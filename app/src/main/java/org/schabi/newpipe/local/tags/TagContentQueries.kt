/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery

internal data class TagContentRow(val contentKey: String, val title: String, val contentUrl: String, val contentType: String? = null, val durationSeconds: Long? = null)

internal data class LocalTagSelection(
    val include: Set<String>,
    val requireAll: Boolean = true,
    val exclude: Set<String> = emptySet()
) {
    init {
        require(include.size in 1..8 && exclude.size <= 8 && include.intersect(exclude).isEmpty())
        require((include + exclude).all { TagText.key(it) == it })
    }
}

internal object TagContentQueries {
    private fun matching(
        scope: TagScope,
        spec: TagBrowseSpec,
        selection: LocalTagSelection,
        args: MutableList<Any?>
    ): String {
        val filter = TagQueries.where(scope, spec.copy(query = ""), args)
        val included = selection.include.sorted()
        args.addAll(included)
        val include = "tagKey IN (" + included.joinToString(",") { "?" } + ")"
        val excluded = if (selection.exclude.isEmpty()) {
            ""
        } else {
            val values = selection.exclude.sorted()
            args.addAll(values)
            " AND NOT EXISTS (SELECT 1 FROM tag_observations AS blocked WHERE " +
                "blocked.profileId = observed.profileId AND blocked.serviceKey = observed.serviceKey " +
                "AND blocked.instanceKey = observed.instanceKey AND blocked.contentKey = observed.contentKey " +
                "AND blocked.tagKey IN (" + values.joinToString(",") { "?" } + "))"
        }
        val having = if (selection.requireAll) {
            args.add(included.size)
            " HAVING COUNT(DISTINCT tagKey) = ?"
        } else {
            ""
        }
        return "SELECT contentKey, MIN(title) AS title, MIN(contentUrl) AS contentUrl, " +
            "MIN(contentType) AS contentType, MAX(durationSeconds) AS durationSeconds " +
            "FROM tag_observations AS observed WHERE $filter AND $include$excluded GROUP BY contentKey$having"
    }

    fun content(scope: TagScope, spec: TagBrowseSpec, selection: LocalTagSelection, after: String?): SupportSQLiteQuery {
        val args = mutableListOf<Any?>()
        val matched = matching(scope, spec, selection, args)
        val cursor = if (after == null) {
            ""
        } else {
            args.add(after)
            " WHERE contentKey > ?"
        }
        return SimpleSQLiteQuery(
            "WITH matched AS ($matched) SELECT contentKey, title, contentUrl, contentType, durationSeconds FROM matched$cursor ORDER BY contentKey LIMIT 100",
            args.toTypedArray()
        )
    }

    fun related(
        scope: TagScope,
        spec: TagBrowseSpec,
        selection: LocalTagSelection,
        after: CollectedTag? = null,
        limit: Int = 20,
        trail: List<String> = emptyList()
    ): SupportSQLiteQuery {
        require(limit in 1..CollectedTagPaging.MAX)
        val args = mutableListOf<Any?>()
        val matched = matching(scope, spec, selection, args)
        val filter = TagQueries.where(scope, spec.copy(query = ""), args)
        val excluded = (selection.include + selection.exclude).sorted()
        args.addAll(excluded)
        val omitTrail = if (trail.isEmpty()) {
            ""
        } else {
            // Tag keys reject control characters, so this separator cannot occur inside a key.
            // One bound argument keeps deep navigation within SQLite's parameter limit.
            args.add(trail.joinToString("\u001F", "\u001F", "\u001F"))
            " AND instr(?, char(31) || tagKey || char(31)) = 0"
        }
        val cursor = if (after == null) {
            ""
        } else {
            args.addAll(listOf(after.occurrences, after.occurrences, after.tagKey))
            " HAVING COUNT(*) < ? OR (COUNT(*) = ? AND tagKey > ?)"
        }
        args.add(limit)
        return SimpleSQLiteQuery(
            "WITH matched AS ($matched) SELECT tagKey, MIN(label) AS label, COUNT(*) AS occurrences, " +
                "MIN(firstSeen) AS firstSeen, MAX(lastSeen) AS lastSeen FROM tag_observations WHERE $filter " +
                "AND contentKey IN (SELECT contentKey FROM matched) AND tagKey NOT IN (" +
                excluded.joinToString(",") { "?" } + ")$omitTrail GROUP BY tagKey$cursor " +
                "ORDER BY occurrences DESC, tagKey ASC LIMIT ?",
            args.toTypedArray()
        )
    }
}
