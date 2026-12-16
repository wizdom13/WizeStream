package org.schabi.newpipe.player.helper

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.SimpleCache
import java.io.IOException
import java.util.function.BooleanSupplier
import org.schabi.newpipe.local.history.IncognitoMode

class CacheFactory @JvmOverloads constructor(
    private val context: Context,
    private val transferListener: TransferListener?,
    private val cache: SimpleCache,
    private val upstreamDataSourceFactory: DataSource.Factory,
    private val cacheKeyFactory: CacheKeyFactory = CacheKeyFactory.DEFAULT,
    private val privatePlayback: BooleanSupplier = BooleanSupplier { false }
) : DataSource.Factory {
    override fun createDataSource(): DataSource {
        val dataSource = DefaultDataSource.Factory(context, upstreamDataSourceFactory)
            .setTransferListener(transferListener)
            .createDataSource()
        val ticket = IncognitoMode.capturePublicSession(context)
        fun allowed() = IncognitoMode.isPublicSessionCurrent(context, ticket) && !privatePlayback.asBoolean
        if (!allowed()) return dataSource
        val dataSink = PublicMediaSink(CacheDataSink(cache, PlayerHelper.getPreferredFileSize()), ::allowed)

        val cached = CacheDataSource(
            cache,
            dataSource,
            FileDataSource(),
            dataSink,
            CACHE_FLAGS,
            null,
            cacheKeyFactory
        )
        return object : DataSource by cached {
            private var active: DataSource = cached
            private var retired = false

            override fun open(dataSpec: DataSpec): Long {
                // A source may be created during prefetch and opened after a mode switch.
                if (retired || !allowed()) {
                    retired = true
                    active = dataSource
                }
                return active.open(dataSpec)
            }

            override fun getUri(): Uri? = active.uri
            override fun getResponseHeaders(): Map<String, List<String>> = active.responseHeaders
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                checkPublicRead()
                val count = active.read(buffer, offset, length)
                // The privacy transition can occur while a blocking read is in progress.
                checkPublicRead()
                return count
            }

            private fun checkPublicRead() {
                if (active !== cached || allowed() && !retired) return
                retired = true
                // Fail the current load rather than serving cached bytes after a transition.
                // Media3 can reopen at its last delivered offset using the uncached source.
                val failure = IOException("Public media cache session retired")
                try {
                    cached.close()
                } catch (error: IOException) {
                    failure.addSuppressed(error)
                }
                throw failure
            }
            override fun close() = active.close()
        }
    }

    companion object {
        private const val CACHE_FLAGS = CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR
    }
}

/** A retired write may finish its public prefix, but cannot accept bytes from a private session. */
internal class PublicMediaSink(private val sink: DataSink, private val allowed: () -> Boolean) : DataSink {
    private var opened = false
    private var retired = false

    override fun open(dataSpec: DataSpec) {
        if (retired || !allowed()) {
            retired = true
            return
        }
        sink.open(dataSpec)
        opened = true
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        if (!opened) return
        if (allowed()) {
            sink.write(buffer, offset, length)
        } else {
            retired = true
            close()
        }
    }

    override fun close() {
        if (!opened) return
        opened = false
        sink.close()
    }
}
