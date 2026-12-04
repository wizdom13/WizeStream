/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import android.os.Parcel
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.Room
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.OffsetDateTime
import java.util.function.Consumer
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.history.model.StreamHistoryEntity
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.databinding.PlaylistControlBinding
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.fragments.list.playlist.PlaylistControlViewHolder
import org.schabi.newpipe.local.LocalItemListAdapter
import org.schabi.newpipe.local.holder.LocalStatisticStreamItemHolder
import org.schabi.newpipe.local.radio.RadioSongHistoryStore
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.BridgeStateSaverInitializer
import org.schabi.newpipe.util.DirectMediaNavigation
import org.schabi.newpipe.util.KEY_SERVICE_ID
import org.schabi.newpipe.util.PlayButtonHelper
import org.schabi.newpipe.util.SerializedCache

/** Persisted rows, the real history fragment/adapter, and their navigation intents. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(DelicateCoilApi::class, ExperimentalCoilApi::class)
class LiveTvHistoryUiTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var database: AppDatabase
    private lateinit var controller: ActivityController<AppCompatActivity>
    private lateinit var images: ImageLoader
    private lateinit var fragment: StatisticsPlaylistFragment
    private val activity get() = controller.get()
    private val list get() = fragment.requireView().findViewById<RecyclerView>(R.id.items_list)
    private val adapter get() = list.adapter as LocalItemListAdapter
    private val television = PlayQueueItem.liveTv(
        "News channel",
        "https://tv.example/live?token=current",
        "News",
        "application/x-mpegURL",
        "https://tv.example/logo.png"
    )
    private val radio = PlayQueueItem.radioStation("Radio", "https://radio.example/live", "Jazz", false, "https://radio.example/logo.png")
    private val local = PlayQueueItem.localMedia(
        "Device video", "content://media/video/42", 120, "Artist", "Album", "Folder", "video/mp4", 42, true, "content://media/art/42"
    )

    @Before
    fun setUp() {
        BridgeStateSaverInitializer.init(context)
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear()
            .putBoolean(context.getString(R.string.sponsor_block_enable_key), false).commit()
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxJavaPlugins.setComputationSchedulerHandler { Schedulers.trampoline() }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity.setTheme(R.style.DarkTheme)
        controller.setup().visible()
        activity.setContentView(FrameLayout(activity).apply { id = R.id.fragment_holder })
        images = ImageLoader.Builder(activity)
            .mainCoroutineContext(Dispatchers.Unconfined)
            .coroutineContext(Dispatchers.Unconfined)
            .components {
                add(
                    Interceptor { chain ->
                        SuccessResult(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImage(), chain.request)
                    }
                )
            }.build()
        SingletonImageLoader.setUnsafe(images)
        assertFalse("Cold history replay must not borrow a running player", PlayerHolder.getInstance().player.isPresent)
    }

    @After
    fun tearDown() {
        try {
            ShadowDialog.getLatestDialog()?.dismiss()
            if (::controller.isInitialized) controller.pause().stop().destroy()
        } finally {
            SerializedCache.getInstance().clear()
            if (::images.isInitialized) images.shutdown()
            SingletonImageLoader.reset()
            databaseField.set(null, previousDatabase)
            if (::database.isInitialized) database.close()
            RxJavaPlugins.reset()
            RxAndroidPlugins.reset()
        }
    }

    @Test
    fun tvRowOpensItsPersistedDescriptorAfterThePlayerAndSerializedQueueAreGone() {
        showHistory(remote("Earlier", StreamType.VIDEO_STREAM), television)
        val row = row(1)
        assertTrue(row.itemAdditionalDetails!!.text.contains(activity.getString(R.string.live_tv)))
        assertEquals(television.title, row.itemVideoTitleView.text.toString())
        assertEquals(television.uploader, row.itemUploaderView.text.toString())
        assertEquals(View.GONE, row.itemDurationView.visibility)
        assertEquals(View.GONE, row.itemView.findViewById<View>(R.id.itemProgressView).visibility)

        assertTrue(row.itemView.performClick())
        val intent = roundTrip(requireNotNull(shadowOf(activity).nextStartedActivity))
        assertNotNull(intent.getStringExtra(Player.PLAY_QUEUE_KEY))
        assertEquals(PlayQueueItem.LIVE_TV_SERVICE_ID, intent.getIntExtra(KEY_SERVICE_ID, 0))
        val cached = queue(intent)
        assertEquals(2, cached.size())
        assertEquals(1, cached.index)
        assertSource(television, requireNotNull(cached.item))
        SerializedCache.getInstance().clear()
        val restored = requireNotNull(DirectMediaNavigation.restoreFromIntent(intent, null))
        assertSource(television, requireNotNull(restored.item))
        assertFalse(PlayerHolder.getInstance().player.isPresent)
    }

    @Test
    fun tvLongPressOffersDirectPlaybackAndBackgroundWithoutAResumeSeek() {
        showHistory(television)
        chooseAction(0, 0)
        val detail = requireNotNull(shadowOf(activity).nextStartedActivity)
        assertSource(television, requireNotNull(DirectMediaNavigation.restoreFromIntent(detail, null)?.item))

        chooseAction(0, 1)
        val background = requireNotNull(shadowOf(context).nextStartedService)
        assertEquals(PlayerType.AUDIO, background.getSerializableExtra(Player.PLAYER_TYPE))
        assertFalse(background.getBooleanExtra(Player.RESUME_PLAYBACK, true))
        assertSource(television, requireNotNull(queue(background).item))

        chooseAction(0, 2)
        val confirmation = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(confirmation.isShowing)
        confirmation.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        assertEquals(1, adapter.itemsList.size)
    }

    @Test
    fun playAllRetainsTvAndOtherSourceTypesInTheCompleteHistoryQueue() {
        val items = listOf(television, radio, local, remote("Video", StreamType.VIDEO_STREAM))
        showHistory(*items.toTypedArray())
        assertQueue(items, fragment.playQueue)

        // Exercise the existing mixed-device service route through the real play-all control.
        val header = adapter.onCreateViewHolder(list, adapter.getItemViewType(0)).itemView
        assertTrue(header.findViewById<View>(R.id.playlist_ctrl_play_all_button).performClick())
        val main = requireNotNull(shadowOf(context).nextStartedService)
        assertEquals(PlayerType.MAIN, main.getSerializableExtra(Player.PLAYER_TYPE))
        val started = queue(main) as LocalMediaPlayQueue
        assertQueue(items, started)
        assertTrue(started.shouldOpenQueueOnStart())
    }

    @Test
    fun playAllWaitsForDeferredQueueAndPreservesLocalMediaDestination() {
        val items = listOf(television, local, remote("Video", StreamType.VIDEO_STREAM))
        val selected = LocalMediaPlayQueue(items, 0)
        val controls = PlaylistControlBinding.inflate(activity.layoutInflater)
        var delivery: Consumer<PlayQueue>? = null
        val provider = object : PlaylistControlViewHolder {
            override fun getPlayQueue(): PlayQueue = error("The synchronous queue must not be used")

            override fun requestPlayQueue(callback: Consumer<PlayQueue>) {
                delivery = callback
            }
        }
        activity.setContentView(controls.root)
        controls.root.visibility = View.VISIBLE
        PlayButtonHelper.initPlaylistControlClickListener(activity, controls, provider)

        assertFalse(selected.shouldOpenQueueOnStart())
        assertTrue(controls.playlistCtrlPlayAllButton.performClick())
        assertNotNull(delivery)
        assertNull(shadowOf(context).nextStartedService)
        requireNotNull(delivery).accept(selected)

        val main = requireNotNull(shadowOf(context).nextStartedService)
        assertEquals(PlayerType.MAIN, main.getSerializableExtra(Player.PLAYER_TYPE))
        val started = queue(main) as LocalMediaPlayQueue
        assertQueue(items, started)
        assertTrue(started.consumeOpenQueueOnStart())
        assertFalse(started.consumeOpenQueueOnStart())
    }

    @Test
    fun liveFilterIncludesTvAndRadioWhileLiveAudioExcludesTv() {
        val remoteLive = remote("Live video", StreamType.LIVE_STREAM)
        showHistory(television, radio, local, remote("Video", StreamType.VIDEO_STREAM), remoteLive)
        fragment.requireView().findViewById<View>(R.id.filter_live).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertQueue(listOf(television, radio, remoteLive), fragment.playQueue)
        assertEquals(3, adapter.itemsList.size)

        fragment.requireView().findViewById<View>(R.id.filter_all).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        fragment.requireView().findViewById<View>(R.id.filter_live_audio).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertQueue(listOf(radio), fragment.playQueue)
        assertEquals(1, adapter.itemsList.size)
    }

    @Test
    fun localAndRadioRowsKeepTheirExistingPlaybackRoutes() {
        showHistory(local, radio, television)
        assertTrue(row(0).itemAdditionalDetails!!.text.contains(activity.getString(R.string.local_media_on_device)))
        assertTrue(row(0).itemView.performClick())
        val detail = requireNotNull(shadowOf(activity).nextStartedActivity)
        assertSource(local, requireNotNull(DirectMediaNavigation.restoreFromIntent(detail, null)?.item))

        assertTrue(row(1).itemAdditionalDetails!!.text.contains(activity.getString(R.string.live_radio)))
        assertTrue(row(1).itemView.performClick())
        val background = requireNotNull(shadowOf(context).nextStartedService)
        assertEquals(PlayerType.AUDIO, background.getSerializableExtra(Player.PLAYER_TYPE))
        assertFalse(background.getBooleanExtra(Player.RESUME_PLAYBACK, true))
        assertEquals(1, queue(background).index)
        assertSource(radio, requireNotNull(queue(background).item))
    }

    private fun showHistory(vararg items: PlayQueueItem) {
        val profile = ProfileManager.getActiveProfileId(context)
        val latest = OffsetDateTime.parse("2026-11-30T10:00:00Z")
        items.forEachIndexed { index, item ->
            val entity = if (item.isRadio) requireNotNull(RadioSongHistoryStore.entity(item, "Artist - Song")) else StreamEntity(item)
            val id = database.streamDAO().upsert(entity)
            database.streamHistoryDAO().insert(StreamHistoryEntity(id, latest.minusMinutes(index.toLong()), 1, profile))
        }
        fragment = EagerHistoryFixture()
        activity.supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_holder, fragment).commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(items.size, adapter.itemsList.size)
    }

    class EagerHistoryFixture : StatisticsPlaylistFragment() {
        override fun useIndexedHistory(): Boolean = false
    }

    private fun row(index: Int): LocalStatisticStreamItemHolder {
        val position = adapter.getAdapterPositionForItemIndex(index)
        return (adapter.onCreateViewHolder(list, adapter.getItemViewType(position)) as LocalStatisticStreamItemHolder)
            .also { adapter.onBindViewHolder(it, position) }
    }

    private fun chooseAction(index: Int, action: Int) {
        assertTrue(row(index).itemView.performLongClick())
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals(
            listOf(R.string.play, R.string.local_media_play_background, R.string.delete).map(activity::getString),
            (0 until dialog.listView.count).map { dialog.listView.adapter.getItem(it).toString() }
        )
        dialog.listView.performItemClick(null, action, action.toLong())
    }

    private fun queue(intent: Intent): PlayQueue = requireNotNull(
        SerializedCache.getInstance().get(requireNotNull(intent.getStringExtra(Player.PLAY_QUEUE_KEY)), PlayQueue::class.java)
    )

    private fun assertQueue(expected: List<PlayQueueItem>, actual: PlayQueue) {
        assertEquals(expected.size, actual.size())
        expected.zip(actual.streams).forEach { (item, restored) -> assertSource(item, restored) }
    }

    private fun assertSource(expected: PlayQueueItem, actual: PlayQueueItem) {
        assertEquals(expected.sourceType, actual.sourceType)
        assertEquals(expected.serviceId, actual.serviceId)
        assertEquals(expected.url, actual.url)
        assertEquals(expected.title, actual.title)
        assertEquals(expected.uploader, actual.uploader)
        assertEquals(expected.streamType, actual.streamType)
        assertEquals(expected.mimeType, actual.mimeType)
        assertEquals(expected.localThumbnailUrl, actual.localThumbnailUrl)
    }

    private fun remote(title: String, type: StreamType) = PlayQueueItem(
        StreamInfoItem(0, "https://video.example/$title", title, type).apply {
            duration = if (type == StreamType.LIVE_STREAM) -1 else 120
            uploaderName = "Channel"
        }
    )

    private fun roundTrip(intent: Intent): Intent {
        val parcel = Parcel.obtain()
        return try {
            intent.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            Intent.CREATOR.createFromParcel(parcel).apply { setExtrasClassLoader(PlayQueueItem::class.java.classLoader) }
        } finally {
            parcel.recycle()
        }
    }
}
