/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.error
import coil3.request.placeholder
import coil3.request.target
import java.lang.ref.WeakReference
import java.util.concurrent.Future
import org.schabi.newpipe.R
import org.schabi.newpipe.local.media.loadLocalMediaWithRefresh
import org.schabi.newpipe.local.media.newLocalMediaPlayerExecutor
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.image.CoilHelper
import org.schabi.newpipe.util.image.ImageStrategy

/** Resolve app-owned artwork by captured profile and station identity, never an arbitrary URI. */
object RadioStationArtwork {
    private val executor = newLocalMediaPlayerExecutor()
    private val main = Handler(Looper.getMainLooper())

    internal fun owns(context: Context, item: PlayQueueItem): Boolean = item.isRadio &&
        item.directStreamDescriptor?.profileId?.let { it == ProfileManager.getActiveProfileId(context) } != false

    internal fun load(context: Context, item: PlayQueueItem, callback: (ByteArray?) -> Unit): Future<*> {
        val app = context.applicationContext
        val owner = item.directStreamDescriptor?.profileId
        return loadLocalMediaWithRefresh(
            executor,
            { main.post(it) },
            { 0L },
            {
                if (owner == null || !owns(app, item)) {
                    null
                } else {
                    runCatching { RadioArtworkFiles(app, owner).read(item.url) }.getOrNull()
                }
            },
            { bytes -> callback(bytes?.takeIf { owner != null && owns(app, item) }) }
        )
    }

    internal fun uncached(context: Context, bytes: ByteArray): ImageRequest.Builder = ImageRequest.Builder(context)
        .data(bytes)
        .memoryCachePolicy(CachePolicy.DISABLED)
        .diskCachePolicy(CachePolicy.DISABLED)

    private class Binding {
        var work: Future<*>? = null
    }

    @JvmStatic
    fun clearView(target: ImageView) {
        (target.getTag(R.id.radio_queue_artwork_request) as? Binding)?.work?.cancel(true)
        target.setTag(R.id.radio_queue_artwork_request, null)
    }

    /** A recycled queue row must not receive bytes from its previous station or profile. */
    @JvmStatic
    fun loadView(target: ImageView, item: PlayQueueItem) {
        clearView(target)
        CoilHelper.clearImage(target)
        target.setImageResource(R.drawable.ic_radio)
        if (!ImageStrategy.shouldLoadImages() || !owns(target.context, item)) return
        val token = Binding()
        target.setTag(R.id.radio_queue_artwork_request, token)
        val reference = WeakReference(target)
        val app = target.context.applicationContext
        val profile = ProfileManager.getActiveProfileId(app)
        token.work = load(app, item) { bytes ->
            val view = reference.get() ?: return@load
            if (view.getTag(R.id.radio_queue_artwork_request) !== token ||
                profile != ProfileManager.getActiveProfileId(app) ||
                !owns(app, item) || !ImageStrategy.shouldLoadImages()
            ) {
                return@load
            }
            token.work = null
            if (bytes == null) {
                CoilHelper.loadRadioLogo(view, item.localThumbnailUrl)
            } else {
                view.context.imageLoader.enqueue(
                    uncached(view.context, bytes)
                        .placeholder(R.drawable.ic_radio)
                        .error(R.drawable.ic_radio)
                        .target(view)
                        .build()
                )
            }
        }
    }
}
