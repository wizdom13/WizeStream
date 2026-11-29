/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.view.Menu
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import org.schabi.newpipe.R
import org.schabi.newpipe.player.Player

/** Binds parsed manifest qualities without letting an open menu target a replacement station. */
internal object LiveQualityMenu {
    @JvmStatic
    fun bind(
        popup: PopupMenu,
        group: Int,
        player: Player,
        label: TextView,
        beforeSelection: Runnable,
        onDismiss: PopupMenu.OnDismissListener
    ) {
        val controller = player.liveQualityController
        val key = controller.selectionKey
        val options = controller.options.toList()
        popup.menu.removeGroup(group)
        popup.menu.add(group, 0, Menu.NONE, R.string.auto)
        options.forEachIndexed { index, option -> popup.menu.add(group, index + 1, Menu.NONE, option.label) }
        popup.setOnMenuItemClickListener { item ->
            if (item.groupId != group) return@setOnMenuItemClickListener false
            if (key == null || key != controller.selectionKey) return@setOnMenuItemClickListener true
            val index = if (item.itemId == 0) {
                0
            } else {
                val option = options.getOrNull(item.itemId - 1) ?: return@setOnMenuItemClickListener true
                (controller.options.indexOf(option) + 1).takeIf { it > 0 } ?: return@setOnMenuItemClickListener true
            }
            beforeSelection.run()
            controller.select(index)?.let { label.text = it }
            true
        }
        popup.setOnDismissListener(onDismiss)
    }
}
