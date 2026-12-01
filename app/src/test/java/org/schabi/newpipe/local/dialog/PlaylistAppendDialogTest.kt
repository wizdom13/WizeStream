/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.dialog

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.room.Room
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.core.Maybe
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.schedulers.TestScheduler
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.playlist.PlaylistDuplicatesEntry
import org.schabi.newpipe.database.playlist.model.PlaylistEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.playlist.LocalPlaylistManager
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlaylistAppendDialogTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val clock = TestScheduler()
    private lateinit var database: AppDatabase
    private lateinit var host: ActivityController<Host>
    private lateinit var profileId: String
    private var hostDestroyed = false
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null

    @Before
    fun setUp() {
        RxJavaPlugins.setIoSchedulerHandler { clock }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        profileId = ProfileManager.getActiveProfileId(context)
        host = Robolectric.buildActivity(Host::class.java).setup().visible()
        ShadowToast.reset()
    }

    @After
    fun tearDown() {
        if (!hostDestroyed) destroyHost()
        ProfileManager.setActiveProfile(context, profileId)
        databaseField.set(null, previousDatabase)
        database.close()
        RxJavaPlugins.reset()
        RxAndroidPlugins.reset()
    }

    @Test
    fun acceptedStreamsAndDuplicatesSurviveDialogAndActivityDestructionWithTheirThumbnail() {
        val playlistId = emptyPlaylist(profileId)
        val first = stream("first")
        val second = stream("second")
        val streams = mutableListOf(first, second, first)
        val dialog = show(streams)

        accept(dialog, playlistId, streams)
        assertFalse(dialog.isAdded)
        assertTrue(storedStreams(profileId, playlistId).isEmpty())
        first.title = "Changed after accepting"
        streams.clear()
        destroyHost()
        clock.triggerActions()

        val saved = storedStreams(profileId, playlistId)
        assertEquals(listOf("first", "second", "first"), saved.map { it.streamEntity.title })
        assertEquals(listOf(0, 1, 2), saved.map { it.joinIndex })
        assertEquals(saved.first().streamId, saved.last().streamId)
        assertEquals(saved.first().streamId, database.playlistDAO().getPlaylistDirect(playlistId)!!.thumbnailStreamId)
        assertEquals(context.getString(R.string.playlist_add_stream_success), ShadowToast.getTextOfLatestToast())
        assertEquals(1, ShadowToast.shownToastCount())
    }

    @Test
    fun changingProfilesAfterAcceptanceDoesNotRedirectTheWrite() {
        val originalPlaylist = emptyPlaylist(profileId)
        val other = requireNotNull(ProfileManager.createProfile(context, "Other append owner")).id
        val otherPlaylist = emptyPlaylist(other)
        assertTrue(ProfileManager.setActiveProfile(context, profileId))
        val streams = listOf(stream("original profile stream"))
        val dialog = show(streams)

        accept(dialog, originalPlaylist, streams)
        assertTrue(ProfileManager.setActiveProfile(context, other))
        clock.triggerActions()

        assertEquals(listOf("original profile stream"), storedStreams(profileId, originalPlaylist).map { it.streamEntity.title })
        assertTrue(storedStreams(other, otherPlaylist).isEmpty())
        assertTrue(storedStreams(other, originalPlaylist).isEmpty())
    }

    @Test
    fun deletingThePlaylistBeforeTheQueuedWriteReportsFailureAfterDismissal() {
        val playlistId = emptyPlaylist(profileId)
        val streams = listOf(stream("deleted target"))
        val dialog = show(streams)

        accept(dialog, playlistId, streams)
        database.playlistDAO().deletePlaylistForProfile(profileId, playlistId)
        clock.triggerActions()

        assertFalse(dialog.isAdded)
        assertTrue(storedStreams(profileId, playlistId).isEmpty())
        assertEquals(context.getString(R.string.feed_quick_add_failed), ShadowToast.getTextOfLatestToast())
        assertEquals(1, ShadowToast.shownToastCount())
    }

    @Test
    fun aWriteErrorRemainsVisibleAfterTheDialogIsGone() {
        val playlistId = emptyPlaylist(profileId)
        val streams = listOf(stream("failed write"))
        val dialog = show(streams)
        val manager = mock(LocalPlaylistManager::class.java)
        `when`(manager.appendToPlaylist(eq(playlistId), anyList()))
            .thenReturn(Maybe.error<List<Long>>(IOException("Write failed")).subscribeOn(clock))

        accept(dialog, playlistId, streams, manager)
        destroyHost()
        clock.triggerActions()

        assertEquals(context.getString(R.string.feed_quick_add_failed), ShadowToast.getTextOfLatestToast())
        assertTrue(storedStreams(profileId, playlistId).isEmpty())
    }

    private fun show(streams: List<StreamEntity>): PlaylistAppendDialog = PlaylistAppendDialog.newInstance(streams).also {
        it.showNow(host.get().supportFragmentManager, "append-test")
        assertTrue(it.requireDialog().isShowing)
    }

    private fun accept(
        dialog: PlaylistAppendDialog,
        playlistId: Long,
        streams: List<StreamEntity>,
        manager: LocalPlaylistManager = LocalPlaylistManager(database, profileId)
    ) {
        val playlist = PlaylistDuplicatesEntry(playlistId, null, false, PlaylistEntity.DEFAULT_THUMBNAIL_ID, 0, 0, "Playlist", 0)
        PlaylistAppendDialog::class.java.getDeclaredMethod(
            "onPlaylistSelected",
            LocalPlaylistManager::class.java,
            PlaylistDuplicatesEntry::class.java,
            List::class.java
        ).apply { isAccessible = true }.invoke(dialog, manager, playlist, streams)
        shadowOf(Looper.getMainLooper()).idle()
        host.get().supportFragmentManager.executePendingTransactions()
    }

    private fun emptyPlaylist(owner: String): Long = database.playlistDAO().insert(
        PlaylistEntity(name = "Playlist", isThumbnailPermanent = false, thumbnailStreamId = PlaylistEntity.DEFAULT_THUMBNAIL_ID, displayIndex = 0, profileId = owner)
    )

    private fun storedStreams(owner: String, playlistId: Long) = database.playlistStreamDAO().getOrderedStreamsOfForProfile(owner, playlistId).blockingFirst()

    private fun stream(name: String) = StreamEntity(
        serviceId = 0,
        url = "https://example.com/$name",
        title = name,
        streamType = StreamType.VIDEO_STREAM,
        duration = 60,
        uploader = "Uploader"
    )

    private fun destroyHost() {
        host.pause().stop().destroy()
        hostDestroyed = true
    }

    class Host : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.DarkTheme)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = R.id.fragment_holder })
        }
    }
}
