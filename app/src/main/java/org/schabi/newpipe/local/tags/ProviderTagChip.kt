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
import com.google.android.material.color.MaterialColors
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry

internal fun providerTagChip(
    context: Context,
    entry: TagCatalogEntry,
    selected: Boolean,
    favorite: Boolean,
    onSelect: () -> Unit,
    onRemoveFavorite: () -> Unit
): Chip = Chip(context).apply {
    // Keep selection emphasis on the label itself: Material may reapply its themed typeface.
    text = if (selected) {
        SpannableString(entry.label).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    } else {
        entry.label
    }
    isCheckable = true
    isChipIconVisible = false
    isCloseIconVisible = false
    setCheckedIconResource(R.drawable.ic_material_switch_check)
    isCheckedIconVisible = true
    chipIconSize = 18f * resources.displayMetrics.density
    isChecked = selected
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
