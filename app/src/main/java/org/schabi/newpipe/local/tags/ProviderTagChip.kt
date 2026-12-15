/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.StyleSpan
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry

private data class ProviderTagChipState(val entry: TagCatalogEntry, val selected: Boolean, val favorite: Boolean)

private fun Chip.updateProviderSelection(entry: TagCatalogEntry, selected: Boolean) {
    // Keep selection emphasis on the label itself: Material may reapply its themed typeface.
    text = if (selected) {
        SpannableString(entry.label).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    } else {
        entry.label
    }
    isChecked = selected
}

internal fun providerTagChip(
    context: Context,
    entry: TagCatalogEntry,
    selected: Boolean,
    favorite: Boolean,
    onSelect: () -> Unit,
    onRemoveFavorite: () -> Unit
): Chip = Chip(context).apply {
    isCheckable = true
    isChipIconVisible = false
    isCloseIconVisible = false
    setCheckedIconResource(R.drawable.ic_material_switch_check)
    isCheckedIconVisible = true
    chipIconSize = 18f * resources.displayMetrics.density
    updateProviderSelection(entry, selected)
    tag = ProviderTagChipState(entry, selected, favorite)
    ellipsize = TextUtils.TruncateAt.END
    maxWidth = (resources.displayMetrics.widthPixels - 32 * resources.displayMetrics.density).toInt().coerceAtLeast(1)
    if (favorite) {
        val background = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer)
        val foreground = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer)
        chipBackgroundColor = ColorStateList.valueOf(background)
        setTextColor(foreground)
        setCloseIconResource(R.drawable.ic_tag_favorite_star)
        closeIconTint = ColorStateList.valueOf(foreground)
        isCloseIconVisible = true
        closeIconContentDescription = context.getString(R.string.tags_provider_remove_favorite)
        setOnCloseIconClickListener { onRemoveFavorite() }
    }
    checkedIconTint = ColorStateList.valueOf(currentTextColor)
    setOnClickListener { onSelect() }
}

/** The caller clears each group on provider/profile retirement. Reuse an unchanged page's views
 * across selection and loading-state changes, including rolling back a rejected chip click. */
internal fun renderProviderTagChips(
    group: ChipGroup,
    entries: List<TagCatalogEntry>,
    favorite: Boolean,
    enabled: Boolean,
    isSelected: (String) -> Boolean,
    onSelect: (TagCatalogEntry) -> Unit,
    onRemoveFavorite: (TagCatalogEntry) -> Unit
) {
    val samePage = group.childCount == entries.size && entries.indices.all { index ->
        val state = (group.getChildAt(index) as? Chip)?.tag as? ProviderTagChipState
        state != null && state.entry == entries[index] && state.favorite == favorite
    }
    if (!samePage) {
        group.removeAllViews()
        entries.forEach { entry ->
            group.addView(
                providerTagChip(group.context, entry, isSelected(entry.id), favorite, { onSelect(entry) }, { onRemoveFavorite(entry) })
                    .apply { isEnabled = enabled }
            )
        }
        return
    }
    entries.forEachIndexed { index, entry ->
        val chip = group.getChildAt(index) as Chip
        val state = chip.tag as ProviderTagChipState
        val selected = isSelected(entry.id)
        if (state.selected != selected) {
            chip.updateProviderSelection(entry, selected)
            chip.checkedIconTint = ColorStateList.valueOf(chip.currentTextColor)
            chip.tag = state.copy(selected = selected)
        } else if (chip.isChecked != selected) {
            // Chip's automatic toggle may precede a selection-limit rejection.
            chip.isChecked = selected
        }
        if (chip.isEnabled != enabled) chip.isEnabled = enabled
    }
}
