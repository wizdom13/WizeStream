/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.cast

import android.app.Application
import android.os.Looper
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.IOException
import java.time.Duration
import org.fcast.sender_sdk.ApplicationInfo
import org.fcast.sender_sdk.CastingDevice
import org.fcast.sender_sdk.DeviceConnectionState
import org.fcast.sender_sdk.DeviceEventHandler
import org.fcast.sender_sdk.DeviceInfo
import org.fcast.sender_sdk.IpAddr
import org.fcast.sender_sdk.LoadRequest
import org.fcast.sender_sdk.NoHandle
import org.fcast.sender_sdk.PlaybackState
import org.fcast.sender_sdk.ProtocolType
import org.fcast.sender_sdk.ReceiverError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.R
import org.schabi.newpipe.cast.CastLoadDiagnostics.SourceKind
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.extractor.stream.StreamInfo

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class CastLoadDiagnosticsTest {
    @Test
    fun reportsOnlyAllowlistedProtocolSourceAndFailureMetadata() {
        val reports = mutableListOf<ErrorInfo>()
        val diagnostics = CastLoadDiagnostics(ProtocolType.CHROMECAST, SourceKind.HLS, "application/vnd.apple.mpegurl; token=secret", 0) { report, _ -> reports += report }
        diagnostics.connectionFailed(IOException("https://media.test/watch?token=secret Authorization=secret 192.168.1.10"))

        val report = reports.single()
        val text = report.request + report.stackTraces.joinToString()
        assertTrue(report.isReportable)
        assertEquals(0, report.serviceId)
        assertTrue(text.contains("protocol=CHROMECAST source=HLS mime=HLS stage=CONNECT failure=IO_ERROR"))
        assertTrue(text.length < 512)
        listOf("https://", "secret", "Authorization", "192.168").forEach { assertFalse(text.contains(it)) }
        assertEquals(RuntimeEnvironment.getApplication().getString(R.string.cast_connection_report_failed), report.getMessage(RuntimeEnvironment.getApplication()))
    }

    @Test
    fun deduplicatesAndBoundsFailuresUntilTheNextLoadAttempt() {
        val reports = mutableListOf<ErrorInfo>()
        val diagnostics = CastLoadDiagnostics(ProtocolType.F_CAST, SourceKind.AUDIO, "untrusted-mime-secret", 0) { report, _ -> reports += report }
        repeat(5) { diagnostics.commandFailed(ReceiverError.UNSUPPORTED_FORMAT) }
        repeat(5) { diagnostics.playbackFailed() }
        diagnostics.loadFailed(IOException("secret"))
        diagnostics.connectionFailed(IllegalStateException("secret"))
        assertEquals(3, reports.size)
        assertTrue(reports.first().request.contains("mime=OTHER"))
        assertTrue(reports.first().request.contains("stage=COMMAND failure=UNSUPPORTED_FORMAT"))

        diagnostics.beginLoad()
        diagnostics.commandFailed(ReceiverError.UNSUPPORTED_FORMAT)
        assertEquals(4, reports.size)
    }

    @Test
    fun actualLoadFailuresRetireTheAttemptAndRemainReportableOnFreshRetry() {
        Fixture().use { f ->
            f.device.failure = IOException("https://media.test/?token=secret")
            f.handler.connectionStateChanged(f.connected)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, f.device.loads.size)
            assertEquals(1, f.reports.size)
            assertTrue(f.reports.single().request.contains("stage=LOAD failure=IO_ERROR"))
            assertEquals(0, f.confirmations)

            f.handler.playbackStateChanged(PlaybackState.PLAYING)
            f.handler.connectionStateChanged(f.connected)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, f.confirmations)
            assertFalse(FCastManager.isCasting())
            assertEquals(1, f.device.loads.size)
            f.restart()
            f.handler.connectionStateChanged(f.connected)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2, f.reports.size)
        }
    }

    @Test
    fun receiverErrorsAreVisibleWithoutCopyingReceiverTextOrPausingThePhone() {
        Fixture().use { f ->
            f.handler.commandError(ReceiverError.UNSUPPORTED_FORMAT)
            f.handler.commandError(ReceiverError.UNSUPPORTED_FORMAT)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, f.reports.size)
            f.restart()
            f.handler.playbackError("receiver-secret https://media.test/?token=secret")
            f.handler.playbackStateChanged(PlaybackState.PLAYING)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2, f.reports.size)
            assertEquals(0, f.confirmations)
            assertTrue(f.reports.first().request.contains("failure=UNSUPPORTED_FORMAT"))
            assertTrue(f.reports.last().request.contains("stage=CONNECT failure=RECEIVER_PLAYBACK_ERROR"))
            f.reports.forEach { report ->
                assertFalse((report.request + report.stackTraces.joinToString()).contains("secret"))
            }
        }
    }

    @Test
    fun aSuccessfulLoadStillWaitsForPlayingBeforePausingLocalPlaybackOnce() {
        Fixture().use { f ->
            f.handler.connectionStateChanged(f.connected)
            shadowOf(Looper.getMainLooper()).idle()
            val request = f.device.loads.single() as LoadRequest.Video
            assertEquals("https://media.test/?token=secret", request.url)
            assertEquals(12.5, request.resumePosition!!, 0.0)
            assertEquals(0, f.confirmations)
            f.handler.playbackStateChanged(PlaybackState.BUFFERING)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, f.confirmations)

            repeat(2) { f.handler.playbackStateChanged(PlaybackState.PLAYING) }
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, f.confirmations)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
            assertTrue(f.reports.isEmpty())
            assertTrue(FCastManager.isCasting())
        }
    }

    @Test
    fun queuedCallbacksFromAReplacedAttemptCannotLoadReportOrConfirmHandoff() {
        Fixture().use { old ->
            old.handler.connectionStateChanged(old.connected)
            Fixture().use { current ->
                old.handler.commandError(ReceiverError.RESOURCE_NOT_FOUND)
                old.handler.playbackError("stale error")
                old.handler.playbackStateChanged(PlaybackState.PLAYING)
                old.handler.connectionStateChanged(old.connected)
                current.handler.connectionStateChanged(current.connected)
                current.handler.playbackStateChanged(PlaybackState.PLAYING)
                shadowOf(Looper.getMainLooper()).idle()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
                assertTrue(old.reports.isEmpty())
                assertTrue(old.device.loads.isEmpty())
                assertEquals(0, old.confirmations)
                assertEquals(1, old.device.disconnects)
                assertTrue(current.reports.isEmpty())
                assertEquals(1, current.device.loads.size)
                assertEquals(1, current.confirmations)
                assertTrue(FCastManager.isCasting())
            }
        }
    }

    @Test
    fun readyDeviceWithoutConnectionCallbacksTimesOutAndLeavesThePhonePlaying() {
        Fixture().use { f ->
            assertTrue(f.device.isReady())
            assertFalse(FCastManager.isCasting())
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CastSession.CHROMECAST_CONNECT_TIMEOUT_MILLIS))
            assertEquals(1, f.reports.size)
            assertTrue(f.reports.single().request.contains("stage=CONNECT failure=TIMEOUT state=CONNECTING"))
            assertEquals(1, f.device.disconnects)
            f.handler.connectionStateChanged(f.connected)
            f.handler.playbackStateChanged(PlaybackState.PLAYING)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(f.device.loads.isEmpty())
            assertEquals(0, f.confirmations)
            assertFalse(FCastManager.isCasting())
        }
    }

    @Test
    fun acceptedLoadWithoutPlayingReportsItsLastStateAndCancelsLateHandoff() {
        Fixture().use { f ->
            f.handler.connectionStateChanged(f.connected)
            f.handler.playbackStateChanged(PlaybackState.BUFFERING)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(FCastManager.isCasting())
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CastSession.LOAD_TIMEOUT_MILLIS))
            assertEquals(1, f.reports.size)
            assertTrue(f.reports.single().request.contains("stage=LOAD failure=TIMEOUT state=BUFFERING"))
            f.handler.playbackStateChanged(PlaybackState.PLAYING)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, f.confirmations)
            assertFalse(FCastManager.isCasting())
            assertEquals(1, f.device.disconnects)
        }
    }

    @Test
    fun receiverStopRetiresAnUnstartedLoadAndIgnoresLatePlayback() {
        Fixture().use { f ->
            f.handler.connectionStateChanged(f.connected)
            f.handler.playbackStopped()
            f.handler.playbackStateChanged(PlaybackState.PLAYING)
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
            assertFalse(FCastManager.isCasting())
            assertEquals(0, f.confirmations)
            assertEquals(1, f.device.disconnects)
            assertTrue(f.reports.isEmpty())
        }
    }

    @Test
    fun disconnectCancelsBothPhasesAndIgnoresLateErrors() {
        listOf(false, true).forEach { connected ->
            Fixture().use { f ->
                if (connected) f.handler.connectionStateChanged(f.connected)
                f.handler.connectionStateChanged(DeviceConnectionState.Disconnected)
                f.handler.commandError(ReceiverError.RESOURCE_NOT_FOUND)
                f.handler.playbackStateChanged(PlaybackState.PLAYING)
                shadowOf(Looper.getMainLooper()).idle()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
                assertTrue(f.reports.isEmpty())
                assertEquals(0, f.confirmations)
                assertFalse(FCastManager.isCasting())
            }
        }
    }

    @Test
    fun reconnectChangesConnectionStateAndLoadsOnlyOncePerConnectionCycle() {
        Fixture().use { f ->
            f.handler.connectionStateChanged(f.connected)
            f.handler.connectionStateChanged(f.connected)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, f.device.loads.size)
            f.handler.connectionStateChanged(DeviceConnectionState.Reconnecting)
            f.handler.playbackStateChanged(PlaybackState.PLAYING)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(FCastManager.isCasting())
            assertEquals(0, f.confirmations)
            f.handler.connectionStateChanged(f.connected)
            f.handler.playbackStateChanged(PlaybackState.PLAYING)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(FCastManager.isCasting())
            assertEquals(2, f.device.loads.size)
            assertEquals(1, f.confirmations)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
            assertTrue(f.reports.isEmpty())
        }
    }

    @Test
    fun timeoutReportsUseOnlyAllowlistedStateAndSourceMetadata() {
        val reports = mutableListOf<ErrorInfo>()
        val diagnostics = CastLoadDiagnostics(ProtocolType.CHROMECAST, SourceKind.HLS, "application/vnd.apple.mpegurl; token=secret", 0) { report, _ -> reports += report }
        diagnostics.startupTimedOut(CastSession.StartupStage.LOAD, CastSession.State.BUFFERING)
        diagnostics.startupTimedOut(CastSession.StartupStage.LOAD, CastSession.State.PAUSED)
        val text = reports.single().request + reports.single().stackTraces.joinToString()
        assertTrue(text.contains("protocol=CHROMECAST source=HLS mime=HLS stage=LOAD failure=TIMEOUT state=BUFFERING"))
        assertTrue(text.length < 512)
        listOf("https://", "secret", "Authorization", "Private TV", "192.168").forEach { assertFalse(text.contains(it)) }
        assertEquals(RuntimeEnvironment.getApplication().getString(R.string.cast_playback_timed_out), reports.single().getMessage(RuntimeEnvironment.getApplication()))
    }

    @Test
    fun receiverStopDuringStartupCancelsTimeoutAndLocalHandoff() {
        Fixture().use { f ->
            f.handler.connectionStateChanged(f.connected)
            f.handler.playbackStopped()
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
            f.handler.playbackStateChanged(PlaybackState.PLAYING)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(f.reports.isEmpty())
            assertEquals(0, f.confirmations)
        }
    }

    @Test
    fun openControlsFollowRealConnectionAndPlaybackStateThenDismissOnFailure() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).also { it.get().setTheme(R.style.LightTheme) }.setup()
        try {
            Fixture().use { f ->
                FCastManager.showDevicePicker(activity.get(), StreamInfo(0, "test", "https://example.com/watch", "test"), null)
                val dialog = ShadowDialog.getLatestDialog() as AlertDialog
                fun title() = dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)!!.text.toString()
                fun labels() = (0 until dialog.listView.adapter.count).map { dialog.listView.adapter.getItem(it).toString() }
                assertEquals(activity.get().getString(R.string.cast_connecting, "Private TV name"), title())
                assertEquals(listOf(activity.get().getString(R.string.stop_casting), activity.get().getString(R.string.change_tv)), labels())
                f.handler.connectionStateChanged(f.connected)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(activity.get().getString(R.string.cast_loading, "Private TV name"), title())
                assertEquals(2, labels().size)
                f.handler.playbackStateChanged(PlaybackState.PLAYING)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(activity.get().getString(R.string.casting_to, "Private TV name"), title())
                assertEquals(activity.get().getString(R.string.pause), labels().first())
                f.handler.playbackStateChanged(PlaybackState.PAUSED)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(activity.get().getString(R.string.play), labels().first())
                f.handler.connectionStateChanged(DeviceConnectionState.Reconnecting)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(activity.get().getString(R.string.cast_reconnecting, "Private TV name"), title())
                assertEquals(2, labels().size)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CastSession.CHROMECAST_CONNECT_TIMEOUT_MILLIS))
                assertFalse(dialog.isShowing)
                assertEquals(1, f.reports.size)
                assertEquals(1, f.confirmations)
            }
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun stoppingFromPendingControlsCancelsTheAttemptWithoutAnErrorOrHandoff() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).also { it.get().setTheme(R.style.LightTheme) }.setup()
        try {
            Fixture().use { f ->
                FCastManager.showDevicePicker(activity.get(), StreamInfo(0, "test", "https://example.com/watch", "test"), null)
                val dialog = ShadowDialog.getLatestDialog() as AlertDialog
                dialog.listView.performItemClick(null, 0, 0)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(1, f.device.stops)
                assertEquals(1, f.device.disconnects)
                f.handler.connectionStateChanged(f.connected)
                f.handler.playbackStateChanged(PlaybackState.PLAYING)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
                assertFalse(FCastManager.isCasting())
                assertTrue(f.reports.isEmpty())
                assertEquals(0, f.confirmations)
            }
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test
    fun retryUsesFreshAddressAndRetiresOldCallbacksBeforePlaybackHandoff() {
        Fixture().use { f ->
            val first = f.handler
            val updated = f.selected.copy(addresses = listOf(IpAddr.V4(127u, 0u, 0u, 2u)))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(29))
            assertEquals(0, f.replacements.size)
            f.discovered = listOf(updated)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertEquals(listOf(updated), f.replacements)
            assertEquals(1, f.device.disconnects)
            assertTrue(f.reports.isEmpty())
            first.connectionStateChanged(f.connected)
            first.playbackStateChanged(PlaybackState.PLAYING)
            first.connectionStateChanged(DeviceConnectionState.Disconnected)
            first.playbackError("stale")
            val retry = requireNotNull(f.replacement.listener)
            repeat(2) { retry.connectionStateChanged(f.connected) }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(f.device.loads.isEmpty())
            val request = f.replacement.loads.single() as LoadRequest.Video
            assertEquals(12.5, request.resumePosition!!, 0.0)
            assertEquals(0, f.confirmations)
            assertTrue(FCastManager.isCasting())
            retry.playbackStateChanged(PlaybackState.PLAYING)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
            assertEquals(1, f.confirmations)
            assertTrue(f.reports.isEmpty())
        }
    }

    @Test
    fun onlyOneRetryAndOneSanitizedTimeoutReport() {
        Fixture().use { f ->
            f.discovered = listOf(f.selected)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
            assertEquals(1, f.replacements.size)
            assertEquals(1, f.replacement.disconnects)
            assertEquals(0, f.confirmations)
            val report = f.reports.single().request
            assertTrue(report.contains("stage=RECONNECT failure=TIMEOUT state=CONNECTING attempt=2 elapsedMs=60000"))
            listOf("secret", "Private TV", "127.0", "https://").forEach { assertFalse(report.contains(it)) }
        }
    }

    @Test
    fun retrySkipsMissingAmbiguousUnresolvedOrDifferentReceivers() {
        Fixture().use { f ->
            val selected = f.selected
            val other = selected.copy(txtRecords = mapOf("id" to "different"))
            val unresolved = selected.copy(addresses = emptyList())
            val fcast = selected.copy(protocol = ProtocolType.F_CAST)
            val noId = selected.copy(txtRecords = emptyMap())
            val moved = noId.copy(addresses = listOf(IpAddr.V4(127u, 0u, 0u, 2u)))
            assertEquals(null, FCastManager.refreshedReceiver(selected, listOf(other, unresolved, fcast)))
            assertEquals(null, FCastManager.refreshedReceiver(selected, listOf(selected, selected)))
            assertEquals(null, FCastManager.refreshedReceiver(noId, listOf(moved)))
            assertEquals(noId, FCastManager.refreshedReceiver(noId, listOf(noId)))
            f.discovered = listOf(other)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30))
            assertTrue(f.replacements.isEmpty())
            assertTrue(f.reports.single().request.contains("stage=CONNECT failure=TIMEOUT"))
        }
    }

    @Test
    fun thrownRetryFailureRetiresBothTransportsAndReportsOnce() {
        Fixture().use { f ->
            f.discovered = listOf(f.selected)
            f.replacement.connectFailure = IOException("secret")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
            assertEquals(1, f.device.disconnects)
            assertEquals(1, f.replacement.disconnects)
            val request = f.reports.single().request
            assertTrue(request.contains("stage=RECONNECT failure=IO_ERROR"))
            assertFalse(request.contains("secret"))
            assertEquals(0, f.confirmations)
        }
    }

    @Test
    fun receiverErrorsDistinguishStartupFromPlayback() {
        listOf(false, true).forEach { played ->
            Fixture().use { f ->
                f.handler.connectionStateChanged(f.connected)
                if (played) f.handler.playbackStateChanged(PlaybackState.PLAYING)
                f.handler.playbackError("private receiver text")
                shadowOf(Looper.getMainLooper()).idle()
                val stage = if (played) "PLAYBACK" else "LOAD"
                assertTrue(f.reports.single().request.contains("stage=$stage failure=RECEIVER_PLAYBACK_ERROR"))
            }
        }
    }

    private class Fixture : AutoCloseable {
        val device = FakeDevice()
        val reports = mutableListOf<ErrorInfo>()
        var confirmations = 0
        private val address = IpAddr.V4(127u, 0u, 0u, 1u)
        val connected = DeviceConnectionState.Connected(address, address, null)
        val selected = DeviceInfo("Private TV name", ProtocolType.CHROMECAST, listOf(address), 8009u, mapOf("id" to "secret"))
        var discovered = emptyList<DeviceInfo>()
        val replacements = mutableListOf<DeviceInfo>()
        val replacement = FakeDevice()
        lateinit var handler: DeviceEventHandler
            private set

        init {
            restart()
        }

        fun restart() {
            handler = FCastManager.startSession(
                RuntimeEnvironment.getApplication(),
                device,
                selected,
                FCastManager.CastSource("https://media.test/?token=secret", "application/vnd.apple.mpegurl", SourceKind.HLS, 0),
                PlaybackHandoff({ 12.5 }) { confirmations++ },
                CastLoadDiagnostics(ProtocolType.CHROMECAST, SourceKind.HLS, "application/vnd.apple.mpegurl", 0) { report, _ -> reports += report },
                { discovered },
                { refreshed ->
                    replacements += refreshed
                    replacement
                }
            )
        }

        override fun close() {
            (replacement.listener ?: handler).connectionStateChanged(DeviceConnectionState.Disconnected)
            shadowOf(Looper.getMainLooper()).idle()
            replacement.close()
            device.close()
        }
    }

    /** The SDK's explicit test constructor avoids loading or calling its native transport. */
    private class FakeDevice : CastingDevice(NoHandle) {
        val loads = mutableListOf<LoadRequest>()
        var failure: IOException? = null
        var disconnects = 0
        var stops = 0

        var listener: DeviceEventHandler? = null
        var connectFailure: IOException? = null
        override fun connect(appInfo: ApplicationInfo?, eventHandler: DeviceEventHandler, reconnectIntervalMillis: ULong) {
            listener = eventHandler
            connectFailure?.let { throw it }
        }

        override fun isReady(): Boolean = true
        override fun disconnect() {
            disconnects++
        }
        override fun stopPlayback() {
            stops++
        }

        override fun load(request: LoadRequest, progressUpdateIntervalMillis: ULong?) {
            loads += request
            failure?.let { throw it }
        }
    }
}
