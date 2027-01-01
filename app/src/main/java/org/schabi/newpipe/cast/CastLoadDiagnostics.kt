/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.cast

import android.os.SystemClock
import androidx.annotation.StringRes
import java.io.IOException
import org.fcast.sender_sdk.CastingDeviceException
import org.fcast.sender_sdk.ProtocolType
import org.fcast.sender_sdk.ReceiverError
import org.schabi.newpipe.R
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.UserAction

/** One bounded report set per load attempt. Receiver messages and source URLs are never retained. */
internal class CastLoadDiagnostics(
    private val protocol: ProtocolType,
    private val source: SourceKind,
    contentType: String,
    private val serviceId: Int,
    private val report: (ErrorInfo, Int) -> Unit
) {
    internal enum class SourceKind { HLS, PROGRESSIVE, DASH, AUDIO }
    private enum class Stage { CONNECT, RECONNECT, LOAD, PLAYBACK, COMMAND }
    private val mime = when (contentType.substringBefore(';').trim().lowercase()) {
        "application/vnd.apple.mpegurl", "application/x-mpegurl" -> "HLS"
        "application/dash+xml" -> "DASH"
        "video/mp4", "audio/mp4" -> "MP4"
        "video/webm", "audio/webm" -> "WEBM"
        "audio/mpeg" -> "MP3"
        "audio/ogg", "video/ogg", "application/ogg" -> "OGG"
        else -> "OTHER"
    }
    private val reported = mutableSetOf<Pair<Stage, String>>()

    private val startedAt = SystemClock.elapsedRealtime()
    private var attempt = 1

    fun beginRetry() {
        attempt = 2
    }

    @Synchronized
    fun beginLoad() = reported.clear()

    fun connectionFailed(error: Throwable, state: CastSession.State? = null) = failure(Stage.CONNECT, kind(error), state, R.string.cast_connection_report_failed)
    fun reconnectFailed(error: Throwable, state: CastSession.State) = failure(Stage.RECONNECT, kind(error), state, R.string.cast_reconnect_failed)
    fun loadFailed(error: Throwable, state: CastSession.State? = null) = failure(Stage.LOAD, kind(error), state, R.string.cast_playback_failed)
    fun playbackFailed(state: CastSession.State? = null, phase: CastSession.StartupStage? = null) {
        val stage = when (phase) {
            CastSession.StartupStage.CONNECT -> Stage.CONNECT
            CastSession.StartupStage.RECONNECT -> Stage.RECONNECT
            CastSession.StartupStage.LOAD -> Stage.LOAD
            null -> Stage.PLAYBACK
        }
        failure(stage, "RECEIVER_PLAYBACK_ERROR", state, R.string.cast_playback_failed)
    }
    fun commandFailed(error: ReceiverError, state: CastSession.State? = null) = failure(Stage.COMMAND, error.name, state, R.string.cast_receiver_command_failed)
    fun commandFailed(error: Throwable, state: CastSession.State? = null) = failure(Stage.COMMAND, kind(error), state, R.string.cast_receiver_command_failed)

    fun startupTimedOut(stage: CastSession.StartupStage, state: CastSession.State) = when (stage) {
        CastSession.StartupStage.CONNECT -> failure(Stage.CONNECT, "TIMEOUT", state, R.string.cast_connection_timed_out)
        CastSession.StartupStage.RECONNECT -> failure(Stage.RECONNECT, "TIMEOUT", state, R.string.cast_reconnect_timed_out)
        CastSession.StartupStage.LOAD -> failure(Stage.LOAD, "TIMEOUT", state, R.string.cast_playback_timed_out)
    }

    private fun failure(stage: Stage, kind: String, state: CastSession.State?, @StringRes message: Int) {
        synchronized(this) {
            if (reported.size >= MAX_REPORTS_PER_ATTEMPT || !reported.add(stage to kind)) return
        }
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        val diagnostic = "protocol=${protocol.name} source=$source mime=$mime stage=$stage failure=$kind state=${state?.name ?: "UNKNOWN"} attempt=$attempt elapsedMs=$elapsed"
        report(
            ErrorInfo(
                arrayOf("Casting diagnostic: $diagnostic"),
                UserAction.PLAY_STREAM,
                "Cast playback [$diagnostic]",
                serviceId,
                message
            ),
            message
        )
    }

    private fun kind(error: Throwable): String = when (error) {
        is CastingDeviceException.FailedToSendCommand -> "FAILED_TO_SEND_COMMAND"
        is CastingDeviceException.MissingAddresses -> "MISSING_ADDRESSES"
        is CastingDeviceException.DeviceAlreadyStarted -> "DEVICE_ALREADY_STARTED"
        is CastingDeviceException.UnsupportedFeature -> "UNSUPPORTED_FEATURE"
        is IOException -> "IO_ERROR"
        is SecurityException -> "PERMISSION_ERROR"
        is IllegalArgumentException -> "INVALID_ARGUMENT"
        is IllegalStateException -> "INVALID_STATE"
        else -> "UNKNOWN"
    }

    private companion object {
        const val MAX_REPORTS_PER_ATTEMPT = 3
    }
}
