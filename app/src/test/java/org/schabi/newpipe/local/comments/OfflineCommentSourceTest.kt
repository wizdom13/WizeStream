/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.comments

import android.app.Application
import androidx.preference.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.download.ResolvedOfflineMedia
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OfflineCommentSourceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val url = "https://www.youtube.com/watch?v=abcdefghijk"
    private val short = "https://www.youtube.com/shorts/abcdefghijk"
    private val media = ResolvedOfflineMedia("verified", emptyList(), emptyList(), StreamInfo(0, short, short, "Short"), verifiedDownload = true)

    @Before
    fun enableArchive() {
        prefs.edit().putBoolean(context.getString(R.string.comment_archive_enabled_key), true).commit()
    }

    @After
    fun cleanup() {
        CommentArchive.clear(context)
        prefs.edit().clear().commit()
    }

    @Test
    fun verifiedShortReadsViewedCommentsAndRepliesFromTheActiveProfileOnly() {
        val source = requireNotNull(OfflineCommentSource.from(media))
        val profile = ProfileManager.getActiveProfileId(context)
        assertTrue(source.read(context, profile).isEmpty())
        CommentArchive.record(context, 0, url, listOf(comment("first")), null)
        CommentArchive.record(context, 0, url, listOf(comment("reply")), "first")
        assertEquals(listOf("first", "reply"), source.read(context, profile).map { it.id })
        assertTrue(source.read(context, "other").isEmpty())
        CommentArchive.record(context, 0, short, listOf(comment("direct")), null)
        assertEquals(listOf("direct"), source.read(context, profile).map { it.id })
        prefs.edit().putBoolean(IncognitoMode.KEY, true).commit()
        assertTrue(source.read(context, profile).isEmpty())
        prefs.edit().putBoolean(IncognitoMode.KEY, false).putBoolean(context.getString(R.string.comment_archive_enabled_key), false).commit()
        assertTrue(source.read(context, profile).isEmpty())
    }

    @Test
    fun unrelatedFilesAndStaleOrUnverifiedDownloadsCannotSupplyACommentSource() {
        assertNull(OfflineCommentSource.from(media.copy(sourceInfo = null)))
        assertNull(OfflineCommentSource.from(media.copy(identity = "")))
        assertNull(OfflineCommentSource.from(media.copy(verifiedDownload = false)))
        assertNull(OfflineCommentSource.from(media.copy(staleDownload = true)))
    }

    @Test
    fun playerKeepsTheOfflineSourceWithoutPretendingToHaveOnlineMetadata() {
        val item = PlayQueueItem.localMedia("Short", "content://fixture/movie", 30, null, null, null, "video/mp4", 1, true, null)
        val source = requireNotNull(OfflineCommentSource.from(media))
        assertNull(LocalMediaItemTag.of(item).commentSource)
        val tag = LocalMediaItemTag.of(item, media.chapters, source).withExtras("fixture")
        assertSame(source, tag.commentSource)
        assertFalse(tag.maybeStreamInfo.isPresent)
        assertEquals(item.url, tag.streamUrl)
    }

    private fun comment(id: String) = CommentsInfoItem(0, url, id).apply {
        commentId = id
        setCommentText("Saved $id")
        uploaderName = "Fixture"
    }
}
