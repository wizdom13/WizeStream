/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe

/** Main-thread lease for the activity's shared Home/Search navigation chrome. */
internal class MainNavigationOwnership {
    private var owner: Any? = null

    /** An opaque per-client token, not a fragment or view reference. */
    fun claim(token: Any): Boolean {
        if (owns(token)) return false
        owner = token
        return true
    }

    fun owns(token: Any): Boolean = owner === token

    fun release(token: Any): Boolean {
        if (!owns(token)) return false
        owner = null
        return true
    }
}
