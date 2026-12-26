/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.comments

import android.content.Context
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import java.util.function.BooleanSupplier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.download.OfflinePlaybackMetadata
import org.schabi.newpipe.download.ResolvedOfflineMedia
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory

/** Only the verified download's provider identity may address its saved comments. */
class OfflineCommentSource private constructor(
    private val service: Int,
    private val url: String,
    private val identity: String
) {
    companion object {
        fun from(media: ResolvedOfflineMedia): OfflineCommentSource? {
            val info = media.sourceInfo ?: return null
            if (!media.verifiedDownload || media.staleDownload || media.identity.isBlank() ||
                info.serviceId < 0 || info.url.isNullOrBlank()
            ) {
                return null
            }
            return OfflineCommentSource(info.serviceId, info.url, media.identity)
        }
    }

    internal fun read(context: Context, profile: String): List<CachedComment> {
        val direct = CommentArchive.readForProfile(context, profile, service, url)
        if (direct.isNotEmpty() || service != ServiceList.YouTube.serviceId) return direct
        // A Short may have been viewed under its watch URL and downloaded via a share URL.
        val canonical = runCatching {
            val factory = YoutubeStreamLinkHandlerFactory.getInstance()
            factory.getUrl(factory.getId(url))
        }.getOrNull() ?: return direct
        return if (canonical == url) direct else CommentArchive.readForProfile(context, profile, service, canonical)
    }

    fun show(context: Context, owner: LifecycleOwner, uri: String, stillCurrent: BooleanSupplier) {
        val app = context.applicationContext
        if (!CommentArchive.isEnabled(app) || !stillCurrent.asBoolean) return
        owner.lifecycleScope.launch {
            CommentArchiveRequest.capture(app).use { request ->
                val comments = withContext(Dispatchers.IO) {
                    if (OfflinePlaybackMetadata.identity(app, uri)?.signature == identity) {
                        read(app, request.profileId)
                    } else {
                        null
                    }
                }
                if (!request.isCurrent() || !stillCurrent.asBoolean ||
                    !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) {
                    return@launch
                }
                if (comments == null) {
                    Toast.makeText(context, R.string.comment_archive_read_failed, Toast.LENGTH_SHORT).show()
                } else {
                    CachedCommentsDialog.display(context, comments)
                }
            }
        }
    }
}
