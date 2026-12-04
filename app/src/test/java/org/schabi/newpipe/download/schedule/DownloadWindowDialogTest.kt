package org.schabi.newpipe.download.schedule

import android.annotation.SuppressLint
import android.app.Application
import android.os.Bundle
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import androidx.work.impl.WorkManagerImpl
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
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
import org.schabi.newpipe.settings.BasePreferenceFragment
import org.schabi.newpipe.settings.MaterialPickerTestActivity
import org.schabi.newpipe.settings.assertMaterialPickerSurface
import org.schabi.newpipe.settings.pickerViews
import org.schabi.newpipe.settings.settlePickers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "en-rUS-w400dp-h800dp")
@SuppressLint("RestrictedApi")
class DownloadWindowDialogTest {
    private lateinit var host: ActivityController<MaterialPickerTestActivity>
    private lateinit var work: WorkManagerImpl
    private var previousWork: WorkManagerImpl? = null
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val activity get() = host.get()
    private val outer get() = activity.supportFragmentManager.findFragmentByTag(DownloadWindowDialog.TAG) as DownloadWindowDialog
    private val alert get() = outer.requireDialog() as AlertDialog

    @Before
    fun setup() {
        prefs.edit().clear().putInt(DownloadWindow.START, 60).putInt(DownloadWindow.END, 360).commit()
        previousWork = WorkManagerImpl.getInstance()
        work = Mockito.mock(WorkManagerImpl::class.java)
        WorkManagerImpl.setDelegate(work)
        host = Robolectric.buildActivity(MaterialPickerTestActivity::class.java).setup().visible()
        activity.supportFragmentManager.beginTransaction().add(android.R.id.content, WindowPreferences(), "preferences").commitNow()
        val owner = activity.supportFragmentManager.findFragmentByTag("preferences") as WindowPreferences
        owner.onDisplayPreferenceDialog(owner.findPreference<Preference>("window")!!)
        settlePickers(activity)
    }

    @After
    fun teardown() {
        host.pause().stop().destroy()
        WorkManagerImpl.setDelegate(previousWork)
        prefs.edit().clear().commit()
    }

    @Test
    fun scheduleControlsShareAScrollableContainer() {
        val scroll = pickerViews(alert.window!!.decorView).filterIsInstance<ScrollView>()
            .first { pickerViews(it).filterIsInstance<MaterialCheckBox>().count() == 3 }
        assertTrue(pickerViews(scroll).filterIsInstance<MaterialButton>().count() >= 2)
    }

    @Test
    fun confirmedChildTimeRemainsADraftAndOuterCancelDiscardsItAfterRecreation() {
        openStartPicker().apply {
            hour = 23
            minute = 45
        }
        host.recreate()
        settlePickers(activity)
        val restored = picker()
        assertEquals(23, restored.hour)
        assertEquals(45, restored.minute)
        assertMaterialPickerSurface(restored.requireDialog())
        restored.requireView().findViewById<android.view.View>(com.google.android.material.R.id.material_timepicker_ok_button).performClick()
        settlePickers(activity)
        assertEquals(60, prefs.getInt(DownloadWindow.START, -1))
        assertTrue(buttonText().contains(context.getString(R.string.download_window_start, "23:45")))
        alert.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        settlePickers(activity)
        assertEquals(60, prefs.getInt(DownloadWindow.START, -1))
        Mockito.verifyNoInteractions(work)
    }

    @Test
    fun outerConfirmationPersistsTheRestoredDraftOnceAndSchedulesTheWindow() {
        pickerViews(alert.window!!.decorView).filterIsInstance<MaterialCheckBox>()
            .single { it.text == context.getString(R.string.download_window_enable) }.isChecked = true
        val selected = openStartPicker().apply {
            hour = 22
            minute = 30
        }
        selected.requireView().findViewById<android.view.View>(com.google.android.material.R.id.material_timepicker_ok_button).performClick()
        settlePickers(activity)
        host.recreate()
        settlePickers(activity)
        assertFalse(prefs.getBoolean(DownloadWindow.ENABLED, false))
        alert.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settlePickers(activity)
        assertTrue(prefs.getBoolean(DownloadWindow.ENABLED, false))
        assertEquals(22 * 60 + 30, prefs.getInt(DownloadWindow.START, -1))
        assertEquals(360, prefs.getInt(DownloadWindow.END, -1))
        assertEquals(1, Mockito.mockingDetails(work).invocations.count { it.method.name == "enqueueUniquePeriodicWork" })
    }

    @Test
    fun cancelingTheChildPickerKeepsThePreviousTimeWhenTheOuterDialogIsConfirmed() {
        val selected = openStartPicker().apply {
            hour = 18
            minute = 15
        }
        selected.requireView().findViewById<android.view.View>(com.google.android.material.R.id.material_timepicker_cancel_button).performClick()
        settlePickers(activity)
        alert.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settlePickers(activity)
        assertEquals(60, prefs.getInt(DownloadWindow.START, -1))
        assertEquals(360, prefs.getInt(DownloadWindow.END, -1))
    }

    private fun openStartPicker(): MaterialTimePicker {
        pickerViews(alert.window!!.decorView).filterIsInstance<MaterialButton>()
            .single { it.text == context.getString(R.string.download_window_start, "01:00") }.performClick()
        settlePickers(activity)
        return picker()
    }

    private fun picker() = outer.childFragmentManager.findFragmentByTag(DownloadWindowDialog.START_PICKER_TAG) as MaterialTimePicker
    private fun buttonText() = pickerViews(alert.window!!.decorView).filterIsInstance<MaterialButton>().map { it.text.toString() }.toList()

    class WindowPreferences : BasePreferenceFragment() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
                title = "Downloads"
                addPreference(DownloadWindowPreference(context).apply { key = "window" })
            }
        }

        override fun onDisplayPreferenceDialog(preference: Preference) = DownloadWindowDialog.show(this, preference as DownloadWindowPreference)
    }
}
