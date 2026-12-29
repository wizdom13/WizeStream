/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.comments

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class CompactCommentsHeaderTest {
    @Test
    fun filtersScrollWhileSearchAndCollapseStayOutsideTheScrollView() {
        val root = if (File("src/main/res").isDirectory) File("src/main/res") else File("app/src/main/res")
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(root, "layout/fragment_comments.xml"))
        val nodes = document.getElementsByTagName("*")
        fun find(id: String): Element = (0 until nodes.length)
            .map { nodes.item(it) as Element }
            .single { it.getAttribute("android:id") == "@+id/$id" }
        val sort = find("comment_sort")
        val filters = sort.parentNode
        assertEquals(filters, find("comments_pinned_only").parentNode)
        assertEquals(filters, find("comments_creator_only").parentNode)
        assertEquals(filters, find("comments_date_toggle").parentNode)
        val scroll = filters.parentNode as Element
        assertEquals("HorizontalScrollView", scroll.tagName)
        assertEquals("1", scroll.getAttribute("android:layout_weight"))
        assertEquals(scroll.parentNode, find("comments_search_toggle").parentNode)
        assertEquals(scroll.parentNode, find("comments_minimize_player").parentNode)
        assertTrue(find("comments_search_toggle").getAttribute("android:layout_width") == "48dp")
    }
}
