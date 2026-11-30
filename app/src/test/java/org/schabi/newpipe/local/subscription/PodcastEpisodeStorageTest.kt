/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.app.Application
import androidx.preference.PreferenceManager
import java.io.File
import java.util.concurrent.Callable
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.rss.RssEnclosure
import org.schabi.newpipe.extractor.services.rss.RssEpisode
import org.schabi.newpipe.extractor.services.rss.RssEpisodeStorage
import org.schabi.newpipe.extractor.services.rss.RssFeed
import org.schabi.newpipe.extractor.services.rss.RssFeedMetadata
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.export.BackupFileLocator
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.io.FileStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 35], application = Application::class)
class PodcastEpisodeStorageTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val first = ProfileManager.DEFAULT_PROFILE_ID
    private val feed = RssFeed(
        RssFeedMetadata("https://example.org/feed.xml", "A show", "", null, null, null),
        listOf(RssEpisode("guid", "An episode", "", null, null, null, null, -1, listOf(RssEnclosure("https://example.org/audio.mp3", "audio/mpeg"))))
    )

    @Before
    fun setup() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        PodcastEpisodeStorage.initialize(context)
        PodcastEpisodeStorage.files(context).stageRestore {}.use {
            it.apply()
            it.commit()
        }
    }

    @Test
    fun queuedExtractionKeepsItsOriginalProfileAfterSwitchingAndNestedScopesRestoreTheOuterProfile() {
        ProfileManager.getActiveProfileId(context)
        val work = PodcastEpisodeStorage.scopedCall(ServiceList.Podcasts.serviceId, Callable { RssEpisodeStorage.capture().save(feed) })
        val second = requireNotNull(ProfileManager.createProfile(context, "Other")).id
        work.call()
        assertNull(RssEpisodeStorage.capture().load(feed.metadata.url, "guid"))
        PodcastEpisodeStorage.withProfile(first) {
            PodcastEpisodeStorage.withProfile(second) { assertNull(RssEpisodeStorage.capture().load(feed.metadata.url, "guid")) }
            assertEquals("guid", RssEpisodeStorage.capture().load(feed.metadata.url, "guid")?.episode?.id)
        }
        assertNull(RssEpisodeStorage.capture().load(feed.metadata.url, "guid"))
    }

    @Test
    fun profileDeletionRemovesSavedEnclosuresAndLateNetworkCompletionCannotRecreateThem() {
        val profile = requireNotNull(ProfileManager.createProfile(context, "Temporary")).id
        val captured = RssEpisodeStorage.capture()
        captured.save(feed)
        assertTrue(ProfileManager.setActiveProfile(context, first))
        assertTrue(ProfileManager.deleteProfile(context, profile))
        captured.save(feed)
        assertNull(captured.load(feed.metadata.url, "guid"))
        var rows = 0
        PodcastEpisodeStorage.files(context).forEachRow { rows++ }
        assertEquals(0, rows)
    }

    @Test
    fun externalActionsUsePublisherUrlsAndNeverReadAnotherProfilesSavedEnclosure() {
        RssEpisodeStorage.capture().save(feed)
        val channel = RssLinks.channelUrl(feed.metadata.url)
        val episode = RssLinks.episodeUrl(feed.metadata.url, "guid")
        assertEquals(feed.metadata.url, PodcastExternalLinks.resolve(context, channel))
        assertEquals("https://example.org/audio.mp3", PodcastExternalLinks.resolve(context, episode))
        ProfileManager.createProfile(context, "Other")
        assertEquals(feed.metadata.url, PodcastExternalLinks.resolve(context, episode))
        assertEquals("https://youtube.com/watch?v=example", PodcastExternalLinks.resolve(context, "https://youtube.com/watch?v=example"))
        assertEquals("An ordinary note", PodcastExternalLinks.resolve(context, "An ordinary note"))
    }

    @Test
    fun olderBackupWithoutAnEpisodeEntryStagesAnEmptyStoreWithoutTouchingLiveData() {
        RssEpisodeStorage.capture().save(feed)
        val zip = File.createTempFile("podcast-legacy", ".zip", context.cacheDir)
        try {
            ZipOutputStream(zip.outputStream()).use {
                it.putNextEntry(ZipEntry(BackupFileLocator.FILE_NAME_MANIFEST))
                it.write("{}".toByteArray())
                it.closeEntry()
            }
            val file = mock(StoredFileHelper::class.java)
            `when`(file.stream).thenAnswer { FileStream(zip) }
            PodcastEpisodeBackup.stage(context, file).use {
                assertEquals("guid", RssEpisodeStorage.capture().load(feed.metadata.url, "guid")?.episode?.id)
                it.apply()
                it.commit()
            }
            assertNull(RssEpisodeStorage.capture().load(feed.metadata.url, "guid"))
        } finally {
            zip.delete()
        }
    }
}
