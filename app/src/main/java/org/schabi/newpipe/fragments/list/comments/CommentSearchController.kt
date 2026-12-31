package org.schabi.newpipe.fragments.list.comments

import android.view.View
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.textfield.TextInputLayout
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.local.search.ContextualSearchHelper

/** Keeps extractor pages intact so clearing a query restores every loaded comment. */
class CommentSearchController {
    enum class Order(val label: Int) {
        PROVIDER(R.string.comment_order_original),
        OLDEST(R.string.comment_order_oldest),
        LIKES(R.string.comment_order_likes)
    }

    var order = Order.PROVIDER
    private val loaded = mutableListOf<CommentsInfoItem>()
    var query: String = ""
    var expanded: Boolean = false
    var pinnedOnly: Boolean = false
    var creatorOnly: Boolean = false
    private var creatorService = -1
    var creatorUrl: String? = null
        private set

    fun setCreator(service: Int, url: String?) {
        creatorService = service
        creatorUrl = url?.trimEnd('/')?.takeIf { it.isNotBlank() }
        if (creatorUrl == null) creatorOnly = false
    }

    private fun byCreator(item: CommentsInfoItem): Boolean {
        val channel = creatorUrl ?: return false
        if (item.serviceId != creatorService) return false
        // Compare extractor channel URLs, keeping the host and case-sensitive channel ID.
        // Some YouTube comments supply just the ID.
        val author = item.uploaderUrl?.trimEnd('/')
        if (!author.isNullOrBlank()) return author == channel
        val id = item.uploaderId?.takeIf { it.isNotBlank() && '/' !in it } ?: return false
        return channel == "https://www.youtube.com/channel/$id"
    }

    private var root: View? = null

    fun initial(items: List<CommentsInfoItem>) {
        if (loaded.isEmpty()) loaded.addAll(items)
    }

    fun append(items: List<CommentsInfoItem>) {
        loaded.addAll(items)
    }
    fun clearItems() {
        loaded.clear()
    }
    fun snapshot(): List<CommentsInfoItem> = ArrayList(loaded)
    fun restore(items: List<CommentsInfoItem>) {
        loaded.clear()
        loaded.addAll(items)
    }
    fun matches(): List<CommentsInfoItem> = loaded.filter {
        (!pinnedOnly || it.isPinned) && (!creatorOnly || byCreator(it)) &&
            ContextualSearchHelper.matches(query, it.commentTextContent, it.uploaderName)
    }.let { matches ->
        when (order) {
            Order.PROVIDER -> matches
            Order.OLDEST -> matches.sortedBy { it.uploadDate?.offsetDateTime()?.toInstant() ?: java.time.Instant.MAX }
            Order.LIKES -> matches.sortedByDescending { it.likeCount }
        }
    }

    fun bindOrder(view: View, changed: Runnable) {
        val button = view.findViewById<android.widget.TextView>(R.id.comment_order)
        button.setText(order.label)
        button.setOnClickListener {
            val popup = PopupMenu(button.context, button)
            Order.entries.forEach { mode -> popup.menu.add(0, mode.label, 0, mode.label) }
            popup.menu.add(0, R.string.comment_jump_top, 1, R.string.comment_jump_top)
            popup.setOnMenuItemClickListener { item ->
                Order.entries.firstOrNull { it.label == item.itemId }?.let { chosen ->
                    order = chosen
                    button.setText(order.label)
                }
                changed.run()
                true
            }
            popup.show()
        }
    }

    fun bind(view: View, changed: Runnable, loadMore: Runnable) {
        root = view
        val field = view.findViewById<TextInputLayout>(R.id.comments_search_field)
        field.isVisible = expanded
        val input = requireNotNull(field.editText)
        input.setText(query)
        input.doAfterTextChanged {
            query = it?.toString().orEmpty()
            changed.run()
        }
        view.findViewById<View>(R.id.comments_search_toggle).setOnClickListener {
            expanded = !expanded
            field.isVisible = expanded
            if (expanded) input.requestFocus() else input.setText("")
            changed.run()
        }
        view.findViewById<View>(R.id.comments_load_more).setOnClickListener { loadMore.run() }
    }

    fun updatePagination(hasMore: Boolean, loading: Boolean) {
        root?.findViewById<View>(R.id.comments_load_more)?.apply {
            isVisible = (expanded || creatorOnly || pinnedOnly || order != Order.PROVIDER) && hasMore
            isEnabled = !loading
        }
    }

    fun paginationFinished(hasMore: Boolean) {
        val view = root ?: return
        view.post { if (root === view) updatePagination(hasMore, false) }
    }

    fun unbind() {
        root = null
    }
}
