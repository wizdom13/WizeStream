package org.schabi.newpipe.player.ui

import android.content.SharedPreferences
import android.graphics.Color
import android.view.View
import android.widget.RelativeLayout
import androidx.core.view.isVisible
import org.schabi.newpipe.databinding.PlayerBinding
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.PlaybackPresentationMode
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.util.StreamTypeUtil

/** Keep the controls above the cover and leave notifications and image caches alone. */
internal class AudioArtworkPrivacy(private val binding: PlayerBinding, private val player: Player) :
    SharedPreferences.OnSharedPreferenceChangeListener {
    private val cover = View(binding.root.context).apply {
        setBackgroundColor(Color.BLACK)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        isVisible = false
    }

    init {
        val parent = binding.playerVideoContent
        parent.addView(cover, parent.indexOfChild(binding.audioVisualizer) + 1, RelativeLayout.LayoutParams(-1, -1))
        player.prefs.registerOnSharedPreferenceChangeListener(this)
        refresh()
    }

    override fun onSharedPreferenceChanged(preferences: SharedPreferences, key: String?) {
        if (key == null || key == KEY) refresh()
    }

    @JvmOverloads
    fun refresh(type: StreamType? = player.currentMetadata?.streamType ?: player.currentItem?.streamType) {
        cover.isVisible = shouldCover(player.prefs.getBoolean(KEY, false), type, player.playbackPresentationMode)
    }

    fun destroy() {
        player.prefs.unregisterOnSharedPreferenceChangeListener(this)
        binding.playerVideoContent.removeView(cover)
    }

    companion object {
        private const val KEY = "hide_audio_player_artwork"

        internal fun shouldCover(enabled: Boolean, type: StreamType?, mode: PlaybackPresentationMode): Boolean = enabled && (mode.isAudioOnly() || type?.let(StreamTypeUtil::isAudio) == true)
    }
}
