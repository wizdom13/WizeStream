/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.shortcuts

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.preference.PreferenceManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.local.radio.RadioStation
import org.schabi.newpipe.local.tv.TvChannel
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.shortcuts.LauncherShortcutTarget.Kind
import org.schabi.newpipe.shortcuts.LauncherShortcuts.PinResult

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LauncherShortcutsTest {
    private lateinit var context: Context
    private lateinit var profile: String
    private lateinit var store: LauncherShortcutStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        context.getSharedPreferences(LauncherShortcutStore.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("wizestream_kids_mode", Context.MODE_PRIVATE).edit().clear().commit()
        KidsMode.lock()
        profile = ProfileManager.getActiveProfileId(context)
        store = LauncherShortcutStore(context)
    }

    @Test
    fun `pinning publishes an explicit opaque destination after durable storage`() {
        val radio = RadioStation("My radio", "https://radio.example/live?token=private", hls = false)
        val target = LauncherShortcutTarget.radio(radio)
        val publisher = RecordingPublisher()

        assertEquals(PinResult.REQUESTED, LauncherShortcuts.pin(context, profile, target, publisher))

        val shortcut = requireNotNull(publisher.requested)
        assertTrue(publisher.storedWhenRequested)
        assertEquals(target.id(profile), shortcut.id)
        assertEquals("My radio", shortcut.shortLabel)
        assertNotNull(shortcut.icon)
        assertEquals(MainActivity::class.java.name, shortcut.intent.component?.className)
        assertEquals(LauncherShortcuts.ACTION_OPEN, shortcut.intent.action)
        assertEquals(setOf(LauncherShortcuts.EXTRA_ID), shortcut.intent.extras?.keySet())
        assertNull(shortcut.intent.data)
        assertTrue(shortcut.intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertFalse(shortcut.intent.toUri(0).contains("private"))
        assertFalse(shortcut.intent.toUri(0).contains(profile))
        assertEquals(target, LauncherShortcuts.lookup(context, shortcut.id).shortcut?.target)
    }

    @Test
    fun `unsupported launcher creates no record and makes no pin request`() {
        val target = LauncherShortcutTarget.radioPage(context)
        val publisher = RecordingPublisher(supported = false)

        assertEquals(PinResult.UNSUPPORTED, LauncherShortcuts.pin(context, profile, target, publisher))
        assertNull(publisher.requested)
        assertNull(store.read(target.id(profile)))
    }

    @Test
    fun `launcher rejection restores an existing shortcut destination`() {
        val original = LauncherShortcutTarget.channel(0, "https://www.youtube.com/channel/example", "Original")
        assertTrue(store.save(profile, original))
        val renamed = original.copy(title = "Renamed")

        assertEquals(PinResult.UNSUPPORTED, LauncherShortcuts.pin(context, profile, renamed, RecordingPublisher(accepted = false)))

        assertEquals(original, store.read(original.id(profile))?.target)
    }

    @Test
    fun `launcher exception rolls back a new record without reporting success`() {
        val target = LauncherShortcutTarget.tvPage(context)

        assertEquals(PinResult.FAILED, LauncherShortcuts.pin(context, profile, target, RecordingPublisher(fail = true)))
        assertNull(store.read(target.id(profile)))
    }

    @Test
    fun `profile changes while a menu is open cannot pin its old content for another profile`() {
        val target = LauncherShortcutTarget.localPlaylist(42, "Private playlist")
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        assertTrue(ProfileManager.setActiveProfile(context, other.id))
        val publisher = RecordingPublisher()

        assertEquals(PinResult.PROFILE_CHANGED, LauncherShortcuts.pin(context, profile, target, publisher))
        assertNull(publisher.requested)
        assertNull(store.read(target.id(profile)))
        assertNull(store.read(target.id(other.id)))
    }

    @Test
    fun `opening an adult shortcut cannot switch out of a locked Kids profile`() {
        val adult = requireNotNull(ProfileManager.createProfile(context, "Adult"))
        val target = LauncherShortcutTarget.channel(0, "https://www.youtube.com/channel/example", "Channel")
        assertTrue(store.save(adult.id, target))
        assertTrue(ProfileManager.setActiveProfile(context, profile))
        assertEquals(profile, ProfileManager.getActiveProfileId(context))
        context.getSharedPreferences("wizestream_kids_mode", Context.MODE_PRIVATE).edit()
            .putStringSet("profiles", setOf(profile)).commit()
        assertTrue(KidsMode.requiresParentAccess(context))

        val result = LauncherShortcuts.lookup(context, target.id(adult.id))

        assertNull(result.shortcut)
        assertEquals(R.string.launcher_shortcut_other_profile, result.error)
        assertEquals(profile, ProfileManager.getActiveProfileId(context))
        assertTrue(KidsMode.requiresParentAccess(context))
    }

    @Test
    fun `missing profiles and removed profile metadata leave shortcuts unavailable`() {
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        val target = LauncherShortcutTarget.radioPage(context)
        assertTrue(store.save(other.id, target))
        assertTrue(store.save(profile, target))
        assertTrue(ProfileManager.setActiveProfile(context, profile))
        assertEquals(profile, ProfileManager.getActiveProfileId(context))

        LauncherShortcuts.forgetProfile(context, other.id)

        assertNull(LauncherShortcuts.lookup(context, target.id(other.id)).shortcut)
        assertNotNull(LauncherShortcuts.lookup(context, target.id(profile)).shortcut)
        assertTrue(store.save("deleted-profile", target))
        assertNull(LauncherShortcuts.lookup(context, target.id("deleted-profile")).shortcut)
    }

    @Test
    fun `unavailable or replaced provider identity never falls back to another service`() {
        val unavailable = LauncherShortcutTarget(Kind.CHANNEL, "Plugin", 50_000, "plugin:removed", "https://example.com/channel/1")
        val mismatched = LauncherShortcutTarget.channel(0, "https://www.youtube.com/channel/example", "Channel")
            .copy(serviceKey = "plugin:unrelated")
        listOf(unavailable, mismatched).forEach { target ->
            assertTrue(store.save(profile, target))
            assertNull(LauncherShortcuts.lookup(context, target.id(profile)).shortcut)
        }
    }

    @Test
    fun `shortcut identity stays stable across renaming but separates profiles and destinations`() {
        val first = LauncherShortcutTarget.channel(0, "https://www.youtube.com/channel/first", "First")

        assertEquals(first.id(profile), first.copy(title = "Renamed").id(profile))
        assertNotEquals(first.id(profile), first.id("other-profile"))
        assertNotEquals(first.id(profile), first.copy(url = "https://www.youtube.com/channel/second").id(profile))
        assertNotEquals(first.id(profile), first.copy(kind = Kind.PLAYLIST).id(profile))
    }

    @Test
    fun `all supported destination types round trip without an in-memory player queue`() {
        val targets = listOf(
            LauncherShortcutTarget.service(context),
            LauncherShortcutTarget.channel(0, "https://www.youtube.com/channel/example", "Channel"),
            LauncherShortcutTarget.playlist(0, "https://www.youtube.com/playlist?list=example", "Playlist"),
            LauncherShortcutTarget.localPlaylist(42, "Local"),
            LauncherShortcutTarget.radioPage(context),
            LauncherShortcutTarget.tvPage(context),
            LauncherShortcutTarget.learning(context),
            LauncherShortcutTarget.radio(RadioStation("Radio", "https://radio.example/live")),
            LauncherShortcutTarget.tv(TvChannel("TV", "https://tv.example/live.m3u8"))
        )
        assertEquals(Kind.entries.toSet(), targets.map { it.kind }.toSet())

        targets.forEach { target ->
            assertTrue(store.save(profile, target))
            assertEquals(target, LauncherShortcutStore(context).read(target.id(profile))?.target)
        }
    }

    @Test
    fun `malformed and oversized destinations cannot become launcher shortcuts`() {
        val invalid = listOf(
            LauncherShortcutTarget.localPlaylist(-1, "Missing"),
            LauncherShortcutTarget.channel(0, "", "Channel"),
            LauncherShortcutTarget.radioPage(context).copy(title = ""),
            LauncherShortcutTarget.channel(0, "x".repeat(8193), "Channel"),
            LauncherShortcutTarget(Kind.TV_STATION, "TV", url = "file:///private/video.mp4"),
            LauncherShortcutTarget(Kind.RADIO_STATION, "Radio", url = "https://radio.example/live", radioJson = "{}")
        )
        invalid.forEach { target ->
            val publisher = RecordingPublisher()
            assertEquals(PinResult.INVALID, LauncherShortcuts.pin(context, profile, target, publisher))
            assertNull(publisher.requested)
        }
        assertNull(store.read("../../unrelated"))
    }

    @Test
    fun `stored target changes cannot reuse another destination identifier`() {
        val target = LauncherShortcutTarget.radioPage(context)
        val forged = JSONObject().put("version", 1).put("profile", profile)
            .put("target", LauncherShortcutTarget.tvPage(context).json()).toString()
        context.getSharedPreferences(LauncherShortcutStore.PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString(target.id(profile), forged).commit()

        assertNull(store.read(target.id(profile)))
    }

    @Test
    fun `database replacement invalidates local row identities while rollback restores them`() {
        val local = LauncherShortcutTarget.localPlaylist(42, "Local")
        val channel = LauncherShortcutTarget.channel(0, "https://www.youtube.com/channel/example", "Channel")
        assertTrue(store.save(profile, local))
        assertTrue(store.save(profile, channel))

        val rollback = LauncherShortcuts.invalidateLocalPlaylists(context)

        assertNull(store.read(local.id(profile)))
        assertEquals(channel, store.read(channel.id(profile))?.target)
        rollback.run()
        assertEquals(local, store.read(local.id(profile))?.target)
        assertEquals(channel, store.read(channel.id(profile))?.target)
    }

    private inner class RecordingPublisher(
        val supported: Boolean = true,
        val accepted: Boolean = true,
        val fail: Boolean = false
    ) : ShortcutPublisher {
        var requested: ShortcutInfoCompat? = null
        var storedWhenRequested = false
        override fun isSupported(context: Context): Boolean = supported
        override fun request(context: Context, shortcut: ShortcutInfoCompat): Boolean {
            requested = shortcut
            storedWhenRequested = store.read(shortcut.id) != null
            if (fail) throw IllegalStateException("Launcher not available")
            return accepted
        }
    }
}
