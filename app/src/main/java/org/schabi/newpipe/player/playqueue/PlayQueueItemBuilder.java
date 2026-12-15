package org.schabi.newpipe.player.playqueue;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;

import org.schabi.newpipe.local.media.LocalMediaThumbnailLoader;
import org.schabi.newpipe.local.radio.RadioStationArtwork;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.OriginalVideoTitles;
import org.schabi.newpipe.util.ServiceHelper;
import org.schabi.newpipe.util.image.CoilHelper;
import org.schabi.newpipe.util.image.ExtractorImageCompat;

public class PlayQueueItemBuilder {
    private static final String TAG = PlayQueueItemBuilder.class.toString();
    private OnSelectedListener onItemClickListener;

    public PlayQueueItemBuilder(final Context context) {
    }

    public void setOnSelectedListener(final OnSelectedListener listener) {
        this.onItemClickListener = listener;
    }

    public void buildStreamInfoItem(final PlayQueueItemHolder holder, final PlayQueueItem item) {
        buildStreamInfoItem(holder, new LazyQueueItems.RowBinding(item, () -> item));
    }

    void buildStreamInfoItem(final PlayQueueItemHolder holder,
                             final LazyQueueItems.RowBinding row) {
        final PlayQueueItem item = row.getPreview();
        OriginalVideoTitles.bind(holder.itemVideoTitleView, item.getServiceId(),
                item.getUrl(), item.getTitle());
        final String sourceName;
        if (item.isLiveTv()) {
            sourceName = holder.itemView.getContext().getString(
                    org.schabi.newpipe.R.string.live_tv);
        } else if (item.isRadio()) {
            sourceName = holder.itemView.getContext().getString(
                    org.schabi.newpipe.R.string.live_radio);
        } else {
            sourceName = item.isLocalMedia()
                ? holder.itemView.getContext().getString(
                        org.schabi.newpipe.R.string.local_media_on_device)
                    : ServiceHelper.getNameOfServiceById(item.getServiceId());
        }
        holder.itemAdditionalDetailsView.setText(Localization.concatenateStrings(
                item.getUploader(), sourceName));

        if (item.getDuration() > 0) {
            holder.itemDurationView.setText(Localization.getDurationString(item.getDuration()));
        } else {
            holder.itemDurationView.setVisibility(View.GONE);
        }

        RadioStationArtwork.clearView(holder.itemThumbnailView);
        if (item.isRadio()) {
            LocalMediaThumbnailLoader.INSTANCE.clear(holder.itemThumbnailView);
            RadioStationArtwork.loadView(holder.itemThumbnailView, item);
        } else if (item.isLiveTv()) {
            LocalMediaThumbnailLoader.INSTANCE.clear(holder.itemThumbnailView);
            CoilHelper.INSTANCE.loadThumbnail(holder.itemThumbnailView,
                    item.getLocalThumbnailUrl());
        } else if (item.isLocalMedia()) {
            LocalMediaThumbnailLoader.INSTANCE.load(holder.itemThumbnailView, item);
        } else {
            LocalMediaThumbnailLoader.INSTANCE.clear(holder.itemThumbnailView);
            CoilHelper.INSTANCE.loadThumbnail(holder.itemThumbnailView,
                    ExtractorImageCompat.thumbnailImages(item));
        }

        holder.itemRoot.setOnClickListener(view -> {
            if (onItemClickListener != null) {
                onItemClickListener.selected(row.selectedItem(), view);
            }
        });

        holder.itemRoot.setOnLongClickListener(view -> {
            if (onItemClickListener != null) {
                onItemClickListener.held(row.selectedItem(), view);
                return true;
            }
            return false;
        });

        holder.itemHandle.setOnTouchListener(getOnTouchListener(holder));
    }

    private View.OnTouchListener getOnTouchListener(final PlayQueueItemHolder holder) {
        return (view, motionEvent) -> {
            view.performClick();
            if (motionEvent.getActionMasked() == MotionEvent.ACTION_DOWN
                    && onItemClickListener != null) {
                onItemClickListener.onStartDrag(holder);
            }
            return false;
        };
    }

    public interface OnSelectedListener {
        void selected(PlayQueueItem item, View view);

        void held(PlayQueueItem item, View view);

        void onStartDrag(PlayQueueItemHolder viewHolder);
    }
}
