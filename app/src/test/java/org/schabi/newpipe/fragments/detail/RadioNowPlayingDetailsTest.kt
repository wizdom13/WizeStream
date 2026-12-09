/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Size
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CompletableFuture
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandlerFactory
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.services.youtube.YoutubeService
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.player.radio.RadioArtwork
import org.schabi.newpipe.player.radio.RadioNowPlaying
import org.schabi.newpipe.player.radio.RadioTrack
import org.schabi.newpipe.plugin.PluginInstallPolicy
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.KEY_OPEN_SEARCH
import org.schabi.newpipe.util.KEY_SEARCH_STRING
import org.schabi.newpipe.util.KEY_SERVICE_ID
import org.schabi.newpipe.util.ServiceVisibility
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.util.image.PreferredImageQuality

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port")
@OptIn(DelicateCoilApi::class, ExperimentalCoilApi::class)
class RadioNowPlayingDetailsTest {
    private lateinit var host: ActivityController<TestActivity>
    private lateinit var activity: AppCompatActivity
    private lateinit var binding: FragmentVideoDetailBinding
    private lateinit var controller: RadioNowPlayingDetails
    private lateinit var loader: ImageLoader
    private lateinit var station: PlayQueueItem
    private lateinit var queue: LocalMediaPlayQueue
    private lateinit var player: Player
    private val state = MutableStateFlow<RadioNowPlaying?>(null)
    private val requests = mutableListOf<ImageRequest>()
    private var rejectArtwork = false
    private var savedArtwork: ByteArray? = null
    private val installed = JsonArray()
    private val registeredServiceIds = mutableListOf<Int>()
    private var originalPluginProfile: String? = null

    @Before
    fun setUp() {
        host = Robolectric.buildActivity(TestActivity::class.java)
        activity = host.get()
        activity.setTheme(R.style.DarkTheme)
        host.setup().visible()
        KidsMode.lock()
        originalPluginProfile = PluginManager.loadedProfileId
        activity.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        ImageStrategy.setPreferredImageQuality(PreferredImageQuality.MEDIUM)
        val logo = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val cover = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        loader = ImageLoader.Builder(activity)
            .mainCoroutineContext(Dispatchers.Unconfined)
            .coroutineContext(Dispatchers.Unconfined)
            .components {
                add(
                    Interceptor { chain ->
                        requests += chain.request
                        val embedded = chain.request.data is ByteArray
                        if (embedded && rejectArtwork) throw IOException("Invalid decoded artwork")
                        SuccessResult((if (embedded) cover else logo).asImage(), chain.request)
                    }
                )
            }.build()
        SingletonImageLoader.setUnsafe(loader)
        station = station("Station")
        queue = LocalMediaPlayQueue(listOf(station), 0)
        player = mock(Player::class.java)
        `when`(player.playQueue).thenReturn(queue)
        `when`(player.radioNowPlaying).thenReturn(state)
        createView()
    }

    @After
    fun tearDown() {
        controller.close()
        host.pause().stop().destroy()
        queue.dispose()
        loader.shutdown()
        SingletonImageLoader.reset()
        registeredServiceIds.forEach {
            ServiceList.unregister(it)
            loadedPlugins().remove(it)
        }
        pluginProfileField().set(null, originalPluginProfile)
        KidsMode.lock()
    }

    @Test
    fun currentSongUpdatesDetailsAndMiniPlayerWithoutChangingStationOrStartingAnything() {
        controller.bind(station, player)
        settle()
        assertEquals(View.GONE, binding.directStreamDetails.radioNowPlaying.visibility)
        assertFalse(binding.directStreamDetails.radioCopySong.isEnabled)
        assertEquals("Station", binding.overlayTitleTextView.text.toString())

        publish(RadioTrack("Song", "Artist", "Album"))
        val details = binding.directStreamDetails
        assertEquals(View.VISIBLE, details.radioNowPlaying.visibility)
        assertEquals("Song", details.radioSongTitle.text.toString())
        assertEquals("Artist", details.radioSongArtist.text.toString())
        assertEquals("Album: Album", details.radioSongAlbum.text.toString())
        assertEquals("Station", binding.detailVideoTitleView.text.toString())
        assertEquals("Song", binding.overlayTitleTextView.text.toString())
        assertEquals("Artist · Station", binding.overlayChannelTextView.text.toString())
        assertEquals("Station", station.title)
        assertSame(station, queue.item)
        assertNull(shadowOf(activity).nextStartedActivity)
        verify(player, never()).playPause()

        details.radioCopySong.performClick()
        assertEquals("Artist - Song", clipboard())
        publish(RadioTrack("Untitled artist"))
        assertEquals(View.GONE, details.radioSongArtist.visibility)
        assertEquals(View.GONE, details.radioSongAlbum.visibility)
        details.radioCopySong.performClick()
        assertEquals("Untitled artist", clipboard())
        publish(null)
        assertEquals(View.GONE, details.radioNowPlaying.visibility)
        assertEquals("Station", binding.overlayTitleTextView.text.toString())
        assertEquals("Rock", binding.overlayChannelTextView.text.toString())
    }

    @Test
    fun searchRequiresAnExplicitAllowedServiceAndRevalidatesRemovedProviders() {
        val searchable = registerService(123450, "Search fixture", true)
        registerService(123451, "Browse-only fixture", false)
        PreferenceManager.getDefaultSharedPreferences(activity).edit()
            .putBoolean(activity.getString(R.string.plugins_enabled_key), true).commit()
        controller.bind(station, player)
        publish(RadioTrack("Song", "Artist"))
        binding.directStreamDetails.radioSearchSong.performClick()
        val dialog = latestDialog()
        val labels = labels(dialog)
        assertTrue(labels.contains("YouTube"))
        assertTrue(labels.contains("Search fixture"))
        assertFalse(labels.contains("Browse-only fixture"))
        assertNull(shadowOf(activity).nextStartedActivity)
        click(dialog, labels.indexOf("YouTube"))
        val intent = shadowOf(activity).nextStartedActivity
        assertNotNull(intent)
        assertEquals(ServiceList.YouTube.serviceId, intent.getIntExtra(KEY_SERVICE_ID, -1))
        assertEquals("Artist - Song", intent.getStringExtra(KEY_SEARCH_STRING))
        assertTrue(intent.getBooleanExtra(KEY_OPEN_SEARCH, false))

        binding.directStreamDetails.radioSearchSong.performClick()
        val stale = latestDialog()
        val position = labels(stale).indexOf("Search fixture")
        PluginManager.uninstall(activity, requireNotNull(PluginManager.getLoadedManifest(searchable.serviceId)).pluginId)
        assertSame(searchable, ServiceList.getById(searchable.serviceId))
        click(stale, position)
        assertNull(shadowOf(activity).nextStartedActivity)
        binding.directStreamDetails.radioSearchSong.performClick()
        val afterUninstall = latestDialog()
        assertFalse(labels(afterUninstall).contains("Search fixture"))
        afterUninstall.dismiss()

        assertTrue(KidsMode.setPin(activity, "1234"))
        KidsMode.grantParentAccess()
        assertTrue(KidsMode.setEnabled(activity, ProfileManager.getActiveProfileId(activity), true))
        KidsMode.lock()
        binding.directStreamDetails.radioSearchSong.performClick()
        val childDialog = latestDialog()
        assertFalse(labels(childDialog).contains("YouTube"))
        assertTrue(labels(childDialog).contains("SoundCloud"))
        childDialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun changingSongProfileOrStationClosesTheChooserAndRejectsOldMetadata() {
        controller.bind(station, player)
        publish(RadioTrack("First", "Artist"))
        binding.directStreamDetails.radioSearchSong.performClick()
        val firstDialog = latestDialog()
        publish(RadioTrack("Second", "Artist"))
        assertFalse(firstDialog.isShowing)
        assertNull(shadowOf(activity).nextStartedActivity)

        val sameUrlOccurrence = station("Station")
        val nextQueue = LocalMediaPlayQueue(listOf(sameUrlOccurrence), 0)
        `when`(player.playQueue).thenReturn(nextQueue)
        controller.bind(sameUrlOccurrence, player)
        settle()
        assertEquals(View.GONE, binding.directStreamDetails.radioNowPlaying.visibility)
        state.value = RadioNowPlaying(sameUrlOccurrence, RadioTrack("Current occurrence"))
        settle()
        assertEquals("Current occurrence", binding.directStreamDetails.radioSongTitle.text.toString())
        binding.directStreamDetails.radioSearchSong.performClick()
        val profileDialog = latestDialog()
        val original = ProfileManager.getActiveProfileId(activity)
        val other = requireNotNull(ProfileManager.createProfile(activity, "Other"))
        try {
            assertTrue(ProfileManager.setActiveProfile(activity, other.id))
            settle()
            assertFalse(profileDialog.isShowing)
            assertEquals(View.GONE, binding.directStreamDetails.radioNowPlaying.visibility)
            binding.directStreamDetails.radioSearchSong.performClick()
            assertNull(shadowOf(activity).nextStartedActivity)
        } finally {
            ProfileManager.setActiveProfile(activity, original)
            nextQueue.dispose()
        }
        val channel = PlayQueueItem.liveTv("TV", "https://tv.example/live.m3u8", "News", "application/x-mpegURL", null)
        controller.bind(channel, player)
        binding.overlayTitleTextView.text = "TV"
        publish(RadioTrack("Stale song"))
        assertEquals(View.GONE, binding.directStreamDetails.radioNowPlaying.visibility)
        assertEquals("TV", binding.overlayTitleTextView.text.toString())
    }

    @Test
    fun hidingAProviderRemovesItsSongSearchChoiceAndRejectsAnAlreadyOpenChoice() {
        controller.bind(station, player)
        publish(RadioTrack("Song", "Artist"))
        binding.directStreamDetails.radioSearchSong.performClick()
        val stale = latestDialog()
        val youtubePosition = labels(stale).indexOf("YouTube")
        assertTrue(youtubePosition >= 0)

        assertEquals(
            ServiceVisibility.ChangeResult.APPLIED,
            ServiceVisibility.setVisible(
                activity,
                ProfileManager.getActiveProfileId(activity),
                ServiceVisibility.keyForService(ServiceList.YouTube.serviceId),
                false
            )
        )
        assertTrue(ServiceVisibility.isYoutubeMusicVisible(activity))
        click(stale, youtubePosition)
        assertNull(shadowOf(activity).nextStartedActivity)

        binding.directStreamDetails.radioSearchSong.performClick()
        val current = latestDialog()
        assertFalse(labels(current).contains("YouTube"))
        assertTrue(labels(current).contains("SoundCloud"))
        assertSame(station, queue.item)
        verify(player, never()).playPause()
        current.dismiss()
    }

    @Test
    fun viewRecreationResubscribesToCurrentStateAndStoppedViewsDoNotReceiveUpdates() {
        controller.bind(station, player)
        publish(RadioTrack("Before recreation"))
        val oldBinding = binding
        binding.directStreamDetails.radioSearchSong.performClick()
        val dialog = latestDialog()
        host.pause().stop()
        settle()
        assertFalse(dialog.isShowing)
        publish(RadioTrack("While stopped"))
        assertEquals("Before recreation", oldBinding.directStreamDetails.radioSongTitle.text.toString())
        oldBinding.directStreamDetails.radioSearchSong.performClick()
        assertNull(shadowOf(activity).nextStartedActivity)
        host.start().resume().visible()
        settle()
        assertEquals("While stopped", binding.directStreamDetails.radioSongTitle.text.toString())

        host.recreate()
        activity = host.get()
        createView()
        controller.bind(station, player)
        settle()
        assertEquals("While stopped", binding.directStreamDetails.radioSongTitle.text.toString())
        assertEquals(View.GONE, oldBinding.directStreamDetails.radioNowPlaying.visibility)
        publish(RadioTrack("After recreation"))
        assertEquals("After recreation", binding.directStreamDetails.radioSongTitle.text.toString())
        assertEquals("", oldBinding.directStreamDetails.radioSongTitle.text.toString())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun embeddedCoverIsBoundedUncachedAndFallsBackToTheStationLogoOnDecodeFailure() {
        controller.bind(station, player)
        settle()
        assertEquals(Color.BLUE, displayedColor())
        val artwork = artwork(Color.GREEN)
        publish(RadioTrack("With cover", artwork = artwork))
        assertEquals(Color.RED, displayedColor())
        val request = requests.last { it.data is ByteArray }
        assertEquals(CachePolicy.DISABLED, request.memoryCachePolicy)
        assertEquals(CachePolicy.DISABLED, request.diskCachePolicy)
        assertEquals(Size(512, 512), runBlocking { request.sizeResolver.size() })
        assertEquals(Color.RED, (binding.overlayThumbnail.drawable as BitmapDrawable).bitmap.getPixel(0, 0))

        rejectArtwork = true
        publish(RadioTrack("Bad decoded cover", artwork = artwork(Color.YELLOW)))
        assertEquals(Color.BLUE, displayedColor())
        assertEquals(station.localThumbnailUrl, requests.last().data)
        publish(RadioTrack("No cover"))
        assertEquals(Color.BLUE, displayedColor())
        assertTrue(requests.all { it.data is ByteArray || it.data == station.localThumbnailUrl })
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun savedStationCoverIsUsedWhenTheSongHasNoCover() {
        savedArtwork = artwork(Color.GREEN).bytes()
        controller.bind(station, player)
        settle()
        assertEquals(Color.RED, displayedColor())
        assertTrue(requests.last().data is ByteArray)
        assertEquals(CachePolicy.DISABLED, requests.last().memoryCachePolicy)
        assertEquals(CachePolicy.DISABLED, requests.last().diskCachePolicy)
        savedArtwork = null
        controller.refreshArtwork()
        settle()
        assertEquals(Color.BLUE, displayedColor())
    }

    private fun createView() {
        activity.setTheme(R.style.DarkTheme)
        binding = FragmentVideoDetailBinding.inflate(activity.layoutInflater)
        activity.setContentView(binding.root)
        RadioDetailPresentation.show(binding, station)
        controller = RadioNowPlayingDetails(activity, activity, binding) { _, _, callback ->
            callback(savedArtwork)
            CompletableFuture.completedFuture(Unit)
        }
    }

    private fun station(name: String) = PlayQueueItem.radioStation(name, "https://radio.example/live", "Rock", false, "https://radio.example/logo.png").apply {
        directStreamDescriptor = DirectStreamDescriptor(ProfileManager.getActiveProfileId(activity), DirectStreamDescriptor.Source.RADIO_BROWSER)
    }

    private fun publish(track: RadioTrack?) {
        state.value = RadioNowPlaying(station, track)
        settle()
    }

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun clipboard(): String = activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()

    private fun latestDialog(): AlertDialog = (ShadowDialog.getLatestDialog() as AlertDialog).also { assertTrue(it.isShowing) }

    private fun labels(dialog: AlertDialog): List<String> = (0 until dialog.listView.adapter.count).map { dialog.listView.adapter.getItem(it).toString() }

    private fun click(dialog: AlertDialog, position: Int) {
        assertTrue(position >= 0)
        val list = dialog.listView
        list.performItemClick(list.adapter.getView(position, null, list), position, list.adapter.getItemId(position))
        settle()
    }

    private fun registerService(fixtureId: Int, name: String, searchable: Boolean): StreamingService {
        val pluginId = "org.example.radiosearch$fixtureId"
        val id = PluginInstallPolicy.serviceId(pluginId)
        return object : YoutubeService(id) {
            override fun getServiceInfo(): ServiceInfo = ServiceInfo(name, emptyList())

            override fun getBaseUrl(): String = "https://$id.example"

            override fun getSearchQHFactory(): SearchQueryHandlerFactory? = if (searchable) super.getSearchQHFactory() else null
        }.also {
            ServiceList.register(it)
            registeredServiceIds += id
            val manifest = PluginManifest.parse(
                JsonWriter.string(
                    JsonObject().apply {
                        put("pluginId", pluginId)
                        put("name", name)
                        put("versionCode", 1)
                        put("versionName", "1")
                        put("apiVersion", "1.0")
                        put("author", "Fixture")
                        put("entryClass", "$pluginId.Plugin")
                    }
                )
            )
            loadedPlugins()[id] = manifest
            pluginProfileField().set(null, ProfileManager.getActiveProfileId(activity))
            installed.add(
                JsonObject().apply {
                    put("pluginId", pluginId)
                    put("name", name)
                    put("versionCode", 1)
                    put("versionName", "1")
                    put("fileName", "$pluginId-1.ppp")
                    put("publicKey", "fixture")
                    put("repositoryUrl", "https://catalog.example/repo.json")
                    put("sha256", "fixture")
                    put("signature", "fixture")
                }
            )
            activity.getSharedPreferences("plugins", Context.MODE_PRIVATE).edit().putString("installed", JsonWriter.string(installed)).commit()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun loadedPlugins(): MutableMap<Int, PluginManifest> = PluginManager::class.java.getDeclaredField("loaded").run {
        isAccessible = true
        get(null) as MutableMap<Int, PluginManifest>
    }

    private fun pluginProfileField() = PluginManager::class.java.getDeclaredField("loadedProfileId").apply { isAccessible = true }

    private fun artwork(color: Int): RadioArtwork {
        val bitmap = BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) bitmap.setRGB(x, y, color)
        val bytes = ByteArrayOutputStream().use {
            assertTrue(ImageIO.write(bitmap, "png", it))
            it.toByteArray()
        }
        return requireNotNull(RadioArtwork.read(bytes, "image/png"))
    }

    private fun displayedColor(): Int = (binding.detailThumbnailImageView.drawable as BitmapDrawable).bitmap.getPixel(0, 0)

    class TestActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.DarkTheme)
            super.onCreate(savedInstanceState)
        }
    }
}
