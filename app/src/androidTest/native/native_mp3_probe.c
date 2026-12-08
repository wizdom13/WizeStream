/* SPDX-License-Identifier: GPL-3.0-or-later */
#include <jni.h>
#include <stdint.h>
#include <lame.h>

/* Both the instrumentation probe and opt-in app candidate use the same bridge. */
#ifndef WIZESTREAM_MP3_ENCODER
#define WIZESTREAM_MP3_ENCODER NativeMp3ProbeEncoder
#endif
#define JNI_JOIN_INNER(encoder, name) Java_us_shandian_giga_postprocessing_##encoder##_##name
#define JNI_JOIN(encoder, name) JNI_JOIN_INNER(encoder, name)
#define JNI_PREFIX(name) JNI_JOIN(WIZESTREAM_MP3_ENCODER, name)

JNIEXPORT jlong JNICALL JNI_PREFIX(nativeCreate)(JNIEnv *env, jobject self,
        jint rate, jint channels, jint bitrate) {
    (void)env;
    (void)self;
    if (rate <= 0 || channels < 1 || channels > 2 || bitrate <= 0) return 0;
    lame_t encoder = lame_init();
    if (!encoder) return 0;
    if (lame_set_in_samplerate(encoder, rate) < 0 ||
        lame_set_num_channels(encoder, channels) < 0 ||
        (rate < 32000 && lame_set_out_samplerate(encoder, 32000) < 0) ||
        lame_set_mode(encoder, channels == 1 ? MONO : JOINT_STEREO) < 0 ||
        lame_set_brate(encoder, bitrate) < 0 ||
        lame_set_quality(encoder, 7) < 0 ||
        lame_set_findReplayGain(encoder, 0) < 0 ||
        lame_set_bWriteVbrTag(encoder, 0) < 0) {
        lame_close(encoder);
        return 0;
    }
    lame_set_write_id3tag_automatic(encoder, 0);
    if (lame_init_params(encoder) < 0) {
        lame_close(encoder);
        return 0;
    }
    return (jlong)(intptr_t)encoder;
}

JNIEXPORT jint JNICALL JNI_PREFIX(nativeEncode)(JNIEnv *env, jobject self,
        jlong handle, jshortArray pcm, jint frames, jint channels, jbyteArray output) {
    (void)self;
    lame_t encoder = (lame_t)(intptr_t)handle;
    if (!encoder || !pcm || !output || frames <= 0 || frames > 4096 ||
        channels < 1 || channels > 2 ||
        (*env)->GetArrayLength(env, pcm) < frames * channels ||
        (*env)->GetArrayLength(env, output) < frames * 5 / 4 + 7200) return -1;
    jshort *samples = (*env)->GetShortArrayElements(env, pcm, 0);
    if (!samples) return -1;
    jbyte *bytes = (*env)->GetByteArrayElements(env, output, 0);
    if (!bytes) {
        (*env)->ReleaseShortArrayElements(env, pcm, samples, JNI_ABORT);
        return -1;
    }
    jint capacity = (*env)->GetArrayLength(env, output);
    int written = channels == 1
        ? lame_encode_buffer(encoder, samples, samples, frames, (unsigned char *)bytes, capacity)
        : lame_encode_buffer_interleaved(encoder, samples, frames, (unsigned char *)bytes, capacity);
    (*env)->ReleaseByteArrayElements(env, output, bytes, 0);
    (*env)->ReleaseShortArrayElements(env, pcm, samples, JNI_ABORT);
    return written;
}

JNIEXPORT jint JNICALL JNI_PREFIX(nativeFinish)(JNIEnv *env, jobject self,
        jlong handle, jbyteArray output) {
    (void)self;
    lame_t encoder = (lame_t)(intptr_t)handle;
    if (!encoder || !output || (*env)->GetArrayLength(env, output) < 7200) return -1;
    jbyte *bytes = (*env)->GetByteArrayElements(env, output, 0);
    if (!bytes) return -1;
    int written = lame_encode_flush(encoder, (unsigned char *)bytes, (*env)->GetArrayLength(env, output));
    (*env)->ReleaseByteArrayElements(env, output, bytes, 0);
    return written;
}

JNIEXPORT void JNICALL JNI_PREFIX(nativeClose)(JNIEnv *env, jobject self, jlong handle) {
    (void)env;
    (void)self;
    if (handle) lame_close((lame_t)(intptr_t)handle);
}
