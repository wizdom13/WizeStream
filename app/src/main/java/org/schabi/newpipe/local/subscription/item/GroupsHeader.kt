package org.schabi.newpipe.local.subscription.item

import android.view.View
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.isVisible
import com.xwray.groupie.viewbinding.BindableItem
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.SubscriptionGroupsHeaderBinding
import org.schabi.newpipe.local.subscription.SubscriptionGroupLayout

class GroupsHeader(
    private val title: String,
    private val onSortClicked: () -> Unit,
    private val onSearchClicked: () -> Unit,
    private val onToggleListViewModeClicked: () -> Unit,
    private val onToggleCollapsedClicked: () -> Unit,
    var showSortButton: Boolean = true,
    var listViewMode: Boolean = true,
    var collapsed: Boolean = false
) : BindableItem<SubscriptionGroupsHeaderBinding>() {
    var groupLayout: SubscriptionGroupLayout? = null

    companion object {
        const val PAYLOAD_UPDATE_ICONS = 1
    }

    override fun getLayout(): Int = R.layout.subscription_groups_header

    override fun bind(
        viewBinding: SubscriptionGroupsHeaderBinding,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_UPDATE_ICONS)) {
            updateIcons(viewBinding)
            return
        }

        super.bind(viewBinding, position, payloads)
    }

    override fun bind(viewBinding: SubscriptionGroupsHeaderBinding, position: Int) {
        viewBinding.headerTitle.text = title
        viewBinding.headerSort.setOnClickListener { onSortClicked() }
        viewBinding.headerSearch.setOnClickListener { onSearchClicked() }
        viewBinding.headerToggleViewMode.setOnClickListener { onToggleListViewModeClicked() }
        viewBinding.headerToggleCollapse.setOnClickListener { onToggleCollapsedClicked() }
        updateIcons(viewBinding)
    }

    override fun initializeViewBinding(view: View) = SubscriptionGroupsHeaderBinding.bind(view)

    private fun updateIcons(viewBinding: SubscriptionGroupsHeaderBinding) {
        val selectedLayout = groupLayout ?: if (listViewMode) SubscriptionGroupLayout.LIST else SubscriptionGroupLayout.GRID
        viewBinding.headerToggleViewMode.setImageResource(
            if (selectedLayout == SubscriptionGroupLayout.LIST) R.drawable.ic_list else R.drawable.ic_apps
        )
        val context = viewBinding.root.context
        val layoutDescription = context.getString(R.string.subscription_group_layout_description, context.getString(selectedLayout.title))
        viewBinding.headerToggleViewMode.contentDescription = layoutDescription
        TooltipCompat.setTooltipText(viewBinding.headerToggleViewMode, layoutDescription)
        viewBinding.headerSort.isVisible = showSortButton && !collapsed
        viewBinding.headerToggleViewMode.isVisible = !collapsed
        viewBinding.headerToggleCollapse.setImageResource(
            if (collapsed) R.drawable.ic_expand_more else R.drawable.ic_arrow_drop_up
        )
        viewBinding.headerToggleCollapse.contentDescription = viewBinding.root.context.getString(
            if (collapsed) R.string.subscription_groups_expand else R.string.subscription_groups_collapse
        )
    }
}
