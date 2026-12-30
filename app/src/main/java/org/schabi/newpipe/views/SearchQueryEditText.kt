// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.views

import android.content.Context
import android.util.AttributeSet
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager

/** Keep search queries plain without stripping keyboard-owned spans while typing. */
class SearchQueryEditText(context: Context, attrs: AttributeSet?) : NewPipeEditText(context, attrs) {
    private var editingBatch = false

    override fun onTextContextMenuItem(id: Int): Boolean = super.onTextContextMenuItem(if (id == android.R.id.paste) android.R.id.pasteAsPlainText else id)

    override fun onBeginBatchEdit() {
        editingBatch = true
        super.onBeginBatchEdit()
    }

    override fun onEndBatchEdit() {
        super.onEndBatchEdit()
        editingBatch = false
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        // During an IME edit the cursor can move before the new composing spans are installed.
        if (editingBatch || selStart < 0 || selStart != selEnd) return
        val query = text ?: return
        val start = BaseInputConnection.getComposingSpanStart(query)
        val end = BaseInputConnection.getComposingSpanEnd(query)
        if (start >= 0 && selStart !in start..end) {
            // A tap or handle drag left the composing word. The next commit belongs at the caret.
            clearComposingText()
            context.getSystemService(InputMethodManager::class.java)?.updateSelection(this, selStart, selEnd, -1, -1)
        }
    }
}
