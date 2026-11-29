/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.list.playlist

import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Single
import java.io.IOException
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.playlist.PlaylistInfo.PlaylistType
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Collects a finite source in playlist order without changing the screen's loaded rows. */
internal object RemotePlaylistCollector {
    fun collect(
        type: PlaylistType?,
        loaded: List<StreamInfoItem>,
        nextPage: Page?,
        fetchPage: (Page) -> Single<InfoItemsPage<StreamInfoItem>>
    ): Single<List<StreamInfoItem>> {
        val snapshot = ArrayList(loaded)
        return Single.defer {
            // Radio/mix playlists can produce new pages indefinitely. Keep their loaded snapshot.
            if (type != PlaylistType.NORMAL || !Page.isValid(nextPage)) {
                return@defer Single.just<List<StreamInfoItem>>(ArrayList(snapshot))
            }
            val collected = ArrayList(snapshot)
            val visited = mutableSetOf<PageIdentity>()
            var pending = nextPage
            Completable.defer {
                val page = requireNotNull(pending)
                if (!visited.add(PageIdentity.from(page))) {
                    return@defer Completable.error(IOException("Playlist continuation repeated"))
                }
                fetchPage(page).doOnSuccess { result ->
                    // Keep duplicate occurrences and tolerate per-item extraction warnings just
                    // like normal browsing. A failed page request still fails the whole result.
                    collected.addAll(result.items)
                    pending = result.nextPage
                }.ignoreElement()
            }.repeatUntil { !Page.isValid(pending) }
                .andThen(Single.fromCallable<List<StreamInfoItem>> { ArrayList(collected) })
        }
    }

    /** YouTube keeps the endpoint URL and sends the changing continuation token in the body. */
    private data class PageIdentity(
        val url: String?,
        val id: String?,
        val ids: List<String>?,
        val cookies: Map<String, String>?,
        val body: List<Byte>?
    ) {
        companion object {
            fun from(page: Page) = PageIdentity(
                page.url,
                page.id,
                page.ids?.toList(),
                page.cookies?.toMap(),
                page.body?.toList()
            )
        }
    }
}
