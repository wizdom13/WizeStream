package org.schabi.newpipe.cast

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.concurrent.CopyOnWriteArraySet
import org.fcast.sender_sdk.ApplicationInfo
import org.fcast.sender_sdk.CastContext
import org.fcast.sender_sdk.CastingDevice
import org.fcast.sender_sdk.DeviceConnectionState
import org.fcast.sender_sdk.DeviceDiscovererEventHandler
import org.fcast.sender_sdk.DeviceEventHandler
import org.fcast.sender_sdk.DeviceInfo
import org.fcast.sender_sdk.LoadRequest
import org.fcast.sender_sdk.MediaTrack
import org.fcast.sender_sdk.MediaTrackType
import org.fcast.sender_sdk.NsdDeviceDiscoverer
import org.fcast.sender_sdk.PlaybackState
import org.fcast.sender_sdk.ProtocolType
import org.fcast.sender_sdk.QueueState
import org.fcast.sender_sdk.ReceiverError
import org.fcast.sender_sdk.Source
import org.fcast.sender_sdk.TrackList
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.R
import org.schabi.newpipe.cast.CastLoadDiagnostics.SourceKind
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.util.ListHelper
import org.schabi.newpipe.util.StreamTypeUtil
import org.schabi.newpipe.util.external_communication.ShareUtils
import org.schabi.newpipe.util.external_communication.TubeBeamUtils
import org.schabi.newpipe.util.external_communication.YtFifoUtils

/** Application-scoped discovery and playback handoff for FCast-compatible TV receivers. */
object FCastManager {
    private const val TAG = "FCastManager"
    private const val RECEIVER_URL = "https://fcast.org"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val castContext by lazy { CastContext() }
    private val devices = linkedMapOf<String, DeviceInfo>()
    private val observers = CopyOnWriteArraySet<(List<DeviceInfo>) -> Unit>()
    private val sessionObservers = CopyOnWriteArraySet<() -> Unit>()
    private var discoverer: NsdDeviceDiscoverer? = null

    @Volatile
    private var activeSession: ActiveSession? = null

    @JvmStatic
    fun isAvailable(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    /** Local timeline actions must not imply that they control the connected receiver. */
    fun isCasting(): Boolean = activeSession?.startup?.isConnected == true

    /** Observe receiver connection changes without retaining a player UI after it is destroyed. */
    fun observeSession(listener: () -> Unit): AutoCloseable {
        sessionObservers.add(listener)
        return AutoCloseable { sessionObservers.remove(listener) }
    }

    private fun notifySessionChanged() {
        mainHandler.post { sessionObservers.forEach { it() } }
    }

    @JvmStatic
    fun canCast(context: Context, info: StreamInfo): Boolean = isAvailable() && selectSource(context, info) != null

    /** Whether TubeBeam is installed and can forward this stream to SmartTube on an Android TV. */
    @JvmStatic
    fun canSendToTv(context: Context, info: StreamInfo): Boolean = TubeBeamUtils.shouldShowSendToTv(context, info.serviceId)

    /** Whether a yt-fifo server is configured, so the stream's audio can be played on the home audio system. */
    @JvmStatic
    fun canSendToHomeAudio(context: Context): Boolean = YtFifoUtils.shouldShowHomeAudio(context)

    /** Keep the details and player actions on the same supported receiver/handoff path. */
    @JvmStatic
    fun canShowDevicePicker(context: Context, info: StreamInfo): Boolean = canCast(context, info) || canSendToTv(context, info) || canSendToHomeAudio(context)

    @JvmStatic
    fun showDevicePicker(context: Context, info: StreamInfo, localPlayer: Player?) {
        if (!isAvailable() && !canSendToTv(context, info) && !canSendToHomeAudio(context)) return
        val session = activeSession
        if (session != null) {
            showActiveControls(context, info, localPlayer, session)
            return
        }
        showAvailableDevices(context, info, localPlayer)
    }

    private fun homeAudioRows(context: Context, info: StreamInfo): List<FixedRow> {
        if (!canSendToHomeAudio(context)) return emptyList()
        return listOf(
            FixedRow(context.getString(R.string.play_on_home_audio_title)) {
                YtFifoUtils.sendToHomeAudio(context, info.url, true)
            },
            FixedRow(context.getString(R.string.queue_on_home_audio_title)) {
                YtFifoUtils.sendToHomeAudio(context, info.url, false)
            }
        )
    }

    private fun showAvailableDevices(context: Context, info: StreamInfo, localPlayer: Player?) {
        val source = if (isAvailable()) selectSource(context, info) else null
        // External handoffs (TubeBeam, home audio) are fixed rows at the top of the list; discovered
        // receivers follow them.
        val tubeBeam = canSendToTv(context, info)
        val fixedRows = mutableListOf<FixedRow>()
        if (tubeBeam) {
            fixedRows += FixedRow(context.getString(R.string.send_to_tv_title)) { sendToTubeBeam(context, info, localPlayer) }
        }
        fixedRows.addAll(homeAudioRows(context, info))
        if (source == null && fixedRows.isEmpty()) {
            Toast.makeText(context, R.string.cast_no_compatible_stream, Toast.LENGTH_LONG).show()
            return
        }

        if (source != null) startDiscovery(context.applicationContext)
        val availableDevices = mutableListOf<DeviceInfo>()
        val labels = mutableListOf<String>()
        val adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, labels)
        lateinit var observer: (List<DeviceInfo>) -> Unit
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.cast_to_tv)
            .setAdapter(adapter) { _, position ->
                if (position < fixedRows.size) {
                    fixedRows[position].action()
                } else if (source != null) {
                    availableDevices.getOrNull(position - fixedRows.size)?.let {
                        val receiverSource = selectSource(context, info, it.protocol != ProtocolType.F_CAST) ?: source
                        connect(context, it, receiverSource, createPlaybackHandoff(info, localPlayer))
                    }
                }
            }
            .setNeutralButton(R.string.cast_receiver_help) { _, _ ->
                if (!tubeBeam) {
                    ShareUtils.openUrlInApp(context, RECEIVER_URL)
                } else {
                    MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.cast_receiver_help)
                        .setMessage(R.string.tubebeam_setup_help)
                        .setPositiveButton(R.string.tubebeam_app_name) { _, _ ->
                            ShareUtils.openUrlInApp(context, "https://github.com/jagjordi/tubebeam#tv-setup-once-per-tv")
                        }
                        .setNeutralButton(R.string.tubebeam_fcast_help) { _, _ ->
                            ShareUtils.openUrlInApp(context, RECEIVER_URL)
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .create()

        observer = { currentDevices ->
            availableDevices.clear()
            if (source != null) availableDevices.addAll(currentDevices.filter(::isResolved))
            labels.clear()
            labels.addAll(fixedRows.map { it.label })
            labels.addAll(availableDevices.map(::deviceLabel))
            adapter.notifyDataSetChanged()
            dialog.setTitle(
                if (source != null && availableDevices.isEmpty()) {
                    R.string.cast_searching
                } else {
                    R.string.cast_to_tv
                }
            )
        }
        observers.add(observer)
        dialog.setOnDismissListener { observers.remove(observer) }
        dialog.show()
        observer(snapshot())
    }

    @Synchronized
    private fun startDiscovery(context: Context) {
        if (discoverer != null) return
        discoverer =
            NsdDeviceDiscoverer(
                context,
                object : DeviceDiscovererEventHandler {
                    override fun deviceAvailable(deviceInfo: DeviceInfo) = updateDevice(deviceInfo)

                    override fun deviceChanged(deviceInfo: DeviceInfo) = updateDevice(deviceInfo)

                    override fun deviceRemoved(deviceName: String) {
                        synchronized(this@FCastManager) {
                            devices.remove(deviceName)
                        }
                        publishDevices()
                    }
                }
            )
    }

    private fun updateDevice(deviceInfo: DeviceInfo) {
        synchronized(this) {
            devices[deviceInfo.name] = deviceInfo
        }
        publishDevices()
    }

    private fun publishDevices() {
        val current = snapshot()
        mainHandler.post { observers.forEach { it(current) } }
    }

    @Synchronized
    private fun snapshot(): List<DeviceInfo> = devices.values.sortedBy { it.name.lowercase() }

    private fun connect(
        context: Context,
        deviceInfo: DeviceInfo,
        source: CastSource,
        handoff: PlaybackHandoff?
    ) {
        val applicationContext = context.applicationContext
        val diagnostics = CastLoadDiagnostics(deviceInfo.protocol, source.kind, source.contentType, source.serviceId) { report, message ->
            Log.e(TAG, report.request)
            mainHandler.post { ErrorUtil.createNotification(applicationContext, report, message) }
        }
        Toast.makeText(
            context,
            context.getString(R.string.cast_connecting, deviceInfo.name),
            Toast.LENGTH_SHORT
        ).show()
        runCatching {
            val device = castContext.createDeviceFromInfo(deviceInfo)
            val handler = startSession(
                context.applicationContext,
                device,
                deviceInfo,
                source,
                handoff,
                diagnostics
            )
            connectDevice(device, handler)
        }.onFailure {
            handoff?.cancel()
            val session = activeSession?.takeIf { session -> session.diagnostics === diagnostics }
            if (session != null) {
                failSession(session) { state -> diagnostics.connectionFailed(it, state) }
            } else {
                diagnostics.connectionFailed(it, CastSession.State.CONNECTING)
            }
        }
    }

    private fun connectDevice(device: CastingDevice, handler: DeviceEventHandler) {
        device.connect(
            ApplicationInfo(
                "WizeStream",
                BuildConfig.VERSION_NAME,
                "${Build.MANUFACTURER} ${Build.MODEL}"
            ),
            handler,
            1000uL
        )
    }

    private fun showActiveControls(
        context: Context,
        info: StreamInfo,
        localPlayer: Player?,
        session: ActiveSession
    ) {
        val actions = mutableListOf<FixedRow>()
        val labels = mutableListOf<String>()
        val adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, labels)
        val dialog = MaterialAlertDialogBuilder(context)
            .setAdapter(adapter) { _, position -> actions.getOrNull(position)?.action?.invoke() }
            .setNegativeButton(R.string.cancel, null)
            .create()
        val observer: () -> Unit = {
            if (activeSession !== session) {
                dialog.dismiss()
            } else {
                actions.clear()
                if (session.startup.isConnected && !session.startup.isStarting) {
                    val playPauseLabel = if (session.startup.state == CastSession.State.PLAYING) R.string.pause else R.string.play
                    actions += FixedRow(context.getString(playPauseLabel)) {
                        if (activeSession === session && session.startup.isConnected) {
                            runCatching {
                                if (session.startup.state == CastSession.State.PLAYING) session.device.pausePlayback() else session.device.resumePlayback()
                            }.onFailure { error -> failSession(session) { state -> session.diagnostics.commandFailed(error, state) } }
                        }
                    }
                }
                actions += FixedRow(context.getString(R.string.stop_casting)) { finishSession(session, stopPlayback = true) }
                actions += FixedRow(context.getString(R.string.change_tv)) {
                    if (activeSession === session) {
                        finishSession(session)
                        showAvailableDevices(context, info, localPlayer)
                    }
                }
                actions.addAll(homeAudioRows(context, info))
                val title = when {
                    session.startup.startupStage == CastSession.StartupStage.RECONNECT -> R.string.cast_reconnecting
                    !session.startup.isConnected -> R.string.cast_connecting
                    session.startup.isStarting -> R.string.cast_loading
                    else -> R.string.casting_to
                }
                dialog.setTitle(context.getString(title, session.name))
                labels.clear()
                labels.addAll(actions.map { it.label })
                adapter.notifyDataSetChanged()
            }
        }
        sessionObservers.add(observer)
        dialog.setOnDismissListener { sessionObservers.remove(observer) }
        observer()
        dialog.show()
        dialog.window?.decorView?.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                view.removeOnAttachStateChangeListener(this)
                sessionObservers.remove(observer)
            }
        })
    }

    /** Prepare one attempt before calling the SDK, including its initial connection deadline. */
    internal fun startSession(
        context: Context,
        device: CastingDevice,
        deviceInfo: DeviceInfo,
        source: CastSource,
        handoff: PlaybackHandoff?,
        diagnostics: CastLoadDiagnostics,
        discovered: () -> List<DeviceInfo> = ::snapshot,
        createDevice: (DeviceInfo) -> CastingDevice = { castContext.createDeviceFromInfo(it) }
    ): DeviceEventHandler {
        activeSession?.let { finishSession(it) }
        lateinit var session: ActiveSession
        val startup = CastSession(
            handoff,
            SystemClock::elapsedRealtime,
            { delay, action ->
                val callback = Runnable { if (activeSession === session) action() }
                mainHandler.postDelayed(callback, delay)
                AutoCloseable { mainHandler.removeCallbacks(callback) }
            },
            { if (activeSession === session) notifySessionChanged() },
            { stage, state ->
                if (activeSession === session) {
                    diagnostics.startupTimedOut(stage, state)
                    finishSession(session)
                }
            },
            chromecast = deviceInfo.protocol == ProtocolType.CHROMECAST,
            retryConnection = {
                val refreshed = refreshedReceiver(deviceInfo, discovered())
                if (activeSession !== session || refreshed == null) {
                    false
                } else {
                    diagnostics.beginRetry()
                    try {
                        val replacement = createDevice(refreshed)
                        val old = session.device
                        session.device = replacement
                        session.handler = eventHandler(context, session, source)
                        runCatching { old.disconnect() }
                        showToast(context, context.getString(R.string.cast_reconnecting, session.name))
                        connectDevice(replacement, session.handler)
                        true
                    } catch (error: Exception) {
                        failSession(session) { state -> diagnostics.reconnectFailed(error, state) }
                        false
                    }
                }
            }
        )
        session = ActiveSession(device, deviceInfo.name, startup, diagnostics)
        session.handler = eventHandler(context, session, source)
        activeSession = session
        startup.start()
        return session.handler
    }

    /** Read ongoing discovery again. A friendly name alone cannot identify a TV. */
    internal fun refreshedReceiver(selected: DeviceInfo, current: List<DeviceInfo>): DeviceInfo? {
        if (selected.protocol != ProtocolType.CHROMECAST) return null
        val id = selected.txtRecords["id"]?.takeIf { it.isNotBlank() }
        return current.singleOrNull { candidate ->
            candidate.protocol == selected.protocol && isResolved(candidate) &&
                if (id != null) {
                    candidate.txtRecords["id"] == id
                } else {
                    candidate.name == selected.name && candidate.port == selected.port &&
                        candidate.addresses.any { it in selected.addresses }
                }
        }
    }

    private fun eventHandler(context: Context, session: ActiveSession, source: CastSource): DeviceEventHandler {
        val startup = session.startup
        val diagnostics = session.diagnostics
        val device = session.device
        return object : DeviceEventHandler {
            private fun dispatch(action: () -> Unit) {
                mainHandler.post { if (activeSession === session && session.handler === this) action() }
            }

            override fun connectionStateChanged(state: DeviceConnectionState) = dispatch {
                when (state) {
                    is DeviceConnectionState.Connected -> if (startup.connected()) {
                        showToast(context, context.getString(R.string.cast_loading, session.name))
                        diagnostics.beginLoad()
                        runCatching {
                            device.load(
                                LoadRequest.Video(
                                    contentType = source.contentType,
                                    url = source.url,
                                    resumePosition = startup.resumePositionSeconds(),
                                    speed = null,
                                    volume = null,
                                    metadata = null,
                                    requestHeaders = null
                                ),
                                500uL
                            )
                        }.onFailure { error -> failSession(session) { last -> diagnostics.loadFailed(error, last) } }
                    }

                    DeviceConnectionState.Disconnected -> finishSession(session, disconnectDevice = false)

                    DeviceConnectionState.Connecting -> startup.connecting()

                    DeviceConnectionState.Reconnecting -> startup.connecting(reconnecting = true)
                }
            }

            override fun volumeChanged(volume: Double) = Unit
            override fun timeChanged(time: Double) = Unit
            override fun playbackStateChanged(state: PlaybackState) = dispatch {
                val starting = startup.isStarting
                startup.playback(
                    when (state) {
                        PlaybackState.PLAYING -> CastSession.State.PLAYING
                        PlaybackState.BUFFERING -> CastSession.State.BUFFERING
                        PlaybackState.PAUSED -> CastSession.State.PAUSED
                        PlaybackState.IDLE -> CastSession.State.IDLE
                        PlaybackState.ENDED -> CastSession.State.ENDED
                    }
                )
                if (starting && startup.state == CastSession.State.PLAYING) showToast(context, context.getString(R.string.cast_connected, session.name))
            }
            override fun durationChanged(duration: Double) = Unit
            override fun speedChanged(speed: Double) = Unit
            override fun sourceChanged(source: Source) = Unit
            override fun playbackError(message: String) = dispatch {
                val phase = startup.startupStage
                failSession(session) { state -> diagnostics.playbackFailed(state, phase) }
            }
            override fun tracksAvailable(tracks: List<MediaTrack>) = Unit
            override fun trackSelected(id: UInt?, typ: MediaTrackType) = Unit
            override fun playbackStopped() = dispatch { finishSession(session) }
            override fun tracksChanged(tracks: TrackList) = Unit
            override fun queueChanged(queue: QueueState) = Unit
            override fun commandError(error: ReceiverError) = dispatch { failSession(session) { state -> diagnostics.commandFailed(error, state) } }
        }
    }

    /** TubeBeam cannot confirm remote playback: cancellation and failures must leave audio alone. */
    internal fun sendToTubeBeam(context: Context, info: StreamInfo, localPlayer: Player?): Boolean {
        val position = if (localPlayer != null && isSameStream(localPlayer, info) &&
            !StreamTypeUtil.isLiveStream(info.streamType) && !localPlayer.exoPlayerIsNull()
        ) {
            localPlayer.exoPlayer.currentPosition.coerceAtLeast(0L)
        } else {
            null
        }
        return TubeBeamUtils.sendToTv(context, info.url, position)
    }

    private fun createPlaybackHandoff(info: StreamInfo, player: Player?): PlaybackHandoff? {
        if (player == null || !isSameStream(player, info)) return null

        return PlaybackHandoff(
            resumePositionProvider = {
                if (!StreamTypeUtil.isLiveStream(info.streamType) &&
                    isSameStream(player, info) &&
                    !player.exoPlayerIsNull()
                ) {
                    player.exoPlayer.currentPosition.coerceAtLeast(0L) / 1000.0
                } else {
                    0.0
                }
            },
            remotePlaybackStarted = {
                if (isSameStream(player, info) && player.isPlaying) player.pause()
            }
        )
    }

    private fun isSameStream(player: Player, info: StreamInfo): Boolean = player.currentStreamInfo
        .filter { current ->
            current.serviceId == info.serviceId && current.url == info.url
        }
        .isPresent

    private fun selectSource(
        context: Context,
        info: StreamInfo,
        preferProgressiveMp4: Boolean = false
    ): CastSource? = CastSourceSelector.select(info, preferProgressiveMp4) { streams ->
        ListHelper.getDefaultResolutionIndex(context, streams)
    }

    private fun isResolved(deviceInfo: DeviceInfo): Boolean = deviceInfo.port != 0.toUShort() && deviceInfo.addresses.isNotEmpty()

    private fun deviceLabel(deviceInfo: DeviceInfo): String {
        val protocol = if (deviceInfo.protocol == ProtocolType.F_CAST) "FCast" else "Cast"
        return "${deviceInfo.name} · $protocol"
    }

    private fun showToast(context: Context, message: String) {
        mainHandler.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }

    private fun failSession(session: ActiveSession, report: (CastSession.State) -> Unit) {
        if (activeSession !== session) return
        val state = session.startup.fail() ?: return
        report(state)
        finishSession(session)
    }

    private fun finishSession(session: ActiveSession, stopPlayback: Boolean = false, disconnectDevice: Boolean = true) {
        if (activeSession !== session) return
        // Retire identity first: disconnect can synchronously deliver another SDK callback.
        activeSession = null
        session.startup.disconnect()
        if (stopPlayback) runCatching { session.device.stopPlayback() }
        if (disconnectDevice) runCatching { session.device.disconnect() }
        notifySessionChanged()
    }

    private class ActiveSession(
        var device: CastingDevice,
        val name: String,
        val startup: CastSession,
        val diagnostics: CastLoadDiagnostics
    ) {
        lateinit var handler: DeviceEventHandler
    }

    internal data class CastSource(val url: String, val contentType: String, val kind: SourceKind, val serviceId: Int)

    /** A picker entry that is not a discovered receiver. */
    private class FixedRow(val label: String, val action: () -> Unit)
}
