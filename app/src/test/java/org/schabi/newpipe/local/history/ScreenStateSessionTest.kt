/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Application
import android.os.Bundle
import java.io.File
import java.util.Queue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.util.StateSaver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
class ScreenStateSessionTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private class Owner : StateSaver.WriteRead {
        var writes = 0
        var restored: Any? = null

        override fun generateSuffix() = ".fixture"

        override fun writeTo(objectsToSave: Queue<Any>) {
            writes++
            objectsToSave.add("selection")
        }

        override fun readFrom(savedObjects: Queue<Any>) {
            restored = savedObjects.poll()
        }
    }

    @After
    fun reset() {
        IncognitoMode.setEnabled(app, false)
        ScreenStateSession.clearRotations()
    }

    @Test
    fun privateBackgroundSkipsSerializationAndRotationIsSingleUse() {
        IncognitoMode.setEnabled(app, true)
        val session = ScreenStateSession(app)
        val owner = Owner()
        val state = Bundle()
        assertNull(session.save(false, null, state, owner))
        assertEquals(0, owner.writes)
        assertTrue(state.isEmpty)
        assertNull(session.save(true, null, state, owner))
        assertFalse(state.containsKey(StateSaver.KEY_SAVED_STATE))
        assertEquals(1, state.size())
        ScreenStateSession(app).restore(state, owner)
        assertEquals("selection", owner.restored)
        owner.restored = null
        session.restore(state, owner)
        assertNull(owner.restored)
    }

    @Test
    fun crossingEitherPrivacyBoundaryInvalidatesPendingWork() {
        IncognitoMode.setEnabled(app, false)
        val normal = ScreenStateSession(app)
        IncognitoMode.setEnabled(app, true)
        val privateSession = ScreenStateSession(app)
        val state = Bundle()
        val owner = Owner()
        privateSession.save(true, null, state, owner)
        IncognitoMode.setEnabled(app, false)
        normal.save(false, null, Bundle(), owner)
        privateSession.save(false, null, Bundle(), owner)
        assertEquals(1, owner.writes)
        IncognitoMode.setEnabled(app, true)
        ScreenStateSession(app).restore(state, owner)
        assertNull(owner.restored)
    }

    @Test
    fun normalDiskStateSurvivesAPrivateSessionWithoutBeingReadByIt() {
        IncognitoMode.setEnabled(app, false)
        StateSaver.init(app)
        val state = Bundle()
        val owner = Owner()
        val saved = requireNotNull(ScreenStateSession(app).save(false, null, state, owner))
        try {
            assertTrue(File(saved.pathFileSaved).isFile)
            IncognitoMode.setEnabled(app, true)
            ScreenStateSession(app).restore(state, owner)
            assertNull(owner.restored)
            IncognitoMode.setEnabled(app, false)
            ScreenStateSession(app).restore(state, owner)
            assertEquals("selection", owner.restored)
        } finally {
            StateSaver.onDestroy(saved)
        }
    }
}
