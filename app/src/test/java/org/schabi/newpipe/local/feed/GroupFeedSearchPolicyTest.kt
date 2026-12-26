package org.schabi.newpipe.local.feed

import androidx.fragment.app.Fragment
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.schabi.newpipe.fragments.MainFragment

class GroupFeedSearchPolicyTest {
    @Test
    fun standaloneAllAndNamedFeedsOwnSearchRegardlessOfSelection() {
        assertTrue(GroupFeedSearchPolicy.showLocalSearch(null))
        assertTrue(GroupFeedSearchPolicy.showLocalSearch(mock(Fragment::class.java)))
    }

    @Test
    fun homeAlreadyProvidesContextualSearch() {
        assertFalse(GroupFeedSearchPolicy.showLocalSearch(mock(MainFragment::class.java)))
    }
}
