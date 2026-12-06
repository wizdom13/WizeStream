package org.schabi.newpipe.player.seekbarpreview;

import static org.schabi.newpipe.player.seekbarpreview.SeekbarPreviewThumbnailHelper.SeekbarPreviewThumbnailType;
import static org.schabi.newpipe.player.seekbarpreview.SeekbarPreviewThumbnailHelper.getSeekbarPreviewThumbnailType;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.LruCache;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.schabi.newpipe.extractor.stream.Frameset;
import org.schabi.newpipe.util.image.CoilHelper;

import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

import coil3.request.Disposable;

/** Coordinates asynchronous storyboard requests from the main thread. */
public class SeekbarPreviewThumbnailHolder {
    private static final int CACHE_BYTES = 8 * 1024 * 1024;
    private final LruCache<Integer, Bitmap> pages = new LruCache<>(CACHE_BYTES) {
        @Override
        protected int sizeOf(final Integer key, final Bitmap bitmap) {
            // Bound both memory (8 MiB) and the number of retained pages (at most three).
            return Math.max(CACHE_BYTES / 3, bitmap.getAllocationByteCount());
        }
    };
    private final BitmapLoader loader;
    private Context context;
    private Frameset frameset;
    private List<Frameset> fallbackFramesets = List.of();
    private int activeFramesetIndex;
    private final StoryboardFallbackScope fallbackScope = new StoryboardFallbackScope();
    private Disposable request;
    private long generation;
    private int pendingPage = -1;
    private int positionMs;
    private Consumer<Bitmap> consumer;

    public SeekbarPreviewThumbnailHolder() {
        this((ctx, url, callback) ->
                CoilHelper.INSTANCE.loadSeekbarPreview(ctx, url, callback));
    }

    SeekbarPreviewThumbnailHolder(final BitmapLoader loader) {
        this.loader = loader;
    }

    public void resetFrom(@NonNull final Context newContext, final List<Frameset> framesets) {
        resetFrom(newContext, framesets, getSeekbarPreviewThumbnailType(newContext));
    }

    void resetFrom(final Context newContext, final List<Frameset> framesets, final int type) {
        clear();
        context = newContext.getApplicationContext();
        if (type != SeekbarPreviewThumbnailType.NONE) {
            final Comparator<Frameset> quality = Comparator.comparingLong(
                    fs -> (long) fs.getFrameHeight() * fs.getFrameWidth());
            fallbackFramesets = framesets.stream()
                    .filter(SeekbarPreviewThumbnailHolder::isValid)
                    .sorted(type == SeekbarPreviewThumbnailType.HIGH_QUALITY
                            ? quality.reversed() : quality)
                    .toList();
            if (!fallbackFramesets.isEmpty()) {
                frameset = fallbackFramesets.get(0);
            }
        }
    }

    private static boolean isValid(final Frameset value) {
        return value.getDurationPerFrame() > 0 && value.getTotalCount() > 0
                && value.getFrameWidth() > 0 && value.getFrameHeight() > 0
                && value.getFramesPerPageX() > 0 && value.getFramesPerPageY() > 0
                && !value.getUrls().isEmpty();
    }

    /**
     * Supplies a fresh cropped bitmap; the receiver owns and may recycle it.
     * @param positionInMs the requested seek position
     * @param callback receives the crop, or null while unavailable, on the main thread
     */
    public void requestBitmapAt(final int positionInMs, final Consumer<Bitmap> callback) {
        if (frameset == null) {
            callback.accept(null);
            return;
        }
        positionMs = Math.max(0, positionInMs);
        if (activeFramesetIndex > 0
                && fallbackScope.shouldRestore(fallbackFramesets.get(0), positionMs)) {
            cancelRequest();
            activeFramesetIndex = 0;
            frameset = fallbackFramesets.get(0);
            pages.evictAll();
        }
        final int page = boundsAt(positionMs)[0];
        if (page < 0 || page >= frameset.getUrls().size()
                || frameset.getUrls().get(page).isBlank()) {
            retryNextFrameset(callback);
            return;
        }
        final Bitmap cached = pages.get(page);
        if (cached != null) {
            final Bitmap preview = crop(cached, positionMs);
            if (preview != null) {
                cancelRequest();
                callback.accept(preview);
            } else {
                pages.remove(page);
                retryNextFrameset(callback);
            }
            return;
        }
        consumer = callback;
        if (page == pendingPage) {
            return; // Keep one in-flight request, delivering the latest position on this page.
        }
        cancelRequest();
        consumer = callback;
        pendingPage = page;
        final long token = generation;
        callback.accept(null);
        if (token != generation) {
            return;
        }
        final Disposable submitted = loader.load(context, frameset.getUrls().get(page), bitmap -> {
            if (token != generation) {
                return;
            }
            pendingPage = -1;
            request = null;
            final Bitmap crop = crop(bitmap, positionMs);
            final Consumer<Bitmap> receiver = consumer;
            consumer = null;
            if (crop == null) {
                if (receiver != null) {
                    retryNextFrameset(receiver);
                }
                return;
            }
            pages.put(page, bitmap);
            if (receiver != null) {
                receiver.accept(crop);
            } else {
                crop.recycle();
            }
        });
        // A loader can complete immediately. Do not replace a newer fallback request
        // with the completed request's handle.
        if (token == generation && pendingPage == page) {
            request = submitted;
        } else {
            submitted.dispose();
        }
    }

    private void retryNextFrameset(final Consumer<Bitmap> callback) {
        cancelRequest();
        // A missing page or invalid crop should try the other advertised quality,
        // not leave an otherwise usable preview permanently blank.
        if (activeFramesetIndex + 1 < fallbackFramesets.size()) {
            if (activeFramesetIndex == 0) {
                fallbackScope.recordFailure(frameset, positionMs);
            }
            activeFramesetIndex++;
            frameset = fallbackFramesets.get(activeFramesetIndex);
            pages.evictAll();
            requestBitmapAt(positionMs, callback);
        } else {
            callback.accept(null);
        }
    }

    private int[] boundsAt(final int position) {
        return StoryboardFallbackScope.boundsAt(frameset, position);
    }

    @Nullable
    private Bitmap crop(@Nullable final Bitmap bitmap, final int position) {
        if (bitmap == null || bitmap.isRecycled()
                || bitmap.getWidth() < frameset.getFrameWidth()
                || bitmap.getHeight() < frameset.getFrameHeight()) {
            return null;
        }
        final int[] bounds = boundsAt(position);
        final int left = bounds[1];
        final int top = bounds[2];
        // A truncated sprite cannot provide this frame. Clamping would display an
        // unrelated scene at the requested time, and would hide the fallback path.
        if (left < 0 || top < 0 || left > bitmap.getWidth() - frameset.getFrameWidth()
                || top > bitmap.getHeight() - frameset.getFrameHeight()) {
            return null;
        }
        final Bitmap result = Bitmap.createBitmap(bitmap, left, top,
                frameset.getFrameWidth(), frameset.getFrameHeight());
        // The UI recycles its crop. Never give it a bitmap owned by Coil or this cache.
        return result == bitmap ? result.copy(Bitmap.Config.ARGB_8888, false) : result;
    }

    public void cancelRequest() {
        generation++;
        pendingPage = -1;
        consumer = null;
        if (request != null) {
            request.dispose();
            request = null;
        }
    }

    public void clear() {
        cancelRequest();
        frameset = null;
        fallbackFramesets = List.of();
        activeFramesetIndex = 0;
        fallbackScope.clear();
        context = null;
        // Coil owns the page bitmaps. Drop references without recycling shared images.
        pages.evictAll();
    }

    interface BitmapLoader {
        Disposable load(Context context, String url, Consumer<Bitmap> callback);
    }
}
