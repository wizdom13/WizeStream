package org.schabi.newpipe.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;

import org.junit.Test;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.stream.VideoStream;

public class VideoDecoderRecoveryPolicyTest {
    @Test
    public void runtimeVideoDecoderFailuresAreRecoverableForKnownCodecs() {
        final VideoStream avc = new VideoStream.Builder()
                .setId("137")
                .setContent("https://media.example.com/video", true)
                .setMediaFormat(MediaFormat.MPEG_4)
                .setResolution("1080p50")
                .setCodec("avc1.64002a")
                .setIsVideoOnly(true)
                .build();

        assertTrue(PlayerHttpErrorRecovery.isRecoverableVideoDecoderFailure(
                PlaybackException.ERROR_CODE_DECODING_FAILED, C.TRACK_TYPE_VIDEO, avc));
        assertTrue(PlayerHttpErrorRecovery.isRecoverableVideoDecoderFailure(
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, C.TRACK_TYPE_VIDEO, avc));
        assertFalse(PlayerHttpErrorRecovery.isRecoverableVideoDecoderFailure(
                PlaybackException.ERROR_CODE_DECODING_FAILED, C.TRACK_TYPE_AUDIO, avc));
    }
}
