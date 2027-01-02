package org.schabi.newpipe.download

import org.junit.Assert.assertEquals
import org.junit.Test
import us.shandian.giga.get.FinishedMission

class DownloadSelectionTest {
    @Test
    fun selectionsUseDisplayOrderAndIgnoreCaptions() {
        val rows = "avsa".map { type -> FinishedMission().apply { kind = type } }
        val checked = BooleanArray(rows.size)
        checked[3] = true
        checked[2] = true
        checked[0] = true
        assertEquals(listOf(rows[0], rows[3]), DownloadSelection.selected(rows, checked))
    }
}
