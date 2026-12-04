/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.content.Context
import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.DialogChannelSectionsBinding
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

object ChannelSectionDialog {
    fun show(context: Context, channel: ChannelSectionPreferences.Channel, name: String): AlertDialog? {
        if (KidsMode.requiresParentAccess(context)) return null
        val profileId = ProfileManager.getActiveProfileId(context)
        val builder = MaterialAlertDialogBuilder(context)
        val binding = DialogChannelSectionsBinding.inflate(LayoutInflater.from(builder.context))
        val labels = arrayOf(
            context.getString(R.string.channel_sections_inherit),
            context.getString(R.string.channel_sections_show),
            context.getString(R.string.channel_sections_hide)
        )
        fun bind(input: MaterialAutoCompleteTextView, section: ChannelSectionPreferences.Section) {
            val choice = ChannelSectionPreferences.read(context, profileId, channel, section)
            input.setSimpleItems(labels)
            input.setText(labels[choice.ordinal], false)
            input.tag = choice
            input.setOnItemClickListener { _, _, position, _ -> input.tag = ChannelSectionPreferences.Choice.entries[position] }
        }
        bind(binding.channelCommentsVisibility, ChannelSectionPreferences.Section.COMMENTS)
        bind(binding.channelRelatedVisibility, ChannelSectionPreferences.Section.RELATED)
        return builder
            .setTitle(context.getString(R.string.channel_sections_dialog_title, name))
            .setView(binding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                ChannelSectionPreferences.save(
                    context,
                    profileId,
                    channel,
                    binding.channelCommentsVisibility.tag as ChannelSectionPreferences.Choice,
                    binding.channelRelatedVisibility.tag as ChannelSectionPreferences.Choice
                )
            }
            .show()
    }
}
