/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local

import org.schabi.newpipe.database.LocalItem

/** Read-only virtual rows. The adapter does not own or accumulate the backing data. */
interface LocalItemWindowSource {
    val itemCount: Int
    val residentItemCount: Int
    fun itemAt(position: Int): LocalItem?
    fun requestItem(position: Int)
}
