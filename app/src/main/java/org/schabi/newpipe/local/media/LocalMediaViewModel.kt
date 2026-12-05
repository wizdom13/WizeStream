/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.media

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LocalMediaViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = LocalMediaRepository(application)
    private val executor = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue())
    private val mainHandler = Handler(Looper.getMainLooper())
    private var loadJob: Future<*>? = null
    private var genreJob: Future<*>? = null
    private var genreGeneration = 0L
    private var genreIndexEnabled = false
    private var indexedGeneration = -1
    private val generation = AtomicInteger()
    private val mutableState = MutableLiveData(LocalMediaLibraryState(isLoading = false))
    private var currentAccess: LocalMediaAccess? = null

    val state: LiveData<LocalMediaLibraryState> = mutableState

    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            currentAccess?.let { load(it, force = true) }
        }
    }

    init {
        application.contentResolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            true,
            mediaObserver
        )
        application.contentResolver.registerContentObserver(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            true,
            mediaObserver
        )
    }

    fun refresh() {
        currentAccess?.let { load(it, force = true) }
    }

    fun load(access: LocalMediaAccess, force: Boolean = false) {
        if (force) LocalMediaMetadataLoader.invalidateCache()
        if (!access.hasAnyAccess) {
            generation.incrementAndGet()
            loadJob?.cancel(true)
            cancelGenreScan()
            executor.purge()
            currentAccess = access
            mutableState.value = LocalMediaLibraryState(isLoading = false)
            return
        }
        if (
            !force && currentAccess == access &&
            mutableState.value?.library != LocalMediaLibrary.EMPTY
        ) {
            return
        }

        currentAccess = access
        val requestedGeneration = generation.incrementAndGet()
        loadJob?.cancel(true)
        cancelGenreScan()
        executor.purge()
        mutableState.value = LocalMediaLibraryState(
            isLoading = true,
            library = mutableState.value?.library ?: LocalMediaLibrary.EMPTY
        )
        loadJob = executor.submit {
            val library = repository.query(access)
            mainHandler.post {
                if (generation.get() == requestedGeneration) {
                    mutableState.value = LocalMediaLibraryState(isLoading = false, library = library)
                    indexMissingGenres()
                }
            }
        }
    }

    /** The existing Genres tab opts into reading missing embedded tags on a worker. */
    fun setGenreIndexEnabled(enabled: Boolean) {
        if (genreIndexEnabled == enabled) return
        genreIndexEnabled = enabled
        if (enabled) {
            indexMissingGenres()
        } else {
            cancelGenreScan()
            executor.purge()
            mutableState.value?.takeIf { it.isIndexingGenres }?.let {
                mutableState.value = it.copy(isIndexingGenres = false)
            }
        }
    }

    private fun cancelGenreScan() {
        genreGeneration++
        genreJob?.cancel(true)
        genreJob = null
    }

    private fun indexMissingGenres() {
        val snapshot = mutableState.value ?: return
        val requestedGeneration = generation.get()
        if (!genreIndexEnabled || snapshot.isLoading || genreJob != null ||
            indexedGeneration == requestedGeneration
        ) {
            return
        }
        if (snapshot.library.audioItems.none { it.genres.isEmpty() }) {
            indexedGeneration = requestedGeneration
            return
        }
        val request = ++genreGeneration
        mutableState.value = snapshot.copy(isIndexingGenres = true)
        genreJob = executor.submit {
            val result = LocalMediaGenreIndexer.enrich(
                snapshot.library.audioItems,
                cancelled = { Thread.currentThread().isInterrupted || generation.get() != requestedGeneration },
                readGenre = { item -> LocalMediaGenreIndexer.read(getApplication<Application>(), item.contentUri) }
            )
            mainHandler.post {
                if (generation.get() == requestedGeneration && genreGeneration == request && genreIndexEnabled) {
                    genreJob = null
                    if (result != null) {
                        indexedGeneration = requestedGeneration
                        mutableState.value = snapshot.copy(library = snapshot.library.copy(audioItems = result))
                    } else {
                        mutableState.value = snapshot
                    }
                }
            }
        }
    }

    override fun onCleared() {
        generation.incrementAndGet()
        loadJob?.cancel(true)
        cancelGenreScan()
        mainHandler.removeCallbacksAndMessages(null)
        getApplication<Application>().contentResolver.unregisterContentObserver(mediaObserver)
        executor.shutdownNow()
        super.onCleared()
    }
}
