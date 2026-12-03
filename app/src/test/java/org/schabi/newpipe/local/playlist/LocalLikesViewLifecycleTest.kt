/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import android.app.Application
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class LocalLikesViewLifecycleTest {
    private lateinit var host: ActivityController<AppCompatActivity>
    private val activity get() = host.get()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(activity)
    private val profileKey = ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY

    @Before
    fun setUp() {
        host = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity.setTheme(R.style.DarkTheme)
        host.setup().visible()
        preferences.edit().clear().commit()
    }

    @After
    fun tearDown() {
        host.pause().stop().destroy()
        preferences.edit().clear().commit()
    }

    @Test
    fun unboundAndDisabledControlsDoNotInitializeOrRepairProfileSelection() {
        val controls = LocalLikesView(activity)
        activity.setContentView(controls)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.GONE, controls.visibility)
        assertFalse(preferences.contains(profileKey))

        // An inactive widget must not validate or rewrite selection owned by another component.
        val pendingSelection = "pending-profile-selection"
        preferences.edit().putString(profileKey, pendingSelection).commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(pendingSelection, preferences.getString(profileKey, null))
        preferences.edit().putBoolean(activity.getString(R.string.show_local_like_controls_key), false).commit()
        controls.bind(source())
        assertEquals(View.GONE, controls.visibility)
        assertEquals(pendingSelection, preferences.getString(profileKey, null))
    }

    @Test
    fun detachedOnlineAndLocalBindingsWaitToResolveProfileOwnership() {
        val controls = LocalLikesView(activity)
        assertFalse(controls.isAttachedToWindow)
        controls.bind(source())
        assertFalse(preferences.contains(profileKey))
        controls.bindLocal(PlayQueueItem.localMedia("Audio", "file:///fixture/audio.m4a", 60, "Uploader", null, null, "audio/mp4", -1, false, null), null)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.GONE, controls.visibility)
        assertFalse(preferences.contains(profileKey))
        controls.bind(null)
        assertFalse(preferences.contains(profileKey))
    }

    private fun source() = StreamInfo(1, "https://example.org/audio", "https://example.org/audio", "Audio").apply {
        streamType = StreamType.AUDIO_STREAM
    }
}
