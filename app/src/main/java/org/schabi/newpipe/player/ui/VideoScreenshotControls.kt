/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.ui

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.children
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.SubtitleView
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.video.VideoFrameCapture
import org.schabi.newpipe.profiles.ProfileManager

/** Bind one configurable action to the existing main-player controls and render lifecycle. */
@UnstableApi
class VideoScreenshotControls(private val ui: VideoPlayerUi) {
    private val binding = ui.binding
    private val button = binding.videoScreenshotButton
    private val context = binding.root.context
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val capture = VideoFrameCapture()
    private val originalParams = button.layoutParams
    private var renderedEngine: ExoPlayer? = null
    private var renderedItem: MediaItem? = null
    private var bound = false
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == PLACEMENT || key == IncognitoMode.KEY) {
            if (IncognitoMode.isEnabled(context)) capture.retire()
            refresh()
        }
    }
    private val attach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = refresh()

        override fun onViewDetachedFromWindow(view: View) {
            capture.retire()
        }
    }

    fun bind() {
        if (bound) return
        bound = true
        preferences.registerOnSharedPreferenceChangeListener(listener)
        binding.root.addOnAttachStateChangeListener(attach)
        button.setOnClickListener { takeScreenshot() }
        refresh()
    }

    fun firstFrame() {
        renderedEngine = ui.player.getExoPlayer()
        renderedItem = renderedEngine?.currentMediaItem
        refresh()
    }

    fun retire() {
        capture.retire()
        renderedEngine = null
        renderedItem = null
        refresh()
    }

    fun close() {
        if (!bound) return
        bound = false
        capture.retire()
        renderedEngine = null
        renderedItem = null
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
        binding.root.removeOnAttachStateChangeListener(attach)
        button.setOnClickListener(null)
        button.visibility = View.GONE
    }

    fun refresh() {
        if (!bound) return
        val placement = preferences.getString(PLACEMENT, "secondary")
        val row = if (placement == "primary") {
            binding.primaryActionsScroll.getChildAt(0) as? ViewGroup
        } else {
            binding.secondaryControls.getChildAt(0) as? ViewGroup
        }
        if (row != null && button.parent !== row) {
            (button.parent as? ViewGroup)?.removeView(button)
            row.addView(button, 0, originalParams)
            PortraitPlayerActions.apply(binding.secondaryControls)
        }
        val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            ui is MainPlayerUi && placement != "off" &&
            ui.player.playbackPresentationMode.rendersVideo() && !IncognitoMode.isEnabled(context)
        button.visibility = if (supported) View.VISIBLE else View.GONE
        button.isEnabled = supported && eligibleEngine() != null
    }

    private fun eligibleEngine(): ExoPlayer? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        val engine = ui.player.getExoPlayer() ?: return null
        val item = engine.currentMediaItem ?: return null
        val video = engine.videoFormat ?: return null
        return engine.takeIf {
            renderedEngine === engine && renderedItem === item &&
                engine.playbackState == Player.STATE_READY &&
                engine.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) &&
                item.localConfiguration?.drmConfiguration == null && video.drmInitData == null &&
                ui.player.playbackPresentationMode.rendersVideo() && !ui.isSphericalVideo
        }
    }

    private fun takeScreenshot() {
        val owner = (ui as? MainPlayerUi)?.parentActivity?.orElse(null) ?: return unavailable()
        val engine = eligibleEngine() ?: return unavailable()
        val media = engine.currentMediaItem ?: return unavailable()
        val surface = ui.renderedVideoSurface as? SurfaceView ?: return unavailable()
        val ticket = IncognitoMode.capturePublicSession(context)
        val profile = ProfileManager.getActiveProfileId(context)
        val options = VideoScreenshotOptions.read(preferences)
        val current = {
            bound && eligibleEngine() === engine && engine.currentMediaItem === media &&
                ui.renderedVideoSurface === surface && IncognitoMode.isPublicSessionCurrent(context, ticket) &&
                ProfileManager.getActiveProfileId(context) == profile && !owner.supportFragmentManager.isStateSaved
        }
        capture.capture(surface, owner, current) { bitmap ->
            if (bitmap == null || !current()) {
                bitmap?.recycle()
                if (bound) unavailable()
            } else {
                if (options.captions) drawCaptions(bitmap, surface)
                VideoScreenshotDialog.show(owner.supportFragmentManager, bitmap, options, ticket, profile)
            }
        }
    }

    private fun drawCaptions(bitmap: Bitmap, surface: SurfaceView) {
        if (surface.width <= 0 || surface.height <= 0) return
        val videoLocation = IntArray(2)
        surface.getLocationInWindow(videoLocation)
        val canvas = Canvas(bitmap)
        canvas.scale(bitmap.width.toFloat() / surface.width, bitmap.height.toFloat() / surface.height)
        binding.playerVideoContent.children.filterIsInstance<SubtitleView>().filter { it.isShown }.forEach { caption ->
            val location = IntArray(2)
            caption.getLocationInWindow(location)
            val saved = canvas.save()
            canvas.translate((location[0] - videoLocation[0]).toFloat(), (location[1] - videoLocation[1]).toFloat())
            caption.draw(canvas)
            canvas.restoreToCount(saved)
        }
    }

    private fun unavailable() {
        Toast.makeText(context, R.string.video_screenshot_unavailable, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val PLACEMENT = "video_screenshot_placement"
    }
}

internal data class VideoScreenshotOptions(val jpeg: Boolean, val captions: Boolean, val ask: Boolean, val action: String) {
    val mime: String get() = if (jpeg) "image/jpeg" else "image/png"
    val extension: String get() = if (jpeg) "jpg" else "png"
    val format: Bitmap.CompressFormat get() = if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG

    companion object {
        fun read(prefs: SharedPreferences) = VideoScreenshotOptions(
            prefs.getString("video_screenshot_format", "png") == "jpeg",
            prefs.getBoolean("video_screenshot_captions", false),
            prefs.getString("video_screenshot_destination", "pictures") == "ask",
            prefs.getString("video_screenshot_action", "preview").takeIf { it in setOf("preview", "save", "share") } ?: "preview"
        )
    }
}
