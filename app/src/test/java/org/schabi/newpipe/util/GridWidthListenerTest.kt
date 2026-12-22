/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class GridWidthListenerTest {
    @Test
    fun ignoresHeightChangesAndDetachesWhenManagerIsReplaced() {
        val list = RecyclerView(RuntimeEnvironment.getApplication())
        val grid = GridLayoutManager(list.context, 2)
        list.layoutManager = grid
        list.layout(0, 0, 100, 100)
        var changes = 0
        GridWidthListener.attach(list, grid) { changes++ }
        list.layout(0, 0, 100, 150)
        assertEquals(0, changes)
        list.layout(0, 0, 150, 150)
        assertEquals(1, changes)
        list.layoutManager = GridLayoutManager(list.context, 3)
        list.layout(0, 0, 200, 150)
        list.layoutManager = grid
        list.layout(0, 0, 250, 150)
        assertEquals(1, changes)
    }
}
