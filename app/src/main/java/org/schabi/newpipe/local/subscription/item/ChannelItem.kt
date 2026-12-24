package org.schabi.newpipe.local.subscription.item

import android.content.Context
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.xwray.groupie.GroupieViewHolder
import com.xwray.groupie.Item
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.info_list.holder.ChannelItemCounts
import org.schabi.newpipe.local.subscription.SubscriptionFeedMuteBadge
import org.schabi.newpipe.local.subscription.SubscriptionNameScrolling
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.OnClickGesture
import org.schabi.newpipe.util.image.CoilHelper
import org.schabi.newpipe.util.image.ExtractorImageCompat

class ChannelItem(
    private val infoItem: ChannelInfoItem,
    private val subscriptionId: Long = -1L,
    var itemVersion: ItemVersion = ItemVersion.NORMAL,
    var gesturesListener: OnClickGesture<ChannelInfoItem>? = null,
    private val feedMuted: Boolean? = null,
    private val needsAttention: Boolean = false
) : Item<GroupieViewHolder>() {
    val layoutKey: String get() = "channel:${infoItem.serviceId}:${infoItem.url}"

    override fun getId(): Long = if (subscriptionId == -1L) super.getId() else subscriptionId

    enum class ItemVersion { NORMAL, MINI, GRID }

    override fun getLayout(): Int = when (itemVersion) {
        ItemVersion.NORMAL -> R.layout.list_channel_item
        ItemVersion.MINI -> R.layout.list_channel_mini_item
        ItemVersion.GRID -> R.layout.list_channel_grid_item
    }

    override fun bind(viewHolder: GroupieViewHolder, position: Int) {
        val itemTitleView = viewHolder.root.findViewById<TextView>(R.id.itemTitleView)
        val itemAdditionalDetails = viewHolder.root.findViewById<TextView>(R.id.itemAdditionalDetails)
        val itemChannelDescriptionView = viewHolder.root.findViewById<TextView>(R.id.itemChannelDescriptionView)
        val itemThumbnailView = viewHolder.root.findViewById<ImageView>(R.id.itemThumbnailView)

        itemTitleView.text = infoItem.name
        SubscriptionFeedMuteBadge.bind(itemTitleView, feedMuted)
        SubscriptionNameScrolling.bind(itemTitleView)
        val detailLine = getDetailLine(viewHolder.root.context)
        itemAdditionalDetails.text = detailLine
        itemAdditionalDetails.visibility = if (detailLine == null) View.GONE else View.VISIBLE
        if (itemVersion == ItemVersion.NORMAL) {
            itemChannelDescriptionView.text = infoItem.description
        }

        CoilHelper.loadAvatar(itemThumbnailView, ExtractorImageCompat.thumbnailImages(infoItem))

        SubscriptionFeedMuteBadge.styleCard(viewHolder.root, feedMuted)
        gesturesListener?.run {
            viewHolder.root.setOnClickListener { selected(infoItem) }
            viewHolder.root.setOnLongClickListener {
                held(infoItem)
                true
            }
        }
    }

    override fun unbind(viewHolder: GroupieViewHolder) {
        SubscriptionFeedMuteBadge.bind(viewHolder.root.findViewById(R.id.itemTitleView), null)
        SubscriptionFeedMuteBadge.styleCard(viewHolder.root, null)
        SubscriptionNameScrolling.unbind(viewHolder.root.findViewById(R.id.itemTitleView))
        super.unbind(viewHolder)
    }

    private fun getDetailLine(context: Context): String? {
        if (needsAttention) return context.getString(R.string.feed_attention_title)
        val subscribers = ChannelItemCounts.subscriberCount(context, infoItem.serviceId, infoItem.subscriberCount)
        if (itemVersion == ItemVersion.NORMAL && infoItem.streamCount >= 0) {
            return Localization.concatenateStrings(subscribers, ChannelItemCounts.streamCount(context, infoItem))
        }
        return subscribers
    }

    override fun getSpanSize(spanCount: Int, position: Int): Int {
        return if (itemVersion == ItemVersion.GRID) 1 else spanCount
    }
}
