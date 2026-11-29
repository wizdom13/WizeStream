/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.radio

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import io.reactivex.rxjava3.disposables.SerialDisposable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.mediaitem.LocalMediaItemTag
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

/** Owns transient radio display metadata independently of optional song-history recording. */
internal class RadioNowPlayingController(private val player: Player) {
    private val state = RadioNowPlayingState()
    private val mutableState = MutableStateFlow<RadioNowPlaying?>(null)
    val updates: StateFlow<RadioNowPlaying?> = mutableState.asStateFlow()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val queueEvents = SerialDisposable()
    private var queue: PlayQueue? = null
    private var queueOwner: String? = null
    private var engine: ExoPlayer? = null
    private var analytics: AnalyticsListener? = null
    private var wasReady = false
    private var closed = false
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY) {
            if (Looper.myLooper() == Looper.getMainLooper()) synchronize() else mainHandler.post { synchronize() }
        }
    }

    init {
        player.prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
    }

    fun bindQueue(value: PlayQueue) {
        queue = value
        queueOwner = profile()
        queueEvents.set(value.broadcastReceiver?.subscribe({ synchronize() }, { synchronize() }))
        synchronize()
    }

    fun attach(value: ExoPlayer) {
        detach()
        if (closed) return
        engine = value
        val listener = object : AnalyticsListener {
            override fun onMetadata(eventTime: AnalyticsListener.EventTime, metadata: Metadata) {
                if (engine !== value || analytics !== this || closed) return
                synchronize()
                val selected = selectedStation() ?: return
                val current = currentSource(selected) ?: return
                val timeline = eventTime.timeline
                if (eventTime.windowIndex !in 0 until timeline.windowCount) return
                val source = timeline.getWindow(eventTime.windowIndex, Timeline.Window()).mediaItem
                val tag = MediaItemTag.from(source).orElse(null) as? LocalMediaItemTag ?: return
                if (tag.item !== selected || source.mediaId != current.mediaId) return
                val update = RadioNowPlayingParser.read(metadata) ?: return
                if (state.accept(selected, profile(), source.mediaId, update)) publish()
            }
        }
        analytics = listener
        value.addAnalyticsListener(listener)
        synchronize()
    }

    fun detach() {
        analytics?.let { engine?.removeAnalyticsListener(it) }
        analytics = null
        engine = null
        wasReady = false
        synchronize()
    }

    fun synchronize() {
        if (closed) return
        val selected = selectedStation()
        val owner = profile()
        val source = selected?.let(::currentSource)?.mediaId
        if (selected == null || !state.owns(selected, owner, source)) wasReady = false
        if (state.bind(selected, owner, source)) publish()
    }

    fun onPlaybackStateChanged(playbackState: Int) {
        synchronize()
        // A reconnect must not leave the previous song visible until a station sends a new title.
        if (wasReady && playbackState == Media3Player.STATE_BUFFERING) clearTrack()
        wasReady = playbackState == Media3Player.STATE_READY
    }

    fun clearTrack() {
        if (state.clearTrack()) publish()
    }

    /** Resolve by queue-object identity, including duplicate stations and same-URL replays. */
    fun presentation(base: MediaItemTag?): MediaItemTag? {
        val selected = player.playQueue?.item?.takeIf { it.isRadio } ?: return base
        val tag = (base as? LocalMediaItemTag)?.takeIf { it.item === selected } ?: LocalMediaItemTag.of(selected)
        return RadioPresentationTag(tag, currentSnapshot()?.track)
    }

    fun currentSnapshot(): RadioNowPlaying? {
        val selected = player.playQueue?.item?.takeIf { it.isRadio } ?: return null
        if (selectedStation() !== selected) return RadioNowPlaying(selected, null)
        val source = currentSource(selected)?.mediaId
        return if (state.owns(selected, profile(), source)) state.value else RadioNowPlaying(selected, null)
    }

    fun close() {
        if (closed) return
        closed = true
        analytics?.let { engine?.removeAnalyticsListener(it) }
        analytics = null
        engine = null
        queueEvents.dispose()
        queue = null
        player.prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        mainHandler.removeCallbacksAndMessages(null)
        state.bind(null, profile(), null)
        mutableState.value = null
    }

    private fun selectedStation(): PlayQueueItem? = player.playQueue?.takeIf { it === queue && queueOwner == profile() }?.item?.takeIf {
        it.isRadio && (it.directStreamDescriptor?.profileId?.let { owner -> owner == profile() } != false)
    }

    private fun currentSource(selected: PlayQueueItem): MediaItem? = engine?.currentMediaItem?.takeIf {
        (MediaItemTag.from(it).orElse(null) as? LocalMediaItemTag)?.item === selected
    }

    private fun profile(): String = ProfileManager.getActiveProfileId(player.context)

    private fun publish() {
        mutableState.value = state.value
        player.onRadioPresentationChanged()
    }
}
