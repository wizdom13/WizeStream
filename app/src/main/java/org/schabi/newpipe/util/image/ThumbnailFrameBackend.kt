/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.image

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import androidx.preference.PreferenceManager
import coil3.executeBlocking
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlin.math.roundToInt
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.local.subscription.PodcastEpisodeStorage
import org.schabi.newpipe.profiles.ProfileManager

internal data class ThumbnailFrameSource(val serviceId: Int, val url: String, val local: Boolean, val publishedOnly: Boolean = false)
internal data class ThumbnailFrameKey(
    val profile: String,
    val source: ThumbnailFrameSource,
    val position: ThumbnailFramePosition,
    val privateSession: Boolean,
    val privacyTicket: Long,
    val quality: PreferredImageQuality = PreferredImageQuality.MEDIUM
)
internal fun interface ThumbnailFrameCancellation {
    fun cancel()
}
internal fun interface ThumbnailFrameBackend {
    fun load(context: Context, key: ThumbnailFrameKey, allowNetwork: Boolean, callback: (Bitmap?) -> Unit): ThumbnailFrameCancellation
}

/** Two bounded workers perform metadata, image decoding and local frame extraction off the UI. */
internal object DefaultThumbnailFrameBackend : ThumbnailFrameBackend {
    private const val CACHE_BYTES = 8 * 1024 * 1024
    private const val MAX_ENTRIES = 64
    private const val SUCCESS_TTL = 5 * 60_000L
    private const val FAILURE_TTL = 60_000L
    private val main = Handler(Looper.getMainLooper())
    private val workers = ThreadPoolExecutor(
        2,
        2,
        30,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(16),
        { task -> Thread(task, "thumbnail-frames").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    ).apply { allowCoreThreadTimeOut(true) }
    private val cacheGeneration = AtomicLong()
    private data class FrameCacheKey(val request: ThumbnailFrameKey, val directYoutube: Boolean)
    private data class CachedFrame(val bitmap: Bitmap?, val expiresAt: Long, val generation: Long)
    private data class CachedMetadata(val frames: List<ThumbnailStoryboardFrame>, val expiresAt: Long, val generation: Long)
    private val frames = object : LruCache<FrameCacheKey, CachedFrame>(CACHE_BYTES) {
        override fun sizeOf(key: FrameCacheKey, value: CachedFrame) = maxOf(CACHE_BYTES / MAX_ENTRIES, value.bitmap?.allocationByteCount ?: 0)
    }
    private val metadata = LruCache<ThumbnailFrameKey, CachedMetadata>(MAX_ENTRIES)

    fun clearCaches() {
        cacheGeneration.incrementAndGet()
        frames.evictAll()
        metadata.evictAll()
    }

    override fun load(context: Context, key: ThumbnailFrameKey, allowNetwork: Boolean, callback: (Bitmap?) -> Unit): ThumbnailFrameCancellation {
        val cancelled = AtomicBoolean()
        val generation = cacheGeneration.get()
        val youtubeSource = !key.source.local && key.source.serviceId == ServiceList.YouTube.serviceId
        val directYoutube = youtubeSource && !InvidiousBackend.isEnabled()
        val frameCacheKey = FrameCacheKey(key, directYoutube)
        // Clearing the callback on cancellation releases its view owner even if a provider is slow.
        val receiver = java.util.concurrent.atomic.AtomicReference<((Bitmap?) -> Unit)?>(callback)
        fun active() = !cancelled.get() && generation == cacheGeneration.get() && !Thread.currentThread().isInterrupted && ImageStrategy.shouldLoadImages() &&
            ProfileManager.getActiveProfileId(context) == key.profile &&
            IncognitoMode.isSessionCurrent(context, key.privacyTicket, key.privateSession) && (!key.privateSession || key.source.local) &&
            (!youtubeSource || directYoutube == !InvidiousBackend.isEnabled())
        val task = FutureTask<Unit> {
            if (!active()) return@FutureTask
            val cached = if (key.privateSession) null else frames.get(frameCacheKey)?.takeIf { it.generation == generation && it.expiresAt > SystemClock.elapsedRealtime() }
            val bitmap = if (cached != null) {
                cached.bitmap
            } else {
                try {
                    when {
                        key.source.local -> localFrame(context, key, ::active)

                        directYoutube -> youtubeFrame(context, key, allowNetwork, ::active)

                        // RSS rows with no duration must not trigger an extractor page fetch.
                        key.source.publishedOnly -> null

                        else -> storyboardFrame(context, key, allowNetwork, generation, ::active)
                    }
                } catch (_: Exception) {
                    null
                }
            }
            if (!active()) return@FutureTask
            // A metered-network fallback must not prevent a subsequent permitted request.
            if (!key.privateSession && cached == null && (bitmap != null || networkPermitted(context, allowNetwork) || key.source.local)) {
                frames.put(frameCacheKey, CachedFrame(bitmap, SystemClock.elapsedRealtime() + if (bitmap == null) FAILURE_TTL else SUCCESS_TTL, generation))
            }
            main.post {
                if (active()) receiver.getAndSet(null)?.invoke(bitmap) else receiver.set(null)
            }
            Unit
        }
        try {
            workers.execute(task)
        } catch (_: RejectedExecutionException) {
            main.post { if (active()) receiver.getAndSet(null)?.invoke(null) else receiver.set(null) }
        }
        return ThumbnailFrameCancellation {
            cancelled.set(true)
            receiver.set(null)
            task.cancel(true)
            workers.remove(task)
        }
    }

    private fun youtubeFrame(context: Context, key: ThumbnailFrameKey, allowNetwork: Boolean, active: () -> Boolean): Bitmap? {
        if (key.privateSession || !networkPermitted(context, allowNetwork) || !active()) return null
        val candidates = YoutubePublishedFrames.candidates(key.source.url, key.position, key.quality)
        val bitmap = YoutubePublishedFrames.firstAvailable(candidates, { active() && networkPermitted(context, allowNetwork) }) { candidate ->
            val request = CoilHelper.getImageRequest(context, candidate.url, 0, false)
                .allowHardware(false)
                .size(candidate.width, candidate.height)
                .scale(Scale.FIT)
                .precision(Precision.INEXACT)
                .memoryCachePolicy(CachePolicy.DISABLED)
                // Only validated frames enter our bounded memory cache; never cache CDN placeholders on disk.
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()
            val image = runCatching { context.imageLoader.executeBlocking(request).image?.toBitmap() }.getOrNull()
            image?.takeIf { !it.isRecycled && candidate.accepts(it.width, it.height) }
        } ?: return null
        val width = when (key.quality) {
            PreferredImageQuality.HIGH -> 640
            PreferredImageQuality.LOW -> 160
            else -> 320
        }
        val result = bounded(bitmap, width, width * 9 / 16)
        return if (result === bitmap) result.copy(Bitmap.Config.ARGB_8888, false) else result
    }

    private fun storyboardFrame(context: Context, key: ThumbnailFrameKey, allowNetwork: Boolean, generation: Long, active: () -> Boolean): Bitmap? {
        val cached = metadata.get(key)?.takeIf { it.generation == generation && it.expiresAt > SystemClock.elapsedRealtime() }
        val choices = cached?.frames ?: if (networkPermitted(context, allowNetwork) && active()) {
            // Fetch only the extractor page and advertised frames: no DeArrow or remote media decode.
            val selected = PodcastEpisodeStorage.withProfile(key.profile) {
                val extractor = NewPipe.getService(key.source.serviceId).getStreamExtractor(key.source.url)
                extractor.fetchPage()
                if (!active()) return@withProfile emptyList()
                extractor.frames.orEmpty().mapNotNull { ThumbnailFramePolicy.select(it, key.position) }
                    .sortedBy { kotlin.math.abs(it.width - 320) }
                    .take(3)
            }
            if (!active()) return null
            metadata.put(key, CachedMetadata(selected, SystemClock.elapsedRealtime() + if (selected.isEmpty()) FAILURE_TTL else SUCCESS_TTL, generation))
            selected
        } else {
            return null
        }
        for (frame in choices) {
            if (!active()) return null
            val request = CoilHelper.getImageRequest(context, frame.url, 0, false)
                .allowHardware(false)
                .size(2048, 2048)
                .scale(Scale.FIT)
                .precision(Precision.EXACT)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .networkCachePolicy(if (networkPermitted(context, allowNetwork)) CachePolicy.ENABLED else CachePolicy.DISABLED)
                .diskCacheKey("storyboard:${key.profile}:${frame.url}")
                .build()
            val sheet = runCatching { context.imageLoader.executeBlocking(request).image?.toBitmap() }.getOrNull() ?: continue
            if (!active()) return null
            cropFrame(sheet, frame)?.let { return it }
        }
        return null
    }

    private fun networkPermitted(context: Context, requested: Boolean): Boolean {
        if (!requested) return false
        if (!PreferenceManager.getDefaultSharedPreferences(context).getBoolean(ThumbnailFramePolicy.UNMETERED, true)) return true
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return runCatching { connectivity.activeNetwork != null && !connectivity.isActiveNetworkMetered }.getOrDefault(false)
    }

    internal fun cropFrame(sheet: Bitmap, frame: ThumbnailStoryboardFrame): Bitmap? {
        if (sheet.isRecycled || sheet.width <= 0 || sheet.height <= 0 || sheet.width.toLong() * sheet.height > 2048L * 2048) return null
        val scale = sheet.width.toDouble() / frame.sheetWidth
        val left = (frame.left * scale).roundToInt()
        val top = (frame.top * scale).roundToInt()
        val width = (frame.width * scale).roundToInt().coerceAtLeast(1)
        val height = (frame.height * scale).roundToInt().coerceAtLeast(1)
        if (left < 0 || top < 0 || left + width > sheet.width || top + height > sheet.height) return null
        val crop = Bitmap.createBitmap(sheet, left, top, width, height)
        val result = bounded(crop)
        if (crop !== result && crop !== sheet) crop.recycle()
        // Coil owns the page, while the result must be independent of it and the cropped temporary.
        return if (result === sheet) result.copy(Bitmap.Config.ARGB_8888, false) else result
    }

    private fun localFrame(context: Context, key: ThumbnailFrameKey, active: () -> Boolean): Bitmap? {
        if (!ThumbnailFramePolicy.localUriAllowed(key.source.url) || !active()) return null
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(context, Uri.parse(key.source.url))
            if (!active()) return null
            val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            val timeUs = key.position.index(duration).coerceAtMost(Long.MAX_VALUE / 1000) * 1000
            val bitmap = if (Build.VERSION.SDK_INT >= 27) {
                reader.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
            } else {
                // Older retrievers cannot scale while decoding; do not allocate a 4K/8K frame.
                val width = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
                val height = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
                if (width !in 1..1920 || height !in 1..1920 || width.toLong() * height > 1920L * 1080) return null
                reader.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } ?: return null
            if (!active()) {
                bitmap.recycle()
                return null
            }
            return bounded(bitmap).also { if (it !== bitmap) bitmap.recycle() }
        } finally {
            reader.release()
        }
    }

    private fun bounded(bitmap: Bitmap, maxWidth: Int = 320, maxHeight: Int = 180): Bitmap {
        val scale = min(1.0, min(maxWidth.toDouble() / bitmap.width, maxHeight.toDouble() / bitmap.height))
        return if (scale == 1.0) bitmap else Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).roundToInt().coerceAtLeast(1), (bitmap.height * scale).roundToInt().coerceAtLeast(1), true)
    }
}
