/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import android.text.TextUtils
import android.util.SparseIntArray
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import org.schabi.newpipe.R

/** Measure with the themed chip so font scale, the check mark and the star all affect wrapping. */
internal class CollectedTagChips(
    private val context: Context,
    private val item: (Int) -> CollectedTag?,
    private val count: () -> Int,
    private val selected: Set<String>,
    private val favorite: (String) -> Boolean,
    private val toggle: (CollectedTag) -> Unit,
    private val menu: (CollectedTag) -> Unit
) : RecyclerView.Adapter<CollectedTagChips.Holder>() {
    class Holder(val box: FrameLayout, val chip: Chip) : RecyclerView.ViewHolder(box)

    private fun dp(value: Int) = (context.resources.displayMetrics.density * value + 0.5f).toInt()

    private fun chip() = (LayoutInflater.from(context).inflate(R.layout.chip, null) as Chip).apply {
        isCheckable = true
        setCheckedIconResource(R.drawable.ic_material_switch_check)
        isCheckedIconVisible = true
        setCloseIconResource(R.drawable.ic_tag_favorite_star)
        closeIconTint = textColors
        checkedIconTint = textColors
        ellipsize = TextUtils.TruncateAt.END
        ensureAccessibleTouchTarget(dp(48))
    }

    private fun bind(chip: Chip, tag: CollectedTag?) {
        chip.text = tag?.label
        chip.isEnabled = tag != null
        chip.isChecked = tag?.tagKey in selected
        val starred = tag != null && favorite(tag.tagKey)
        chip.isCloseIconVisible = starred
        chip.contentDescription = if (starred) "${tag.label}, ${context.getString(R.string.tags_provider_favorites)}" else null
    }

    private val probe = chip().apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    private val widths = SparseIntArray()
    private val gap = dp(8)
    val grid = GridLayoutManager(context, SPANS).apply {
        spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                val available = width - paddingLeft - paddingRight
                if (available <= 0) return SPANS
                var pixels = widths[position]
                if (pixels == 0) {
                    val tag = item(position) ?: return SPANS
                    bind(probe, tag)
                    probe.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                    pixels = probe.measuredWidth + gap
                    widths.put(position, pixels)
                }
                return ((pixels * SPANS + available - 1) / available).coerceIn(1, SPANS)
            }
        }.apply { isSpanIndexCacheEnabled = true }
    }

    fun reset() {
        widths.clear()
        notifyDataSetChanged()
    }

    override fun getItemCount() = count()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val box = FrameLayout(context).apply { setPaddingRelative(0, 0, gap, dp(4)) }
        val chip = chip()
        box.addView(chip, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return Holder(box, chip)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val tag = item(position)
        bind(holder.chip, tag)
        holder.chip.setOnClickListener {
            if (tag != null) {
                toggle(tag)
                holder.chip.isChecked = tag.tagKey in selected
                val index = holder.bindingAdapterPosition
                if (index != RecyclerView.NO_POSITION) {
                    widths.delete(index)
                    notifyItemChanged(index)
                }
            }
        }
        holder.chip.setOnLongClickListener {
            if (tag != null) menu(tag)
            tag != null
        }
    }

    private companion object {
        const val SPANS = 128
    }
}
