/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Application
import android.os.Bundle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 35])
class ActivityStatePrivacyTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @After
    fun reset() = IncognitoMode.setEnabled(app, false)

    @Test
    fun privateScreenSurvivesOnlyInMemoryInTheSameSession() {
        IncognitoMode.setEnabled(app, true)
        val guard = ActivityStatePrivacy()
        guard.restoreState(app, null, null)
        val state = Bundle().apply {
            putBundle("fragments", Bundle().apply { putString("url", "private") })
            putString("query", "private")
        }
        guard.sealState(app, state, true)
        assertEquals(1, state.size())
        assertNull(state.getBundle("fragments"))
        assertNull(state.getString("query"))
        val retained = requireNotNull(guard.retain())
        assertNull(guard.retain())
        val restored = ActivityStatePrivacy().restoreState(app, state, retained)
        assertEquals("private", restored?.getBundle("fragments")?.getString("url"))
        assertNull(ActivityStatePrivacy().restoreState(app, state, null))
        IncognitoMode.setEnabled(app, false)
        assertNull(ActivityStatePrivacy().restoreState(app, state, retained))
        IncognitoMode.setEnabled(app, true)
        assertNull(ActivityStatePrivacy().restoreState(app, state, retained))
    }

    @Test
    fun publicStateIsUntouchedUntilTheSessionCrossesAPrivacyBoundary() {
        IncognitoMode.setEnabled(app, false)
        val guard = ActivityStatePrivacy()
        val state = Bundle().apply { putString("query", "normal") }
        assertSame(state, guard.restoreState(app, state, null))
        guard.sealState(app, state, false)
        assertEquals("normal", state.getString("query"))
        IncognitoMode.setEnabled(app, true)
        state.putString("query", "private")
        IncognitoMode.setEnabled(app, false)
        guard.sealState(app, state, false)
        assertNull(state.getString("query"))
        assertNull(guard.retain())
        assertNull(ActivityStatePrivacy().restoreState(app, state, null))
    }
}
