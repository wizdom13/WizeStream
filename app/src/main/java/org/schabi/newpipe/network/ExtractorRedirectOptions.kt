/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.network

import okhttp3.OkHttpClient
import okhttp3.Request

/** The extractor's redirect contract must apply to both OkHttp and the Invidious loop. */
data class ExtractorRedirectOptions(val followRedirects: Boolean) {
    companion object {
        @JvmStatic
        fun prepare(request: Request, followRedirects: Boolean): Request = request.newBuilder().tag(ExtractorRedirectOptions::class.java, ExtractorRedirectOptions(followRedirects)).build()

        @JvmStatic
        fun clientFor(request: org.schabi.newpipe.extractor.downloader.Request, client: OkHttpClient): OkHttpClient = if (request.followRedirects()) client else client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }
}
