// Bridge between the app (Kotlin) and whisper.cpp. Keeps one model loaded in memory.
#include <jni.h>
#include <string.h>
#include <stdlib.h>
#include <android/log.h>
#include "whisper.h"

#define TAG "WhisperBridge"

JNIEXPORT jlong JNICALL
Java_dev_localnotes_voice_WhisperBridge_initContext(JNIEnv *env, jclass clazz, jstring path) {
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    struct whisper_context_params cparams = whisper_context_default_params();
    struct whisper_context *ctx = whisper_init_from_file_with_params(p, cparams);
    (*env)->ReleaseStringUTFChars(env, path, p);
    if (!ctx) __android_log_print(ANDROID_LOG_ERROR, TAG, "Failed to load model");
    return (jlong) ctx;
}

JNIEXPORT jbyteArray JNICALL
Java_dev_localnotes_voice_WhisperBridge_transcribe(JNIEnv *env, jclass clazz, jlong handle,
                                                   jfloatArray samples, jstring language, jint threads) {
    struct whisper_context *ctx = (struct whisper_context *) handle;
    jsize n = (*env)->GetArrayLength(env, samples);
    jfloat *data = (*env)->GetFloatArrayElements(env, samples, NULL);
    const char *lang = (*env)->GetStringUTFChars(env, language, NULL);

    struct whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads;
    params.language = lang;
    params.translate = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.no_context = true;

    int rc = whisper_full(ctx, params, data, n);
    (*env)->ReleaseFloatArrayElements(env, samples, data, JNI_ABORT);

    size_t cap = 1024, len = 0;
    char *out = calloc(cap, 1);
    if (rc == 0) {
        int segments = whisper_full_n_segments(ctx);
        for (int i = 0; i < segments; i++) {
            const char *t = whisper_full_get_segment_text(ctx, i);
            size_t tl = strlen(t);
            while (len + tl + 1 > cap) { cap *= 2; out = realloc(out, cap); }
            memcpy(out + len, t, tl); len += tl; out[len] = 0;
        }
    } else {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "whisper_full failed: %d", rc);
    }
    (*env)->ReleaseStringUTFChars(env, language, lang);
    // Bytes, not NewStringUTF: that one fails on emoji and on characters cut in half.
    jbyteArray result = (*env)->NewByteArray(env, (jsize) len);
    if (result) (*env)->SetByteArrayRegion(env, result, 0, (jsize) len, (const jbyte *) out);
    free(out);
    return result;
}

JNIEXPORT void JNICALL
Java_dev_localnotes_voice_WhisperBridge_freeContext(JNIEnv *env, jclass clazz, jlong handle) {
    if (handle) whisper_free((struct whisper_context *) handle);
}
