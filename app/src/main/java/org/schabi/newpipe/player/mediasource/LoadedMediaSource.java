package org.schabi.newpipe.player.mediasource;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.WrappingMediaSource;

import org.schabi.newpipe.player.mediaitem.MediaItemTag;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;

public class LoadedMediaSource extends WrappingMediaSource implements ManagedMediaSource {
    private final PlayQueueItem stream;
    private final MediaItem mediaItem;
    private final long expireTimestamp;
    private final MediaSource sourceForLiveRefresh;

    /**
     * Uses a {@link WrappingMediaSource} to wrap one child {@link MediaSource}s
     * containing actual media. This wrapper {@link LoadedMediaSource} holds the expiration
     * timestamp as a {@link ManagedMediaSource} to allow explicit playlist management under
     * {@link ManagedMediaSourcePlaylist}.
     *
     * @param source            The child media source with actual media.
     * @param tag               Metadata for the child media source.
     * @param stream            The queue item associated with the media source.
     * @param expireTimestamp   The timestamp when the media source expires and might not be
     *                          available for playback.
     */
    public LoadedMediaSource(@NonNull final MediaSource source,
                             @NonNull final MediaItemTag tag,
                             @NonNull final PlayQueueItem stream,
                             final long expireTimestamp) {
        super(source);
        this.sourceForLiveRefresh = source;
        this.stream = stream;
        this.expireTimestamp = expireTimestamp;

        // Keep the public logical item contract used by live refresh and downloaded-copy policy.
        this.mediaItem = tag.withExtras(this).asMediaItem();
    }

    public PlayQueueItem getStream() {
        return stream;
    }

    public MediaSource getSourceForLiveRefresh() {
        return sourceForLiveRefresh;
    }

    private boolean isExpired() {
        return System.currentTimeMillis() >= expireTimestamp;
    }

    @NonNull
    @Override
    public MediaItem getMediaItem() {
        return mediaItem;
    }

    @Nullable
    @Override
    public Timeline getInitialTimeline() {
        final Timeline initialTimeline = super.getInitialTimeline();
        return initialTimeline == null || !stream.isLocalMedia() ? initialTimeline
                : new ManagedSourceTimeline(initialTimeline, mediaItem);
    }

    @Override
    protected void onChildSourceInfoRefreshed(@NonNull final Timeline newTimeline) {
        // The observed learning failure uses direct local media. Keep remote, live, and
        // downloaded-copy timelines unchanged until their ownership contracts are qualified.
        if (stream.isLocalMedia()) {
            refreshSourceInfo(new ManagedSourceTimeline(newTimeline, mediaItem));
        } else {
            super.onChildSourceInfoRefreshed(newTimeline);
        }
    }

    @Override
    public boolean shouldBeReplacedWith(@NonNull final PlayQueueItem newIdentity,
                                        final boolean isInterruptable) {
        return newIdentity != stream || (isInterruptable && isExpired());
    }

    @Override
    public boolean isStreamEqual(@NonNull final PlayQueueItem otherStream) {
        return this.stream == otherStream;
    }
}
