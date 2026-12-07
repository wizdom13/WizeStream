package org.schabi.newpipe.player.playback;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.SurfaceHolder;

import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.util.Size;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.video.PlaceholderSurface;

/**
 * Prevent error message: 'Unrecoverable player error occurred'
 * In case of rotation some users see this kind of an error which is preventable
 * having a Callback that handles the lifecycle of the surface.
 * <p>
 * How?: In case we are no longer able to write to the surface eg. through rotation/putting in
 * background we set set a DummySurface. Although it it works on API >= 23 only.
 * Result: we get a little video interruption (audio is still fine) but we won't get the
 * 'Unrecoverable player error occurred' error message.
 * <p>
 * This implementation is based on:
 * 'ExoPlayer stuck in buffering after re-adding the surface view a few time #2703'
 * <p>
 * -> exoplayer fix suggestion link
 * https://github.com/google/ExoPlayer/issues/2703#issuecomment-300599981
 */
public final class SurfaceHolderCallback implements SurfaceHolder.Callback {

    private final Context context;
    private final Player player;
    private PlaceholderSurface placeholderSurface;
    private Handler mainHandler;
    private boolean released;

    public SurfaceHolderCallback(final Context context, final Player player) {
        this.context = context;
        this.player = player;
    }

    @Override
    public void surfaceCreated(final SurfaceHolder holder) {
        bindVideoSurface(holder);
    }

    @Override
    public void surfaceChanged(final SurfaceHolder holder,
                               final int format,
                               final int width,
                               final int height) {
        // Android 13 and newer can synchronously time out while Media3 detaches the
        // current output for a redundant size-only callback. surfaceCreated owns the live
        // output on those versions. Keep the legacy fullscreen/orientation rebind workaround
        // on Android 12 and older.
        if (shouldRebindOnSurfaceChanged(Build.VERSION.SDK_INT)) {
            bindVideoSurface(holder);
        }
        updateOutputResolution(width, height);
    }

    static boolean shouldRebindOnSurfaceChanged(final int sdkInt) {
        return sdkInt < Build.VERSION_CODES.TIRAMISU;
    }

    private void bindVideoSurface(final SurfaceHolder holder) {
        if (!released) {
            // A newer surface binding supersedes an Android 7 deferred destruction.
            cancelDeferredSurfaceSwitch();
            player.setVideoSurface(holder.getSurface());
            final Rect frame = holder.getSurfaceFrame();
            if (frame != null) {
                updateOutputResolution(frame.width(), frame.height());
            }
        }
    }

    private void updateOutputResolution(final int width, final int height) {
        if (released || !(player instanceof ExoPlayer)) {
            return;
        }
        // A raw Surface does not tell Media3 its dimensions. The effects pipeline needs an
        // explicit output size, including size-only callbacks on Android 13 and newer.
        final ExoPlayer exoPlayer = (ExoPlayer) player;
        final Size size = new Size(Math.max(0, width), Math.max(0, height));
        for (int index = 0; index < exoPlayer.getRendererCount(); index++) {
            if (exoPlayer.getRendererType(index) == C.TRACK_TYPE_VIDEO) {
                exoPlayer.createMessage(exoPlayer.getRenderer(index))
                        .setType(Renderer.MSG_SET_VIDEO_OUTPUT_RESOLUTION)
                        .setPayload(size)
                        .send();
            }
        }
    }

    /**
     * Rebinds the current surface after the display wakes if Android retained the view without
     * dispatching a fresh surface callback.
     *
     * @param holder holder belonging to the visible player surface
     * @return whether a valid surface was rebound
     */
    public boolean rebindVideoSurfaceIfValid(final SurfaceHolder holder) {
        if (released || !holder.getSurface().isValid()) {
            return false;
        }
        bindVideoSurface(holder);
        return true;
    }

    @Override
    public void surfaceDestroyed(final SurfaceHolder holder) {
        if (released) {
            return;
        }
        if (shouldDeferSurfaceDestroyedSwitch(Build.VERSION.SDK_INT)) {
            // Android 7 can detach the SurfaceView window reentrantly when Media3 switches output
            // inside this framework callback. Let SurfaceView finish performDeferredDestroy first.
            if (mainHandler == null) {
                mainHandler = new Handler(Looper.getMainLooper());
            }
            cancelDeferredSurfaceSwitch();
            mainHandler.post(this::switchToPlaceholderSurface);
        } else {
            switchToPlaceholderSurface();
        }
    }

    static boolean shouldDeferSurfaceDestroyedSwitch(final int sdkInt) {
        return sdkInt == Build.VERSION_CODES.N || sdkInt == Build.VERSION_CODES.N_MR1;
    }

    private void cancelDeferredSurfaceSwitch() {
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
    }

    private void switchToPlaceholderSurface() {
        if (released) {
            return;
        }
        if (placeholderSurface == null) {
            placeholderSurface = PlaceholderSurface.newInstanceV17(context, false);
        }
        player.setVideoSurface(placeholderSurface);
        updateOutputResolution(0, 0);
    }

    public void release() {
        if (released) {
            return;
        }
        released = true;
        cancelDeferredSurfaceSwitch();
        mainHandler = null;
        // Disconnect decoder output before releasing the surface it may still be using.
        try {
            player.clearVideoSurface();
        } finally {
            if (placeholderSurface != null) {
                placeholderSurface.release();
                placeholderSurface = null;
            }
        }
    }
}
