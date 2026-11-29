/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer
import io.reactivex.rxjava3.disposables.SerialDisposable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.mediaitem.MediaItemTag
import org.schabi.newpipe.player.mediasource.LoadedMediaSource
import org.schabi.newpipe.player.playqueue.PlayQueue
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

class VoiceOverTarget internal constructor(
    val video: VoiceOverVideo,
    internal val profileId: String,
    internal val item: PlayQueueItem
)

/** Service-owned integration; opening a menu or preloading a source never starts a request. */
class VoiceOverController internal constructor(private val player: Player, provider: VoiceOverProvider) {
    constructor(player: Player) : this(player, YandexVoiceOverProvider(player.context))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private val playback: VoiceOverPlaybackController = VoiceOverPlaybackController(
        player.context,
        { coordinator.onPlaybackState(it) },
        { player.applyPlayerVolume() }
    )
    private val coordinator: VoiceOverRequestCoordinator = VoiceOverRequestCoordinator(
        scope,
        provider,
        playback::start,
        playback::stop,
        player::onVoiceOverPlaybackModeChanged,
        player::onVoiceOverStateChanged,
        ::isCurrent
    )
    private var released = false
    private val queueObserver = SerialDisposable()
    private val profileChanged = Runnable {
        if (!released) bind(player.playQueue?.item)
    }
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                profileChanged.run()
            } else {
                handler.post(profileChanged)
            }
        }
    }

    init {
        player.prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
    }

    val state get() = coordinator.state
    val isPlaybackActive get() = coordinator.isPlaybackActive
    val originalGain get() = playback.originalGain
    val hasSession get() = state.value.hasSession

    fun attach(engine: ExoPlayer?) = playback.attach(engine)

    fun setBaseVolume(volume: Float) = playback.setBaseVolume(volume)

    fun bind(item: PlayQueueItem?) {
        if (!released) coordinator.bind(ProfileManager.getActiveProfileId(player.context), item)
    }

    fun observeQueue(queue: PlayQueue) {
        queueObserver.set(
            queue.broadcastReceiver?.subscribe(
                { if (player.playQueue === queue) bind(queue.item) },
                { if (player.playQueue === queue) stop() }
            )
        )
        bind(queue.item)
    }

    fun onMediaChanged() {
        val engine = player.getExoPlayer() ?: return
        val tag = MediaItemTag.from(engine.currentMediaItem).orElse(null) ?: return
        val source = tag.getMaybeExtras(Any::class.java).orElse(null) as? LoadedMediaSource
        if (source != null) {
            val selected = player.playQueue?.item
            bind(selected)
            // Selection can precede extraction, while an automatic engine transition can
            // precede queue synchronization. Neither interval may play the previous voice.
            if (source.stream !== selected) {
                if (hasSession) stop()
                return
            }
        }
        // Metadata and timeline changes can reveal that an apparent VOD is actually live.
        if (hasSession && (
                engine.isCurrentMediaItemLive || engine.isCurrentMediaItemDynamic ||
                    tag.maybeStreamInfo.map { VoiceOverEligibility.video(it, false) == null }.orElse(false)
                )
        ) {
            stop()
        }
    }

    private fun isCurrent(profile: String, item: Any): Boolean {
        if (released || ProfileManager.getActiveProfileId(player.context) != profile ||
            player.playQueue?.item !== item
        ) {
            return false
        }
        val tag = player.getExoPlayer()?.currentMediaItem?.let { MediaItemTag.from(it).orElse(null) }
        val source = tag?.getMaybeExtras(Any::class.java)?.orElse(null) as? LoadedMediaSource
        val engine = player.getExoPlayer()
        if (engine?.isCurrentMediaItemLive == true || engine?.isCurrentMediaItemDynamic == true ||
            tag?.maybeStreamInfo?.map { VoiceOverEligibility.video(it, false) == null }?.orElse(false) == true
        ) {
            return false
        }
        return source == null || source.stream === item
    }

    fun currentTarget(): VoiceOverTarget? {
        if (released) return null
        val engine = player.getExoPlayer() ?: return null
        val tag = MediaItemTag.from(engine.currentMediaItem).orElse(null) ?: return null
        val source = tag.getMaybeExtras(Any::class.java).orElse(null) as? LoadedMediaSource ?: return null
        val item = source.stream
        if (item.isLocalMedia || player.playQueue?.item !== item) return null
        val video = VoiceOverEligibility.video(
            tag.maybeStreamInfo.orElse(null),
            engine.isCurrentMediaItemLive || engine.isCurrentMediaItemDynamic
        ) ?: return null
        val profile = ProfileManager.getActiveProfileId(player.context)
        return VoiceOverTarget(video, profile, item)
    }

    fun start(target: VoiceOverTarget, sourceLanguage: String, targetLanguage: String): Boolean {
        val current = currentTarget() ?: return false
        if (target.profileId != current.profileId || target.item !== current.item || target.video != current.video ||
            sourceLanguage !in VoiceOverLanguages.sourceLanguages || targetLanguage !in VoiceOverLanguages.targetLanguages
        ) {
            return false
        }
        coordinator.bind(current.profileId, current.item)
        return coordinator.start(
            target.profileId,
            target.item,
            VoiceOverRequest(target.video.id, target.video.durationSeconds, sourceLanguage, targetLanguage)
        )
    }

    fun stop() = coordinator.stop()

    fun release() {
        released = true
        player.prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        handler.removeCallbacks(profileChanged)
        queueObserver.dispose()
        coordinator.stop()
        playback.release()
        scope.cancel()
    }
}
