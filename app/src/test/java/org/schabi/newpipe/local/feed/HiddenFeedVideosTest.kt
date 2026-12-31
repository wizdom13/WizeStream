package org.schabi.newpipe.local.feed

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HiddenFeedVideosTest {
    @Test fun undoPreservesOlderExclusionsAndOtherProfiles() {
        val app = RuntimeEnvironment.getApplication()
        val first = FeedSeenLedger.identity(0, "video")
        val second = FeedSeenLedger.identity(1, "video")
        HiddenFeedVideos.hide(app, "a", setOf(first))
        val added = HiddenFeedVideos.hide(app, "a", setOf(first, second, ""))
        assertEquals(setOf(second), added)
        assertEquals(emptySet<String>(), HiddenFeedVideos.read(app, "b"))
        HiddenFeedVideos.restore(app, "a", added)
        assertEquals(setOf(first), HiddenFeedVideos.read(app, "a"))
    }
}
