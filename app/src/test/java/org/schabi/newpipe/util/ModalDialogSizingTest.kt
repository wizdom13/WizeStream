package org.schabi.newpipe.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ModalDialogSizingTest {
    @Test
    fun compactPhoneLeavesSixteenDpOnBothSides() {
        assertEquals(984, ModalDialogSizing.widthFor(1080, 3f))
    }

    @Test
    fun largeWindowUsesMaximumModalWidth() {
        assertEquals(1120, ModalDialogSizing.widthFor(2560, 2f))
    }

    @Test
    fun narrowSplitWindowKeepsPositiveWidth() {
        assertEquals(336, ModalDialogSizing.widthFor(400, 2f))
        assertEquals(1, ModalDialogSizing.widthFor(1, 3f))
    }

    @Test
    fun importerHeightUsesAvailableWindow() {
        assertEquals(680, ModalDialogSizing.heightFor(800, 0.85f))
        assertEquals(1, ModalDialogSizing.heightFor(1, 0.85f))
    }
}
