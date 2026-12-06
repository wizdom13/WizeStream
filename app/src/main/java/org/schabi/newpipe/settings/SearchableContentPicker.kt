/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.view.View
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale
import java.util.function.Function
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.ListFastScroller

/** One view-owned search snapshot, shared by the channel and playlist selection dialogs. */
class SearchableContentPicker<T : Any>(
    root: View,
    name: Function<T, String?>,
    private val emptyMessage: Int
) : AutoCloseable {
    private val search: EditText = root.findViewById(R.id.content_picker_search)
    private val list: RecyclerView = root.findViewById(R.id.items_list)
    private val progress: ProgressBar = root.findViewById(R.id.progressBar)
    private val empty: TextView = root.findViewById(R.id.empty_state_view)
    private val model = ContentPickerSearch<T> { name.apply(it) }
    private val fastScroller = ListFastScroller.attach(list)
    private var loaded = false
    private var closed = false
    private val watcher = search.doAfterTextChanged {
        if (loaded && !closed) {
            model.filter(it.toString())
            render()
            if (itemCount > 0) list.scrollToPosition(0)
        }
    }

    init {
        search.isEnabled = false
        progress.visibility = View.VISIBLE
        list.visibility = View.GONE
        empty.visibility = View.GONE
    }

    val itemCount: Int get() = model.visible.size

    fun getItemAt(position: Int): T? = model.visible.getOrNull(position)

    fun replace(items: List<T>) {
        if (closed) return
        model.replace(items, search.text.toString())
        loaded = true
        search.isEnabled = true
        progress.visibility = View.GONE
        render()
    }

    private fun render() {
        list.visibility = if (itemCount == 0) View.GONE else View.VISIBLE
        empty.visibility = if (itemCount == 0) View.VISIBLE else View.GONE
        empty.setText(if (model.hasItems) R.string.search_no_results else emptyMessage)
        list.adapter?.notifyDataSetChanged()
    }

    override fun close() {
        if (closed) return
        closed = true
        search.removeTextChangedListener(watcher)
        fastScroller?.close()
        list.adapter = null
        model.replace(emptyList(), "")
    }
}

internal class ContentPickerSearch<T>(private val name: (T) -> String?) {
    private var all = emptyList<T>()
    var visible = emptyList<T>()
        private set

    val hasItems: Boolean get() = all.isNotEmpty()

    fun replace(items: List<T>, query: String) {
        all = items.toList()
        filter(query)
    }

    fun filter(query: String) {
        val normalized = query.trim().lowercase(Locale.ROOT)
        visible = if (normalized.isEmpty()) {
            all
        } else {
            all.filter { name(it).orEmpty().lowercase(Locale.ROOT).contains(normalized) }
        }
    }
}
