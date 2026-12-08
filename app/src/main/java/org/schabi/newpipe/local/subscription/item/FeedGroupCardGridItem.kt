package org.schabi.newpipe.local.subscription.item

import android.view.View
import com.xwray.groupie.viewbinding.BindableItem
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.databinding.FeedGroupCardGridItemBinding
import org.schabi.newpipe.local.subscription.FeedGroupIcon
import org.schabi.newpipe.views.AccentColorPicker

data class FeedGroupCardGridItem @JvmOverloads constructor(
    val groupId: Long = FeedGroupEntity.GROUP_ALL_ID,
    val name: String,
    val icon: FeedGroupIcon,
    val color: Int? = null
) : BindableItem<FeedGroupCardGridItemBinding>() {
    @JvmOverloads
    constructor(feedGroupEntity: FeedGroupEntity, color: Int? = null) : this(feedGroupEntity.uid, feedGroupEntity.name, feedGroupEntity.icon, color)

    override fun getId(): Long {
        return when (groupId) {
            FeedGroupEntity.GROUP_ALL_ID, FeedGroupEntity.GROUP_UNGROUPED_ID -> super.getId()
            else -> groupId
        }
    }

    override fun getLayout(): Int = R.layout.feed_group_card_grid_item

    override fun bind(viewBinding: FeedGroupCardGridItemBinding, position: Int) {
        viewBinding.title.text = name
        viewBinding.icon.setImageResource(icon.getDrawableRes())
        AccentColorPicker.bindGroupColors(viewBinding.icon, viewBinding.title, color)
    }

    override fun initializeViewBinding(view: View) = FeedGroupCardGridItemBinding.bind(view)
}
