/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.app.Application
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.stream.StreamInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TvCastControlTest {
    @Test
    fun opensTheCurrentSupportedStreamAndClearsStaleMetadataForDirectMedia() {
        val button = View(RuntimeEnvironment.getApplication())
        val opened = mutableListOf<StreamInfo>()
        val control = TvCastControl(button, { true }, opened::add)
        val first = info("first")
        val second = info("second")

        assertEquals(View.GONE, button.visibility)
        control.update(first)
        control.update(second)
        assertEquals(View.VISIBLE, button.visibility)
        button.performClick()
        assertEquals(listOf(second), opened)

        control.update(null)
        assertEquals(View.GONE, button.visibility)
        button.performClick()
        assertEquals(listOf(second), opened)
    }

    @Test
    fun unavailableTargetsStayHiddenAndAvailabilityIsCheckedAgainBeforeOpening() {
        val button = View(RuntimeEnvironment.getApplication())
        var available = false
        var openings = 0
        val control = TvCastControl(button, { available }, { openings++ })
        val current = info("current")

        control.update(current)
        assertEquals(View.GONE, button.visibility)
        button.performClick()
        assertEquals(0, openings)

        available = true
        control.update(current)
        assertEquals(View.VISIBLE, button.visibility)
        available = false
        button.performClick()
        assertEquals(0, openings)

        available = true
        button.performClick()
        assertEquals(1, openings)
    }

    @Test
    fun closingTheUiReleasesTheActionAndRejectsLateMetadata() {
        val button = View(RuntimeEnvironment.getApplication())
        val control = TvCastControl(button, { true }, { error("Closed action was invoked") })
        control.update(info("current"))
        assertTrue(button.hasOnClickListeners())

        control.close()
        control.update(info("late"))
        assertFalse(button.hasOnClickListeners())
        assertEquals(View.GONE, button.visibility)
    }

    private fun info(id: String) = StreamInfo(0, "test", "https://example.com/$id", id)
}
