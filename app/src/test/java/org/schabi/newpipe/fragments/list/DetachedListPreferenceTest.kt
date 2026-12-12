/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.list

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.fragments.list.kiosk.DefaultKioskFragment

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DetachedListPreferenceTest {
    @Test
    fun detachedFragmentIgnoresLatePreferenceCallbacks() {
        val context = RuntimeEnvironment.getApplication()
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val fragment = DefaultKioskFragment()

        fragment.onSharedPreferenceChanged(
            preferences,
            context.getString(R.string.list_view_mode_key)
        )
    }
}
