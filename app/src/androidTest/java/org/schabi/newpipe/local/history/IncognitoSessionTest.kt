/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IncognitoSessionTest {
    @Test
    fun runtimeAdmissionIsRetiredAcrossEveryPrivacyTransition() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val previous = preferences.all[IncognitoMode.KEY] as? Boolean
        try {
            IncognitoMode.setEnabled(context, false)
            val public = IncognitoMode.capturePublicSession(context)
            assertTrue(IncognitoMode.isSessionCurrent(context, public, false))
            assertFalse(IncognitoMode.isSessionCurrent(context, public, true))
            assertTrue(IncognitoMode.captureSession(context, true) < 0)

            IncognitoMode.setEnabled(context, true)
            val privateTicket = IncognitoMode.captureSession(context, true)
            assertTrue(IncognitoMode.isSessionCurrent(context, privateTicket, true))
            assertFalse(IncognitoMode.isPublicSessionCurrent(context, privateTicket))
            assertTrue(IncognitoMode.capturePublicSession(context) < 0)

            IncognitoMode.setEnabled(context, false)
            assertFalse(IncognitoMode.isPublicSessionCurrent(context, public))
            assertFalse(IncognitoMode.isSessionCurrent(context, privateTicket, true))

            IncognitoMode.setEnabled(context, true)
            assertFalse(IncognitoMode.isSessionCurrent(context, privateTicket, true))
            val replacement = IncognitoMode.captureSession(context, true)
            assertTrue(IncognitoMode.isSessionCurrent(context, replacement, true))
            // Reapplying the current mode must not invalidate an active owner.
            IncognitoMode.setEnabled(context, true)
            assertTrue(IncognitoMode.isSessionCurrent(context, replacement, true))
        } finally {
            IncognitoMode.setEnabled(context, previous ?: false)
            if (previous == null) preferences.edit().remove(IncognitoMode.KEY).commit()
        }
    }
}
