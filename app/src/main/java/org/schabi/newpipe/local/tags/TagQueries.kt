/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery

internal enum class TagFacet(val column: String) {
    TAG_LANGUAGE("tagLanguage"),
    CONTENT_LANGUAGE("contentLanguage"),
    CATALOG_COUNTRY("catalogCountry"),
    CONTENT_COUNTRY("contentCountry"),
    CATEGORY("category"),
    CONTENT_TYPE("contentType")
}

internal enum class TagSort(val expression: String, val ascending: Boolean) {
    ALPHABETICAL("tagKey", true),
    REVERSE_ALPHABETICAL("tagKey", false),
    MOST_OBSERVED("COUNT(*)", false),
    RECENTLY_DISCOVERED("MIN(firstSeen)", false),
    RECENTLY_ACTIVE("MAX(lastSeen)", false);

    fun value(tag: CollectedTag): Long = when (this) {
        MOST_OBSERVED -> tag.occurrences
        RECENTLY_DISCOVERED -> tag.firstSeen
        RECENTLY_ACTIVE -> tag.lastSeen
        else -> 0L
    }

    /** SQLite BINARY orders UTF-8 bytes, not JVM UTF-16 code units. */
    fun compare(a: CollectedTag, b: CollectedTag): Int {
        val rank = value(b).compareTo(value(a))
        if (rank != 0) return rank
        val aa = a.tagKey.toByteArray(Charsets.UTF_8)
        val bb = b.tagKey.toByteArray(Charsets.UTF_8)
        for (i in 0 until minOf(aa.size, bb.size)) {
            val comparison = (aa[i].toInt() and 255).compareTo(bb[i].toInt() and 255)
            if (comparison != 0) return if (this == REVERSE_ALPHABETICAL) -comparison else comparison
        }
        val comparison = aa.size.compareTo(bb.size)
        return if (this == REVERSE_ALPHABETICAL) -comparison else comparison
    }
}

/** null facet value explicitly selects unknown metadata. Date bounds refer to publication UTC. */
internal data class TagBrowseSpec(
    val query: String = "",
    val facets: Map<TagFacet, Set<String?>> = emptyMap(),
    val publicationFrom: Long? = null,
    val publicationUntil: Long? = null,
    val unknownPublication: Boolean = false,
    val sort: TagSort = TagSort.ALPHABETICAL,
    val durationFrom: Long? = null,
    val durationThrough: Long? = null,
    val unknownDuration: Boolean = false
) {
    init {
        require(query.length <= 160 && query.none(Char::isISOControl))
        require(facets.values.all { values -> values.size <= 8 && values.all { it == null || it.isNotBlank() && it.length <= 160 } })
        require(publicationFrom == null || publicationUntil == null || publicationFrom < publicationUntil)
        require(durationFrom == null || durationFrom >= 0)
        require(durationThrough == null || durationThrough >= 0)
        require(durationFrom == null || durationThrough == null || durationFrom <= durationThrough)
    }
}

internal data class TagFacetValue(val value: String?)

internal object TagQueries {
    internal fun scopeWhere(scope: TagScope, args: MutableList<Any?>): String {
        args.addAll(listOf(scope.profileId, scope.serviceKey, scope.instanceKey))
        return "profileId = ? AND serviceKey = ? AND instanceKey = ?"
    }

    internal fun where(scope: TagScope, spec: TagBrowseSpec, args: MutableList<Any?>): String {
        val clauses = mutableListOf(scopeWhere(scope, args))
        val query = TagText.key(spec.query).orEmpty()
        if (query.isNotEmpty()) {
            clauses.add("instr(tagKey, ?) > 0")
            args.add(query)
        }
        for ((facet, selected) in spec.facets) {
            if (selected.isEmpty()) continue
            val known = selected.filterNotNull().sorted()
            val conditions = mutableListOf<String>()
            if (known.isNotEmpty()) {
                conditions.add(facet.column + " IN (" + known.joinToString(",") { "?" } + ")")
                args.addAll(known)
            }
            if (null in selected) conditions.add(facet.column + " IS NULL")
            clauses.add(conditions.joinToString(" OR ", "(", ")"))
        }
        val dates = mutableListOf<String>()
        spec.publicationFrom?.let {
            dates.add("publicationMillis >= ?")
            args.add(it)
        }
        spec.publicationUntil?.let {
            dates.add("publicationMillis < ?")
            args.add(it)
        }
        if (dates.isNotEmpty()) {
            val date = dates.joinToString(" AND ", "(", ")")
            clauses.add(if (spec.unknownPublication) "($date OR publicationMillis IS NULL)" else date)
        } else if (spec.unknownPublication) {
            clauses.add("publicationMillis IS NULL")
        }
        val durations = mutableListOf<String>()
        spec.durationFrom?.let {
            durations.add("durationSeconds >= ?")
            args.add(it)
        }
        spec.durationThrough?.let {
            durations.add("durationSeconds <= ?")
            args.add(it)
        }
        if (durations.isNotEmpty()) {
            val range = durations.joinToString(" AND ", "(", ")")
            clauses.add(if (spec.unknownDuration) "($range OR durationSeconds IS NULL)" else range)
        } else if (spec.unknownDuration) {
            clauses.add("durationSeconds IS NULL")
        }
        return clauses.joinToString(" AND ")
    }

    fun page(scope: TagScope, spec: TagBrowseSpec, after: CollectedTag?, limit: Int = TagObservationDao.PAGE_SIZE): SupportSQLiteQuery {
        require(limit in 1..CollectedTagPaging.MAX)
        val args = mutableListOf<Any?>()
        val where = where(scope, spec, args)
        val sort = spec.sort
        val isName = sort == TagSort.ALPHABETICAL || sort == TagSort.REVERSE_ALPHABETICAL
        val having = if (after == null) {
            ""
        } else if (isName) {
            args.add(after.tagKey)
            " HAVING tagKey ${if (sort.ascending) ">" else "<"} ?"
        } else {
            val value = sort.value(after)
            args.addAll(listOf(value, value, after.tagKey))
            " HAVING (${sort.expression} < ? OR (${sort.expression} = ? AND tagKey > ?))"
        }
        val order = if (isName) "tagKey ${if (sort.ascending) "ASC" else "DESC"}" else "${sort.expression} DESC, tagKey ASC"
        args.add(limit)
        return SimpleSQLiteQuery(
            "SELECT tagKey, MIN(label) AS label, COUNT(*) AS occurrences, MIN(firstSeen) AS firstSeen, " +
                "MAX(lastSeen) AS lastSeen FROM tag_observations WHERE $where GROUP BY tagKey$having ORDER BY $order LIMIT ?",
            args.toTypedArray()
        )
    }

    fun facet(scope: TagScope, spec: TagBrowseSpec, facet: TagFacet): SupportSQLiteQuery {
        val args = mutableListOf<Any?>()
        val where = where(scope, spec.copy(facets = spec.facets - facet), args)
        return SimpleSQLiteQuery(
            "SELECT DISTINCT ${facet.column} AS value FROM tag_observations WHERE $where ORDER BY value LIMIT 100",
            args.toTypedArray()
        )
    }
}
