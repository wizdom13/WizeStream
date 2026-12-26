package org.schabi.newpipe.local.feed

import androidx.annotation.StringRes
import java.time.OffsetDateTime
import org.schabi.newpipe.database.feed.dao.GroupPlaylistStatus
import org.schabi.newpipe.local.feed.item.StreamItem

sealed class FeedState {
    data class ProgressState(
        val currentProgress: Int = -1,
        val maxProgress: Int = -1,
        @StringRes val progressMessage: Int = 0,
        val updateDescription: String = ""
    ) : FeedState()

    data class LoadedState(
        val items: List<StreamItem>,
        val oldestUpdate: OffsetDateTime?,
        val notLoadedCount: Long,
        val itemsErrors: List<Throwable>,
        val progress: ProgressState? = null,
        val highlightAfter: OffsetDateTime? = null,
        val refreshCompletion: FeedRefreshCompletion? = null,
        val playlistStatus: GroupPlaylistStatus = GroupPlaylistStatus()
    ) : FeedState()

    data class ErrorState(
        val error: Throwable? = null
    ) : FeedState()
}
