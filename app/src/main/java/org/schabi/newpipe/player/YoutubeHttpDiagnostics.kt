/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.IOException
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.playqueue.PlayQueueItem

/** Main-thread observations only. Never retain a request, exception or signed URL. */
internal class YoutubeHttpDiagnostics(private val player: Player) {
    private var current: PlayQueueItem? = null
    private var refreshes = 0
    private var awaitingPlayback = false

    fun listener(engine: ExoPlayer) = object : AnalyticsListener {
        override fun onLoadError(
            eventTime: EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: IOException,
            wasCanceled: Boolean
        ) {
            // Media3 can flag an exhausted load as canceled. Initialization loads can
            // fail before the first timestamped segment, including on the audio track.
            if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA && mediaLoadData.dataType != C.DATA_TYPE_MEDIA_INITIALIZATION) return
            val status = PlayerHttpErrorRecovery.findInvalidResponseCode(error) ?: return
            if (status !in 300..599 || !active(eventTime)) return
            val item = player.playQueue?.item ?: return
            if (!select(item)) return
            val type = when (mediaLoadData.trackType) {
                C.TRACK_TYPE_UNKNOWN, C.TRACK_TYPE_DEFAULT -> MimeTypes.getTrackType(mediaLoadData.trackFormat?.sampleMimeType)
                else -> mediaLoadData.trackType
            }
            val track = when (type) {
                C.TRACK_TYPE_AUDIO -> "audio"
                C.TRACK_TYPE_VIDEO -> "video"
                C.TRACK_TYPE_UNKNOWN -> "unknown"
                else -> return
            }
            val diagnostic = PlayerHttpErrorRecovery.findSafeRequestDiagnostic(error)
            val itag = diagnostic?.let { ITAG.find(it)?.groupValues?.get(1) } ?: "unknown"
            Log.w(Player.TAG, "YouTube HTTP rejected status=$status track=$track itag=$itag attempt=${refreshes + 1}")
        }

        override fun onIsPlayingChanged(eventTime: EventTime, isPlaying: Boolean) {
            if (awaitingPlayback && isPlaying && active(eventTime) && engine.isPlaying) finish(true)
        }

        private fun active(time: EventTime): Boolean = player.getExoPlayer() === engine &&
            time.windowIndex == engine.currentMediaItemIndex && time.windowIndex == player.playQueue?.index &&
            (time.mediaPeriodId == null || time.currentMediaPeriodId == null || time.mediaPeriodId == time.currentMediaPeriodId) &&
            !engine.isCurrentMediaItemLive
    }

    // Count actual 403 reloads, independently of retry quotas and Media3's internal retries.
    fun refreshing(item: PlayQueueItem) {
        if (!select(item)) return
        finish(false)
        refreshes++
        awaitingPlayback = true
        Log.i(Player.TAG, "YouTube HTTP refresh attempt=$refreshes")
    }

    fun finish(resumed: Boolean) {
        if (!awaitingPlayback) return
        awaitingPlayback = false
        if (current === player.playQueue?.item) {
            Log.i(Player.TAG, "YouTube HTTP recovery attempt=$refreshes resumed=$resumed")
        }
    }

    private fun select(item: PlayQueueItem): Boolean {
        if (item !== player.playQueue?.item || item.isLocalMedia || !PlayerHttpErrorRecovery.isYouTubeService(item.serviceId) ||
            (item.streamType != StreamType.VIDEO_STREAM && item.streamType != StreamType.AUDIO_STREAM)
        ) {
            return false
        }
        if (current !== item) {
            reset()
            current = item
        }
        return true
    }

    fun reset() {
        current = null
        refreshes = 0
        awaitingPlayback = false
    }

    private companion object {
        val ITAG = Regex("""(?:^|,\s*)itag=([1-9][0-9]{0,4})(?:,|$)""")
    }
}
