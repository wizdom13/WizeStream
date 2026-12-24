package org.schabi.newpipe.local.subscription.item

import com.xwray.groupie.GroupieViewHolder
import com.xwray.groupie.Item
import org.schabi.newpipe.R

class SearchNoResultsPlaceholderItem(private val attention: Boolean = false) : Item<GroupieViewHolder>() {
    override fun getLayout(): Int = if (attention) R.layout.list_feed_attention_empty else R.layout.list_search_no_results

    override fun bind(viewHolder: GroupieViewHolder, position: Int) = Unit

    override fun getSpanSize(spanCount: Int, position: Int): Int = spanCount
}
