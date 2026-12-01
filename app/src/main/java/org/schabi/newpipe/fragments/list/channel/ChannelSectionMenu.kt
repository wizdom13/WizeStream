/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.list.channel

import android.content.SharedPreferences
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.appcompat.app.AlertDialog
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.fragments.detail.ChannelSectionDialog
import org.schabi.newpipe.fragments.detail.ChannelSectionPreferences
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

class ChannelSectionMenu private constructor(private val fragment: Fragment) : MenuProvider, DefaultLifecycleObserver {
    private val context = fragment.requireContext().applicationContext
    private val profileId = ProfileManager.getActiveProfileId(context)
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private var channel: ChannelSectionPreferences.Channel? = null
    private var name = ""
    private var item: MenuItem? = null
    private var dialog: AlertDialog? = null
    private var destroyed = false
    private val profileListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY) {
            if (profileId != ProfileManager.getActiveProfileId(context)) dismissDialog()
            update()
        }
    }

    init {
        val owner = fragment.viewLifecycleOwner
        (fragment.requireActivity() as MenuHost).addMenuProvider(this, owner, Lifecycle.State.RESUMED)
        owner.lifecycle.addObserver(this)
        preferences.registerOnSharedPreferenceChangeListener(profileListener)
    }

    fun bind(info: ChannelInfo) {
        if (destroyed) return
        val next = ChannelSectionPreferences.channel(info.serviceId, info.url)
        if (next != channel) dismissDialog()
        channel = next
        name = info.name.orEmpty()
        update()
    }

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.menu_channel_sections, menu)
        item = menu.findItem(R.id.menu_item_channel_sections)
        update()
    }

    override fun onPrepareMenu(menu: Menu) = update()

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        if (item.itemId != R.id.menu_item_channel_sections) return false
        val current = channel ?: return true
        if (available()) {
            dismissDialog()
            dialog = ChannelSectionDialog.show(fragment.requireContext(), current, name)
        }
        return true
    }

    private fun available() = !destroyed && channel != null &&
        profileId == ProfileManager.getActiveProfileId(context) && !KidsMode.requiresParentAccess(context)

    private fun update() {
        item?.isVisible = available()
    }

    private fun dismissDialog() {
        dialog?.dismiss()
        dialog = null
    }

    override fun onPause(owner: LifecycleOwner) = dismissDialog()

    override fun onDestroy(owner: LifecycleOwner) {
        destroyed = true
        preferences.unregisterOnSharedPreferenceChangeListener(profileListener)
        dismissDialog()
        item = null
    }

    companion object {
        @JvmStatic
        fun attach(fragment: Fragment) = ChannelSectionMenu(fragment)
    }
}
