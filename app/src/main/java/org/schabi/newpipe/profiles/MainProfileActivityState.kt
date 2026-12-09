/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.profiles

import android.content.Intent
import android.os.Bundle

/** Activity state, including FragmentManager and window state, belongs to its original profile. */
object MainProfileActivityState {
    private const val OWNER = "wizestream.main.profile_owner"
    private const val BOOKMARKS = "wizestream.main.bookmarks_destination"

    @JvmStatic
    fun recordOwner(state: Bundle, owner: String?) {
        if (owner != null) state.putString(OWNER, owner) else state.remove(OWNER)
    }

    @JvmStatic
    fun canRestore(state: Bundle?, profileId: String, restartPending: Boolean): Boolean = !restartPending && state?.getString(OWNER) == profileId

    @JvmStatic
    fun belongsToOtherProfile(state: Bundle?, profileId: String): Boolean = state?.getString(OWNER)?.let { it != profileId } == true

    @JvmStatic
    fun recordBookmarks(state: Bundle, bookmarks: Boolean) {
        state.putBoolean(BOOKMARKS, bookmarks)
    }

    @JvmStatic
    fun wasBookmarks(state: Bundle?): Boolean = state?.getBoolean(BOOKMARKS) == true

    /** Preserve the activity's launch identity while retiring profile-owned navigation payload. */
    @JvmStatic
    fun withoutNavigationExtras(intent: Intent): Intent = Intent(intent).replaceExtras(null as Bundle?)
}
