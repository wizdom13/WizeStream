/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Activity
import android.app.Application
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
class IncognitoActivityPrivacyTest {
    @Test
    fun privateWindowAndFocusedInputRestoreTheirNormalFlags() {
        val app = RuntimeEnvironment.getApplication()
        IncognitoMode.setEnabled(app, false)
        val privacy = IncognitoActivityPrivacy(app)
        val activityController = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = activityController.get()
            val input = EditText(activity).apply {
                imeOptions = EditorInfo.IME_ACTION_SEARCH
            }
            activity.setContentView(input)
            input.isFocusableInTouchMode = true
            assertTrue(input.requestFocus())
            assertSame(input, activity.window.decorView.findFocus())
            activity.window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            IncognitoMode.setEnabled(app, true)
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, activity.window.decorView.importantForAutofill)
            assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            assertTrue(input.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
            IncognitoMode.setEnabled(app, false)
            assertFalse(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            assertEquals(EditorInfo.IME_ACTION_SEARCH, input.imeOptions)
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_YES, activity.window.decorView.importantForAutofill)
        } finally {
            IncognitoMode.setEnabled(app, false)
            activityController.pause().stop().destroy()
            privacy.close()
        }
    }

    @Test
    fun existingSecureWindowAndPrivateInputFlagsAreNotRemoved() {
        val app = RuntimeEnvironment.getApplication()
        IncognitoMode.setEnabled(app, false)
        val privacy = IncognitoActivityPrivacy(app)
        val activityController = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = activityController.get()
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            activity.window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            val input = EditText(activity).apply {
                imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            }
            activity.setContentView(input)
            input.isFocusableInTouchMode = true
            assertTrue(input.requestFocus())
            assertSame(input, activity.window.decorView.findFocus())
            IncognitoMode.setEnabled(app, true)
            IncognitoMode.setEnabled(app, false)
            assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            assertTrue(input.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, activity.window.decorView.importantForAutofill)
        } finally {
            IncognitoMode.setEnabled(app, false)
            activityController.pause().stop().destroy()
            privacy.close()
        }
    }
}
