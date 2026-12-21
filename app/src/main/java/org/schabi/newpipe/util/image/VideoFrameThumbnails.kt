/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import androidx.core.widget.ImageViewCompat
import androidx.preference.PreferenceManager
import coil3.util.CoilUtils
import org.schabi.newpipe.R
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager
import us.shandian.giga.get.FinishedMission
import us.shandian.giga.get.Mission

/** View-owned overrides leave extractor/database artwork unchanged and always retain a fallback. */
object VideoFrameThumbnails {
    @JvmStatic
    fun clearCache() = DefaultThumbnailFrameBackend.clearCaches()

    @JvmStatic
    fun load(target: ImageView, item: StreamInfoItem) {
        val source = if (item.upcomingStatus != true && ThumbnailFramePolicy.eligible(item.streamType, item.duration)) ThumbnailFrameSource(item.serviceId, item.url, false) else null
        bind(target, source) { CoilHelper.loadThumbnail(target, ExtractorImageCompat.thumbnailImages(item)) }
    }

    @JvmStatic
    fun load(target: ImageView, item: StreamEntity) = loadStored(target, item, false)

    fun loadFeed(target: ImageView, item: StreamEntity) = loadStored(target, item, true)

    private fun loadStored(target: ImageView, item: StreamEntity, feed: Boolean) {
        bind(target, storedSource(item, feed)) { CoilHelper.loadThumbnail(target, item.thumbnailUrl) }
    }

    internal fun storedSource(item: StreamEntity, feed: Boolean): ThumbnailFrameSource? {
        val local = item.isLocalMedia && item.streamType == StreamType.VIDEO_STREAM && ThumbnailFramePolicy.localUriAllowed(item.url)
        return when {
            local -> ThumbnailFrameSource(item.serviceId, item.url, true)

            item.isLocalMedia || item.isRadio || item.isLiveTv || item.upcomingStatus == true -> null

            ThumbnailFramePolicy.eligibleStoredVideo(item.streamType, item.duration, feed && item.serviceId == ServiceList.YouTube.serviceId) ->
                ThumbnailFrameSource(item.serviceId, item.url, false, publishedOnly = item.duration == -1L)

            else -> null
        }
    }

    /** Only callers that already resolved a local media item or a completed download use this. */
    @JvmStatic
    fun loadLocal(target: ImageView, uri: String, fallback: Runnable) {
        val source = uri.takeIf(ThumbnailFramePolicy::localUriAllowed)?.let { ThumbnailFrameSource(-1, it, true) }
        bind(target, source, fallback::run)
    }

    @JvmStatic
    fun loadDownload(target: ImageView, mission: Mission, fallback: Runnable) {
        val uri = downloadUri(mission)
        if (uri != null) {
            loadLocal(target, uri, fallback)
        } else {
            clear(target)
            fallback.run()
        }
    }

    internal fun downloadUri(mission: Mission): String? {
        // Synced download metadata has no local file and intentionally uses invalid storage.
        if (mission !is FinishedMission || mission.kind != 'v' || mission.storage?.isInvalid != false) return null
        return runCatching { mission.storage.uri.toString() }.getOrNull()?.takeIf(ThumbnailFramePolicy::localUriAllowed)
    }

    private fun bind(target: ImageView, source: ThumbnailFrameSource?, fallback: () -> Unit) {
        clear(target)
        if (source == null || (!source.local && source.serviceId < 0)) {
            fallback()
            return
        }
        ThumbnailFrameBinding(target, source, fallback, DefaultThumbnailFrameBackend).install()
    }

    @JvmStatic
    fun clear(target: ImageView?) {
        target ?: return
        (target.getTag(R.id.video_frame_thumbnail_request) as? ThumbnailFrameBinding)?.close()
        CoilUtils.dispose(target)
    }
}

internal class ThumbnailFrameBinding(
    private val target: ImageView,
    private val source: ThumbnailFrameSource,
    private val fallback: () -> Unit,
    private val backend: ThumbnailFrameBackend,
    private val profile: () -> String = { ProfileManager.getActiveProfileId(target.context) },
    private val networkAllowed: () -> Boolean = { allowsNetwork(target.context) }
) : View.OnAttachStateChangeListener, SharedPreferences.OnSharedPreferenceChangeListener {
    private val context = target.context.applicationContext
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val main = Handler(Looper.getMainLooper())
    private val boundProfile = profile()
    private val privateSession = IncognitoMode.isEnabled(context)
    private val privacyTicket = IncognitoMode.captureSession(context, privateSession)
    private var generation = 0L
    private var request: ThumbnailFrameCancellation? = null
    private var pending: Runnable? = null
    private var listening = false
    private var closed = false

    fun install() {
        (target.getTag(R.id.video_frame_thumbnail_request) as? ThumbnailFrameBinding)?.close()
        target.setTag(R.id.video_frame_thumbnail_request, this)
        target.addOnAttachStateChangeListener(this)
        if (target.isAttachedToWindow) {
            onViewAttachedToWindow(target)
        } else if (currentOwner()) {
            fallback()
        } else {
            clearArtwork()
        }
    }

    override fun onViewAttachedToWindow(view: View) {
        if (closed) return
        if (!listening) {
            preferences.registerOnSharedPreferenceChangeListener(this)
            listening = true
        }
        refresh()
    }

    override fun onViewDetachedFromWindow(view: View) {
        cancelRequest()
        target.tag = null
        CoilUtils.dispose(target)
        preferences.unregisterOnSharedPreferenceChangeListener(this)
        listening = false
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (key == ThumbnailFramePolicy.MODE || key == ThumbnailFramePolicy.UNMETERED ||
            key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY || key == IncognitoMode.KEY || key == context.getString(R.string.image_quality_key)
        ) {
            refresh()
        }
    }

    private fun refresh() {
        cancelRequest()
        if (!currentOwner()) {
            clearArtwork()
            return
        }
        fallback()
        val position = position()
        if (closed || !target.isAttachedToWindow || position == ThumbnailFramePosition.ORIGINAL || !ImageStrategy.shouldLoadImages() ||
            (privateSession && !source.local)
        ) {
            return
        }
        val token = generation
        val quality = PreferredImageQuality.fromPreferenceKey(context, preferences.getString(context.getString(R.string.image_quality_key), null))
        val key = ThumbnailFrameKey(boundProfile, source, position, privateSession, privacyTicket, quality)
        val start = Runnable {
            pending = null
            if (!owns(token, position)) return@Runnable
            request = backend.load(context, key, source.local || networkAllowed()) { bitmap ->
                if (!owns(token, position)) return@load
                request = null
                if (bitmap != null) {
                    // Also invalidate the local-media loader's unkeyed fallback token.
                    target.tag = null
                    CoilUtils.dispose(target)
                    if (source.local) {
                        ImageViewCompat.setImageTintList(target, null)
                        target.setPadding(0, 0, 0, 0)
                        target.scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    target.setImageBitmap(bitmap)
                }
            }
        }
        pending = start
        main.postDelayed(start, 150)
    }

    private fun position() = ThumbnailFramePosition.from(preferences.getString(ThumbnailFramePolicy.MODE, ThumbnailFramePosition.ORIGINAL.value))

    private fun owns(token: Long, selectedPosition: ThumbnailFramePosition): Boolean = !closed && generation == token && target.isAttachedToWindow &&
        target.getTag(R.id.video_frame_thumbnail_request) === this && currentOwner() && position() == selectedPosition && ImageStrategy.shouldLoadImages()

    private fun currentOwner(): Boolean = profile() == boundProfile && IncognitoMode.isSessionCurrent(context, privacyTicket, privateSession)

    private fun clearArtwork() {
        target.tag = null
        CoilUtils.dispose(target)
        target.setImageResource(R.drawable.placeholder_thumbnail_video)
    }

    private fun cancelRequest() {
        generation++
        pending?.let(main::removeCallbacks)
        pending = null
        request?.cancel()
        request = null
    }

    fun close() {
        closed = true
        cancelRequest()
        preferences.unregisterOnSharedPreferenceChangeListener(this)
        target.removeOnAttachStateChangeListener(this)
        if (target.getTag(R.id.video_frame_thumbnail_request) === this) {
            target.setTag(R.id.video_frame_thumbnail_request, null)
            target.tag = null
        }
    }

    companion object {
        private fun allowsNetwork(context: Context): Boolean {
            if (!PreferenceManager.getDefaultSharedPreferences(context).getBoolean(ThumbnailFramePolicy.UNMETERED, true)) return true
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            return runCatching { connectivity.activeNetwork != null && !connectivity.isActiveNetworkMetered }.getOrDefault(false)
        }
    }
}
