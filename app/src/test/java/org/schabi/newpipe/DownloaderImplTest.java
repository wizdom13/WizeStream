/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.Test;
import org.schabi.newpipe.error.ReCaptchaActivity;
import org.schabi.newpipe.extractor.downloader.CancellableCall;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.ResponseBody;
import okhttp3.brotli.BrotliInterceptor;
import okhttp3.Request;
import okhttp3.RequestBody;
import okio.Buffer;

public class DownloaderImplTest {
    // A small HLS playlist compressed with Brotli.
    private static final byte[] BROTLI_PLAYLIST = Base64.getDecoder().decode(
            "G60AAGRgnn0lblVyhC66wYFDVuBZIpuO9rbZHmPHtkUokNPXCdUAvCE9kjh2YIj1"
            + "kDuK0dhBBjdloIDH9/v8Tebljq5AWOQFMo4zQgjkZXp+0Bv147VqrIyg6KyqS8dI"
            + "kCB1RdNI7S6wa185bovjOKANWx/kIFkaIXAef4J/");

    @Test
    public void brotliIsNegotiatedAndDecodedForNormalRequests() throws IOException {
        final DownloaderImpl downloader = DownloaderImpl.init(null);
        assertTrue(downloader.getClient().interceptors().contains(BrotliInterceptor.INSTANCE));

        final Interceptor.Chain chain = mock(Interceptor.Chain.class);
        when(chain.request()).thenReturn(new Request.Builder()
                .url("https://example.org/playlist.m3u8").build());
        when(chain.proceed(any(Request.class))).thenAnswer(invocation -> {
            final Request request = invocation.getArgument(0);
            assertTrue(request.header("Accept-Encoding").contains("br"));
            assertTrue(request.header("Accept-Encoding").contains("gzip"));
            return new okhttp3.Response.Builder().request(request)
                    .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .header("Content-Encoding", "br")
                    .body(ResponseBody.create(BROTLI_PLAYLIST, null))
                    .build();
        });

        try (okhttp3.Response response = BrotliInterceptor.INSTANCE.intercept(chain)) {
            assertNull(response.header("Content-Encoding"));
            assertTrue(response.body().string().contains("#EXTM3U"));
        }
    }

    @Test
    public void explicitCompressionHeadersKeepExtractorManagedDecoding() throws IOException {
        final Request request = new Request.Builder().url("https://example.org/playlist.m3u8")
                .header("Accept-Encoding", "gzip, deflate, br").build();
        final Interceptor.Chain chain = mock(Interceptor.Chain.class);
        when(chain.request()).thenReturn(request);
        when(chain.proceed(any(Request.class))).thenAnswer(invocation -> {
            final Request forwarded = invocation.getArgument(0);
            assertEquals("gzip, deflate, br", forwarded.header("Accept-Encoding"));
            return new okhttp3.Response.Builder().request(forwarded)
                    .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .header("Content-Encoding", "br")
                    .body(ResponseBody.create(BROTLI_PLAYLIST, null))
                    .build();
        });

        try (okhttp3.Response response = BrotliInterceptor.INSTANCE.intercept(chain)) {
            assertEquals("br", response.header("Content-Encoding"));
            assertArrayEquals(BROTLI_PLAYLIST, response.body().bytes());
        }
    }

    @Test
    public void asyncSuccessIsFinishedOnlyAfterResponseProcessing() throws Exception {
        assertAsyncCompletion(false);
    }

    @Test
    public void asyncFailureIsFinishedOnlyAfterErrorProcessing() throws Exception {
        assertAsyncCompletion(true);
    }

    private void assertAsyncCompletion(final boolean failure) throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicReference<String> parsed = new AtomicReference<>();
        final DownloaderImpl downloader = DownloaderImpl.init(new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    if (failure) {
                        throw new IOException("fixture failure");
                    }
                    return new okhttp3.Response.Builder().request(chain.request())
                            .protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                            .body(ResponseBody.create("fixture body", (okhttp3.MediaType) null))
                            .build();
                }));
        final Downloader.AsyncCallback callback = new Downloader.AsyncCallback() {
            @Override
            public void onSuccess(final Response response) throws ExtractionException {
                finishProcessing(response.responseBody());
            }

            @Override
            public void onError(final Exception error) {
                finishProcessing("fixture error");
            }

            private void finishProcessing(final String result) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Callback was not released");
                    }
                    parsed.set(result);
                } catch (final InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(error);
                }
            }
        };
        final CancellableCall call = downloader.getAsync("https://example.com/fixture", callback);
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertFalse(call.isFinished());
            assertFalse(call.awaitFinished(0, TimeUnit.NANOSECONDS));
        } finally {
            release.countDown();
        }
        assertTrue(call.awaitFinished(5, TimeUnit.SECONDS));
        assertEquals(failure ? "fixture error" : "fixture body", parsed.get());
        downloader.getClient().dispatcher().executorService().shutdown();
    }

    @Test
    public void storedCookiesAreRestrictedToSecureYoutubeHosts() {
        final DownloaderImpl downloader = DownloaderImpl.init(null);
        downloader.setCookie(ReCaptchaActivity.RECAPTCHA_COOKIES_KEY, "VISITOR_INFO1_LIVE=test");
        downloader.setCookie(DownloaderImpl.YOUTUBE_RESTRICTED_MODE_COOKIE_KEY, "PREF=f2=8000000");
        for (final String url : new String[]{"https://youtube.com/watch?v=test",
                "https://www.youtube.com/", "https://music.youtube.com/"}) {
            assertEquals("PREF=f2=8000000; VISITOR_INFO1_LIVE=test", downloader.getCookies(url));
        }
        for (final String url : new String[]{"https://youtube.com.example.org/",
                "https://notyoutube.com/", "https://example.org/youtube.com",
                "https://youtube.com@example.org/", "http://www.youtube.com/",
                "https://www.bilibili.com/", "not a URL"}) {
            assertEquals("", downloader.getCookies(url));
        }
    }

    @Test
    public void eachNetworkHopSelectsCookiesForItsOwnDestination() throws IOException {
        final DownloaderImpl downloader = DownloaderImpl.init(null);
        downloader.setCookie(ReCaptchaActivity.RECAPTCHA_COOKIES_KEY, "VISITOR_INFO1_LIVE=test");
        assertEquals("VISITOR_INFO1_LIVE=test", interceptedCookie(downloader,
                new Request.Builder().url("https://www.youtube.com/").build()));
        assertNull(interceptedCookie(downloader,
                new Request.Builder().url("https://example.org/").build()));
        assertEquals("service=value", interceptedCookie(downloader,
                new Request.Builder().url("https://www.bilibili.com/")
                        .header("Cookie", "service=value").build()));
    }

    private String interceptedCookie(final DownloaderImpl downloader, final Request request)
            throws IOException {
        try (okhttp3.Response response = interceptNetworkHop(
                downloader.getClient().networkInterceptors(), 0, request)) {
            return response.request().header("Cookie");
        }
    }

    private okhttp3.Response interceptNetworkHop(final List<Interceptor> interceptors,
                                                 final int index, final Request request)
            throws IOException {
        if (index == interceptors.size()) {
            return new okhttp3.Response.Builder().request(request)
                    .protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    .body(ResponseBody.create("", (okhttp3.MediaType) null)).build();
        }
        final Interceptor.Chain chain = mock(Interceptor.Chain.class);
        when(chain.request()).thenReturn(request);
        when(chain.proceed(any(Request.class))).thenAnswer(invocation ->
                interceptNetworkHop(interceptors, index + 1, invocation.getArgument(0)));
        return interceptors.get(index).intercept(chain);
    }

    @Test
    public void parsedUrlsAreReusedAndBounded() {
        final DownloaderImpl downloader = DownloaderImpl.init(null);
        final String repeatedUrl = "https://www.youtube.com/youtubei/v1/next?prettyPrint=false";

        assertSame(downloader.parseUrl(repeatedUrl), downloader.parseUrl(repeatedUrl));

        final Object firstUrl = downloader.parseUrl("https://example.com/0");
        for (int i = 1; i <= DownloaderImpl.PARSED_URL_CACHE_SIZE; i++) {
            downloader.parseUrl("https://example.com/" + i);
        }
        assertNotSame(firstUrl, downloader.parseUrl("https://example.com/0"));
    }

    @Test
    public void postWithoutDataUsesEmptyRequestBody() throws IOException {
        final RequestBody requestBody = DownloaderImpl.buildRequestBody("POST", null);

        assertNotNull(requestBody);
        assertEquals(0, requestBody.contentLength());
        final Buffer buffer = new Buffer();
        requestBody.writeTo(buffer);
        assertEquals(0, buffer.size());
    }

    @Test
    public void postWithDataPreservesRequestBody() throws IOException {
        final byte[] payload = "ticket-request".getBytes(StandardCharsets.UTF_8);
        final RequestBody requestBody = DownloaderImpl.buildRequestBody("POST", payload);

        assertNotNull(requestBody);
        assertEquals(payload.length, requestBody.contentLength());
        final Buffer buffer = new Buffer();
        requestBody.writeTo(buffer);
        assertArrayEquals(payload, buffer.readByteArray());
    }

    @Test
    public void methodsWithoutDataRemainBodyless() {
        assertNull(DownloaderImpl.buildRequestBody("GET", null));
        assertNull(DownloaderImpl.buildRequestBody("HEAD", null));
        assertNull(DownloaderImpl.buildRequestBody("OPTIONS", null));
    }
}
