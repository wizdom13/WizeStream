/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.voiceover

import android.app.Application
import java.net.ProxySelector
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.network.AppProxySelector

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], application = Application::class)
class VoiceOverHttpClientTest {
    @Test
    fun contextfulClientKeepsTheExistingSelectorWithoutInstallingApplicationProxyState() {
        val original = ProxySelector.getDefault()
        val selector = mock(ProxySelector::class.java)
        ProxySelector.setDefault(selector)
        var client: OkHttpClient? = null
        try {
            client = VoiceOverHttpClient.builder(RuntimeEnvironment.getApplication()).build()
            assertSame(selector, ProxySelector.getDefault())
            assertSame(selector, client.proxySelector)
            assertSame(Authenticator.NONE, client.proxyAuthenticator)
            assertSame(Authenticator.NONE, client.authenticator)
            assertSame(CookieJar.NO_COOKIES, client.cookieJar)
            assertNull(client.cache)
            assertTrue(client.interceptors.isEmpty())
            assertTrue(client.networkInterceptors.isEmpty())
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)
        } finally {
            client?.dispatcher?.executorService?.shutdownNow()
            client?.connectionPool?.evictAll()
            ProxySelector.setDefault(original)
        }
    }

    @Test
    fun installedApplicationProxySuppliesOnlyItsScopedProxyAuthenticator() {
        val original = ProxySelector.getDefault()
        val selector = mock(AppProxySelector::class.java)
        val scoped = mock(Authenticator::class.java)
        `when`(selector.okHttpAuthenticator).thenReturn(scoped)
        ProxySelector.setDefault(selector)
        var client: OkHttpClient? = null
        try {
            client = YandexVoiceOverProvider.newHttpClient(RuntimeEnvironment.getApplication())
            assertSame(selector, ProxySelector.getDefault())
            assertSame(selector, client.proxySelector)
            assertSame(scoped, client.proxyAuthenticator)
            assertSame(Authenticator.NONE, client.authenticator)
            assertSame(CookieJar.NO_COOKIES, client.cookieJar)
            assertTrue(client.interceptors.isEmpty())
        } finally {
            client?.dispatcher?.executorService?.shutdownNow()
            client?.connectionPool?.evictAll()
            ProxySelector.setDefault(original)
        }
    }
}
