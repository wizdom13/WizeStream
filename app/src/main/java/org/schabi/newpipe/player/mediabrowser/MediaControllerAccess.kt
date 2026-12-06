/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.mediabrowser

/**
 * Library access needs the existing package/UID authorization. A trusted platform media
 * controller may still use notification actions without being a library browser.
 */
internal class MediaControllerAccess(private val knownCaller: (String, Int) -> Boolean) {
    fun canBrowse(packageName: String, uid: Int): Boolean = knownCaller(packageName, uid)

    fun canUseCustomActions(packageName: String, uid: Int, trusted: Boolean): Boolean = trusted || canBrowse(packageName, uid)
}
