package org.schabi.newpipe.local.feed

import androidx.fragment.app.Fragment
import org.schabi.newpipe.fragments.MainFragment

/** Home supplies its own Search action. Standalone feeds own theirs even when switching groups. */
internal object GroupFeedSearchPolicy {
    fun showLocalSearch(parent: Fragment?): Boolean = parent !is MainFragment
}
