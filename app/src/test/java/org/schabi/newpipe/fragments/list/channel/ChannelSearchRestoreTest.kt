package org.schabi.newpipe.fragments.list.channel

import android.app.Application
import android.view.MenuItem
import android.view.ViewGroup
import androidx.appcompat.widget.SearchView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ChannelSearchRestoreTest {
    @Test
    fun restoresQueryWithoutFocusAndDoesNotReexpand() {
        val context = RuntimeEnvironment.getApplication()
        context.setTheme(R.style.DarkTheme)
        val field = SearchView(context)
        val policy = field.descendantFocusability
        val item = mock(MenuItem::class.java)
        `when`(item.actionView).thenReturn(field)
        val restore = ChannelSearchRestore(true, "music")
        `when`(item.expandActionView()).thenAnswer {
            assertTrue(restore.isRestoring)
            assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, field.descendantFocusability)
            field.onActionViewExpanded()
            true
        }
        ChannelSearchRestore(false, "").applyTo(item)
        restore.applyTo(item)
        `when`(item.isActionViewExpanded).thenReturn(true)
        restore.applyTo(item)
        verify(item, times(1)).expandActionView()
        assertFalse(restore.isRestoring)
        assertFalse(field.hasFocus())
        assertEquals(policy, field.descendantFocusability)
        assertEquals("music", field.query.toString())
    }
}
