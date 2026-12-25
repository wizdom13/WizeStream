/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.datasource

import android.content.Context
import android.util.Log
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Response
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.extractor.services.rss.BbcPodcastUrls
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.network.ProxyConnectionGeneration
import org.schabi.newpipe.network.VpnNetworkPolicy
import org.schabi.newpipe.network.VpnRequestInterceptor

/** Generic media keeps GET/range/ICY semantics while sharing the current VPN and proxy route. */
object ManagedMediaHttp {
    private val fallback by lazy { OkHttpClient.Builder().build() }
    private var origin: OkHttpClient? = null
    private var media: OkHttpClient? = null
    private val calls = Call.Factory { request -> currentClient().newCall(request) }

    @JvmStatic
    fun factory(): OkHttpDataSource.Factory = factory(calls)

    @JvmStatic
    fun liveDashFactory(context: Context, manifest: Boolean): OkHttpDataSource.Factory {
        val ticket = IncognitoMode.capturePublicSession(context)
        if (ticket < 0) return factory()
        return factory(
            LiveDashCalls(manifest, ::currentClient) { summary ->
                if (IncognitoMode.isPublicSessionCurrent(context, ticket)) {
                    Log.d("LiveLoadDiagnostics", summary)
                }
            }
        )
    }

    /** Short user-requested media checks share the credential-free playback route. */
    internal fun stationAvailabilityCall(request: okhttp3.Request): Call = calls.newCall(request).apply {
        timeout().timeout(8, TimeUnit.SECONDS)
    }

    internal fun factory(calls: Call.Factory): OkHttpDataSource.Factory = OkHttpDataSource.Factory(calls).setUserAgent(DownloaderImpl.USER_AGENT)

    @Synchronized
    private fun currentClient(): OkHttpClient {
        val current = DownloaderImpl.getInstance()?.client ?: VpnNetworkPolicy.client(fallback)
        if (current !== origin) {
            origin = current
            media = mediaClient(current)
        }
        return requireNotNull(media)
    }

    internal fun mediaClient(current: OkHttpClient): OkHttpClient = current.newBuilder().apply {
        // Media URLs receive only their explicit headers, never an extractor account's cookies.
        interceptors().removeAll { it !is ProxyConnectionGeneration && it !is VpnRequestInterceptor }
        networkInterceptors().removeAll { it !is VpnRequestInterceptor }
        // The BBC HTTPS endpoint still sends a cleartext Location. Repair the header
        // before OkHttp applies its normal redirect, range and credential rules.
        addNetworkInterceptor { chain -> upgradeBbcRedirect(chain.proceed(chain.request())) }
        cookieJar(CookieJar.NO_COOKIES)
        connectTimeout(DefaultHttpDataSource.DEFAULT_CONNECT_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
        readTimeout(DefaultHttpDataSource.DEFAULT_READ_TIMEOUT_MILLIS.toLong(), TimeUnit.MILLISECONDS)
        callTimeout(0, TimeUnit.MILLISECONDS)
        followRedirects(true)
        followSslRedirects(false)
    }.build()

    internal fun upgradeBbcRedirect(response: Response): Response {
        val source = response.request.url
        if (!response.isRedirect || !source.isHttps || source.port != 443 || !BbcPodcastUrls.isMediaHost(source.host)) return response
        val location = response.header("Location") ?: return response
        val secure = BbcPodcastUrls.media(location)
        return if (secure == location) response else response.newBuilder().header("Location", secure).build()
    }
}
