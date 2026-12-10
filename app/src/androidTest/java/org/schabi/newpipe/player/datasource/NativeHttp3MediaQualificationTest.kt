/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.datasource

import android.content.Context
import android.net.ConnectivityManager
import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpEngineDataSource
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.network.SavedProxyActivation
import org.schabi.newpipe.network.VpnNetworkPolicy

/** Qualification only; never selects native HTTP in production or contacts a default remote host. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class NativeHttp3MediaQualificationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    @SdkSuppress(minSdkVersion = 34)
    fun platformEngineCanCreateMedia3HttpDataSourceWithoutNativeDependency() {
        val executor = Executors.newSingleThreadExecutor()
        val engine = newEngine()
        try {
            assertNotNull(HttpEngineDataSource.Factory(engine, executor).createDataSource())
        } finally {
            engine.shutdown()
            executor.shutdownNow()
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 34)
    fun optInControlledFixtureReportsNegotiatedProtocolAndReadsMediaRange() {
        val args = InstrumentationRegistry.getArguments()
        val raw = args.getString("nativeHttp3FixtureUrl")
        assumeTrue("Explicit HTTPS test fixture required", !raw.isNullOrBlank())
        val uri = URI(requireNotNull(raw))
        require(
            uri.scheme == "https" && !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
                uri.port in listOf(-1, 443)
        )
        assumeTrue("Native transport qualification requires an unprotected disposable test route", routeAllowed(uri))
        val executor = Executors.newSingleThreadExecutor()
        val engine = newEngine(uri.host)
        try {
            // Media3 does not expose the negotiated protocol. A separate HEAD on the same
            // controlled origin records it; this is not proof of the subsequent range protocol.
            val negotiated = probeProtocol(engine, executor, uri)
            val factory = HttpEngineDataSource.Factory(engine, executor)
                .setConnectionTimeoutMs(5_000)
                .setReadTimeoutMs(5_000)
            val source = factory.createDataSource()
            val bytes = ByteArray(64)
            val start = SystemClock.elapsedRealtime()
            try {
                check(routeAllowed(uri))
                source.open(DataSpec.Builder().setUri(raw).setPosition(32).setLength(bytes.size.toLong()).build())
                var count = 0
                while (count < bytes.size) {
                    check(routeAllowed(uri))
                    val read = source.read(bytes, count, bytes.size - count)
                    check(read != C.RESULT_END_OF_INPUT && read > 0)
                    count += read
                }
                check(routeAllowed(uri))
                assertArrayEquals(ByteArray(64) { (it + 32).toByte() }, bytes)
            } finally {
                source.close()
            }
            android.util.Log.i("NativeHttp3Qualification", "HEAD protocol=$negotiated rangeMillis=${SystemClock.elapsedRealtime() - start}")
            if (args.getString("nativeHttp3RequireQuic") == "true") {
                assertTrue("HEAD did not negotiate HTTP/3", negotiated.startsWith("h3") || negotiated.startsWith("quic"))
            }
        } finally {
            engine.shutdown()
            executor.shutdownNow()
        }
    }

    private fun routeAllowed(uri: URI): Boolean {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return !VpnNetworkPolicy.isRequired() && !IncognitoMode.isEnabled(context) &&
            !InvidiousBackend.isEnabled() && SavedProxyActivation.selectedId(context) == null &&
            preferences.getString(context.getString(R.string.proxy_mode_key), context.getString(R.string.proxy_mode_disabled_value)) ==
            context.getString(R.string.proxy_mode_disabled_value) &&
            connectivity.defaultProxy == null &&
            runCatching { ProxySelector.getDefault()?.select(uri) == listOf(Proxy.NO_PROXY) }.getOrDefault(false)
    }

    @RequiresApi(34)
    private fun newEngine(host: String? = null): HttpEngine = HttpEngine.Builder(context)
        .setEnableQuic(true)
        .setEnableHttp2(true)
        .setEnableHttpCache(HttpEngine.Builder.HTTP_CACHE_DISABLED, 0)
        .apply { if (host != null) addQuicHint(host, 443, 443) }
        .build()

    @RequiresApi(34)
    private fun probeProtocol(engine: HttpEngine, executor: java.util.concurrent.Executor, uri: URI): String {
        val finished = CountDownLatch(1)
        val protocol = AtomicReference<String>()
        val failed = AtomicReference<Throwable>()
        val callback = object : UrlRequest.Callback {
            override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                failed.set(IllegalStateException("Test fixture must not redirect"))
                request.cancel()
            }

            override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                if (info.httpStatusCode !in 200..299 || !routeAllowed(uri)) {
                    failed.set(IllegalStateException("Test fixture response or route rejected"))
                    request.cancel()
                } else {
                    protocol.set(info.negotiatedProtocol)
                    request.read(ByteBuffer.allocateDirect(256))
                }
            }

            override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, buffer: ByteBuffer) {
                // HEAD is not expected to have a body.
                failed.set(IllegalStateException("Unexpected test fixture HEAD body"))
                request.cancel()
            }

            override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                finished.countDown()
            }

            override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: HttpException) {
                failed.set(error)
                finished.countDown()
            }

            override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                finished.countDown()
            }
        }
        val request = engine.newUrlRequestBuilder(uri.toString(), executor, callback)
            .setHttpMethod("HEAD")
            .setCacheDisabled(true)
            .build()
        check(routeAllowed(uri))
        request.start()
        if (!finished.await(10, TimeUnit.SECONDS)) {
            request.cancel()
            finished.await(5, TimeUnit.SECONDS)
            error("Native HEAD qualification timed out")
        }
        failed.get()?.let { throw IllegalStateException("Native HEAD qualification failed", it) }
        return requireNotNull(protocol.get())
    }
}
