/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tv

import android.content.Context

internal fun TvLibrary.selectedPlaylists(context: Context, sourceId: String?, directoriesOnly: Boolean): List<TvPlaylist> = playlists.filter { playlist ->
    if (directoriesOnly) TvDirectory.selection(context, playlist) != null else sourceId == null || playlist.id == sourceId
}

internal fun TvLibrary.renameCustomPlaylist(id: String, name: String): TvLibrary {
    val title = name.trim().take(128)
    if (id.startsWith("directory:") || title.isBlank()) return this
    return copy(playlists = playlists.map { if (it.id == id) it.copy(name = title) else it })
}

/** Never resurrect a deleted source or overwrite a rename that happened during a fetch. */
internal fun TvLibrary.refreshExistingPlaylist(previous: TvPlaylist, refreshed: TvPlaylist): TvLibrary {
    val current = playlists.firstOrNull { it.id == previous.id && it.address == previous.address } ?: return this
    return withPlaylist(refreshed.copy(id = current.id, name = current.name))
}

internal fun TvLibrary.removePlaylist(id: String): TvLibrary {
    val remaining = playlists.filterNot { it.id == id }
    val urls = remaining.flatMap { it.channels }.flatMap { it.urls }.toSet()
    return copy(playlists = remaining, favorites = favorites.intersect(urls))
}

/** Revalidate selected stream membership against the latest library before changing favorites. */
internal fun TvLibrary.withFavoriteChannels(channels: List<TvChannel>, favorite: Boolean): TvLibrary {
    val available = playlists.asSequence().flatMap { it.channels.asSequence() }
        .flatMap { it.urls.asSequence() }.toHashSet()
    val selected = channels.asSequence().flatMap { it.urls.asSequence() }
        .filter { it in available }.toSet()
    return copy(favorites = if (favorite) favorites + selected else favorites - selected)
}
