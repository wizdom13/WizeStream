package org.schabi.newpipe.local.subscription

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import com.google.android.material.color.MaterialColors
import org.schabi.newpipe.R

/** A compact feed state beside the channel name, independent of audio and notification settings. */
internal object SubscriptionFeedMuteBadge {
    private val grayscale = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })

    fun styleCard(root: View, muted: Boolean?) {
        root.alpha = if (muted == true) 0.72f else 1f
        val avatar = root.findViewById<ImageView>(R.id.itemThumbnailView)
        if (muted == true) avatar.colorFilter = grayscale else avatar.clearColorFilter()
    }

    fun bind(label: TextView, muted: Boolean?) {
        val drawable = if (muted == true) {
            AppCompatResources.getDrawable(label.context, R.drawable.ic_feed_muted)
                ?.mutate()?.apply {
                    DrawableCompat.setTint(this, MaterialColors.getColor(label, com.google.android.material.R.attr.colorOnSurfaceVariant))
                    val size = (18 * label.resources.displayMetrics.density).toInt()
                    setBounds(0, 0, size, size)
                }
        } else {
            null
        }
        label.setCompoundDrawablesRelative(null, null, drawable, null)
        label.compoundDrawablePadding = if (drawable == null) 0 else (6 * label.resources.displayMetrics.density).toInt()
        ViewCompat.setStateDescription(
            label,
            muted?.let { label.context.getString(if (it) R.string.feed_muted_state else R.string.feed_unmuted_state) }
        )
    }
}
