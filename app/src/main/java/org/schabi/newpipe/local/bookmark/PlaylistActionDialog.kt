/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.bookmark

import android.content.Context
import android.content.DialogInterface
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** The name identifies the same playlist as its subsequent delete confirmation. */
object PlaylistActionDialog {
    @JvmStatic
    fun builder(
        context: Context,
        name: String,
        actions: Array<String>,
        listener: DialogInterface.OnClickListener
    ): MaterialAlertDialogBuilder = MaterialAlertDialogBuilder(context)
        .setTitle(name)
        .setItems(actions, listener)
}
