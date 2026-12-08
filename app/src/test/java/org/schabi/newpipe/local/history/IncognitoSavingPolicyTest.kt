/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class IncognitoSavingPolicyTest {
    @Test
    fun savingIsBlockedOnlyWhenBothOptionsAreEnabled() {
        val context = RuntimeEnvironment.getApplication()
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        try {
            preferences.edit().clear().commit()
            assertFalse(IncognitoSavingPolicy.blocksSaving(preferences))
            IncognitoMode.setEnabled(context, true)
            assertFalse(IncognitoSavingPolicy.blocksSaving(preferences))
            preferences.edit().putBoolean(IncognitoSavingPolicy.KEY, true).commit()
            assertTrue(IncognitoSavingPolicy.blocksSaving(preferences))
            assertFalse(IncognitoSavingPolicy.allowUserSave(context))
            IncognitoMode.setEnabled(context, false)
            assertFalse(IncognitoSavingPolicy.blocksSaving(preferences))
            assertTrue(IncognitoSavingPolicy.allowUserSave(context))
        } finally {
            preferences.edit().clear().commit()
        }
    }
}
