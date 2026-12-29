// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.ui

import android.content.SharedPreferences
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.MenuProvider
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.player.AppPlaybackMute

/** A single toolbar action shared by browsing screens, including screens with no active player. */
class AppMuteToolbar private constructor(private val activity: AppCompatActivity) : MenuProvider, DefaultLifecycleObserver {
    private val actionBar = activity.supportActionBar
    private val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
    private var action: MenuItem? = null
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppPlaybackMute.KEY || key == null) update()
    }

    override fun onStart(owner: LifecycleOwner) {
        preferences.registerOnSharedPreferenceChangeListener(listener)
        update()
    }

    override fun onStop(owner: LifecycleOwner) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
    }

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) = Unit

    override fun onPrepareMenu(menu: Menu) {
        // Menu providers outlive a replaced action bar. Leave custom toolbars their full width.
        if (activity.supportActionBar !== actionBar) {
            action = null
            return
        }
        val search = menu.findItem(R.id.action_search) ?: menu.findItem(R.id.menu_item_search_content)
        action = menu.findItem(R.id.action_app_mute)
            ?: menu.add(Menu.NONE, R.id.action_app_mute, search?.order ?: 1, R.string.mute_app).apply {
                setOnMenuItemClickListener {
                    AppPlaybackMute.toggle(preferences)
                    true
                }
            }
        val compactSearch = menu.findItem(R.id.toolbar_search_voice) != null
        action?.setShowAsAction(if (compactSearch) MenuItem.SHOW_AS_ACTION_NEVER else MenuItem.SHOW_AS_ACTION_ALWAYS)
        update()
    }

    private fun update() {
        val muted = AppPlaybackMute.enabled(preferences)
        action?.apply {
            setTitle(if (muted) R.string.unmute_app else R.string.mute_app)
            setIcon(if (muted) R.drawable.ic_volume_off else R.drawable.ic_volume_up)
        }
    }

    override fun onMenuItemSelected(menuItem: MenuItem): Boolean = false

    companion object {
        @JvmStatic
        fun install(activity: AppCompatActivity) {
            val provider = AppMuteToolbar(activity)
            activity.lifecycle.addObserver(provider)
            activity.addMenuProvider(provider)
        }
    }
}
