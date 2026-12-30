/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.CompoundButton
import android.widget.LinearLayout
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import androidx.core.view.children
import androidx.core.view.isVisible
import kotlin.math.roundToInt
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.ListControlsHeaderBinding
import org.schabi.newpipe.databinding.ListStreamFilterChipsBinding

/** Shared presentation and callback wiring; the owning screen controls filter persistence and queries. */
class ListControlsHeader @JvmOverloads constructor(
    private val panel: View,
    private val enabledControl: CompoundButton,
    private val expandControl: View,
    private val chips: ListStreamFilterChipsBinding,
    private val collapseRowsOnly: Boolean = false
) {
    fun interface EnabledListener {
        fun changed(enabled: Boolean)
    }

    fun bind(enabled: Boolean, collapsed: Boolean, available: Boolean, changed: EnabledListener, toggle: Runnable) {
        enabledControl.setOnCheckedChangeListener(null)
        update(enabled, collapsed, available)
        enabledControl.setOnCheckedChangeListener { _, value -> changed.changed(value) }
        expandControl.setOnClickListener { toggle.run() }
    }

    fun update(enabled: Boolean, collapsed: Boolean, available: Boolean) {
        val context = panel.context
        val show = globallyEnabled(context)
        enabledControl.isVisible = show
        expandControl.isVisible = show
        panel.isVisible = available && (show || panel.findViewById<View>(R.id.sortButton)?.isVisible == true)
        chips.root.isVisible = show && available && (!collapsed || collapseRowsOnly)
        if (collapseRowsOnly) {
            chips.streamFilterScroll.isVisible = available && !collapsed
            chips.watchFilterScroll.isVisible = available && !collapsed
        }
        enabledControl.isChecked = enabled
        ViewCompat.setStateDescription(
            enabledControl,
            context.getString(if (enabled) R.string.feed_quick_filters_on else R.string.feed_quick_filters_off)
        )
        val description = context.getString(if (collapsed) R.string.feed_quick_filters_expand else R.string.feed_quick_filters_collapse)
        expandControl.contentDescription = description
        TooltipCompat.setTooltipText(expandControl, description)
        expandControl.rotation = if (collapsed) 0f else 180f
        (chips.streamFilterChipGroup.children + chips.watchFilterChipGroup.children + sequenceOf(chips.filterDownloaded))
            .forEach { it.isEnabled = enabled }
    }

    companion object {
        @JvmStatic
        fun globallyEnabled(context: android.content.Context?): Boolean = context != null &&
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean("show_list_quick_filters", true)

        @JvmStatic
        @JvmOverloads
        fun of(binding: ListControlsHeaderBinding, collapseRowsOnly: Boolean = false) = ListControlsHeader(
            binding.historyQuickFiltersPanel,
            binding.historyQuickFiltersEnabled,
            binding.historyQuickFiltersExpand,
            binding.streamFilterChips,
            collapseRowsOnly
        ).also {
            org.schabi.newpipe.themes.LiquidUiBindings.surface(binding.root, 16f)
            org.schabi.newpipe.themes.LiquidMotion.bindPress(binding.historyQuickFiltersExpand)
            org.schabi.newpipe.themes.LiquidMotion.bindPress(binding.sortButton)
        }

        /** Share a single header row on Feed and History. */
        @JvmStatic
        fun placeFeedSortBesideFilters(binding: ListControlsHeaderBinding) {
            if (binding.sortButton.parent === binding.historyQuickFiltersPanel) return
            binding.streamFilterChips.root.compact = true
            val iconSize = (20f * binding.root.resources.displayMetrics.density).roundToInt()
            binding.sortButtonIcon.layoutParams.apply {
                width = iconSize
                height = iconSize
            }
            binding.historyQuickFiltersExpand.apply {
                val padding = (14f * resources.displayMetrics.density).roundToInt()
                setPadding(padding, padding, padding, padding)
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            }
            binding.listControlsActions.removeView(binding.sortButton)
            binding.historyQuickFiltersPanel.addView(
                binding.sortButton,
                0,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f)
            )
            binding.sortButton.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            binding.sortButton.setPaddingRelative(0, 0, 0, 0)
            binding.sortButtonText.maxLines = 1
            binding.historyQuickFiltersEnabled.apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setSingleLine(false)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                switchPadding = (8f * resources.displayMetrics.density).roundToInt()
            }
            updateActions(binding)
        }

        fun placeHistoryActions(binding: ListControlsHeaderBinding) {
            placeFeedSortBesideFilters(binding)
            val date = binding.historyDateJumpButton
            if (date.parent === binding.historyQuickFiltersPanel) return
            binding.listControlsActions.removeView(date)
            val target = (48f * date.resources.displayMetrics.density).roundToInt()
            date.contentDescription = date.text
            TooltipCompat.setTooltipText(date, date.text)
            date.text = null
            date.iconPadding = 0
            date.setPadding(0, 0, 0, 0)
            date.iconGravity = com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START
            binding.historyQuickFiltersPanel.addView(date, 1, LinearLayout.LayoutParams(target, target))
            updateActions(binding)
        }

        @JvmStatic
        fun setSortVisible(binding: ListControlsHeaderBinding, visible: Boolean) {
            org.schabi.newpipe.themes.LiquidUiBindings.surface(binding.root, 16f)
            binding.sortButton.isVisible = visible
            updateActions(binding)
        }

        @JvmStatic
        fun setDateJumpVisible(binding: ListControlsHeaderBinding, visible: Boolean) {
            binding.historyDateJumpButton.isVisible = visible
            updateActions(binding)
        }

        @JvmStatic
        fun setSortLabel(binding: ListControlsHeaderBinding, label: CharSequence, description: CharSequence) {
            binding.sortButtonText.text = label
            binding.sortButton.contentDescription = description
        }

        private fun updateActions(binding: ListControlsHeaderBinding) {
            val sort = binding.sortButton.parent === binding.listControlsActions && binding.sortButton.isVisible
            val date = binding.historyDateJumpButton.parent === binding.listControlsActions && binding.historyDateJumpButton.isVisible
            if (binding.sortButton.parent === binding.historyQuickFiltersPanel) {
                binding.historyQuickFiltersPanel.isVisible = binding.historyQuickFiltersEnabled.isVisible ||
                    binding.sortButton.isVisible || binding.historyDateJumpButton.isVisible
            }
            binding.listControlsActions.isVisible = sort || date
            binding.listControlsActionSpacer.isVisible = sort && !date
        }

        @JvmStatic
        fun effectiveSelection(saved: String, enabled: Boolean): String = if (enabled) saved else ""
    }
}
