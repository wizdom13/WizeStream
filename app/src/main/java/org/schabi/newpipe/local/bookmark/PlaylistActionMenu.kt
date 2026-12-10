/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.bookmark

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Use the same selected playlist name for its actions and delete confirmation. */
internal object PlaylistActionMenu {
    @JvmStatic
    fun builder(context: Context, title: String): MaterialAlertDialogBuilder = MaterialAlertDialogBuilder(context).setTitle(title)
}
