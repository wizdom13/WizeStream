/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceVisibility.ChangeResult

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ServiceVisibilityTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val profileId get() = ProfileManager.getActiveProfileId(context)

    @Before
    fun prepare() {
        preferences.edit().clear().commit()
        context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        KidsMode.lock()
    }

    @After
    fun releaseParentAccess() = KidsMode.lock()

    @Test
    fun migrationPreservesAllProvidersAndHidingYoutubeKeepsMusicAndRegisteredDataAccess() {
        val registry = ServiceList.all().toList()
        val initial = ServiceVisibility.getEntries(context)
        assertEquals(ServiceList.builtIn().size + 1, initial.size)
        assertTrue(initial.all { it.isVisible && it.isAvailable && !it.isNew })
        ServiceHelper.setSelectedServiceId(context, ServiceList.YouTube.serviceId)

        assertEquals(ChangeResult.APPLIED, hide(ServiceList.YouTube.serviceId))
        assertFalse(ServiceVisibility.isVisible(context, ServiceList.YouTube.serviceId))
        assertTrue(ServiceVisibility.isYoutubeMusicVisible(context))
        assertTrue(ServiceHelper.isYoutubeMusicMode(context))
        assertTrue(ServiceVisibility.visibleServices(context).contains(ServiceList.YouTube))
        assertEquals(registry, ServiceList.all())
        assertEquals(ServiceList.YouTube, NewPipe.getService(ServiceList.YouTube.serviceId))

        assertEquals(ChangeResult.APPLIED, ServiceVisibility.setVisible(context, profileId, ServiceVisibility.YOUTUBE_MUSIC_KEY, false))
        assertFalse(ServiceVisibility.visibleServices(context).contains(ServiceList.YouTube))
        assertEquals(ServiceList.SoundCloud.serviceId, ServiceHelper.getSelectedServiceId(context))
        assertEquals(ServiceList.YouTube, NewPipe.getService(ServiceList.YouTube.serviceId))
    }

    @Test
    fun hidingMusicLeavesOrdinaryYoutubeVisibleAndReconcilesOnlyTheBrowsingPreference() {
        ServiceHelper.setYoutubeMusicMode(context)
        assertEquals(ChangeResult.APPLIED, ServiceVisibility.setVisible(context, profileId, ServiceVisibility.YOUTUBE_MUSIC_KEY, false))
        assertTrue(ServiceVisibility.isVisible(context, ServiceList.YouTube.serviceId))
        assertFalse(ServiceHelper.isYoutubeMusicMode(context))
        assertEquals(ServiceList.YouTube.serviceId, ServiceHelper.getSelectedServiceId(context))
        assertFalse(ServiceVisibility.reconcileSelection(context))
    }

    @Test
    fun lastVisibleEntryIsProtectedAndShowAllRestoresTheList() {
        val keep = ServiceVisibility.keyForService(ServiceList.Podcasts.serviceId)
        ServiceVisibility.getEntries(context).filter { it.key != keep }.forEach {
            assertEquals(ChangeResult.APPLIED, ServiceVisibility.setVisible(context, profileId, it.key, false))
        }
        assertEquals(listOf(keep), ServiceVisibility.getEntries(context).filter { it.isVisible }.map { it.key })
        assertEquals(ChangeResult.LAST_VISIBLE, ServiceVisibility.setVisible(context, profileId, keep, false))
        assertEquals(ServiceList.Podcasts.serviceId, ServiceHelper.getSelectedServiceId(context))
        assertEquals(ChangeResult.APPLIED, ServiceVisibility.showAll(context, profileId))
        assertTrue(ServiceVisibility.getEntries(context).all { it.isVisible })
    }

    @Test
    fun profilesKeepSeparateChoicesAndStaleScreensCannotEditTheNewActiveProfile() {
        val first = profileId
        hide(ServiceList.SoundCloud.serviceId)
        val second = ProfileManager.createProfile(context, "Music")!!.id
        assertNotEquals(first, second)
        assertTrue(ServiceVisibility.isVisible(context, ServiceList.SoundCloud.serviceId))
        assertEquals(ChangeResult.PROFILE_CHANGED, ServiceVisibility.setVisible(context, first, ServiceVisibility.YOUTUBE_MUSIC_KEY, false))
        assertEquals(ChangeResult.PROFILE_CHANGED, ServiceVisibility.showAll(context, first))
        assertTrue(ServiceVisibility.isYoutubeMusicVisible(context))

        assertTrue(ProfileManager.setActiveProfile(context, first))
        assertFalse(ServiceVisibility.isVisible(context, ServiceList.SoundCloud.serviceId))
        ServiceHelper.setSelectedServiceId(context, ServiceList.SoundCloud.serviceId)
        assertTrue(ServiceVisibility.reconcileSelection(context))
        assertEquals(ServiceList.YouTube.serviceId, ServiceHelper.getSelectedServiceId(context))

        ServiceVisibility.clearProfile(context, first)
        assertTrue(ServiceVisibility.isVisible(context, ServiceList.SoundCloud.serviceId))
        assertTrue(ServiceVisibility.getEntries(context, second).all { it.isVisible })
    }

    @Test
    fun parentAccessProtectsMutationsFromBothEntryPoints() {
        context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE).edit()
            .putStringSet("profiles", setOf(profileId)).commit()
        assertEquals(ChangeResult.ACCESS_DENIED, hide(ServiceList.SoundCloud.serviceId))
        assertEquals(ChangeResult.ACCESS_DENIED, ServiceVisibility.showAll(context, profileId))
        assertTrue(ServiceVisibility.isVisible(context, ServiceList.SoundCloud.serviceId))

        KidsMode.grantParentAccess()
        assertEquals(ChangeResult.APPLIED, hide(ServiceList.SoundCloud.serviceId))
        KidsMode.lock()
        assertFalse(ServiceVisibility.isVisible(context, ServiceList.SoundCloud.serviceId))
        assertFalse(KidsMode.isSearchAllowed(context, ServiceList.YouTube.serviceId))
    }

    @Test
    fun restoredPluginOnlySelectionFallsBackToABuiltInWithoutLosingSavedPluginIdentity() {
        preferences.edit()
            .putStringSet("service_visibility_${profileId}_enabled", setOf("plugin:org.example.missing"))
            .putStringSet("service_visibility_${profileId}_known", ServiceVisibility.getEntries(context).mapTo(mutableSetOf()) { it.key } + "plugin:org.example.missing")
            .putString(context.getString(R.string.current_service_key), "Missing plugin")
            .commit()
        assertTrue(ServiceVisibility.reconcileSelection(context))
        assertEquals(ServiceList.YouTube.serviceId, ServiceHelper.getSelectedServiceId(context))
        assertEquals(listOf(ServiceList.YouTube), ServiceVisibility.visibleServices(context))
        assertEquals(ChangeResult.LAST_VISIBLE, hide(ServiceList.YouTube.serviceId))
        assertTrue(preferences.getStringSet("service_visibility_${profileId}_enabled", emptySet())!!.contains("plugin:org.example.missing"))
    }

    @Test
    fun completedInstallAffectsOnlyItsCapturedProfileAndRetainsTheChoiceAcrossRenames() {
        val first = profileId
        hide(ServiceList.SoundCloud.serviceId)
        val second = ProfileManager.createProfile(context, "Video")!!.id
        hide(ServiceList.Bandcamp.serviceId)
        installMetadata("Original name")
        assertFalse(ServiceVisibility.getEntries(context).single { it.isPlugin }.isVisible)
        ServiceVisibility.onPluginInstalled(context, first, PLUGIN_ID)
        assertFalse(ServiceVisibility.getEntries(context, second).single { it.isPlugin }.isVisible)
        assertTrue(ServiceVisibility.getEntries(context, first).single { it.isPlugin }.isVisible)
        installMetadata("Renamed provider")
        val renamed = ServiceVisibility.getEntries(context, first).single { it.isPlugin }
        assertEquals("Renamed provider", renamed.name)
        assertTrue(renamed.isVisible)
        assertFalse(renamed.isAvailable)
        assertEquals(ChangeResult.UNAVAILABLE, ServiceVisibility.setVisible(context, second, renamed.key, true))
    }

    private fun hide(serviceId: Int) = ServiceVisibility.setVisible(context, profileId, ServiceVisibility.keyForService(serviceId), false)

    private fun installMetadata(name: String) {
        context.getSharedPreferences("plugins", Context.MODE_PRIVATE).edit().putString(
            "installed",
            """[{"pluginId":"$PLUGIN_ID","name":"$name","versionCode":1,"versionName":"1.0","publicKey":"fixture","repositoryUrl":"https://example.org/index.json","fileName":"$PLUGIN_ID-1.ppp","sha256":"fixture","signature":"fixture"}]"""
        ).commit()
    }

    companion object {
        private const val PLUGIN_ID = "org.example.provider"
    }
}
