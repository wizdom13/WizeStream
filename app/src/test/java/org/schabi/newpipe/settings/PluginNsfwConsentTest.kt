/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Looper
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import androidx.work.impl.WorkManagerImpl
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import java.io.File
import java.util.Base64
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockedStatic
import org.mockito.Mockito
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.R
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.plugin.PluginNsfwPreferences
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/** Exercise the real preference, dialog lifecycle and available-catalog visibility together. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@SuppressLint("RestrictedApi") // An isolated delegate prevents background update work in UI tests.
class PluginNsfwConsentTest {
    private lateinit var context: Context
    private lateinit var controller: ActivityController<TestActivity>
    private lateinit var io: TestScheduler
    private lateinit var previousPreferences: Map<SharedPreferences, Map<String, *>>
    private lateinit var previousCatalogs: Set<String>
    private lateinit var downloaderClass: MockedStatic<DownloaderImpl>
    private var previousWorkManager: WorkManagerImpl? = null
    private var workDelegateInstalled = false
    private val activity get() = controller.get()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val screen get() = activity.supportFragmentManager.findFragmentByTag(SCREEN) as PluginSettingsFragment
    private val switch get() = screen.requirePreference<SwitchPreferenceCompat>(R.string.plugins_show_nsfw_key)
    private val showKey get() = context.getString(R.string.plugins_show_nsfw_key)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        previousPreferences = listOf(
            preferences,
            context.getSharedPreferences("plugins", Context.MODE_PRIVATE),
            context.getSharedPreferences("plugin_updates", Context.MODE_PRIVATE),
            context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE)
        ).associateWith { it.all.toMap() }
        previousCatalogs = File(context.filesDir, "plugin-repositories").listFiles().orEmpty().mapTo(mutableSetOf()) { it.name }
        previousPreferences.keys.forEach { it.edit().clear().commit() }
        KidsMode.lock()
        PluginManager.setEnabled(context, true)
        catalog().byteInputStream().use { PluginManager.addLocalRepository(context, PluginManager.prepareLocalCatalog(it)) }
        io = TestScheduler()
        RxJavaPlugins.setIoSchedulerHandler { io }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }

        // The local catalog supplies all results; reject the built-in HTTP request before network.
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun callStart(call: Call) {
                throw IllegalStateException("Offline catalog fixture")
            }
        }).build()
        val downloader = Mockito.mock(DownloaderImpl::class.java)
        Mockito.`when`(downloader.client).thenReturn(client)
        downloaderClass = Mockito.mockStatic(DownloaderImpl::class.java)
        downloaderClass.`when`<DownloaderImpl> { DownloaderImpl.getInstance() }.thenReturn(downloader)
        previousWorkManager = WorkManagerImpl.getInstance()
        WorkManagerImpl.setDelegate(Mockito.mock(WorkManagerImpl::class.java))
        workDelegateInstalled = true

        controller = Robolectric.buildActivity(TestActivity::class.java).setup().visible()
        activity.supportFragmentManager.beginTransaction()
            .replace(R.id.settings_fragment_holder, PluginSettingsFragment(), SCREEN).commitNow()
        drain()
    }

    @After
    fun tearDown() {
        try {
            if (::controller.isInitialized) controller.pause().stop().destroy()
            KidsMode.lock()
            File(context.filesDir, "plugin-repositories").listFiles().orEmpty()
                .filter { it.name !in previousCatalogs }.forEach { it.delete() }
            previousPreferences.forEach { (preferences, values) -> restorePreferences(preferences, values) }
        } finally {
            if (::downloaderClass.isInitialized) downloaderClass.close()
            if (workDelegateInstalled) WorkManagerImpl.setDelegate(previousWorkManager)
            RxJavaPlugins.reset()
            RxAndroidPlugins.reset()
        }
    }

    @Test
    fun legacyEnabledPreferenceDoesNotExposeAdultCatalogEntriesWithoutConfirmation() {
        preferences.edit().putBoolean(showKey, true).commit()
        controller.recreate()
        drain()

        assertFalse(switch.isChecked)
        assertTrue(switch.isEnabled)
        assertFalse(PluginNsfwPreferences.isVisible(context))
        assertEquals(listOf(GENERAL_TITLE), availableTitles())
        assertNull(consentFragment())
    }

    @Test
    fun enablingRequiresExplicitAdultConfirmationAndPersistsAcrossRecreation() {
        val dialog = openWarning()
        assertEquals(context.getString(R.string.plugins_nsfw_warning_message), dialog.findViewById<TextView>(android.R.id.message)!!.text.toString())
        assertEquals(context.getString(R.string.plugins_nsfw_warning_accept), dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
        assertHidden()

        click(dialog, AlertDialog.BUTTON_POSITIVE)
        assertTrue(preferences.getBoolean(showKey, false))
        assertTrue(switch.isChecked)
        assertEquals(setOf(GENERAL_TITLE, ADULT_TITLE), availableTitles().toSet())
        assertFalse(preferences.getBoolean(context.getString(R.string.show_age_restricted_content), false))

        controller.recreate()
        drain()
        assertTrue(switch.isChecked)
        assertTrue(PluginNsfwPreferences.isVisible(context))
        assertEquals(setOf(GENERAL_TITLE, ADULT_TITLE), availableTitles().toSet())
        assertNull(consentFragment())
    }

    @Test
    fun cancelBackOrDismissNeverAcceptsAdultVisibility() {
        val exits: List<(AlertDialog) -> Unit> = listOf(
            { click(it, AlertDialog.BUTTON_NEGATIVE) },
            { it.cancel() },
            { it.dismiss() }
        )
        exits.forEach { exit ->
            val dialog = openWarning()
            exit(dialog)
            drain()
            assertHidden()
            assertNull(consentFragment())
        }
    }

    @Test
    fun turningOffIsImmediateAndEnablingAgainRequiresAnotherWarning() {
        preferences.edit().putBoolean(context.getString(R.string.show_age_restricted_content), true).commit()
        click(openWarning(), AlertDialog.BUTTON_POSITIVE)
        assertTrue(switch.isChecked)

        assertFalse(switch.onPreferenceChangeListener!!.onPreferenceChange(switch, false))
        drain()
        assertHidden()
        assertNull(consentFragment())
        assertTrue(preferences.getBoolean(context.getString(R.string.show_age_restricted_content), false))

        val next = openWarning()
        assertTrue(next.isShowing)
        assertHidden()
        click(next, AlertDialog.BUTTON_NEGATIVE)
        assertHidden()
    }

    @Test
    fun kidsModeForcesSwitchOffAndDisabledEvenWhenParentAccessIsUnlocked() {
        click(openWarning(), AlertDialog.BUTTON_POSITIVE)
        val parentId = ProfileManager.getActiveProfileId(context)
        val childId = requireNotNull(ProfileManager.createProfile(context, "Child")).id
        enableKidsMode(childId)
        assertTrue(ProfileManager.setActiveProfile(context, childId))
        KidsMode.lock()
        controller.recreate()
        drain()

        assertTrue(switch.isVisible)
        assertFalse(switch.isChecked)
        assertFalse(switch.isEnabled)
        assertEquals(context.getString(R.string.plugins_nsfw_kids_mode_summary), switch.summary.toString())
        assertTrue(preferences.getBoolean(showKey, false))
        assertFalse(PluginNsfwPreferences.isVisible(context))
        assertFalse(switch.onPreferenceChangeListener!!.onPreferenceChange(switch, true))
        assertNull(consentFragment())

        KidsMode.grantParentAccess()
        controller.recreate()
        drain()
        assertTrue(PluginManager.canManage(context))
        assertFalse(switch.isChecked)
        assertFalse(switch.isEnabled)
        assertEquals(listOf(GENERAL_TITLE), availableTitles())

        assertTrue(ProfileManager.setActiveProfile(context, parentId))
        KidsMode.lock()
        controller.recreate()
        drain()
        assertTrue(switch.isChecked)
        assertTrue(switch.isEnabled)
        assertEquals(setOf(GENERAL_TITLE, ADULT_TITLE), availableTitles().toSet())
    }

    @Test
    fun enteringKidsModeBeforeAcceptingCannotEnableAdultVisibilityEvenWithParentAccess() {
        val dialog = openWarning()
        enableKidsMode(ProfileManager.getActiveProfileId(context))
        assertTrue(PluginManager.canManage(context))
        click(dialog, AlertDialog.BUTTON_POSITIVE)

        assertHidden()
        assertFalse(switch.isEnabled)
        assertEquals(context.getString(R.string.plugins_nsfw_kids_mode_summary), switch.summary.toString())
    }

    @Test
    fun disablingPluginsBeforeAcceptingCannotEnableAdultVisibility() {
        val dialog = openWarning()
        PluginManager.setEnabled(context, false)
        click(dialog, AlertDialog.BUTTON_POSITIVE)

        assertFalse(preferences.getBoolean(showKey, false))
        assertFalse(PluginNsfwPreferences.isVisible(context))
        assertFalse(switch.isChecked)
        assertFalse(switch.isVisible)
    }

    @Test
    fun changingProfileBeforeAcceptingDoesNotTransferAnUnacceptedConfirmation() {
        val dialog = openWarning()
        val other = requireNotNull(ProfileManager.createProfile(context, "Other adult")).id
        assertTrue(ProfileManager.setActiveProfile(context, other))
        click(dialog, AlertDialog.BUTTON_POSITIVE)

        assertHidden()
    }

    @Test
    fun warningSurvivesRecreationWithoutAcceptingAndOnlyTheRestoredDialogCanConfirm() {
        val original = openWarning()
        controller.recreate()
        drain()
        val restored = requireNotNull(consentFragment()).requireDialog() as AlertDialog
        assertNotSame(original, restored)
        assertTrue(restored.isShowing)
        assertHidden()

        click(original, AlertDialog.BUTTON_POSITIVE)
        assertHidden()
        click(restored, AlertDialog.BUTTON_POSITIVE)
        assertTrue(switch.isChecked)
        assertEquals(setOf(GENERAL_TITLE, ADULT_TITLE), availableTitles().toSet())
    }

    private fun assertHidden() {
        assertFalse(preferences.getBoolean(showKey, false))
        assertFalse(PluginNsfwPreferences.isVisible(context))
        assertFalse(switch.isChecked)
        assertEquals(listOf(GENERAL_TITLE), availableTitles())
    }

    private fun openWarning(): AlertDialog {
        assertFalse(switch.onPreferenceChangeListener!!.onPreferenceChange(switch, true))
        shadowOf(Looper.getMainLooper()).idle()
        return (requireNotNull(consentFragment()).requireDialog() as AlertDialog).also { assertTrue(it.isShowing) }
    }

    private fun consentFragment() = screen.childFragmentManager.findFragmentByTag(PluginNsfwConsentDialog.TAG) as? PluginNsfwConsentDialog

    private fun availableTitles(): List<String> {
        val group = (0 until screen.preferenceScreen.preferenceCount)
            .map { screen.preferenceScreen.getPreference(it) }
            .filterIsInstance<PreferenceGroup>()
            .single { it.title.toString() == context.getString(R.string.plugins_available) }
        return (0 until group.preferenceCount).map { group.getPreference(it).title.toString() }
    }

    private fun enableKidsMode(profileId: String) {
        assertTrue(KidsMode.setPin(context, "1234"))
        KidsMode.grantParentAccess()
        assertTrue(KidsMode.setEnabled(context, profileId, true))
    }

    private fun click(dialog: AlertDialog, button: Int) {
        dialog.getButton(button).performClick()
        drain()
    }

    private fun drain() {
        io.triggerActions()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun catalog(): String = JsonWriter.string(
        JsonObject().apply {
            put("formatVersion", 1)
            put("name", "Visibility fixture catalog")
            put(
                "plugins",
                JsonArray(
                    listOf(false, true).map { adult ->
                        JsonObject().apply {
                            put("pluginId", if (adult) "org.example.visibility.adult" else "org.example.visibility.general")
                            put("name", if (adult) "Adult fixture" else "General fixture")
                            put("author", "Fixture publisher")
                            put("versionCode", 1)
                            put("versionName", "1.0")
                            put("apiVersion", "1.0")
                            put("package", "https://example.org/visibility/${if (adult) "adult" else "general"}.ppp")
                            put("sha256", "0".repeat(64))
                            put("signature", Base64.getEncoder().encodeToString(ByteArray(64)))
                            put("publicKey", Base64.getEncoder().encodeToString(ByteArray(32)))
                            put("nsfw", adult)
                        }
                    }
                )
            )
        }
    )

    @Suppress("UNCHECKED_CAST")
    private fun restorePreferences(preferences: SharedPreferences, values: Map<String, *>) {
        preferences.edit().apply {
            clear()
            values.forEach { (key, value) ->
                when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is Set<*> -> putStringSet(key, value as Set<String>)
                }
            }
        }.commit()
    }

    class TestActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.LightTheme)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = R.id.settings_fragment_holder })
        }
    }

    private companion object {
        const val SCREEN = "plugins"
        const val GENERAL_TITLE = "General fixture 1.0"
        const val ADULT_TITLE = "Adult fixture 1.0"
    }
}
