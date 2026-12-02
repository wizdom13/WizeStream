package org.schabi.newpipe.local.subscription.item

import android.content.Context
import android.os.Parcelable
import android.view.LayoutInflater
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.xwray.groupie.GroupAdapter
import com.xwray.groupie.viewbinding.BindableItem
import com.xwray.groupie.viewbinding.GroupieViewHolder
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FeedGroupCardGridItemBinding
import org.schabi.newpipe.databinding.FeedItemCarouselBinding
import org.schabi.newpipe.local.subscription.SubscriptionGridColumns
import org.schabi.newpipe.local.subscription.SubscriptionGridSpanPolicy
import org.schabi.newpipe.local.subscription.SubscriptionGroupLayout
import org.schabi.newpipe.util.DeviceUtils
import org.schabi.newpipe.util.ThemeHelper.getGridSpanCount

class FeedGroupCarouselItem(
    private val carouselAdapter: GroupAdapter<GroupieViewHolder<FeedItemCarouselBinding>>,
    var listViewMode: Boolean,
    var classicMode: Boolean = true
) : BindableItem<FeedItemCarouselBinding>() {
    companion object {
        const val PAYLOAD_UPDATE_LIST_VIEW_MODE = 2
        const val PAYLOAD_UPDATE_GRID_COLUMNS = 3
        const val PAYLOAD_UPDATE_ACTIONS_STYLE = 4
    }

    private var carouselLayoutManager: LinearLayoutManager? = null
    private var listState: Parcelable? = null
    var groupLayout: SubscriptionGroupLayout? = null
    val effectiveLayout: SubscriptionGroupLayout
        get() = SubscriptionGroupLayout.resolve(groupLayout, listViewMode, classicMode)

    override fun getLayout() = R.layout.feed_item_carousel

    fun onSaveInstanceState(): Parcelable? {
        // Saving a snapshot must not queue it for a later rebind of the still-visible list.
        return carouselLayoutManager?.onSaveInstanceState() ?: listState
    }

    fun onRestoreInstanceState(state: Parcelable?) {
        carouselLayoutManager?.onRestoreInstanceState(state)
        listState = state
    }

    override fun initializeViewBinding(view: View): FeedItemCarouselBinding {
        val viewBinding = FeedItemCarouselBinding.bind(view)
        updateViewMode(viewBinding)
        return viewBinding
    }

    override fun bind(
        viewBinding: FeedItemCarouselBinding,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (
            payloads.contains(PAYLOAD_UPDATE_LIST_VIEW_MODE) ||
            payloads.contains(PAYLOAD_UPDATE_GRID_COLUMNS) ||
            payloads.contains(PAYLOAD_UPDATE_ACTIONS_STYLE)
        ) {
            updateViewMode(viewBinding)
            return
        }

        super.bind(viewBinding, position, payloads)
    }

    override fun bind(viewBinding: FeedItemCarouselBinding, position: Int) {
        updateViewMode(viewBinding)
    }

    override fun unbind(viewHolder: GroupieViewHolder<FeedItemCarouselBinding>) {
        super.unbind(viewHolder)
        val boundManager = viewHolder.binding.recyclerView.layoutManager as? LinearLayoutManager
        if (boundManager === carouselLayoutManager) listState = boundManager?.onSaveInstanceState()
    }

    private fun updateViewMode(viewBinding: FeedItemCarouselBinding) {
        val context = viewBinding.root.context
        val selectedLayout = effectiveLayout
        val horizontal = selectedLayout == SubscriptionGroupLayout.HORIZONTAL
        val spanCount = SubscriptionGridSpanPolicy.resolve(
            SubscriptionGridColumns.get(context),
            getGridSpanCount(context, DeviceUtils.dpToPx(112, context))
        )
        val current = carouselLayoutManager
        val sameLayout = when {
            horizontal -> current is HorizontalGroupLayoutManager
            selectedLayout == SubscriptionGroupLayout.LIST -> current != null && current !is GridLayoutManager && current.orientation == LinearLayoutManager.VERTICAL
            else -> current is GridLayoutManager && current.spanCount == spanCount
        }
        if (!sameLayout || viewBinding.recyclerView.layoutManager !== current) {
            val savedState = listState ?: current?.onSaveInstanceState()
            carouselLayoutManager = when {
                horizontal -> HorizontalGroupLayoutManager(context)
                selectedLayout == SubscriptionGroupLayout.LIST -> LinearLayoutManager(context)
                else -> GridLayoutManager(context, spanCount)
            }
            viewBinding.recyclerView.layoutManager = carouselLayoutManager
            listState = savedState
        }
        viewBinding.recyclerView.isHorizontalScrollBarEnabled = horizontal
        if (viewBinding.recyclerView.adapter !== carouselAdapter) {
            viewBinding.recyclerView.adapter = carouselAdapter
        }
        listState?.let {
            carouselLayoutManager?.onRestoreInstanceState(it)
            listState = null
        }
    }

    private class HorizontalGroupLayoutManager(context: Context) : LinearLayoutManager(context, HORIZONTAL, false) {
        private val cardWidth = DeviceUtils.dpToPx(112, context)
        private val cardHeight = FeedGroupCardGridItemBinding.inflate(LayoutInflater.from(context)).run {
            // Reserve the full icon and both title lines, even when the first visible cards
            // have short names. This keeps the row steady while scrolling and scales with text.
            icon.layoutParams.height = DeviceUtils.dpToPx(36, context)
            title.minLines = title.maxLines
            root.measure(
                View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            root.measuredHeight
        }

        override fun measureChildWithMargins(child: View, widthUsed: Int, heightUsed: Int) {
            val params = child.layoutParams
            val originalWidth = params.width
            val originalHeight = params.height
            try {
                params.width = cardWidth
                params.height = cardHeight
                super.measureChildWithMargins(child, widthUsed, heightUsed)
            } finally {
                // Recycled cards must still fill their columns in the vertical grid.
                params.width = originalWidth
                params.height = originalHeight
            }
        }
    }
}
