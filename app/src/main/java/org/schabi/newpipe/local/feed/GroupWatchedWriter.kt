/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.feed

import java.util.concurrent.Callable
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.local.actions.RecentUndoActions
import org.schabi.newpipe.sync.RoomHistorySyncStore

/** Commit the frozen selection and sync journal atomically; no provider requests are made. */
internal class GroupWatchedWriter(
    private val database: AppDatabase,
    private val store: RoomHistorySyncStore,
    private val allowed: (String) -> Boolean
) {
    fun mark(snapshot: GroupWatchSnapshot, now: Long): List<RoomHistorySyncStore.ProgressUndo> = database.runInTransaction(
        Callable {
            check(allowed(snapshot.profileId))
            require(snapshot.markableCount <= RecentUndoActions.MAX_WEIGHT)
            val confirmed = snapshot.candidates.filter { GroupWatchSnapshot.isMarkableDuration(it.durationSeconds) }
                .mapTo(hashSetOf()) { it.streamId }
            val tokens = snapshot.revalidate(database).mapNotNull { candidate ->
                check(allowed(snapshot.profileId))
                if (candidate.streamId !in confirmed || !GroupWatchSnapshot.isMarkableDuration(candidate.durationSeconds)) {
                    null
                } else {
                    store.markWatchedProgressWithUndo(snapshot.profileId, candidate.streamId, now)
                }
            }
            check(allowed(snapshot.profileId))
            tokens
        }
    )

    /** A stale item refuses the whole undo, rolling back earlier compensations as well. */
    fun undo(tokens: List<RoomHistorySyncStore.ProgressUndo>, now: Long): Boolean {
        if (tokens.isEmpty()) return false
        return try {
            database.runInTransaction(
                Callable {
                    val profile = tokens.first().profileId
                    for (token in tokens) {
                        if (token.profileId != profile || !allowed(profile) || !store.undoWatchedProgress(token, now)) {
                            throw StaleUndo()
                        }
                    }
                    if (!allowed(profile)) throw StaleUndo()
                    true
                }
            )
        } catch (_: StaleUndo) {
            false
        }
    }

    private class StaleUndo : IllegalStateException()
}
