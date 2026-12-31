package org.schabi.newpipe.player

import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.widget.Toast
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager

internal data class SkipRange(val start: Long, val end: Long) {
    fun contains(position: Long) = position >= start && position < end

    fun label(): String = android.text.format.DateUtils.formatElapsedTime(start / 1000) +
        " – " + android.text.format.DateUtils.formatElapsedTime(end / 1000)
}

internal object SkipRanges {
    fun add(existing: List<SkipRange>, range: SkipRange, duration: Long): List<SkipRange> {
        if (range.end > duration || !ABRepeat.validRange(range.start, range.end)) return existing
        val merged = mutableListOf<SkipRange>()
        for (next in (existing + range).sortedBy { it.start }) {
            val last = merged.lastOrNull()
            if (last != null && last.end >= next.start) {
                merged[merged.lastIndex] = SkipRange(last.start, maxOf(last.end, next.end))
            } else {
                merged.add(next)
            }
        }
        return if (merged.size > 100) existing else merged
    }

    fun key(profile: String, service: Int, url: String): String = MessageDigest.getInstance("SHA-256")
        .digest("$profile\u0000$service\u0000$url".toByteArray()).joinToString("") { "%02x".format(it) }
}

internal class PersonalSkips(private val player: Player) {
    private val main = Handler(Looper.getMainLooper())
    private var session: Any? = null
    private var item: PlayQueueItem? = null
    private var profile = ""
    private var file: AtomicFile? = null
    private var bypass: SkipRange? = null
    var ranges: List<SkipRange> = emptyList()
        private set

    private val tick = object : Runnable {
        override fun run() {
            if (ranges.isEmpty() || player.exoPlayerIsNull() || player.currentItem !== item) return
            val engine = player.exoPlayer
            if (engine.isPlaying && !player.abRepeat.active) {
                val pos = engine.currentPosition
                if (bypass?.contains(pos) != true) {
                    bypass = null
                    ranges.firstOrNull { it.contains(pos) && it.end <= engine.duration && available() }?.let { engine.seekTo(it.end) }
                }
            }
            main.postDelayed(this, if (engine.isPlaying) 50L else 500L)
        }
    }

    fun clear() {
        main.removeCallbacks(tick)
        session = null
        item = null
        file = null
        ranges = emptyList()
        bypass = null
    }

    fun begin(current: PlayQueueItem) {
        clear()
        val context = player.context
        if (current.url.isBlank() || IncognitoMode.isEnabled(context)) return
        val token = Any()
        session = token
        item = current
        profile = ProfileManager.getActiveProfileId(context)
        val owner = profile
        io.execute {
            val name = SkipRanges.key(owner, current.serviceId, current.url)
            val store = AtomicFile(File(context.noBackupFilesDir, "private-skips/$name"))
            val saved = runCatching {
                store.openRead().bufferedReader().useLines { lines ->
                    lines.take(100).mapNotNull {
                        val a = it.substringBefore(',').toLongOrNull() ?: return@mapNotNull null
                        val b = it.substringAfter(',').toLongOrNull() ?: return@mapNotNull null
                        if (ABRepeat.validRange(a, b)) SkipRange(a, b) else null
                    }.toList()
                }
            }.getOrDefault(emptyList())
            main.post {
                if (session === token) {
                    file = store
                    ranges = saved
                    if (saved.isNotEmpty()) main.post(tick)
                }
            }
        }
    }

    fun available(): Boolean {
        if (file == null || player.currentItem !== item || player.exoPlayerIsNull()) return false
        val engine = player.exoPlayer
        return engine.currentMediaItemIndex == player.playQueue?.index && engine.isCurrentMediaItemSeekable &&
            !engine.isCurrentMediaItemLive && !engine.isCurrentMediaItemDynamic && engine.duration > 0 &&
            !IncognitoMode.isEnabled(player.context) && profile == ProfileManager.getActiveProfileId(player.context)
    }

    fun manualSeek(position: Long) {
        bypass = ranges.firstOrNull { it.contains(position) }
    }

    fun save(start: Long, end: Long) {
        if (!available()) return
        val next = SkipRanges.add(ranges, SkipRange(start, end), player.exoPlayer.duration)
        if (next == ranges) {
            Toast.makeText(player.context, R.string.skip_invalid, Toast.LENGTH_SHORT).show()
            return
        }
        player.abRepeat.clear()
        update(next)
    }

    fun remove(range: SkipRange) {
        if (available()) update(ranges - range)
    }

    private fun update(next: List<SkipRange>) {
        val store = file ?: return
        val token = session
        val context = player.context
        file = null
        main.removeCallbacks(tick)
        io.execute {
            val success = runCatching {
                if (next.isEmpty()) {
                    store.delete()
                } else {
                    store.baseFile.parentFile?.mkdirs()
                    val stream = store.startWrite()
                    try {
                        stream.write(next.joinToString("\n") { "${it.start},${it.end}" }.toByteArray())
                        store.finishWrite(stream)
                    } catch (error: Exception) {
                        store.failWrite(stream)
                        throw error
                    }
                }
            }.isSuccess
            main.post {
                if (session === token) {
                    file = store
                    if (success) ranges = next
                    bypass = null
                    if (ranges.isNotEmpty()) main.post(tick)
                    Toast.makeText(context, if (success) R.string.skip_updated else R.string.skip_write_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    companion object {
        private val io = Executors.newSingleThreadExecutor()
    }
}
