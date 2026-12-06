/*
 * Copyright 2017 Mauricio Colli <mauriciocolli@outlook.com>
 * InfoCache.java is part of NewPipe
 *
 * License: GPL-3.0+
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package org.schabi.newpipe.util;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.collection.LruCache;

import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.extractor.Info;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;

import java.util.Map;

public final class InfoCache {
    private final String TAG = getClass().getSimpleName();
    private static final boolean DEBUG = MainActivity.DEBUG;

    private static final InfoCache INSTANCE = new InfoCache();
    private static final int MAX_CACHE_UNITS = ProcessCacheBudget.DEFAULT_EXTRACTOR_UNITS;

    private static final LruCache<String, CacheData> LRU_CACHE =
            new LruCache<>(MAX_CACHE_UNITS) {
                @Override
                protected int sizeOf(@NonNull final String key, @NonNull final CacheData value) {
                    return value.cost;
                }
            };

    private static long generation;

    private InfoCache() {
        // no instance
    }

    /**
     * Identifies the type of {@link Info} to put into the cache.
     */
    public enum Type {
        STREAM,
        CHANNEL,
        CHANNEL_TAB,
        COMMENTS,
        PLAYLIST,
        KIOSK,
        KIOSK_BROWSE,
    }

    public static InfoCache getInstance() {
        return INSTANCE;
    }

    @NonNull
    private static String keyOf(final int serviceId,
                                @NonNull final String url,
                                @NonNull final Type cacheType) {
        return serviceId + ":" + cacheType.ordinal() + ":" + url;
    }

    private static void removeStaleCache() {
        for (final Map.Entry<String, CacheData> entry : InfoCache.LRU_CACHE.snapshot().entrySet()) {
            final CacheData data = entry.getValue();
            if (data != null && data.isExpired()) {
                InfoCache.LRU_CACHE.remove(entry.getKey());
            }
        }
    }

    @Nullable
    private static Info getInfo(@NonNull final String key) {
        final CacheData data = InfoCache.LRU_CACHE.get(key);
        if (data == null) {
            return null;
        }

        if (data.isExpired()) {
            InfoCache.LRU_CACHE.remove(key);
            return null;
        }

        return data.info;
    }

    @Nullable
    public Info getFromKey(final int serviceId,
                           @NonNull final String url,
                           @NonNull final Type cacheType) {
        if (DEBUG) {
            Log.d(TAG, "getFromKey() called with: "
                    + "serviceId = [" + serviceId + "], url = [" + url + "]");
        }
        synchronized (LRU_CACHE) {
            return getInfo(keyOf(serviceId, url, cacheType));
        }
    }

    public void putInfo(final int serviceId,
                        @NonNull final String url,
                        @NonNull final Info info,
                        @NonNull final Type cacheType) {
        if (DEBUG) {
            Log.d(TAG, "putInfo() called with: info = [" + info + "]");
        }

        final long expirationMillis = StreamCacheLifetime.expiration(info,
                ServiceHelper.getCacheExpirationMillis(info.getServiceId()));
        synchronized (LRU_CACHE) {
            final String key = keyOf(serviceId, url, cacheType);
            if (expirationMillis <= 0) {
                LRU_CACHE.remove(key);
                return;
            }
            final int cost = InfoCacheCost.units(info);
            if (cost > LRU_CACHE.maxSize()) {
                // A single huge extractor result must not displace the entire warm cache.
                LRU_CACHE.remove(key);
                return;
            }
            final CacheData data = new CacheData(info, expirationMillis, cost);
            LRU_CACHE.put(key, data);
        }
    }

    public void removeInfo(final int serviceId,
                           @NonNull final String url,
                           @NonNull final Type cacheType) {
        if (DEBUG) {
            Log.d(TAG, "removeInfo() called with: "
                    + "serviceId = [" + serviceId + "], url = [" + url + "]");
        }
        synchronized (LRU_CACHE) {
            LRU_CACHE.remove(keyOf(serviceId, url, cacheType));
        }
    }

    public long getGeneration() {
        synchronized (LRU_CACHE) {
            return generation;
        }
    }

    public void putInfoIfGeneration(final long expectedGeneration,
                                    final int serviceId,
                                    @NonNull final String url,
                                    @NonNull final Info info,
                                    @NonNull final Type cacheType) {
        synchronized (LRU_CACHE) {
            if (generation == expectedGeneration) {
                putInfo(serviceId, url, info, cacheType);
            }
        }
    }

    /**
     * Apply the new country and invalidate extraction results under the same cache lock.
     * @param country the newly selected content country
     */
    public void updateContentCountry(@NonNull final ContentCountry country) {
        synchronized (LRU_CACHE) {
            if (!country.equals(NewPipe.getPreferredContentCountry())) {
                NewPipe.setPreferredContentCountry(country);
                generation++;
                LRU_CACHE.evictAll();
            }
        }
    }

    /**
     * Apply language and country together and retire cached or in-flight extraction results
     * whenever either content preference changes.
     * @param localization the selected content language
     * @param country the selected content country
     */
    public void updateContentLocale(@NonNull final Localization localization,
                                    @NonNull final ContentCountry country) {
        synchronized (LRU_CACHE) {
            if (!localization.equals(NewPipe.getPreferredLocalization())
                    || !country.equals(NewPipe.getPreferredContentCountry())) {
                NewPipe.setupLocalization(localization, country);
                generation++;
                LRU_CACHE.evictAll();
            }
        }
    }

    public void clearCache() {
        if (DEBUG) {
            Log.d(TAG, "clearCache() called");
        }
        synchronized (LRU_CACHE) {
            generation++;
            LRU_CACHE.evictAll();
        }
    }

    public void trimCache() {
        if (DEBUG) {
            Log.d(TAG, "trimCache() called");
        }
        synchronized (LRU_CACHE) {
            removeStaleCache();
            LRU_CACHE.trimToSize(ProcessCacheBudget.trimmedExtractorUnits(LRU_CACHE.maxSize()));
        }
    }

    /**
     * Trim disposable extraction results and invalidate in-flight cache writes from
     * the old generation. The result can still be delivered to its original caller.
     */
    public void trimForMemoryPressure() {
        synchronized (LRU_CACHE) {
            generation++;
            removeStaleCache();
            LRU_CACHE.trimToSize(ProcessCacheBudget.trimmedExtractorUnits(LRU_CACHE.maxSize()));
        }
    }

    /**
     * Configure disposable extractor retention for the current device memory class.
     * @param maxUnits maximum estimated retention units
     */
    public void configureBudget(final int maxUnits) {
        synchronized (LRU_CACHE) {
            if (LRU_CACHE.maxSize() != maxUnits) {
                generation++;
                LRU_CACHE.resize(maxUnits);
            }
        }
    }

    public int getBudgetUnits() {
        synchronized (LRU_CACHE) {
            return LRU_CACHE.maxSize();
        }
    }

    public int getUsedUnits() {
        synchronized (LRU_CACHE) {
            return LRU_CACHE.size();
        }
    }

    public long getSize() {
        synchronized (LRU_CACHE) {
            return LRU_CACHE.snapshot().size();
        }
    }

    private static final class CacheData {
        private final long expireTimestamp;
        private final Info info;
        private final int cost;

        private CacheData(@NonNull final Info info, final long timeoutMillis, final int cost) {
            this.expireTimestamp = System.currentTimeMillis() + timeoutMillis;
            this.info = info;
            this.cost = cost;
        }

        private boolean isExpired() {
            return System.currentTimeMillis() > expireTimestamp;
        }
    }
}
