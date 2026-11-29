/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.voiceover

import android.content.Context
import java.net.ProxySelector
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import org.schabi.newpipe.network.AppProxySelector
import org.schabi.newpipe.network.LegacyTlsCompat

/** Isolated requests that still respect the application's configured proxy and legacy TLS. */
internal object VoiceOverHttpClient {
    fun builder(context: Context? = null): OkHttpClient.Builder {
        // Reuse only the endpoint-scoped proxy authenticator, never the browsing client's
        // origin credentials, cookie jar, interceptors or cached responses. Do not install
        // or replace a global selector from this optional feature.
        val proxy = ProxySelector.getDefault() as? AppProxySelector
        return OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(proxy?.okHttpAuthenticator ?: Authenticator.NONE)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .also { builder ->
                if (context != null) LegacyTlsCompat.configure(context, builder)
            }
    }
}
