/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

/** One outstanding result per launcher. Retired requests still own their result slot. */
internal class RadioArtworkPickerState {
    data class Target(val profileId: String, val stationUrl: String)

    var pending: Target? = null
        private set
    var retired = false
        private set

    fun begin(target: Target): Boolean {
        if (pending != null) return false
        pending = target
        retired = false
        return true
    }

    fun retireUnless(ownsProfile: (String) -> Boolean) {
        if (pending?.let { !ownsProfile(it.profileId) } == true) retired = true
    }

    fun restore(target: Target, wasRetired: Boolean) {
        if (begin(target)) retired = wasRetired
    }

    fun consume(): Target? {
        val result = pending.takeUnless { retired }
        pending = null
        retired = false
        return result
    }
}
