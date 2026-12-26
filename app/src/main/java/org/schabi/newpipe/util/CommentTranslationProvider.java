package org.schabi.newpipe.util;

import android.content.Context;
import android.os.Build;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.NonNull;

import io.reactivex.rxjava3.disposables.Disposable;

public final class CommentTranslationProvider {
    public enum Failure {
        LANGUAGE_UNDETECTED,
        ALREADY_TARGET_LANGUAGE,
        ON_DEVICE_UNAVAILABLE,
        TRANSLATION_FAILED
    }

    public interface Callback {
        void onSuccess(@NonNull String translatedText);

        void onFailure(@NonNull Failure failure);
    }

    public interface AvailabilityCallback {
        void onResult(boolean available);
    }

    private CommentTranslationProvider() {
    }

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    public static boolean isAvailableOnPlatform() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    public static void checkAvailability(
            @NonNull final Context context,
            @NonNull final String text,
            @NonNull final AvailabilityCallback callback) {
        requestAvailability(context, text, callback);
    }

    /**
     * The caller should dispose the request when its bound comment or view is replaced.
     *
     * @param context context used to access application resources and platform services
     * @param text comment text whose translation availability should be checked
     * @param callback receives whether on-device translation is available
     * @return request that cancels pending work and result delivery when disposed
     */
    @NonNull
    public static Disposable requestAvailability(
            @NonNull final Context context,
            @NonNull final String text,
            @NonNull final AvailabilityCallback callback) {
        if (OfflineTranslator.enabled(context)) {
            callback.onResult(OfflineTranslator.accepts(text));
            return Disposable.disposed();
        }
        if (!isAvailableOnPlatform() || text.trim().isEmpty()) {
            callback.onResult(false);
            return Disposable.disposed();
        }
        return CommentTranslationBackend.checkAvailability(context, text, callback);
    }

    public static void translate(@NonNull final Context context,
                                 @NonNull final String text,
                                 @NonNull final Callback callback) {
        requestTranslation(context, text, callback);
    }

    /**
     * Cancels queued work, result delivery, and any created platform translation session.
     *
     * @param context context used to access application resources and platform services
     * @param text comment text to translate into the configured target language
     * @param callback receives the translated text or a translation failure
     * @return request that cancels pending work, result delivery, and its session when disposed
     */
    @NonNull
    public static Disposable requestTranslation(
            @NonNull final Context context,
            @NonNull final String text,
            @NonNull final Callback callback) {
        if (OfflineTranslator.enabled(context)) {
            return OfflineTranslator.translate(context, text, callback);
        }
        return requestPlatformTranslation(context, text, callback);
    }

    @NonNull
    static Disposable requestPlatformTranslation(
            @NonNull final Context context,
            @NonNull final String text,
            @NonNull final Callback callback) {
        if (!isAvailableOnPlatform()) {
            callback.onFailure(Failure.ON_DEVICE_UNAVAILABLE);
            return Disposable.disposed();
        }
        if (text.trim().isEmpty()) {
            callback.onFailure(Failure.LANGUAGE_UNDETECTED);
            return Disposable.disposed();
        }
        return CommentTranslationBackend.translate(context, text, callback);
    }
}
