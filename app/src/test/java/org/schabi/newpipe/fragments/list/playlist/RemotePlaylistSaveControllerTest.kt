/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.list.playlist

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.Room
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import io.reactivex.rxjava3.subjects.SingleSubject
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.info_list.InfoListAdapter
import org.schabi.newpipe.local.dialog.PlaylistAppendDialog
import org.schabi.newpipe.local.dialog.PlaylistCreationDialog
import org.schabi.newpipe.local.dialog.PlaylistDialog
import org.schabi.newpipe.local.playlist.LocalPlaylistManager
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.sync.HistorySyncRecorder
import org.schabi.newpipe.util.StateSaver

/** The real menu action, destination dialogs and Room writes, with controlled page responses. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RemotePlaylistSaveControllerTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var host: ActivityController<TestActivity>
    private lateinit var owner: OwnerFragment
    private lateinit var controller: RemotePlaylistSaveController
    private lateinit var database: AppDatabase
    private lateinit var menu: MenuItem
    private val fragments = mutableListOf<MenuFragment>()
    private val requests = mutableListOf<Page>()
    private var response: (Page) -> Single<InfoItemsPage<StreamInfoItem>> = { error("Unexpected continuation") }
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private val activity get() = host.get()

    @Before
    fun setup() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        ProfileManager.getActiveProfileId(context)
        StateSaver.init(context)
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        host = Robolectric.buildActivity(TestActivity::class.java).setup().visible()
        owner = OwnerFragment()
        activity.supportFragmentManager.beginTransaction().add(android.R.id.content, owner, "source").commitNow()
        controller = RemotePlaylistSaveController(owner, { serviceId, url, page ->
            assertEquals(0, serviceId)
            assertEquals(SOURCE_URL, url)
            requests.add(page)
            response(page)
        }, Schedulers.trampoline())
        menu = mock(MenuItem::class.java)
        `when`(menu.itemId).thenReturn(R.id.menu_item_append_playlist)
    }

    @After
    fun teardown() {
        controller.close()
        fragments.forEach { ReflectionHelpers.getField<Disposable?>(it, "currentWorker")?.dispose() }
        host.pause().stop().destroy()
        drain()
        databaseField.set(null, previousDatabase)
        database.close()
        RxJavaPlugins.reset()
        StateSaver.clearStateFiles()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
    }

    @Test
    fun menuSavesAllTwoThousandSongsInSourceOrderAfterTheDestinationDialogIsRecreated() {
        val expected = (0 until 2000).map { song(if (it == 100) 99 else it) }
        response = { page ->
            val start = String(requireNotNull(page.body), Charsets.UTF_8).toInt()
            Single.just(InfoItemsPage(expected.subList(start, start + 100), if (start < 1900) continuation(start + 100) else null, emptyList()))
        }
        // A restored/sorted/filtered screen can have an advanced cursor and only a subset of
        // source rows. The save action must use the matched initial source items and cursor.
        val fragment = menuFragment(info(expected.take(100), continuation(100)), expected.take(100))
        ReflectionHelpers.setField(fragment, "currentNextPage", continuation(1900))
        ReflectionHelpers.setField(fragment, "contextualSearchQuery", "Song 7")
        ReflectionHelpers.setField(fragment, "selectedStreamFilters", "audio")
        ReflectionHelpers.setField(fragment, "selectedPlaylistSort", PlaylistSortOrder.OLDEST)
        val adapter = mock(InfoListAdapter::class.java)
        `when`(adapter.itemsList).thenReturn(listOf(expected[99], expected[7]))
        ReflectionHelpers.setField(fragment, "infoListAdapter", adapter)

        assertTrue(fragment.onOptionsItemSelected(menu))
        drain()
        val created = destination() as PlaylistCreationDialog
        assertEquals(expected.map { it.url }, created.streamEntities.map { it.url })
        assertEquals(19, requests.size)

        val saved = Bundle()
        created.onSaveInstanceState(saved)
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(saved)
            assertTrue("Large lists must stay in StateSaver, outside the Bundle", parcel.dataSize() < 32 * 1024)
        } finally {
            parcel.recycle()
        }
        host.recreate()
        drain()
        val restored = destination() as PlaylistCreationDialog
        assertEquals(expected.map { it.url }, restored.streamEntities.map { it.url })
        val dialog = restored.requireDialog() as AlertDialog
        dialog.findViewById<EditText>(R.id.dialogEditText)!!.setText("Complete music playlist")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        drain()

        val playlist = database.playlistDAO().getAllDirectForProfile(PROFILE).single()
        val savedStreams = database.playlistStreamDAO().getOrderedStreamsDirectForProfile(PROFILE, playlist.uid)
        assertEquals(expected.map { it.url }, savedStreams.map { it.url })
        assertEquals(2000, savedStreams.size)
        assertEquals(savedStreams[99].uid, savedStreams[100].uid)
    }

    @Test
    fun existingPlaylistPickerReceivesTheCompleteSnapshotOnlyOnce() {
        LocalPlaylistManager(database, PROFILE).createPlaylist("Existing", listOf(StreamEntity(song(9)))).blockingGet()
        val pending = SingleSubject.create<InfoItemsPage<StreamInfoItem>>()
        response = { pending }
        val fragment = menuFragment(info(listOf(song(0)), continuation(1)))
        fragment.onOptionsItemSelected(menu)
        fragment.onOptionsItemSelected(menu)
        assertEquals(1, requests.size)
        assertNull(destination())

        // The real picker adapter constructs a history manager. Replace only its device-sync
        // dependency, whose AndroidKeyStore provider is unavailable in this JVM fixture.
        val recorder = mock(HistorySyncRecorder::class.java)
        mockStatic(HistorySyncRecorder::class.java) { recorder }.use {
            pending.onSuccess(InfoItemsPage(listOf(song(1), song(0)), null, emptyList()))
            drain()
        }
        val dialog = destination() as PlaylistAppendDialog
        assertEquals(listOf(song(0).url, song(1).url, song(0).url), dialog.streamEntities.map { it.url })
        assertEquals(1, activity.supportFragmentManager.fragments.filterIsInstance<PlaylistDialog>().size)
        assertEquals(1, database.playlistStreamDAO().getOrderedStreamsDirectForProfile(PROFILE, database.playlistDAO().getAllDirectForProfile(PROFILE).single().uid).size)
    }

    @Test
    fun cloneCreatesANewUserPlaylistAndPreservesSourceOrderAndDuplicates() {
        LocalPlaylistManager(database, PROFILE).createPlaylist("Existing", listOf(StreamEntity(song(9)))).blockingGet()
        response = { Single.just(InfoItemsPage(listOf(song(1), song(0)), null, emptyList())) }
        val source = info(listOf(song(0)), continuation(1))
        val fragment = menuFragment(source, listOf(song(9)))
        `when`(menu.itemId).thenReturn(R.id.menu_item_clone_playlist)

        assertTrue(fragment.onOptionsItemSelected(menu))
        drain()

        val clone = destination() as PlaylistCreationDialog
        assertEquals(listOf(song(0).url, song(1).url, song(0).url), clone.streamEntities.map { it.url })
        val dialog = clone.requireDialog() as AlertDialog
        val name = requireNotNull(dialog.findViewById<EditText>(R.id.dialogEditText))
        assertEquals("Source playlist", name.text.toString())
        name.setText("Editable copy")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        drain()

        val playlists = database.playlistDAO().getAllDirectForProfile(PROFILE).associateBy { it.name }
        assertEquals(setOf("Existing", "Editable copy"), playlists.keys)
        val copyId = playlists.getValue("Editable copy").uid
        assertEquals(
            listOf(song(0).url, song(1).url, song(0).url),
            database.playlistStreamDAO().getOrderedStreamsDirectForProfile(PROFILE, copyId).map { it.url }
        )
        assertTrue(database.playlistRemoteDAO().getPlaylistForProfile(PROFILE, 0L, SOURCE_URL).blockingFirst().isEmpty())
    }

    @Test
    fun cloneNameDialogCannotSaveIntoAChangedProfile() {
        `when`(menu.itemId).thenReturn(R.id.menu_item_clone_playlist)
        menuFragment(info(listOf(song(0)), null)).onOptionsItemSelected(menu)
        drain()
        val dialog = (destination() as PlaylistCreationDialog).requireDialog() as AlertDialog
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        drain()

        assertTrue(database.playlistDAO().getAllDirectForProfile(PROFILE).isEmpty())
        assertTrue(database.playlistDAO().getAllDirectForProfile(other.id).isEmpty())
    }

    @Test
    fun nestedPlaylistOpensItsDestinationOnTheRootFragmentManager() {
        controller.close()
        owner.requireView().id = View.generateViewId()
        val nested = OwnerFragment()
        owner.childFragmentManager.beginTransaction().add(owner.requireView().id, nested, "nested-source").commitNow()
        controller = RemotePlaylistSaveController(nested, { _, _, _ -> error("Unexpected continuation") }, Schedulers.trampoline())

        menuFragment(info(listOf(song(0)), null)).onOptionsItemSelected(menu)
        drain()

        assertEquals(listOf(song(0).url), destination()!!.streamEntities.map { it.url })
        assertNull(owner.childFragmentManager.findFragmentByTag(RemotePlaylistSaveController.SAVE_DIALOG_TAG))
    }

    @Test
    fun failedLaterPageDoesNotOpenAPartialSaveAndTheMenuCanRetry() {
        response = { page ->
            if (String(requireNotNull(page.body), Charsets.UTF_8) == "1") {
                Single.just(InfoItemsPage(listOf(song(1)), continuation(2), emptyList()))
            } else {
                Single.error(IOException("Page unavailable"))
            }
        }
        val fragment = menuFragment(info(listOf(song(0)), continuation(1)))
        fragment.onOptionsItemSelected(menu)
        drain()
        assertNull(destination())
        assertTrue(database.playlistDAO().getAllDirectForProfile(PROFILE).isEmpty())

        response = { Single.just(InfoItemsPage(listOf(song(1)), null, emptyList())) }
        fragment.onOptionsItemSelected(menu)
        drain()
        assertEquals(listOf(song(0).url, song(1).url), destination()!!.streamEntities.map { it.url })
    }

    @Test
    fun cancelButtonStopsCollectionAndAnOldResponseCannotOpenTheDestination() {
        val pending = SingleSubject.create<InfoItemsPage<StreamInfoItem>>()
        response = { pending }
        val fragment = menuFragment(info(listOf(song(0)), continuation(1)))
        fragment.onOptionsItemSelected(menu)
        assertTrue(pending.hasObservers())
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        drain()
        assertFalse(pending.hasObservers())
        pending.onSuccess(InfoItemsPage(listOf(song(1)), continuation(2), emptyList()))
        drain()
        assertNull(destination())
        assertEquals(1, requests.size)
        assertTrue(database.playlistDAO().getAllDirectForProfile(PROFILE).isEmpty())
    }

    @Test
    fun refreshingTheActualPlaylistFragmentCancelsItsPendingSave() {
        val pending = SingleSubject.create<InfoItemsPage<StreamInfoItem>>()
        response = { pending }
        val fragment = menuFragment(info(listOf(song(0)), continuation(1)))
        fragment.onOptionsItemSelected(menu)
        fragment.startLoading(true)
        assertFalse(pending.hasObservers())
        pending.onSuccess(InfoItemsPage(listOf(song(1)), null, emptyList()))
        drain()
        assertNull(destination())
    }

    @Test
    fun destroyingTheOwningViewCancelsCollectionAndRejectsLateCallbacks() {
        val pending = SingleSubject.create<InfoItemsPage<StreamInfoItem>>()
        response = { pending }
        menuFragment(info(listOf(song(0)), continuation(1))).onOptionsItemSelected(menu)
        activity.supportFragmentManager.beginTransaction().detach(owner).commitNow()
        assertFalse(pending.hasObservers())
        pending.onSuccess(InfoItemsPage(listOf(song(1)), null, emptyList()))
        drain()
        assertNull(destination())
    }

    @Test
    fun changingProfileCancelsCollectionAndCannotSaveIntoTheNewProfile() {
        val pending = SingleSubject.create<InfoItemsPage<StreamInfoItem>>()
        response = { pending }
        val fragment = menuFragment(info(listOf(song(0)), continuation(1)))
        fragment.onOptionsItemSelected(menu)
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        drain()
        assertFalse(pending.hasObservers())
        pending.onSuccess(InfoItemsPage(listOf(song(1)), null, emptyList()))
        fragment.onOptionsItemSelected(menu)
        drain()
        assertNull(destination())
        assertEquals(1, requests.size)
        assertTrue(database.playlistDAO().getAllDirectForProfile(PROFILE).isEmpty())
        assertTrue(database.playlistDAO().getAllDirectForProfile(other.id).isEmpty())
    }

    @Test
    fun radioSaveKeepsTheBoundedLoadedSnapshotWithoutFetchingMoreSongs() {
        val bounded = listOf(song(3), song(2), song(3))
        menuFragment(info(listOf(song(0)), continuation(1), PlaylistInfo.PlaylistType.MIX_MUSIC), bounded)
            .onOptionsItemSelected(menu)
        drain()
        assertTrue(requests.isEmpty())
        assertEquals(bounded.map { it.url }, destination()!!.streamEntities.map { it.url })
    }

    private fun menuFragment(info: PlaylistInfo, loaded: List<StreamInfoItem> = info.relatedItems): MenuFragment = MenuFragment().also {
        fragments.add(it)
        ReflectionHelpers.setField(it, "currentInfo", info)
        ReflectionHelpers.setField(it, "currentNextPage", info.nextPage)
        ReflectionHelpers.setField(it, "playlistSaveController", controller)
        ReflectionHelpers.setField(it, "infoListAdapter", mock(InfoListAdapter::class.java))
        ReflectionHelpers.setField(it, "itemsList", RecyclerView(activity))
        ReflectionHelpers.getField<MutableList<StreamInfoItem>>(it, "unfilteredItems").addAll(loaded)
    }

    private fun info(items: List<StreamInfoItem>, next: Page?, type: PlaylistInfo.PlaylistType? = PlaylistInfo.PlaylistType.NORMAL): PlaylistInfo = mock(PlaylistInfo::class.java).also {
        `when`(it.serviceId).thenReturn(0)
        `when`(it.url).thenReturn(SOURCE_URL)
        `when`(it.name).thenReturn("Source playlist")
        `when`(it.playlistType).thenReturn(type)
        `when`(it.relatedItems).thenReturn(items)
        `when`(it.nextPage).thenReturn(next)
    }

    private fun destination() = activity.supportFragmentManager.findFragmentByTag(RemotePlaylistSaveController.SAVE_DIALOG_TAG) as? PlaylistDialog

    private fun drain() {
        shadowOf(Looper.getMainLooper()).idle()
        if (!activity.supportFragmentManager.isDestroyed) activity.supportFragmentManager.executePendingTransactions()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun continuation(offset: Int) = Page("https://www.youtube.com/youtubei/v1/browse", offset.toString().toByteArray())

    private fun song(index: Int) = StreamInfoItem(0, "https://www.youtube.com/watch?v=song$index", "Song $index", StreamType.AUDIO_STREAM).apply {
        uploaderName = "Artist"
        duration = 180
    }

    /** Exercise the real menu/refresh methods without starting the unrelated browsing extractor. */
    class MenuFragment : PlaylistFragment() {
        override fun showLoading() = Unit
        override fun showListFooter(show: Boolean) = Unit
        override fun loadResult(forceLoad: Boolean): Single<PlaylistInfo> = Single.never()
    }

    class OwnerFragment : Fragment() {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = FrameLayout(requireContext())
    }

    class TestActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.LightTheme)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this))
        }
    }

    companion object {
        private const val PROFILE = ProfileManager.DEFAULT_PROFILE_ID
        private const val SOURCE_URL = "https://www.youtube.com/playlist?list=PLfixture"
    }
}
