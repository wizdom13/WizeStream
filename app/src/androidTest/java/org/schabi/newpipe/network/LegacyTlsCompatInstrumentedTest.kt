/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.network

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LegacyTlsCompatInstrumentedTest {
    @Test
    fun platformConnectionKeepsHostnameVerificationAndGlobalDefaults() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val globalFactory = HttpsURLConnection.getDefaultSSLSocketFactory()
        val globalVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        AppProxySelector.install(context)
        val connection = AppProxySelector.openConnection(URL("https://localhost/")) as HttpsURLConnection
        try {
            assertSame(globalVerifier, connection.hostnameVerifier)
            assertSame(globalFactory, HttpsURLConnection.getDefaultSSLSocketFactory())
            assertSame(globalVerifier, HttpsURLConnection.getDefaultHostnameVerifier())
            if (Build.VERSION.SDK_INT in Build.VERSION_CODES.M..Build.VERSION_CODES.N) {
                assertNotSame(globalFactory, connection.sslSocketFactory)
            } else {
                assertSame(globalFactory, connection.sslSocketFactory)
            }
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun bundledIsrgRootCanAnchorLegacyTrustManager() {
        assumeTrue(Build.VERSION.SDK_INT in Build.VERSION_CODES.M..Build.VERSION_CODES.N)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = LegacyTlsCompat.bundledIsrgRoot(context)
        assertTrue(root.subjectX500Principal.name.contains("CN=ISRG Root X1"))

        val trustManager = LegacyTlsCompat.createLegacyTrustManager(context)
        trustManager.checkServerTrusted(arrayOf(root), "RSA")
    }
}
