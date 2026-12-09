/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.profiles

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MainProfileActivityStateTest {
    @Test
    fun restoresOnlyStateOwnedByTheCurrentProfile() {
        val state = Bundle()
        MainProfileActivityState.recordOwner(state, "first")
        assertTrue(MainProfileActivityState.canRestore(state, "first", false))
        assertFalse(MainProfileActivityState.canRestore(state, "second", false))
        assertTrue(MainProfileActivityState.canRestore(state, "first", false))
    }

    @Test
    fun rejectsUnownedLegacyAndPluginRestartState() {
        assertFalse(MainProfileActivityState.canRestore(null, "first", false))
        val state = Bundle()
        assertFalse(MainProfileActivityState.canRestore(state, "first", false))
        MainProfileActivityState.recordOwner(state, "first")
        assertFalse(MainProfileActivityState.canRestore(state, "first", true))
        MainProfileActivityState.recordOwner(state, null)
        assertFalse(MainProfileActivityState.canRestore(state, "first", false))
    }

    @Test
    fun onlyRetainsSafeDestinationWhenChangingOwners() {
        val state = Bundle()
        MainProfileActivityState.recordOwner(state, "first")
        MainProfileActivityState.recordBookmarks(state, true)

        assertTrue(MainProfileActivityState.belongsToOtherProfile(state, "second"))
        assertFalse(MainProfileActivityState.belongsToOtherProfile(state, "first"))
        assertFalse(MainProfileActivityState.belongsToOtherProfile(Bundle(), "first"))
        assertFalse(MainProfileActivityState.canRestore(state, "second", false))
        assertTrue(MainProfileActivityState.wasBookmarks(state))
        MainProfileActivityState.recordBookmarks(state, false)
        assertFalse(MainProfileActivityState.wasBookmarks(state))
    }

    @Test
    fun retiresNavigationPayloadWithoutChangingLaunchIdentity() {
        val launch = Intent(Intent.ACTION_VIEW, Uri.parse("wizestream://fixture"))
            .putExtra("navigation", "old profile")
        val retired = MainProfileActivityState.withoutNavigationExtras(launch)

        assertNotSame(launch, retired)
        assertTrue(launch.filterEquals(retired))
        assertFalse(retired.hasExtra("navigation"))
        assertEquals("old profile", launch.getStringExtra("navigation"))
    }
}
