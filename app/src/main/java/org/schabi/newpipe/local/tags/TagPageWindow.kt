/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

/** Logical list with bounded hydrated pages. A changed anchor requires a new generation. */
internal class TagPageWindow {
    private data class Anchor(val first: String, val last: String, val size: Int)
    private val anchors = ArrayList<Anchor>()
    private val pages = LinkedHashMap<Int, List<CollectedTag>>(4, 0.75f, true)
    var exhausted = false
        private set

    val size: Int get() = if (anchors.isEmpty()) 0 else (anchors.size - 1) * PAGE + anchors.last().size
    val nextPage: Int get() = anchors.size
    val retainedPages: Int get() = pages.size

    fun after(page: Int): String? = if (page == 0) null else anchors[page - 1].last
    fun hasPage(page: Int): Boolean = pages.containsKey(page)
    fun item(position: Int): CollectedTag? = pages[position / PAGE]?.getOrNull(position % PAGE)

    fun accept(page: Int, rows: List<CollectedTag>): Boolean {
        require(page in 0..anchors.size && rows.size <= PAGE)
        if (rows.zipWithNext().any { (a, b) -> a.tagKey >= b.tagKey } ||
            rows.firstOrNull()?.let { first -> after(page)?.let { first.tagKey <= it } } == true
        ) {
            return false
        }
        if (page == anchors.size) {
            if (exhausted) return false
            if (rows.isEmpty()) {
                exhausted = true
                return true
            }
            anchors.add(Anchor(rows.first().tagKey, rows.last().tagKey, rows.size))
            if (rows.size < PAGE || size >= TagObservationDao.MAX_OBSERVATIONS) exhausted = true
        } else {
            if (rows.isEmpty() || anchors[page] != Anchor(rows.first().tagKey, rows.last().tagKey, rows.size)) return false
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
