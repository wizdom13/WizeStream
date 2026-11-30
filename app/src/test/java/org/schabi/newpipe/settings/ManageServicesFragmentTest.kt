/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.settings

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.CompoundButton
import android.widget.ImageView
import androidx.appcompat.widget.SearchView
import androidx.preference.Preference
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import androidx.recyclerview.widget.RecyclerView
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockedStatic
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.schabi.newpipe.App
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceVisibility

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w400dp-h800dp")
class ManageServicesFragmentTest {
    private lateinit var context: Context
    private lateinit var appInstance: MockedStatic<App>

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("plugins", Context.MODE_PRIVATE).edit().clear().commit()
        KidsMode.lock()
        saveUnavailablePlugin()

        // Match the existing Settings fixtures: avoid starting the real application's workers.
        val app = mock(App::class.java)
        `when`(app.packageManager).thenReturn(context.packageManager)
        appInstance = mockStatic(App::class.java)
        appInstance.`when`<App> { App::class.java.getMethod("getInstance").invoke(null) }.thenReturn(app)
    }

    @After
    fun cleanup() {
        KidsMode.lock()
        appInstance.close()
    }

    @Test
    fun shortcutOpensManageServicesInsideSettingsActivity() {
        val intent = shortcutIntent()
        assertEquals(SettingsActivity::class.java.name, intent.component?.className)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        Robolectric.buildActivity(SettingsActivity::class.java, intent).setup().visible().use { controller ->
            val fragment = currentFragment(controller.get())
            assertEquals(context.getString(R.string.manage_services), fragment.preferenceScreen.title)
        }
    }

    @Test
    fun searchFiltersRealRowsAndCategoriesAndShowsAnEmptyState() = withServices { fragment ->
        val search = fragment.requireView().findViewById<SearchView>(R.id.manage_services_search)
        val youtube = servicePreference(fragment, ServiceVisibility.keyForService(ServiceList.YouTube.serviceId))
        val soundCloud = servicePreference(fragment, ServiceVisibility.keyForService(ServiceList.SoundCloud.serviceId))
        val plugin = servicePreference(fragment, ServiceVisibility.getEntries(context).single { it.isPlugin }.key)
        val builtIns = fragment.requirePreference<Preference>(R.string.manage_services_built_in_key)
        val plugins = fragment.requirePreference<Preference>(R.string.manage_services_plugins_key)
        val empty = fragment.requirePreference<Preference>(R.string.manage_services_empty_key)

        search.setQuery("sOuNd", false)
        idle()
        assertInAdapter(fragment, soundCloud, true)
        assertInAdapter(fragment, youtube, false)
        assertInAdapter(fragment, plugin, false)
        assertInAdapter(fragment, builtIns, true)
        assertInAdapter(fragment, plugins, false)
        assertInAdapter(fragment, empty, false)

        search.setQuery("Fixture", false)
        idle()
        assertInAdapter(fragment, plugin, true)
        assertInAdapter(fragment, builtIns, false)
        assertInAdapter(fragment, plugins, true)
        assertFalse(plugin.isEnabled)

        search.setQuery("no matching provider", false)
        idle()
        assertInAdapter(fragment, youtube, false)
        assertInAdapter(fragment, plugin, false)
        assertInAdapter(fragment, builtIns, false)
        assertInAdapter(fragment, plugins, false)
        assertInAdapter(fragment, empty, true)

        search.setQuery("", false)
        idle()
        assertInAdapter(fragment, youtube, true)
        assertInAdapter(fragment, soundCloud, true)
        assertInAdapter(fragment, plugin, true)
        assertInAdapter(fragment, builtIns, true)
        assertInAdapter(fragment, plugins, true)
        assertInAdapter(fragment, empty, false)
    }

    @Test
    fun hidingYoutubeWithItsRowSwitchLeavesMusicVisible() = withServices { fragment ->
        val youtube = servicePreference(fragment, ServiceVisibility.keyForService(ServiceList.YouTube.serviceId))
        val music = servicePreference(fragment, ServiceVisibility.YOUTUBE_MUSIC_KEY)
        assertTrue(youtube.isChecked)
        assertTrue(music.isChecked)

        assertTrue(bindRow(fragment, youtube).performClick())
        idle()

        assertFalse(youtube.isChecked)
        assertFalse(boundSwitch(fragment, youtube).isChecked)
        assertTrue(music.isChecked)
        assertTrue(boundSwitch(fragment, music).isChecked)
        assertFalse(ServiceVisibility.isVisible(context, ServiceList.YouTube.serviceId))
        assertTrue(ServiceVisibility.isYoutubeMusicVisible(context))
    }

    @Test
    fun lastAvailableServiceRemainsCheckedWhenItsRowIsClicked() {
        val profile = ProfileManager.getActiveProfileId(context)
        val remaining = ServiceVisibility.keyForService(ServiceList.YouTube.serviceId)
        ServiceVisibility.getEntries(context).filter { it.isAvailable && it.key != remaining }.forEach {
            assertEquals(ServiceVisibility.ChangeResult.APPLIED, ServiceVisibility.setVisible(context, profile, it.key, false))
        }
        withServices { fragment ->
            val youtube = servicePreference(fragment, remaining)
            assertTrue(bindRow(fragment, youtube).performClick())
            idle()

            assertTrue(youtube.isChecked)
            assertTrue(boundSwitch(fragment, youtube).isChecked)
            assertEquals(listOf(remaining), ServiceVisibility.getEntries(context).filter { it.isAvailable && it.isVisible }.map { it.key })
            assertEquals(context.getString(R.string.manage_services_last_visible), ShadowToast.getTextOfLatestToast())
        }
    }

    @Test
    fun recreatedScreenRetainsItsOriginalProfileAndCannotEditTheNewActiveProfile() {
        val originalProfile = ProfileManager.getActiveProfileId(context)
        val key = ServiceVisibility.keyForService(ServiceList.SoundCloud.serviceId)
        assertEquals(ServiceVisibility.ChangeResult.APPLIED, ServiceVisibility.setVisible(context, originalProfile, key, false))
        val intent = shortcutIntent()
        var controller = Robolectric.buildActivity(SettingsActivity::class.java, intent).setup().visible()
        try {
            val original = currentFragment(controller.get())
            assertFalse(servicePreference(original, key).isChecked)
            val state = Bundle()
            controller.pause().saveInstanceState(state).stop().destroy()
            val otherProfile = requireNotNull(ProfileManager.createProfile(context, "Other profile"))
            assertTrue(ServiceVisibility.getEntries(context, otherProfile.id).single { it.key == key }.isVisible)

            controller = Robolectric.buildActivity(SettingsActivity::class.java, intent)
                .create(state).start().resume().visible()
            val restored = currentFragment(controller.get())
            assertNotSame(original, restored)
            val row = servicePreference(restored, key)
            assertFalse(row.isChecked)
            assertFalse(row.isEnabled)
            assertFalse(restored.requirePreference<Preference>(R.string.manage_services_show_all_key).isEnabled)
            assertEquals(context.getString(R.string.manage_services_profile_changed), restored.requirePreference<Preference>(R.string.manage_services_help_key).summary)

            bindRow(restored, row).performClick()
            idle()
            assertFalse(ServiceVisibility.getEntries(context, originalProfile).single { it.key == key }.isVisible)
            assertTrue(ServiceVisibility.getEntries(context, otherProfile.id).single { it.key == key }.isVisible)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun pluginBitmapAndBuiltInIconsUseTheSameBoundSize() = withServices { fragment ->
        val youtube = servicePreference(fragment, ServiceVisibility.keyForService(ServiceList.YouTube.serviceId))
        val plugin = servicePreference(fragment, ServiceVisibility.getEntries(context).single { it.isPlugin }.key)
        plugin.icon = BitmapDrawable(context.resources, Bitmap.createBitmap(256, 192, Bitmap.Config.ARGB_8888))

        val builtInIcon = bindRow(fragment, youtube).findViewById<ImageView>(android.R.id.icon)
        val pluginIcon = bindRow(fragment, plugin).findViewById<ImageView>(android.R.id.icon)
        val size = context.resources.getDimensionPixelSize(R.dimen.settings_service_icon_size)
        for (icon in listOf(builtInIcon, pluginIcon)) {
            assertEquals(size, icon.layoutParams.width)
            assertEquals(size, icon.layoutParams.height)
            assertEquals(ImageView.ScaleType.FIT_CENTER, icon.scaleType)
        }
    }

    private fun shortcutIntent(): Intent {
        ManageServicesFragment.open(context)
        return requireNotNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
    }

    private fun withServices(check: (ManageServicesFragment) -> Unit) {
        Robolectric.buildActivity(SettingsActivity::class.java, shortcutIntent()).setup().visible().use { controller ->
            check(currentFragment(controller.get()))
        }
    }

    private fun currentFragment(activity: SettingsActivity): ManageServicesFragment {
        activity.supportFragmentManager.executePendingTransactions()
        idle()
        return activity.supportFragmentManager.findFragmentById(R.id.settings_fragment_holder) as ManageServicesFragment
    }

    private fun servicePreference(fragment: ManageServicesFragment, key: String): SwitchPreferenceCompat = requireNotNull(fragment.findPreference("service_visibility_$key"))

    private fun assertInAdapter(fragment: ManageServicesFragment, preference: Preference, expected: Boolean) {
        val adapter = fragment.listView.adapter as PreferenceGroupAdapter
        assertEquals(preference.key, expected, adapter.getPreferenceAdapterPosition(preference) != RecyclerView.NO_POSITION)
    }

    private fun bindRow(fragment: ManageServicesFragment, preference: Preference): View {
        val adapter = fragment.listView.adapter as PreferenceGroupAdapter
        val position = adapter.getPreferenceAdapterPosition(preference)
        assertTrue("${preference.key} should have a visible row", position != RecyclerView.NO_POSITION)
        val holder = adapter.onCreateViewHolder(fragment.listView, adapter.getItemViewType(position))
        adapter.onBindViewHolder(holder, position)
        return holder.itemView
    }

    private fun boundSwitch(fragment: ManageServicesFragment, preference: Preference): CompoundButton = bindRow(fragment, preference).findViewById(androidx.preference.R.id.switchWidget)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun saveUnavailablePlugin() {
        val id = "org.example.fixture"
        val receipt = JsonObject().apply {
            put("pluginId", id)
            put("name", "Fixture provider")
            put("versionCode", 1)
            put("versionName", "1.0.0")
            put("publicKey", "fixture-key")
            put("repositoryUrl", "https://example.invalid/index.json")
            put("fileName", "$id-1-fixture.ppp")
            put("sha256", "0".repeat(64))
            put("signature", "fixture-signature")
        }
        context.getSharedPreferences("plugins", Context.MODE_PRIVATE).edit()
            .putString("installed", JsonWriter.string(JsonArray().apply { add(receipt) })).commit()
    }
}
