/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.TextView
import androidx.preference.PreferenceManager
import com.grack.nanojson.JsonParser
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory

/**
 * Opt-in presentation-only title restoration. The public YouTube oEmbed response can
 * expose the uploader's title even when discovery returned localized metadata.
 * Never modify extractor models, user-owned titles, database rows or unrelated services.
 */
object OriginalVideoTitles {
    private val videoIdPattern = Regex("[A-Za-z0-9_-]{11}")
    private val lookup by lazy {
        OriginalTitleLookup(
            Executors.newFixedThreadPool(2),
            SystemClock::elapsedRealtime,
            ::fetch
        )
    }
    private val main by lazy { Handler(Looper.getMainLooper()) }

    private fun enabled(context: Context): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        return prefs.getBoolean(context.getString(R.string.prefer_original_video_titles_key), false) &&
            !(
                prefs.getBoolean(context.getString(R.string.dearrow_enable_key), false) &&
                    prefs.getBoolean(context.getString(R.string.dearrow_titles_key), true)
                )
    }

    @JvmStatic
    fun clear(view: TextView) {
        view.setTag(R.id.original_video_title_binding, null)
    }

    @JvmStatic
    fun bind(view: TextView, serviceId: Int, url: String?, fallback: CharSequence?) {
        clear(view)
        view.text = fallback
        if (serviceId != ServiceList.YouTube.serviceId || url.isNullOrBlank() || !enabled(view.context)) return
        val id = runCatching { YoutubeStreamLinkHandlerFactory.getInstance().getId(url) }.getOrNull()
            ?.takeIf(videoIdPattern::matches) ?: return
        val token = Any()
        view.setTag(R.id.original_video_title_binding, token)
        val weak = WeakReference(view)
        val expected = fallback?.toString().orEmpty()
        lookup.request(id) { original ->
            if (original == null) return@request
            main.post {
                val target = weak.get() ?: return@post
                if (target.getTag(R.id.original_video_title_binding) === token &&
                    target.text.toString() == expected && enabled(target.context)
                ) {
                    target.text = original
                }
            }
        }
    }

    internal fun requestUrl(id: String): String {
        require(videoIdPattern.matches(id))
        val watchUrl = URLEncoder.encode("https://www.youtube.com/watch?v=$id", "UTF-8")
        return "https://www.youtube.com/oembed?format=json&url=$watchUrl"
    }

    internal fun parseTitle(body: String): String? = JsonParser.`object`().from(body)
        .getString("title")?.takeIf { it.isNotBlank() && it.length <= 1024 }

    private fun fetch(id: String): String? {
        val request = Request.newBuilder().get(requestUrl(id))
            .automaticLocalizationHeader(false).followRedirects(false).build()
        return NewPipe.getDownloader().getStreaming(request, 5_000L).use { response ->
            if (response.responseCode() != 200) return@use null
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = response.body().read(buffer)
                if (count < 0) break
                if (output.size() + count > 65_536) return@use null
                output.write(buffer, 0, count)
            }
            parseTitle(output.toString("UTF-8"))
        }
    }
}

/** Bounded deduplication, successful cache and failure cooldown; no disk or profile data. */
internal class OriginalTitleLookup(
    private val executor: Executor,
    private val elapsed: () -> Long,
    private val fetch: (String) -> String?,
    private val maxPending: Int = 16,
    private val maxCache: Int = 256
) {
    private data class Cached(val title: String?, val expires: Long)
    private val cache = LinkedHashMap<String, Cached>()
    private val pending = mutableMapOf<String, MutableList<(String?) -> Unit>>()

    fun request(id: String, callback: (String?) -> Unit) {
        synchronized(this) {
            val cached = cache.remove(id)
            if (cached != null && cached.expires > elapsed()) {
                cache[id] = cached
                callback(cached.title)
                return
            }
            val existing = pending[id]
            if (existing != null) {
                if (existing.size < 8) existing.add(callback)
                return
            }
            if (pending.size >= maxPending) return
            pending[id] = mutableListOf(callback)
        }
        try {
            executor.execute {
                val result = runCatching { fetch(id) }.getOrNull()
                val callbacks = synchronized(this) {
                    if (cache.size >= maxCache) cache.remove(cache.keys.first())
                    cache[id] = Cached(result, elapsed() + if (result == null) 30_000 else 3_600_000)
                    pending.remove(id).orEmpty()
                }
                callbacks.forEach { it(result) }
            }
        } catch (_: RejectedExecutionException) {
            synchronized(this) { pending.remove(id) }
        }
    }
}
