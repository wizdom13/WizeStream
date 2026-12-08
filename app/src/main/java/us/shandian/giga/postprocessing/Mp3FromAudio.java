package us.shandian.giga.postprocessing;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;

import org.schabi.newpipe.streams.io.SharpStream;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;

final class Mp3FromAudio extends Postprocessing {
    private static final String TAG = "Mp3FromAudio";
    private static final long CODEC_TIMEOUT_US = 10_000;
    private static final int COPY_BUFFER_SIZE = 128 * 1_024;

    Mp3FromAudio() {
        super(false, false, ALGORITHM_MP3_FROM_AUDIO);
    }

    @Override
    int process(final SharpStream out, final SharpStream... sources) throws IOException {
        final int bitrate = Mp3OutputOptions.parseBitrate(
                getArgumentAt(0, String.valueOf(Mp3OutputOptions.DEFAULT_BITRATE_KBPS)));
        final File outputFile = getTemporalFile();
        if (outputFile == null) {
            throw new IOException("MP3 conversion temporary file is unavailable");
        }
        final long estimatedOutputBytes = Mp3OutputOptions.estimateOutputBytes(
                streamInfo == null ? 0 : streamInfo.getDuration(), bitrate);
        final File parent = outputFile.getParentFile();
        if (parent != null && estimatedOutputBytes > 0
                && parent.getUsableSpace() <= estimatedOutputBytes) {
            throw new IOException("Not enough temporary storage for MP3 conversion");
        }

        try {
            // The source stays intact until replacement. In particular, DocumentFile.length()
            // may query a content provider; do not repeat that query for every PCM buffer.
            final long sourceLength = getMission().storage.length();
            final long started = System.nanoTime();
            final Mp3ConversionTimings timings = new Mp3ConversionTimings();
            try {
                transcode(outputFile, bitrate, sourceLength, timings, true);
            } catch (final NativeMp3EncodingException nativeFailure) {
                // Never append Java MP3 frames to a partially written native stream.
                // The original download is still intact; start a fresh temporary conversion.
                throwIfCancellationRequested();
                Log.w(TAG, "Native MP3 encoding failed; retrying with Java");
                transcode(outputFile, bitrate, sourceLength, timings, false);
            }
            final long transcoded = System.nanoTime();
            throwIfCancellationRequested();
            replaceDownloadedFile(outputFile);
            throwIfCancellationRequested();
            Log.d(TAG, "MP3 conversion timing (ms): transcode="
                    + (transcoded - started) / 1_000_000L
                    + ", replace=" + (System.nanoTime() - transcoded) / 1_000_000L
                    + ", " + timings.summary());
            getMission().length = getMission().storage.length();
            getMission().done = getMission().length;
            return OK_RESULT;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            outputFile.delete();
        }
    }

    private void transcode(@NonNull final File outputFile, final int bitrate,
                           final long sourceLength, final Mp3ConversionTimings timings,
                           final boolean allowNative) throws IOException {
        final MediaExtractor extractor = new MediaExtractor();
        MediaCodec decoder = null;
        try (SharpStreamMediaDataSource source = new SharpStreamMediaDataSource(
                getMission().storage.getStream(), sourceLength);
             OutputStream output = timings.trackOutput(new BufferedOutputStream(
                     new FileOutputStream(outputFile), COPY_BUFFER_SIZE))) {
            extractor.setDataSource(source);
            final int audioTrack = findAudioTrack(extractor);
            extractor.selectTrack(audioTrack);
            final MediaFormat inputFormat = extractor.getTrackFormat(audioTrack);
            final String mime = inputFormat.getString(MediaFormat.KEY_MIME);
            if (mime == null) {
                throw new IOException("Downloaded audio has no decoder MIME type");
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                inputFormat.setInteger(MediaFormat.KEY_PCM_ENCODING,
                        AudioFormat.ENCODING_PCM_16BIT);
            }

            Mp3DownloadTags.write(output, streamInfo, getMission().offlineMetadata);

            decoder = MediaCodec.createDecoderByType(mime);
            decoder.configure(inputFormat, null, null, 0);
            decoder.start();
            final long durationUs = inputFormat.containsKey(MediaFormat.KEY_DURATION)
                    ? inputFormat.getLong(MediaFormat.KEY_DURATION) : -1;
            decodeToMp3(extractor, decoder, output, bitrate, durationUs, sourceLength, timings,
                    allowNative);
        } finally {
            extractor.release();
            if (decoder != null) {
                try {
                    decoder.stop();
                } catch (final IllegalStateException ignored) {
                    // The decoder may not have reached the started state.
                }
                decoder.release();
            }
        }
    }

    private int findAudioTrack(final MediaExtractor extractor) throws IOException {
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            final String mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                return i;
            }
        }
        throw new IOException("Downloaded file contains no audio track");
    }

    private void decodeToMp3(final MediaExtractor extractor,
                             final MediaCodec decoder,
                             final OutputStream output,
                             final int bitrate,
                             final long durationUs,
                             final long sourceLength,
                             final Mp3ConversionTimings timings,
                             final boolean allowNative) throws IOException {
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputEnded = false;
        boolean outputEnded = false;
        Mp3PcmEncoder encoder = null;

        try {
            while (!outputEnded) {
                throwIfCancellationRequested();
                final long codecStarted = timings.start();
                if (!inputEnded) {
                    final int inputIndex = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US);
                    if (inputIndex >= 0) {
                        final ByteBuffer input = decoder.getInputBuffer(inputIndex);
                        if (input == null) {
                            throw new IOException("Audio decoder returned no input buffer");
                        }
                        input.clear();
                        final int sampleSize = extractor.readSampleData(input, 0);
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inputIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputEnded = true;
                        } else {
                            decoder.queueInputBuffer(inputIndex, 0, sampleSize,
                                    extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }

                final int outputIndex = decoder.dequeueOutputBuffer(info, CODEC_TIMEOUT_US);
                timings.recordCodec(codecStarted);
                if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (encoder != null) {
                        throw new IOException("Audio decoder changed PCM format during MP3 conversion");
                    }
                    final MediaFormat outputFormat = decoder.getOutputFormat();
                    final int pcmEncoding = outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            ? outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            : AudioFormat.ENCODING_PCM_16BIT;
                    if (pcmEncoding != AudioFormat.ENCODING_PCM_16BIT) {
                        throw new IOException("Unsupported decoder PCM encoding: " + pcmEncoding);
                    }
                    encoder = Mp3PcmEncoders.create(
                            outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                            outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                            bitrate,
                            output, allowNative);
                } else if (outputIndex >= 0) {
                    final ByteBuffer decoded = decoder.getOutputBuffer(outputIndex);
                    if (decoded == null) {
                        throw new IOException("Audio decoder returned no output buffer");
                    }
                    if (encoder == null) {
                        final MediaFormat outputFormat = decoder.getOutputFormat(outputIndex);
                        encoder = Mp3PcmEncoders.create(
                                outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                                outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                                bitrate,
                                output, allowNative);
                    }
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        decoded.position(info.offset);
                        decoded.limit(info.offset + info.size);
                        timings.encode(encoder, decoded.slice());
                        reportProgress(info.presentationTimeUs, durationUs, sourceLength);
                    }
                    outputEnded = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    decoder.releaseOutputBuffer(outputIndex, false);
                }
            }
            if (encoder == null) {
                throw new IOException("Audio decoder produced no PCM output");
            }
            timings.finish(encoder);
        } finally {
            if (encoder != null) {
                encoder.close();
            }
        }
    }

    private void reportProgress(final long presentationTimeUs, final long durationUs,
                                final long sourceLength) {
        if (durationUs <= 0 || presentationTimeUs < 0) {
            return;
        }
        getMission().length = sourceLength;
        getMission().done = Math.min(sourceLength, (long) (sourceLength
                * Math.min(1.0d, (double) presentationTimeUs / durationUs)));
    }

    private void replaceDownloadedFile(final File converted) throws IOException {
        throwIfCancellationRequested();
        try (FileInputStream input = new FileInputStream(converted);
             SharpStream target = getMission().storage.openAndTruncateStream()) {
            final byte[] buffer = new byte[COPY_BUFFER_SIZE];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                throwIfCancellationRequested();
                target.write(buffer, 0, read);
            }
            throwIfCancellationRequested();
            target.flush();
        }
    }

}
