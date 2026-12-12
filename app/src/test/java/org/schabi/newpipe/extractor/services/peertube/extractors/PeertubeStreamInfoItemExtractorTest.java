package org.schabi.newpipe.extractor.services.peertube.extractors;

import com.grack.nanojson.JsonParser;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PeertubeStreamInfoItemExtractorTest {
    @Test
    public void missingThumbnailIsOptional() throws Exception {
        final var item = JsonParser.object().from("{\"uuid\":\"video-id\",\"name\":\"Video\"}");
        final var extractor = new PeertubeStreamInfoItemExtractor(item, "https://example.org");

        assertEquals("", extractor.getThumbnailUrl());
    }

    @Test
    public void absoluteThumbnailIsNotPrefixed() throws Exception {
        final var item = JsonParser.object().from(
                "{\"uuid\":\"video-id\",\"name\":\"Video\","
                        + "\"thumbnailPath\":\"https://cdn.example.org/thumb.jpg\"}");
        final var extractor = new PeertubeStreamInfoItemExtractor(item, "https://example.org");

        assertEquals("https://cdn.example.org/thumb.jpg", extractor.getThumbnailUrl());
    }
}
