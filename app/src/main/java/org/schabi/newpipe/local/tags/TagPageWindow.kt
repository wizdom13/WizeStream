/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

/** Logical list with bounded hydrated pages. A changed anchor requires a new generation. */
internal class TagPageWindow(
    private val sort: TagSort = TagSort.ALPHABETICAL,
    val pageSize: Int = PAGE,
    private val favorites: Set<String> = emptySet()
) {
    init {
        require(pageSize in CollectedTagPaging.MIN..CollectedTagPaging.MAX)
    }

    private data class Anchor(val first: CollectedTag, val last: CollectedTag, val size: Int)
    private val anchors = ArrayList<Anchor>()
    private val pages = LinkedHashMap<Int, List<CollectedTag>>(4, 0.75f, true)
    var exhausted = false
        private set

    val size: Int get() = if (anchors.isEmpty()) 0 else (anchors.size - 1) * pageSize + anchors.last().size
    val nextPage: Int get() = anchors.size
    val retainedPages: Int get() = pages.size

    fun after(page: Int): CollectedTag? = if (page == 0) null else anchors[page - 1].last
    fun hasPage(page: Int): Boolean = pages.containsKey(page)
    fun item(position: Int): CollectedTag? = pages[position / pageSize]?.getOrNull(position % pageSize)

    fun releasePages() = pages.clear()

    fun pageToLoad(firstVisible: Int, lastVisible: Int): Int? {
        if (size == 0) return if (exhausted) null else nextPage
        if (firstVisible < 0 || lastVisible < firstVisible) return null
        val firstPage = firstVisible / pageSize
        val lastPage = minOf(lastVisible / pageSize, firstPage + MAX_RETAINED - 1, nextPage - 1)
        (firstPage..lastPage).firstOrNull { !hasPage(it) }?.let { return it }
        return if (!exhausted && lastVisible >= size - 1 - minOf(15, pageSize / 2)) nextPage else null
    }

    private fun compare(a: CollectedTag, b: CollectedTag): Int {
        val pinned = (b.tagKey in favorites).compareTo(a.tagKey in favorites)
        return if (pinned == 0) sort.compare(a, b) else pinned
    }

    fun accept(page: Int, rows: List<CollectedTag>): Boolean {
        require(page in 0..anchors.size && rows.size <= pageSize)
        if (rows.zipWithNext().any { (a, b) -> compare(a, b) >= 0 } ||
            rows.firstOrNull()?.let { first -> after(page)?.let { compare(it, first) >= 0 } } == true
        ) {
            return false
        }
        if (page == anchors.size) {
            if (exhausted) return false
            if (rows.isEmpty()) {
                exhausted = true
                return true
            }
            anchors.add(Anchor(rows.first(), rows.last(), rows.size))
            // A page can include favorites that no longer have an observation.
            if (rows.size < pageSize) exhausted = true
        } else {
            if (rows.isEmpty() || anchors[page] != Anchor(rows.first(), rows.last(), rows.size)) return false
        }
        pages[page] = rows.toList()
        while (pages.size > MAX_RETAINED) pages.remove(pages.keys.first())
        return true
    }

    companion object {
        const val PAGE = TagObservationDao.PAGE_SIZE
        const val MAX_RETAINED = 3
    }
}
