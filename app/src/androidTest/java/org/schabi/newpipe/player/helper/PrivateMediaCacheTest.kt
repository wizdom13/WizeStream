/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.helper

import android.content.Context
import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.local.history.IncognitoMode

@RunWith(AndroidJUnit4::class)
class PrivateMediaCacheTest {
    private val spec = DataSpec(Uri.parse("https://example.invalid/media.mp4"))

    @Test
    fun privatePlaybackCannotReadOrReplacePublicCacheEvenAfterLeavingIncognito() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previous = IncognitoMode.isEnabled(context)
        val directory = File(context.cacheDir, "privacy-${UUID.randomUUID()}")
        val provider = StandaloneDatabaseProvider(context)
        val cache = SimpleCache(directory, NoOpCacheEvictor(), provider)
        var privateQueue = false
        var payload = byteArrayOf(1, 2, 3)
        var upstreamOpens = 0
        val upstream = DataSource.Factory {
            // Prefetched sources must resolve the bytes at open, after any mode change.
            ByteArrayDataSource { uri ->
                assertEquals(spec.uri, uri)
                upstreamOpens++
                payload
            }
        }
        val factory = CacheFactory(context, null, cache, upstream, CacheKeyFactory.DEFAULT) { privateQueue }
        fun read(source: DataSource): ByteArray {
            val result = ByteArrayOutputStream()
            val buffer = ByteArray(8)
            try {
                source.open(spec)
                while (true) {
                    val size = source.read(buffer, 0, buffer.size)
                    if (size < 0) break
                    result.write(buffer, 0, size)
                }
            } finally {
                source.close()
            }
            return result.toByteArray()
        }
        try {
            IncognitoMode.setEnabled(context, false)
            assertArrayEquals(payload, read(factory.createDataSource()))
            assertEquals(1, upstreamOpens)
            assertEquals(3L, cache.cacheSpace)
            val delayed = factory.createDataSource()
            payload = byteArrayOf(4, 5, 6, 7)
            IncognitoMode.setEnabled(context, true)
            val privateSource = factory.createDataSource()
            assertArrayEquals(payload, read(delayed))
            assertEquals(2, upstreamOpens)
            IncognitoMode.setEnabled(context, false)
            assertArrayEquals(payload, read(privateSource))
            assertEquals(3, upstreamOpens)
            privateQueue = true
            assertArrayEquals(payload, read(factory.createDataSource()))
            assertEquals(4, upstreamOpens)
            privateQueue = false
            assertArrayEquals(byteArrayOf(1, 2, 3), read(factory.createDataSource()))
            assertEquals(4, upstreamOpens)
            assertEquals(3L, cache.cacheSpace)
        } finally {
            IncognitoMode.setEnabled(context, previous)
            cache.release()
            SimpleCache.delete(directory, provider)
            provider.close()
        }
    }

    @Test
    fun openedPublicCacheCannotContinueReadingAfterPrivacyTransition() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val previous = IncognitoMode.isEnabled(context)
        val provider = StandaloneDatabaseProvider(context)
        val directory = File(context.cacheDir, "privacy-${UUID.randomUUID()}")
        val cache = SimpleCache(directory, NoOpCacheEvictor(), provider)
        var payload = byteArrayOf(1, 2, 3)
        var upstreamOpens = 0
        val factory = CacheFactory(
            context,
            null,
            cache,
            DataSource.Factory {
                ByteArrayDataSource {
                    upstreamOpens++
                    payload
                }
            }
        )
        val buffer = ByteArray(8)
        try {
            IncognitoMode.setEnabled(context, false)
            val populate = factory.createDataSource()
            populate.open(spec)
            while (populate.read(buffer, 0, buffer.size) >= 0) { }
            populate.close()
            assertEquals(3L, cache.cacheSpace)

            val source = factory.createDataSource()
            try {
                source.open(spec)
                assertEquals(1, source.read(buffer, 0, 1))
                assertEquals(1, buffer[0].toInt())
                assertEquals(1, upstreamOpens)
                IncognitoMode.setEnabled(context, true)
                assertThrows(IOException::class.java) { source.read(buffer, 0, 1) }
                IncognitoMode.setEnabled(context, false)
                assertThrows(IOException::class.java) { source.read(buffer, 0, 1) }
                source.close()
                payload = byteArrayOf(4, 5, 6)
                source.open(spec.subrange(1))
                assertEquals(2, source.read(buffer, 0, buffer.size))
                assertEquals(5, buffer[0].toInt())
                assertEquals(2, upstreamOpens)
                assertEquals(3L, cache.cacheSpace)
            } finally {
                source.close()
            }
        } finally {
            IncognitoMode.setEnabled(context, previous)
            cache.release()
            SimpleCache.delete(directory, provider)
            provider.close()
        }
    }

    @Test
    fun transitionDuringTransferRetiresTheSinkPermanently() {
        var allowed = true
        var opened = false
        val bytes = ByteArrayOutputStream()
        val sink = PublicMediaSink(
            object : DataSink {
                override fun open(dataSpec: DataSpec) {
                    opened = true
                }

                override fun write(buffer: ByteArray, offset: Int, length: Int) = bytes.write(buffer, offset, length)

                override fun close() {
                    opened = false
                }
            }
        ) { allowed }
        sink.open(spec)
        sink.write(byteArrayOf(1), 0, 1)
        allowed = false
        sink.write(byteArrayOf(2), 0, 1)
        assertFalse(opened)
        allowed = true
        sink.open(spec)
        sink.write(byteArrayOf(3), 0, 1)
        sink.close()
        assertArrayEquals(byteArrayOf(1), bytes.toByteArray())
    }
}
