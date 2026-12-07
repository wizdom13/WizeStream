package org.schabi.newpipe.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.net.Uri;

import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.HttpDataSource.HttpDataSourceException;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;

@RunWith(RobolectricTestRunner.class)
public class PlayerCdnConnectionRecoveryTest {
    @Test
    public void failedHlsCdnConnectionUsesMediaUrlRefresh() {
        final Throwable error = new RuntimeException("Source error", connectionFailure(
                "https://rr1---sn-f58xn2xxq-aj5s.googlevideo.com/segment.ts",
                new ConnectException("Failed to connect"), HttpDataSourceException.TYPE_OPEN));
        assertTrue(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(error));
        assertTrue(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(
                error, queueItem(ServiceList.YouTube.getServiceId())));
    }

    @Test
    public void timedOutGoogleVideoConnectionUsesMediaUrlRefresh() {
        final Throwable error = new RuntimeException("Source error", connectionFailure(
                "https://rr3---sn-u0g3jxaa-n5fk.googlevideo.com/videoplayback",
                new SocketTimeoutException("failed to connect after 15000ms"),
                HttpDataSourceException.TYPE_OPEN));

        assertTrue(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(error));
        assertTrue(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(
                error, queueItem(ServiceList.YouTube.getServiceId())));
    }

    @Test
    public void truncatedGoogleVideoResponseUsesMediaUrlRefresh() {
        final Throwable error = new RuntimeException("Source error", connectionFailure(
                "https://rr1---sn-f58xn2xxq-aj5s.googlevideo.com/videoplayback",
                new IOException("unexpected end of stream", new EOFException("line missing")),
                HttpDataSourceException.TYPE_OPEN));

        assertTrue(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(error));
        assertTrue(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(
                error, queueItem(ServiceList.YouTube.getServiceId())));
    }

    @Test
    public void unrelatedAndLookalikeHostsDoNotRefreshYouTubeUrls() {
        for (final String host : new String[] {"example.com", "notgooglevideo.com",
                "googlevideo.com.example.com", "invidious.example.com"}) {
            assertFalse(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(connectionFailure(
                    "https://" + host + "/segment.ts", new ConnectException(),
                    HttpDataSourceException.TYPE_OPEN)));
        }
        assertFalse(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(connectionFailure(
                "https://example.com/segment.ts", new EOFException("line missing"),
                HttpDataSourceException.TYPE_OPEN)));
        assertFalse(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(connectionFailure(
                "https://example.com/segment.ts", new SocketTimeoutException("timed out"),
                HttpDataSourceException.TYPE_OPEN)));
    }

    @Test
    public void readAndTlsFailuresKeepTheirExistingRecoveryPath() {
        assertFalse(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(connectionFailure(
                "https://cdn.googlevideo.com/segment.ts", new ConnectException(),
                HttpDataSourceException.TYPE_READ)));
        assertFalse(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(connectionFailure(
                "https://cdn.googlevideo.com/segment.ts", new javax.net.ssl.SSLException("TLS"),
                HttpDataSourceException.TYPE_OPEN)));
    }

    @Test
    public void otherServicesAndMissingQueueItemsCannotUseYouTubeCdnRecovery() {
        final Throwable error = connectionFailure("https://cdn.googlevideo.com/segment.ts",
                new ConnectException(), HttpDataSourceException.TYPE_OPEN);
        assertFalse(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(error, null));
        assertFalse(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(
                error, queueItem(ServiceList.SoundCloud.getServiceId())));
    }

    @Test
    public void unauthorizedMediaRefreshWorksAcrossServicesWithCurrentItem() {
        final PlayQueueItem item = queueItem(ServiceList.SoundCloud.getServiceId());
        final Throwable error = new HttpDataSource.InvalidResponseCodeException(
                401, "HTTP error", new IOException("HTTP error"),
                java.util.Collections.emptyMap(), null, new byte[0]);
        assertTrue(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(error, item));
        assertFalse(PlayerHttpErrorRecovery.isRecoverableMediaUrlFailure(error, null));
    }

    private static Throwable connectionFailure(final String url, final IOException cause,
                                                final int type) {
        return new HttpDataSourceException(cause, new DataSpec(Uri.parse(url)),
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, type);
    }

    private static PlayQueueItem queueItem(final int serviceId) {
        final PlayQueueItem item = mock(PlayQueueItem.class);
        when(item.getServiceId()).thenReturn(serviceId);
        return item;
    }
}
