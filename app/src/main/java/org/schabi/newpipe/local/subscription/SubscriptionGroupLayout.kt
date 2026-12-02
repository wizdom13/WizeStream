package org.schabi.newpipe.local.subscription

import androidx.annotation.StringRes
import org.schabi.newpipe.R

/** The layout of group cards, independent of where subscription actions are displayed. */
enum class SubscriptionGroupLayout(val preferenceValue: String, @StringRes val title: Int) {
    HORIZONTAL("horizontal", R.string.subscription_group_layout_horizontal),
    GRID("grid", R.string.subscription_group_layout_grid),
    LIST("list", R.string.subscription_group_layout_list);

    companion object {
        fun resolve(explicit: SubscriptionGroupLayout?, listViewMode: Boolean, classicMode: Boolean): SubscriptionGroupLayout = explicit ?: when {
            listViewMode -> LIST
            classicMode -> HORIZONTAL
            else -> GRID
        }
    }
}
