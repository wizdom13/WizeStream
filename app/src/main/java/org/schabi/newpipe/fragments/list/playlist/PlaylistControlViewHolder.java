package org.schabi.newpipe.fragments.list.playlist;

import org.schabi.newpipe.player.playqueue.PlayQueue;

import java.util.function.Consumer;

/**
 * Interface for {@code R.layout.playlist_control} view holders
 * to give access to the play queue.
 */
public interface PlaylistControlViewHolder {
    PlayQueue getPlayQueue();

    /**
     * A windowed implementation can build a complete queue off the UI thread.
     * @param callback receives the complete selected queue
     */
    default void requestPlayQueue(final Consumer<PlayQueue> callback) {
        callback.accept(getPlayQueue());
    }

    default void requestQueueForAppend(final Consumer<PlayQueue> callback) {
        requestPlayQueue(callback);
    }
}
