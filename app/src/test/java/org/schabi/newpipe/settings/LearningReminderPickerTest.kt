package org.schabi.newpipe.settings

import android.annotation.SuppressLint
import android.app.Application
import android.provider.Settings
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import androidx.work.impl.WorkManagerImpl
import com.google.android.material.timepicker.MaterialTimePicker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.learning.LearningMode
import org.schabi.newpipe.learning.LearningReminders
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "en-rUS-w400dp-h800dp")
@SuppressLint("RestrictedApi")
class LearningReminderPickerTest {
    private lateinit var host: ActivityController<MaterialPickerTestActivity>
    private var previousWork: WorkManagerImpl? = null
    private var previousFormat: String? = null
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val activity get() = host.get()
    private val screen get() = activity.supportFragmentManager.findFragmentByTag("learning") as LearningSettingsFragment

    @Before
    fun setup() {
        prefs.edit().clear().putBoolean(context.getString(R.string.learning_mode_key), true).commit()
        ProfileManager.getActiveProfileId(context)
        previousFormat = Settings.System.getString(context.contentResolver, Settings.System.TIME_12_24)
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        previousWork = WorkManagerImpl.getInstance()
        WorkManagerImpl.setDelegate(Mockito.mock(WorkManagerImpl::class.java))
        LearningReminders.setEnabled(context, PROFILE, true)
        LearningReminders.setMinuteOfDay(context, PROFILE, ORIGINAL_MINUTE)
        host = Robolectric.buildActivity(MaterialPickerTestActivity::class.java).setup().visible()
        activity.supportFragmentManager.beginTransaction().add(android.R.id.content, LearningSettingsFragment(), "learning").commitNow()
        settlePickers(activity)
    }

    @After
    fun teardown() {
        host.pause().stop().destroy()
        WorkManagerImpl.setDelegate(previousWork)
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, previousFormat)
        prefs.edit().clear().commit()
    }

    @Test
    fun restoredConfirmationWritesOnlyTheProfileCapturedWhenThePickerOpened() {
        openPicker().apply {
            hour = 21
            minute = 47
        }
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        LearningReminders.setMinuteOfDay(context, other.id, 6 * 60)
        host.recreate()
        settlePickers(activity)
        val restored = picker()
        assertEquals(21, restored.hour)
        assertEquals(47, restored.minute)
        assertMaterialPickerSurface(restored.requireDialog())
        assertEquals(ORIGINAL_MINUTE, LearningReminders.minuteOfDay(context, PROFILE))
        restored.requireView().findViewById<View>(com.google.android.material.R.id.material_timepicker_ok_button).performClick()
        settlePickers(activity)
        assertEquals(21 * 60 + 47, LearningReminders.minuteOfDay(context, PROFILE))
        assertEquals(6 * 60, LearningReminders.minuteOfDay(context, other.id))
        assertEquals(other.id, ProfileManager.getActiveProfileId(context))
    }

    @Test
    fun reminderPickerUsesTheSystemTimeFormatAndCancellationDoesNotSave() {
        for ((format, periodVisibility) in listOf("24" to View.GONE, "12" to View.VISIBLE)) {
            Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, format)
            val selected = openPicker()
            assertEquals(8, selected.hour)
            assertEquals(10, selected.minute)
            assertEquals(periodVisibility, selected.requireView().findViewById<View>(com.google.android.material.R.id.material_clock_period_toggle).visibility)
            selected.minute = 55
            selected.requireView().findViewById<View>(com.google.android.material.R.id.material_timepicker_cancel_button).performClick()
            settlePickers(activity)
            assertEquals(ORIGINAL_MINUTE, LearningReminders.minuteOfDay(context, PROFILE))
        }
    }

    @Test
    fun noteCollectionSwitchHidesOnlyTheCollectionAndSurvivesRecreation() {
        val key = context.getString(R.string.videos_with_notes_key)
        val toggle = requireNotNull(screen.findPreference<SwitchPreferenceCompat>(key))
        assertTrue(toggle.isEnabled && toggle.isChecked)
        toggle.performClick()
        assertFalse(LearningMode.showsNoteCollection(context, PROFILE))
        assertTrue(LearningMode.areNotesEnabled(context))
        host.recreate()
        settlePickers(activity)
        assertFalse(requireNotNull(screen.findPreference<SwitchPreferenceCompat>(key)).isChecked)
    }

    private fun openPicker(): MaterialTimePicker {
        val preference = screen.findPreference<Preference>(context.getString(R.string.learning_reminder_time_key))!!
        assertTrue(preference.isEnabled)
        assertTrue(preference.onPreferenceClickListener!!.onPreferenceClick(preference))
        settlePickers(activity)
        return picker()
    }

    private fun picker() = screen.childFragmentManager.findFragmentByTag(LearningSettingsFragment.TIME_PICKER_TAG) as MaterialTimePicker

    companion object {
        private const val PROFILE = ProfileManager.DEFAULT_PROFILE_ID
        private const val ORIGINAL_MINUTE = 8 * 60 + 10
    }
}
