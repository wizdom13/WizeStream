/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.info_list

import java.nio.file.Files
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class PlaylistThumbnailResourcesTest {
    private val resources = if (Files.exists(Path.of("src/main/res"))) Path.of("src/main/res") else Path.of("app/src/main/res")

    @Test
    fun playlistImagesAndCountBadgesShareRoundedContainerInEveryPresentation() {
        for (layout in listOf(
            "layout/list_playlist_item.xml",
            "layout/list_playlist_mini_item.xml",
            "layout/list_playlist_grid_item.xml",
            "layout/list_playlist_card_item.xml",
            "layout-land/list_playlist_card_item.xml",
            "layout/list_playlist_bookmark_item.xml"
        )) {
            val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(resources.resolve(layout).toFile())
            fun byId(id: String): Element {
                val elements = document.getElementsByTagName("*")
                for (i in 0 until elements.length) {
                    val element = elements.item(i) as Element
                    if (element.getAttributeNS("http://schemas.android.com/apk/res/android", "id").substringAfterLast('/') == id) {
                        return element
                    }
                }
                error("$layout: missing $id")
            }
            val container = byId("itemThumbnailContainer")
            assertEquals(layout, "org.schabi.newpipe.views.RoundedThumbnailContainer", container.tagName)
            for (id in listOf("itemThumbnailView", "itemStreamCountView")) {
                val child = byId(id)
                assertNotNull(child)
                assertTrue("$layout: $id must be clipped by the shared container", generateSequence(child.parentNode) { it.parentNode }.any { it === container })
            }
        }
    }
}
