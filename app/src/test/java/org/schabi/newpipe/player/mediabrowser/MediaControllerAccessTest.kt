/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediabrowser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaControllerAccessTest {
    private var authorized = true
    private val access = MediaControllerAccess { name, uid -> authorized && name == "known.browser" && uid == 100 }

    @Test
    fun privateLibraryRequiresAnAuthorizedPackageAndUid() {
        assertTrue(access.canBrowse("known.browser", 100))
        assertFalse(access.canBrowse("known.browser", 101))
        assertFalse(access.canBrowse("unknown.browser", 100))
        assertFalse(access.canUseCustomActions("unknown.browser", 100, false))
    }

    @Test
    fun trustedMediaControlsDoNotGrantLibraryAccess() {
        assertTrue(access.canUseCustomActions("system.controller", 200, true))
        assertFalse(access.canBrowse("system.controller", 200))
        assertTrue(access.canUseCustomActions("known.browser", 100, false))
    }

    @Test
    fun revocationTakesEffectOnSubsequentRequests() {
        assertTrue(access.canBrowse("known.browser", 100))
        authorized = false
        assertFalse(access.canBrowse("known.browser", 100))
        assertFalse(access.canUseCustomActions("known.browser", 100, false))
    }
}
