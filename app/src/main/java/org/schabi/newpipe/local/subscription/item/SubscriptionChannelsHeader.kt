package org.schabi.newpipe.local.subscription.item

import android.content.res.ColorStateList
import android.view.View
import androidx.appcompat.widget.TooltipCompat
import androidx.core.os.ConfigurationCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.google.android.material.color.MaterialColors
import com.xwray.groupie.viewbinding.BindableItem
import java.text.NumberFormat
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.SubscriptionChannelsHeaderBinding

/** The channel section and its inline editor share the same labeled, keyboard-accessible actions. */
class SubscriptionChannelsHeader @JvmOverloads constructor(
    private val onEditClicked: () -> Unit,
    private val onSearchClicked: () -> Unit,
    private val onToggleCollapsedClicked: () -> Unit,
    private val onFilterClicked: () -> Unit = {}
) : BindableItem<SubscriptionChannelsHeaderBinding>() {
    var onAttention: (() -> Unit)? = null
    var onRetryAll: (() -> Unit)? = null
    var attentionOnly = false
    var retrying = false
    var count = 0
    var collapsed = false
    var serviceFilterName: String? = null

    override fun getLayout() = R.layout.subscription_channels_header

    override fun initializeViewBinding(view: View) = SubscriptionChannelsHeaderBinding.bind(view)

    override fun bind(viewBinding: SubscriptionChannelsHeaderBinding, position: Int) = bindControls(viewBinding)

    fun bindControls(binding: SubscriptionChannelsHeaderBinding, editing: Boolean = false) {
        val context = binding.root.context
        val locale = ConfigurationCompat.getLocales(context.resources.configuration)[0]
            ?: java.util.Locale.getDefault()
        binding.channelsHeaderCount.text = NumberFormat.getIntegerInstance(locale).format(count)
        binding.channelsHeaderCount.contentDescription = context.resources.getQuantityString(
            R.plurals.subscription_total_count,
            count,
            count
        )
        ViewCompat.setAccessibilityHeading(binding.channelsHeaderTitle, true)
        binding.channelsHeaderEdit.setImageResource(if (editing) R.drawable.ic_done else R.drawable.ic_edit)
        binding.channelsHeaderEdit.contentDescription = context.getString(
            if (editing) R.string.playlist_edit_done else R.string.subscription_channels_edit
        )
        val reviewing = attentionOnly && !editing
        binding.channelsHeaderTitle.setText(if (reviewing) R.string.feed_attention_title else R.string.tab_subscriptions)
        binding.channelsHeaderAttention.apply {
            isVisible = !editing && onAttention != null
            isSelected = reviewing
            setImageResource(if (reviewing) R.drawable.ic_close else R.drawable.ic_feed_attention)
            contentDescription = context.getString(if (reviewing) R.string.feed_attention_show_all else R.string.feed_attention_title)
            TooltipCompat.setTooltipText(this, contentDescription)
            setOnClickListener { onAttention?.invoke() }
        }
        binding.channelsHeaderEdit.apply {
            if (reviewing) {
                setImageResource(R.drawable.ic_refresh)
                contentDescription = context.getString(if (retrying) R.string.feed_attention_retrying else R.string.feed_attention_retry_all)
            }
            isEnabled = !reviewing || (!retrying && count > 0)
            TooltipCompat.setTooltipText(this, contentDescription)
            setOnClickListener { if (reviewing) onRetryAll?.invoke() else onEditClicked() }
        }
        binding.channelsHeaderSearch.setOnClickListener { onSearchClicked() }
        val filterDescription = serviceFilterName?.let {
            context.getString(R.string.subscription_service_filter_active, it)
        } ?: context.getString(R.string.subscription_service_filter)
        binding.channelsHeaderFilter.apply {
            isSelected = serviceFilterName != null
            contentDescription = filterDescription
            TooltipCompat.setTooltipText(this, filterDescription)
            imageTintList = ColorStateList.valueOf(
                MaterialColors.getColor(
                    this,
                    if (isSelected) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurfaceVariant
                )
            )
            setOnClickListener { onFilterClicked() }
        }
        binding.channelsHeaderCollapse.isVisible = !editing
        binding.channelsHeaderCollapse.setImageResource(if (collapsed) R.drawable.ic_expand_more else R.drawable.ic_arrow_drop_up)
        binding.channelsHeaderCollapse.contentDescription = context.getString(
            if (collapsed) R.string.subscription_channels_expand else R.string.subscription_channels_collapse
        )
        binding.channelsHeaderCollapse.setOnClickListener { onToggleCollapsedClicked() }
    }
}
