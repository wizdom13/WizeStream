package org.schabi.newpipe.extractor.services.youtube;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.Test;

public class YoutubeClientVersionFallbackTest {
    @Test
    public void hardcodedFallbackHeadersRemainMutable() {
        final java.util.Map<String, java.util.List<String>> headers =
                YoutubeParsingHelper.hardcodedClientVersionHeaders();

        assertEquals(java.util.List.of("1"), headers.get("X-YouTube-Client-Name"));
        assertEquals(java.util.List.of("2.20250122.04.00"),
                headers.get("X-YouTube-Client-Version"));
        assertEquals(java.util.List.of("application/json"), headers.get("Content-Type"));

        headers.put("X-Test", java.util.List.of("mutable"));
        assertEquals(java.util.List.of("mutable"), headers.get("X-Test"));
    }

    @Test
    public void doesNotCallFallbackWhenPrimaryExtractionSucceeds() {
        final AtomicBoolean fallbackCalled = new AtomicBoolean(false);

        assertTrue(YoutubeParsingHelper.tryClientVersionExtractors(
                () -> {
                },
                () -> fallbackCalled.set(true)));
        assertFalse(fallbackCalled.get());
    }

    @Test
    public void callsFallbackWhenPrimaryExtractionFails() {
        final AtomicBoolean fallbackCalled = new AtomicBoolean(false);

        assertTrue(YoutubeParsingHelper.tryClientVersionExtractors(
                () -> {
                    throw new IllegalStateException("service worker changed");
                },
                () -> fallbackCalled.set(true)));
        assertTrue(fallbackCalled.get());
    }

    @Test
    public void allowsHardcodedFallbackWhenBothNetworkExtractionsFail() {
        assertFalse(YoutubeParsingHelper.tryClientVersionExtractors(
                () -> {
                    throw new IllegalStateException("service worker changed");
                },
                () -> {
                    throw new IllegalStateException("ytInitialData changed");
                }));
    }
}
