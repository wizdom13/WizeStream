package org.schabi.newpipe.player.seekbarpreview

import android.graphics.Bitmap
import coil3.request.Disposable
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.schabi.newpipe.extractor.stream.Frameset

@RunWith(RobolectricTestRunner::class)
class SeekbarPreviewFallbackTest {
    @Test
    fun failedHighQualityPageFallsBackToLowerQualityWithoutExtraExtraction() {
        val urls = mutableListOf<String>()
        val callbacks = mutableListOf<java.util.function.Consumer<Bitmap>>()
        val holder = SeekbarPreviewThumbnailHolder { _, url, callback ->
            urls.add(url)
            callbacks.add(callback)
            mock(Disposable::class.java)
        }
        val high = Frameset(listOf("high"), 4, 4, 1, 1000, 1, 1)
        val low = Frameset(listOf("low"), 2, 2, 1, 1000, 1, 1)
        holder.resetFrom(RuntimeEnvironment.getApplication(), listOf(high, low), 0)
        val result = AtomicReference<Bitmap>()
        holder.requestBitmapAt(0) { result.set(it) }
        assertEquals(listOf("high"), urls)
        callbacks[0].accept(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        assertEquals(listOf("high", "low"), urls)
        callbacks[1].accept(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888))
        assertNotNull(result.get())
        assertEquals(2, result.get().width)
    }

    @Test
    fun missingPreferredPageFallsBackToCompleteStoryboard() {
        val urls = mutableListOf<String>()
        val callbacks = mutableListOf<java.util.function.Consumer<Bitmap>>()
        val holder = SeekbarPreviewThumbnailHolder { _, url, callback ->
            urls.add(url)
            callbacks.add(callback)
            mock(Disposable::class.java)
        }
        val high = Frameset(listOf("high-first"), 4, 4, 2, 1000, 1, 1)
        val low = Frameset(listOf("low-first", "low-second"), 2, 2, 2, 1000, 1, 1)
        holder.resetFrom(RuntimeEnvironment.getApplication(), listOf(high, low), 0)
        val result = AtomicReference<Bitmap>()
        holder.requestBitmapAt(1000) { result.set(it) }
        assertEquals(listOf("low-second"), urls)
        callbacks.single().accept(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888))
        assertEquals(2, result.get().width)
    }

    @Test
    fun truncatedCachedPageFallsBackInsteadOfShowingWrongScene() {
        val urls = mutableListOf<String>()
        val callbacks = mutableListOf<java.util.function.Consumer<Bitmap>>()
        val holder = SeekbarPreviewThumbnailHolder { _, url, callback ->
            urls.add(url)
            callbacks.add(callback)
            mock(Disposable::class.java)
        }
        val high = Frameset(listOf("high"), 4, 4, 2, 1000, 2, 1)
        val low = Frameset(listOf("low"), 2, 2, 2, 1000, 2, 1)
        holder.resetFrom(RuntimeEnvironment.getApplication(), listOf(high, low), 0)
        val result = AtomicReference<Bitmap>()
        holder.requestBitmapAt(0) { result.set(it) }
        callbacks[0].accept(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))
        assertEquals(4, result.get().width)

        holder.requestBitmapAt(1000) { result.set(it) }
        assertEquals(listOf("high", "low"), urls)
        callbacks[1].accept(Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888))
        assertEquals(2, result.get().width)
    }

    @Test
    fun leavingFailedPreferredPageRestoresQualityAndIgnoresRetiredFallback() {
        val urls = mutableListOf<String>()
        val callbacks = mutableListOf<java.util.function.Consumer<Bitmap>>()
        val handles = mutableListOf<Disposable>()
        val holder = SeekbarPreviewThumbnailHolder { _, url, callback ->
            urls.add(url)
            callbacks.add(callback)
            mock(Disposable::class.java).also(handles::add)
        }
        val high = Frameset(listOf("high-first", "high-second"), 4, 4, 4, 1000, 2, 1)
        val low = Frameset(listOf("low-first", "low-second"), 2, 2, 4, 1000, 2, 1)
        holder.resetFrom(RuntimeEnvironment.getApplication(), listOf(high, low), 0)
        val result = AtomicReference<Bitmap>()
        holder.requestBitmapAt(0) { result.set(it) }
        callbacks[0].accept(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        holder.requestBitmapAt(1000) { result.set(it) }
        assertEquals(listOf("high-first", "low-first"), urls)

        holder.requestBitmapAt(2000) { result.set(it) }
        assertEquals(listOf("high-first", "low-first", "high-second"), urls)
        org.mockito.Mockito.verify(handles[1]).dispose()
        callbacks[1].accept(Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888))
        assertNull(result.get())
        callbacks[2].accept(Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888))
        assertEquals(4, result.get().width)
    }

    @Test
    fun returningFromAnAbsentPageRecoversTheAvailablePreferredPage() {
        val urls = mutableListOf<String>()
        val callbacks = mutableListOf<java.util.function.Consumer<Bitmap>>()
        val holder = SeekbarPreviewThumbnailHolder { _, url, callback ->
            urls.add(url)
            callbacks.add(callback)
            mock(Disposable::class.java)
        }
        val high = Frameset(listOf("high-first"), 4, 4, 2, 1000, 1, 1)
        val low = Frameset(listOf("low-first", "low-second"), 2, 2, 2, 1000, 1, 1)
        holder.resetFrom(RuntimeEnvironment.getApplication(), listOf(high, low), 0)
        val result = AtomicReference<Bitmap>()
        holder.requestBitmapAt(1000) { result.set(it) }
        callbacks[0].accept(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888))
        assertEquals(2, result.get().width)

        holder.requestBitmapAt(0) { result.set(it) }
        assertEquals(listOf("low-second", "high-first"), urls)
        callbacks[1].accept(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))
        assertEquals(4, result.get().width)
    }

    @Test
    fun overflowingProviderGeometryIsRejectedBeforeSelectingAQuality() {
        val urls = mutableListOf<String>()
        val callbacks = mutableListOf<java.util.function.Consumer<Bitmap>>()
        val holder = SeekbarPreviewThumbnailHolder { _, url, callback ->
            urls.add(url)
            callbacks.add(callback)
            mock(Disposable::class.java)
        }
        val invalid = listOf(
            Frameset(listOf("overflow-grid"), 4, 4, 2, 1000, 65536, 65536),
            Frameset(listOf("overflow-width"), Int.MAX_VALUE, 4, 2, 1000, 2, 1),
            Frameset(listOf("overflow-height"), 4, Int.MAX_VALUE, 2, 1000, 1, 2)
        )
        val valid = Frameset(listOf("valid"), 2, 2, 2, 1000, 2, 1)
        holder.resetFrom(RuntimeEnvironment.getApplication(), invalid + valid, 0)
        val result = AtomicReference<Bitmap>()
        holder.requestBitmapAt(1000) { result.set(it) }
        assertEquals(listOf("valid"), urls)
        callbacks.single().accept(Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888))
        assertEquals(2, result.get().width)
    }

    @Test
    fun maximumFrameCountDoesNotWrapBackToTheFirstFrame() {
        val frameset = Frameset(listOf("first", "second"), 2, 2, Int.MAX_VALUE, 1000, 2, 1)
        org.junit.Assert.assertTrue(StoryboardFallbackScope.isValid(frameset))
        org.junit.Assert.assertArrayEquals(
            intArrayOf(1, 2, 0, 4, 2),
            StoryboardFallbackScope.boundsAt(frameset, 3000)
        )
    }

    @Test
    fun synchronousFailureDoesNotReplacePendingFallbackHandle() {
        val first = mock(Disposable::class.java)
        val fallback = mock(Disposable::class.java)
        val urls = mutableListOf<String>()
        val holder = SeekbarPreviewThumbnailHolder { _, url, callback ->
            urls.add(url)
            if (url == "high") {
                callback.accept(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
                first
            } else {
                fallback
            }
        }
        val high = Frameset(listOf("high"), 4, 4, 1, 1000, 1, 1)
        val low = Frameset(listOf("low"), 2, 2, 1, 1000, 1, 1)
        holder.resetFrom(RuntimeEnvironment.getApplication(), listOf(high, low), 0)
        holder.requestBitmapAt(0) { }
        assertEquals(listOf("high", "low"), urls)
        holder.cancelRequest()
        org.mockito.Mockito.verify(fallback).dispose()
    }
}
