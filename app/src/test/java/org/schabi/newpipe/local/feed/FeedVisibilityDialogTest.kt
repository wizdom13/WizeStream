package org.schabi.newpipe.local.feed

import android.app.Application
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.textfield.TextInputEditText
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.MaterialPickerTestActivity
import org.schabi.newpipe.settings.assertMaterialPickerSurface
import org.schabi.newpipe.settings.pickerViews
import org.schabi.newpipe.settings.settlePickers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "en-rUS-w400dp-h800dp")
class FeedVisibilityDialogTest {
    private lateinit var host: ActivityController<MaterialPickerTestActivity>
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val activity get() = host.get()
    private val owner get() = activity.supportFragmentManager.findFragmentByTag("feed") as Owner
    private val outer get() = owner.childFragmentManager.findFragmentByTag(FeedVisibilityDialog.TAG) as FeedVisibilityDialog
    private val alert get() = outer.requireDialog() as AlertDialog
    private val dateKey get() = context.getString(R.string.feed_date_filter_epoch_day_key)
    private val watchedKey get() = context.getString(R.string.feed_show_watched_items_key)
    private val initialDate = LocalDate.of(2025, 12, 31)
    private val chosenDate = LocalDate.of(2026, 3, 8)

    @Before
    fun setup() {
        prefs.edit().clear().putLong(dateKey, initialDate.toEpochDay()).putBoolean(watchedKey, true).commit()
        host = Robolectric.buildActivity(MaterialPickerTestActivity::class.java).setup().visible()
        activity.supportFragmentManager.beginTransaction().add(android.R.id.content, Owner(), "feed").commitNow()
        FeedVisibilityDialog.show(owner, intArrayOf(R.string.feed_show_watched), intArrayOf(R.string.feed_show_watched_items_key), booleanArrayOf(true), initialDate)
        settlePickers(activity)
    }

    @After
    fun teardown() {
        host.pause().stop().destroy()
        prefs.edit().clear().commit()
    }

    @Test
    fun restoredDateAndVisibilityRemainADraftUntilTheOuterDialogIsConfirmed() {
        selectDate()
        host.recreate()
        settlePickers(activity)
        assertEquals(FeedVisibilityDialog.toPickerMillis(chosenDate), picker().selection)
        assertMaterialPickerSurface(picker().requireDialog())
        picker().requireView().findViewById<View>(com.google.android.material.R.id.confirm_button).performClick()
        settlePickers(activity)
        assertTrue(alert.listView.isItemChecked(0))
        alert.listView.performItemClick(null, 0, 0)
        assertFalse(alert.listView.isItemChecked(0))
        host.recreate()
        settlePickers(activity)
        assertFalse(alert.listView.isItemChecked(0))
        assertEquals(initialDate.toEpochDay(), prefs.getLong(dateKey, -1))
        assertTrue(prefs.getBoolean(watchedKey, false))
        alert.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settlePickers(activity)
        assertEquals(chosenDate.toEpochDay(), prefs.getLong(dateKey, -1))
        assertFalse(prefs.getBoolean(watchedKey, true))
        assertEquals(1, owner.confirmations)
    }

    @Test
    fun outerCancelAfterRestoredChildConfirmationDiscardsAllChangesAndDoesNotRefresh() {
        selectDate()
        host.recreate()
        settlePickers(activity)
        picker().requireView().findViewById<View>(com.google.android.material.R.id.confirm_button).performClick()
        settlePickers(activity)
        assertTrue(alert.listView.isItemChecked(0))
        alert.listView.performItemClick(null, 0, 0)
        assertFalse(alert.listView.isItemChecked(0))
        alert.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        settlePickers(activity)
        assertEquals(initialDate.toEpochDay(), prefs.getLong(dateKey, -1))
        assertTrue(prefs.getBoolean(watchedKey, false))
        assertEquals(0, owner.confirmations)
    }

    @Test
    fun cancelingTheDatePickerKeepsThePreviousCutoffOnOuterConfirmation() {
        selectDate()
        picker().requireView().findViewById<View>(com.google.android.material.R.id.cancel_button).performClick()
        settlePickers(activity)
        alert.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settlePickers(activity)
        assertEquals(initialDate.toEpochDay(), prefs.getLong(dateKey, -1))
        assertEquals(1, owner.confirmations)
    }

    @Test
    fun materialDateValuesRemainDateOnlyAcrossOffsetsAndDaylightSavingChanges() {
        val previous = TimeZone.getDefault()
        try {
            for (zone in listOf("America/Los_Angeles", "Pacific/Kiritimati", "Asia/Kathmandu")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                for (date in listOf(LocalDate.of(1969, 12, 31), chosenDate, LocalDate.of(2026, 11, 1))) {
                    val utcMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                    assertEquals(utcMillis, FeedVisibilityDialog.toPickerMillis(date))
                    assertEquals(date, FeedVisibilityDialog.fromPickerMillis(utcMillis))
                }
            }
        } finally {
            TimeZone.setDefault(previous)
        }
    }

    private fun selectDate() {
        pickerViews(alert.listView).filterIsInstance<MaterialButton>().first().performClick()
        settlePickers(activity)
        val selected = picker()
        selected.requireView().findViewById<View>(com.google.android.material.R.id.mtrl_picker_header_toggle).performClick()
        settlePickers(activity)
        pickerViews(selected.requireView()).filterIsInstance<TextInputEditText>().single().setText("03/08/2026")
        settlePickers(activity)
        assertEquals(FeedVisibilityDialog.toPickerMillis(chosenDate), selected.selection)
        assertEquals(initialDate.toEpochDay(), prefs.getLong(dateKey, -1))
    }

    @Suppress("UNCHECKED_CAST")
    private fun picker() = outer.childFragmentManager.findFragmentByTag(FeedVisibilityDialog.DATE_PICKER_TAG) as MaterialDatePicker<Long>

    class Owner : Fragment() {
        var confirmations = 0

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            childFragmentManager.setFragmentResultListener(FeedVisibilityDialog.RESULT_KEY, this) { _, _ -> confirmations++ }
        }

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = FrameLayout(requireContext())
    }
}
