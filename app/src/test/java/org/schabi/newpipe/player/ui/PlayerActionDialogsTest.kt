/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.ui

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CheckedTextView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w400dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class PlayerActionDialogsTest {
    private lateinit var host: ActivityController<AppCompatActivity>
    private val activity get() = host.get()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(activity)
    private val hiddenKey get() = PlayerActionVisibility.preferenceKey(activity)
    private val orderKey get() = activity.getString(R.string.portrait_player_actions_key)
    private var oldHidden: Set<String>? = null
    private var oldOrder: String? = null

    @Before
    fun setUp() {
        host = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity.setTheme(R.style.DarkTheme)
        host.setup().visible()
        oldHidden = preferences.getStringSet(hiddenKey, null)?.toSet()
        oldOrder = preferences.getString(orderKey, null)
        PlayerActionVisibility.save(activity, emptySet())
        PortraitPlayerActions.reset(activity)
    }

    @After
    fun tearDown() {
        ShadowDialog.getLatestDialog()?.dismiss()
        preferences.edit().apply {
            oldHidden?.let { putStringSet(hiddenKey, it) } ?: remove(hiddenKey)
            oldOrder?.let { putString(orderKey, it) } ?: remove(orderKey)
        }.commit()
        host.pause().stop().destroy()
    }

    @Test
    fun recycledVisibilityRowsKeepActionIconsAndLocalizedLabelsIndependent() {
        val dialog = PlayerActionVisibilityDialog.show(activity)
        val list = dialog.listView
        var recycled: View? = null
        for ((key, icon) in representativeIcons) {
            val position = PlayerActionVisibility.actions.indexOfFirst { it.key == key }
            val row = list.adapter.getView(position, recycled, list) as CheckedTextView
            if (recycled != null) assertSame(recycled, row)
            assertEquals(activity.getString(PlayerActionVisibility.actions[position].title), row.text.toString())
            assertEquals(icon, shadowOf(requireNotNull(row.compoundDrawablesRelative[0])).createdFromResId)
            assertNotNull(row.checkMarkDrawable)
            recycled = row
        }
    }

    @Test
    fun visibilityRowsKeepDraftChangesUntilSaveAndResetLeavesOrderUntouched() {
        PortraitPlayerActions.save(activity, listOf("listen", "cast_tv", "cast"))
        val order = preferences.getString(orderKey, null)
        var dialog = PlayerActionVisibilityDialog.show(activity)
        toggle(dialog, "listen")
        toggle(dialog, "cast")
        assertTrue(dialog.isShowing)
        assertEquals(emptySet<String>(), PlayerActionVisibility.hidden(activity))
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptySet<String>(), PlayerActionVisibility.hidden(activity))

        dialog = PlayerActionVisibilityDialog.show(activity)
        toggle(dialog, "listen")
        toggle(dialog, "cast_tv")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(setOf("listen", "cast_tv"), PlayerActionVisibility.hidden(activity))
        assertEquals(order, preferences.getString(orderKey, null))

        dialog = PlayerActionVisibilityDialog.show(activity)
        dialog.findViewById<View>(R.id.visible_player_actions_reset)!!.performClick()
        assertEquals(emptySet<String>(), PlayerActionVisibility.hidden(activity))
        assertEquals(order, preferences.getString(orderKey, null))
    }

    @Test
    fun reorderingAndRecyclingBindTheSameActionIdentityInBothEditors() {
        val keys = representativeIcons.keys.toMutableList()
        var preview: List<String> = emptyList()
        val themed = MaterialAlertDialogBuilder(activity).context
        val adapter = PortraitPlayerActionsDialog.ActionAdapter(themed, keys) { preview = it.toList() }
        val parent = RecyclerView(themed).apply { layoutManager = LinearLayoutManager(themed) }
        val holder = adapter.createViewHolder(parent, 0)
        for ((position, entry) in representativeIcons.entries.withIndex()) {
            adapter.onBindViewHolder(holder, position)
            assertEquals(PortraitPlayerActions.label(activity, entry.key), holder.label.text.toString())
            assertEquals(entry.value, shadowOf(holder.icon.drawable).createdFromResId)
            assertEquals(holder.label.text.toString(), holder.itemView.contentDescription)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, holder.icon.importantForAccessibility)
            assertNotNull(holder.handle)
        }
        assertTrue(adapter.move(0, 2))
        assertEquals(listOf("cast_tv", "listen", "cast"), keys)
        assertEquals(keys, preview)
        adapter.onBindViewHolder(holder, 1)
        assertEquals(activity.getString(R.string.enter_listen_mode), holder.label.text.toString())
        assertEquals(R.drawable.ic_waveform, shadowOf(holder.icon.drawable).createdFromResId)
        assertFalse(adapter.move(-1, 0))
        assertFalse(adapter.move(0, keys.size))
    }

    @Test
    fun orderEditorSaveCancelAndResetKeepVisibilityPreferencesAndPreviewLimit() {
        PlayerActionVisibility.save(activity, setOf("listen", "cast_tv"))
        PortraitPlayerActions.save(activity, listOf("cast", "cast_tv", "listen"))
        var dialog = showOrderEditor()
        val list = dialog.findViewById<RecyclerView>(R.id.player_action_order_list)!!
        val adapter = list.adapter as PortraitPlayerActionsDialog.ActionAdapter
        assertTrue(adapter.move(0, 1))
        val preview = descendants(dialog.window!!.decorView).filterIsInstance<HorizontalScrollView>().single()
            .getChildAt(0) as LinearLayout
        assertEquals(8, preview.childCount)
        assertEquals(activity.getString(R.string.cast_to_tv), (preview.getChildAt(0) as TextView).text.toString())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("cast_tv", "cast", "listen"), PortraitPlayerActions.keys(activity).take(3))
        val saved = preferences.getString(orderKey, null)

        dialog = showOrderEditor()
        assertTrue((dialog.findViewById<RecyclerView>(R.id.player_action_order_list)!!.adapter as PortraitPlayerActionsDialog.ActionAdapter).move(0, 1))
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(saved, preferences.getString(orderKey, null))

        dialog = showOrderEditor()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(PortraitPlayerActions.normalize(null), PortraitPlayerActions.keys(activity))
        assertEquals(setOf("listen", "cast_tv"), PlayerActionVisibility.hidden(activity))
    }

    private fun toggle(dialog: AlertDialog, key: String) {
        val list = dialog.listView
        val position = PlayerActionVisibility.actions.indexOfFirst { it.key == key }
        val row = list.adapter.getView(position, null, list)
        assertTrue(list.isItemChecked(position))
        list.performItemClick(row, position, list.adapter.getItemId(position))
        assertFalse(list.isItemChecked(position))
    }

    private fun showOrderEditor(): AlertDialog {
        PortraitPlayerActionsDialog.show(activity)
        return ShadowDialog.getLatestDialog() as AlertDialog
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) view.children.forEach { yieldAll(descendants(it)) }
    }

    private val representativeIcons = linkedMapOf(
        "cast" to R.drawable.ic_devices,
        "cast_tv" to R.drawable.ic_cast,
        "listen" to R.drawable.ic_waveform
    )
}
