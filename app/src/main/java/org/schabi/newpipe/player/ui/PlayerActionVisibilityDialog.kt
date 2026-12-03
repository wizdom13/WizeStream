/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckedTextView
import android.widget.ListView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.DialogPlayerActionVisibilityTitleBinding

object PlayerActionVisibilityDialog {
    @JvmStatic
    fun bind(fragment: PreferenceFragmentCompat) {
        fragment.findPreference<Preference>(PlayerActionVisibility.preferenceKey(fragment.requireContext()))
            ?.setOnPreferenceClickListener {
                show(fragment.requireContext())
                true
            }
    }

    fun show(context: Context): AlertDialog {
        val hidden = PlayerActionVisibility.hidden(context).toMutableSet()
        val actions = PlayerActionVisibility.actions
        val builder = MaterialAlertDialogBuilder(context)
        val title = DialogPlayerActionVisibilityTitleBinding.inflate(LayoutInflater.from(builder.context))
        ViewCompat.setAccessibilityHeading(title.visiblePlayerActionsTitle, true)
        val dialog = builder
            .setCustomTitle(title.root)
            .setAdapter(ActionAdapter(builder.context, actions), null)
            .setPositiveButton(R.string.save) { _, _ -> PlayerActionVisibility.save(context, hidden) }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setTitle(R.string.visible_player_actions_title)
        title.visiblePlayerActionsReset.setOnClickListener {
            PlayerActionVisibility.save(context, emptySet())
            dialog.dismiss()
        }
        dialog.show()
        dialog.listView.apply {
            choiceMode = ListView.CHOICE_MODE_MULTIPLE
            actions.forEachIndexed { index, action -> setItemChecked(index, action.key !in hidden) }
            setOnItemClickListener { _, _, index, _ ->
                val key = actions[index].key
                if (isItemChecked(index)) hidden.remove(key) else hidden.add(key)
            }
        }
        return dialog
    }

    private class ActionAdapter(
        private val context: Context,
        private val actions: List<PlayerActionVisibility.Action>
    ) : BaseAdapter() {
        override fun getCount(): Int = actions.size

        override fun getItem(position: Int): PlayerActionVisibility.Action = actions[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? CheckedTextView ?: LayoutInflater.from(context)
                .inflate(R.layout.player_action_choice_item, parent, false) as CheckedTextView
            val action = getItem(position)
            row.text = context.getString(action.title)
            // A compound icon is decorative; the checkable label remains one accessible row.
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(PlayerActionIcons.drawable(context, action.key), null, null, null)
            return row
        }
    }
}
