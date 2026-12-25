/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.settings

import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.PlayerView
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.AppPlaybackMute
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.MediaKind
import org.schabi.newpipe.plugin.PluginSandboxExtractorWire.Operation
import org.schabi.newpipe.plugin.PluginSandboxHostSession
import org.schabi.newpipe.plugin.PluginSandboxStreamSession
import org.schabi.newpipe.profiles.KidsMode

/** Keep isolated media and listing handles out of the ordinary player, queue and saved state. */
@RequiresApi(Build.VERSION_CODES.R)
internal class IsolatedPluginBrowser private constructor(owner: PluginServiceSettingsFragment, private val pluginId: String) :
    DefaultLifecycleObserver {
    private val context = owner.requireContext()
    private val lifecycle = owner.viewLifecycleOwner.lifecycle
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val closed = AtomicBoolean()
    private val session = AtomicReference<PluginSandboxHostSession?>()
    private val query = EditText(context).apply {
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setSingleLine()
        setHint(R.string.plugin_isolated_search)
    }
    private val status = TextView(context)
    private val list = ListView(context)
    private val more = Button(context).apply {
        setText(R.string.plugin_isolated_more)
        visibility = View.GONE
    }
    private val video = PlayerView(context).apply { visibility = View.GONE }
    private var player: ExoPlayer? = null
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val muteListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppPlaybackMute.KEY || key == null) applyVolume()
    }

    private fun applyVolume() {
        player?.volume = if (AppPlaybackMute.enabled(preferences)) 0f else 1f
    }

    private var busy = false
    private lateinit var dialog: AlertDialog

    private fun open() {
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(query)
            addView(
                LinearLayout(context).apply {
                    addView(action(R.string.plugin_isolated_search, Operation.SEARCH))
                    addView(action(R.string.plugin_isolated_kiosk, Operation.KIOSK))
                }
            )
            addView(status)
            addView(video, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(more)
        }
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.plugin_isolated_browser)
            .setView(panel)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnDismissListener { release() }
        lifecycle.addObserver(this)
        dialog.show()
        dialog.window?.setLayout(-1, -1)
    }

    private fun action(label: Int, operation: Operation) = Button(context).apply {
        setText(label)
        setOnClickListener { browse(operation, query.text.toString().trim()) }
    }

    private fun browse(operation: Operation, value: String, page: Page? = null) {
        request(
            { if (page == null) it.listing.first(operation, value) else it.listing.next(operation, value, page) }
        ) { result ->
            val items = result.items
            list.adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, items.map { it.name })
            list.setOnItemClickListener { _, _, index, _ ->
                val item = items[index]
                when (item.infoType) {
                    InfoItem.InfoType.STREAM -> play(item.url)
                    InfoItem.InfoType.CHANNEL -> browse(Operation.CHANNEL, item.url)
                    InfoItem.InfoType.PLAYLIST -> browse(Operation.PLAYLIST, item.url)
                    else -> status.setText(R.string.plugin_isolated_unavailable)
                }
            }
            val next = result.nextPage
            more.visibility = if (next == null) View.GONE else View.VISIBLE
            more.setOnClickListener { if (next != null) browse(operation, value, next) }
        }
    }

    private fun play(url: String) {
        request({ select(it.streams.open(url)) }) { source ->
            val current = ExoPlayer.Builder(context).build()
            player = current
            preferences.registerOnSharedPreferenceChangeListener(muteListener)
            applyVolume()
            video.player = current
            video.visibility = View.VISIBLE
            current.addListener(
                object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        if (player === current) status.setText(R.string.plugin_isolated_unavailable)
                    }
                }
            )
            current.setMediaSource(source)
            current.prepare()
            current.play()
        }
    }

    private fun <T> request(load: (PluginSandboxHostSession) -> T, display: (T) -> Unit) {
        if (busy || closed.get()) return
        busy = true
        stopPlayback()
        status.text = null
        worker.execute {
            val result = runCatching {
                check(!KidsMode.isEnabled(context) && !IncognitoMode.isEnabled(context))
                check(PluginManager.wantsIsolation(context, pluginId) && PluginManager.isolatedServiceId(pluginId) != null)
                val current = session.get() ?: PluginSandboxHostSession.open(context, pluginId).also {
                    session.set(it)
                    it.onRetirement { main.post { if (!closed.get()) dialog.dismiss() } }
                    if (closed.get()) it.close()
                }
                check(current.isCurrent())
                load(current).also { check(current.isCurrent()) }
            }
            main.post {
                if (closed.get() || session.get()?.isClosed == true) return@post
                busy = false
                result.fold(display) { status.setText(R.string.plugin_isolated_unavailable) }
            }
        }
    }

    private fun stopPlayback() {
        video.visibility = View.GONE
        video.player = null
        preferences.unregisterOnSharedPreferenceChangeListener(muteListener)
        player?.release()
        player = null
    }

    override fun onStop(owner: LifecycleOwner) {
        release()
        dialog.dismiss()
    }

    private fun release() {
        if (!closed.compareAndSet(false, true)) return
        lifecycle.removeObserver(this)
        stopPlayback()
        session.getAndSet(null)?.close()
        worker.shutdownNow()
    }

    companion object {
        fun show(owner: PluginServiceSettingsFragment, pluginId: String) = IsolatedPluginBrowser(owner, pluginId).open()

        internal fun select(stream: PluginSandboxStreamSession.Prepared): MediaSource {
            require(stream.info.ageLimit == 0)
            val choices = stream.choices
            fun first(kind: MediaKind) = choices.firstOrNull { it.kind == kind }?.index
            first(MediaKind.VIDEO)?.let { return stream.source(it) }
            val audio = first(MediaKind.AUDIO)
            val video = first(MediaKind.VIDEO_ONLY)
            if (video != null && audio != null) return stream.source(video, audio)
            if (stream.hasHls || stream.hasDash) return stream.live(true)
            return stream.source(requireNotNull(audio))
        }
    }
}
