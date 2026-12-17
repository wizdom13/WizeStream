package org.schabi.newpipe.player.ui

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlayerLayoutDraftTest {
    @Test
    fun temporaryEditsDoNotChangeSavedOrActiveLayout() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val initial = PlayerLayoutDraft.read(context)
        val before = prefs.all.toMap()
        val draft = initial.copyForEditing()
        draft.top.reverse()
        draft.hidden.add("speed")
        draft.updateMenu(draft.menuOrder().reversed())
        assertEquals(before, prefs.all)
        assertEquals(initial, PlayerLayoutDraft.read(context))
        assertFalse("speed" in initial.hidden)
        assertEquals(initial.expanded.indexOf("mute"), draft.expanded.indexOf("mute"))
        assertEquals(initial.menuOrder().reversed(), draft.menuOrder())
    }

    @Test
    fun saveRoundTripsExistingAndNewControlsAndResetRestoresDefaults() {
        val context = RuntimeEnvironment.getApplication()
        val draft = PlayerLayoutDraft.defaults()
        draft.top.reverse()
        draft.hidden.addAll(listOf("speed", "captions", "seek"))
        draft.hidden.remove("bottom_mute")
        draft.updateMenu(draft.menuOrder().reversed())
        draft.save(context)
        assertEquals(draft, PlayerLayoutDraft.read(context))
        assertEquals(setOf("captions"), PlayerActionVisibility.hidden(context))
        PlayerLayoutDraft.defaults().save(context)
        assertEquals(PlayerLayoutDraft.defaults(), PlayerLayoutDraft.read(context))
    }

    @Test
    fun incompleteTopOrderKeepsNewControlsAndDropsDuplicates() {
        val order = PlayerLayoutOptions.normalize("speed,obsolete,speed")
        assertEquals("speed", order.first())
        assertEquals(PlayerLayoutOptions.top.size, order.size)
        assertTrue(order.containsAll(PlayerLayoutOptions.top.keys))
    }
}
