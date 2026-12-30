// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.views

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.ContextThemeWrapper
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class SearchQueryEditTextTest {
    private fun editor(block: SearchQueryEditText.(InputConnection) -> Unit) {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.LightTheme)
        val input = SearchQueryEditText(context, null)
        input.requestFocus()
        input.block(requireNotNull(input.onCreateInputConnection(EditorInfo())))
    }

    @Test
    fun movingCaretInEitherDirectionCommitsAtTheNewPosition() = editor { ime ->
        for ((from, to) in listOf(0 to 10, 8 to 1)) {
            val query = "abc 🎵 عربي"
            setText(query)
            setSelection(from + 3)
            ime.setComposingRegion(from, from + 3)
            assertEquals(from, BaseInputConnection.getComposingSpanStart(requireNotNull(text)))
            setSelection(to)
            assertEquals(-1, BaseInputConnection.getComposingSpanStart(requireNotNull(text)))
            ime.commitText("x", 1)
            assertEquals(query.substring(0, to) + "x" + query.substring(to), text.toString())
        }
    }

    @Test
    fun composingUpdatesReplaceTheWordAndKeepTheRestOfTheQuery() = editor { ime ->
        setText("search ")
        setSelection(length())
        ime.setComposingText("ka", 1)
        ime.setComposingText("かな", 1)
        assertEquals(7, BaseInputConnection.getComposingSpanStart(requireNotNull(text)))
        ime.commitText("仮名", 1)
        assertEquals("search 仮名", text.toString())
    }

    @Test
    fun richPasteReplacesOnlyTheSelectionAsPlainText() = editor {
        setText("old query")
        setSelection(0, 3)
        val styled = SpannableString("new")
        styled.setSpan(StyleSpan(Typeface.BOLD), 0, 3, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        requireNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(ClipData.newPlainText("query", styled))
        assertTrue(onTextContextMenuItem(android.R.id.paste))
        assertEquals("new query", text.toString())
        assertTrue(requireNotNull(text).getSpans(0, length(), StyleSpan::class.java).isEmpty())
    }
}
