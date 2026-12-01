/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.util.function.IntConsumer
import org.schabi.newpipe.R

/** Reveals an explicit selection before local media makes its synchronous autoplay decision. */
internal object DetailPlaybackSelection {
    @JvmStatic
    fun expand(fragment: Fragment, behavior: BottomSheetBehavior<FrameLayout>?, updateState: IntConsumer): Boolean {
        // A newly committed detail can have a valid view before its window is attached.
        if (!fragment.isAdded || fragment.isRemoving || fragment.view == null || behavior == null) return false
        val activity = fragment.activity ?: return false
        if (activity.isFinishing || activity.isDestroyed) return false
        val manager = fragment.parentFragmentManager
        if (manager.isStateSaved || manager.findFragmentById(R.id.fragment_player_holder) !== fragment) return false

        // setState may wait for layout/animation. Record this explicit reveal first; subsequent
        // sheet callbacks still replace it, including HIDDEN when the user dismisses the player.
        updateState.accept(BottomSheetBehavior.STATE_EXPANDED)
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        return true
    }
}
