/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompletedFullscreenOwnershipTest {
    @Test
    fun completionKeepsFullscreenUntilExplicitExit() {
        val root = if (File("src/main/java").isDirectory) File("src/main/java") else File("app/src/main/java")
        val source = File(root, "org/schabi/newpipe/player/ui/MainPlayerUi.java").readText()
        val completed = source.substringAfter("public void onCompleted() {").substringBefore("//endregion")
        assertTrue(completed.contains("super.onCompleted();"))
        assertTrue(completed.contains("updateFullscreenOverlayInsets();"))
        assertFalse(completed.contains("toggleFullscreen("))
        assertFalse(completed.contains("setFullscreen(false)"))
    }
}
