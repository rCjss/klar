// Dünne JNI-Schicht um whisper.cpp für Klar (Kotlin: WhisperNative).
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>
#include "whisper.h"

#define TAG "KlarWhisper"

static void quiet_log(enum ggml_log_level level, const char *text, void *user) {
    (void) user;
    if (level == GGML_LOG_LEVEL_ERROR && text) __android_log_print(ANDROID_LOG_ERROR, TAG, "%s", text);
}

JNIEXPORT jlong JNICALL
Java_de_felixsiebrasse_klar_WhisperNative_open(JNIEnv *env, jobject thiz, jstring path) {
    (void) thiz;
    whisper_log_set(quiet_log, NULL);
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    struct whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    struct whisper_context *ctx = whisper_init_from_file_with_params(p, params);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return (jlong) (intptr_t) ctx;
}

JNIEXPORT void JNICALL
Java_de_felixsiebrasse_klar_WhisperNative_close(JNIEnv *env, jobject thiz, jlong handle) {
    (void) env; (void) thiz;
    if (handle) whisper_free((struct whisper_context *) (intptr_t) handle);
}

JNIEXPORT jstring JNICALL
Java_de_felixsiebrasse_klar_WhisperNative_transcribe(JNIEnv *env, jobject thiz, jlong handle, jfloatArray samples,
                                                      jstring language, jstring prompt, jint threads) {
    (void) thiz;
    struct whisper_context *ctx = (struct whisper_context *) (intptr_t) handle;
    if (!ctx) return NULL;
    jsize n = (*env)->GetArrayLength(env, samples);
    // whisper.cpp verwirft Eingaben unter einer Sekunde – kurze Abschnitte mit Stille auffüllen.
    int minimum = 16000 * 5 / 4;
    int count = n < minimum ? minimum : n;
    float *input = calloc((size_t) count, sizeof(float));
    if (!input) return NULL;
    (*env)->GetFloatArrayRegion(env, samples, 0, n, input);

    const char *lang = (*env)->GetStringUTFChars(env, language, NULL);
    const char *hint = (*env)->GetStringUTFChars(env, prompt, NULL);
    struct whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads;
    params.translate = false;
    params.detect_language = false;
    params.no_context = true;
    params.print_special = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.language = lang;
    params.initial_prompt = strlen(hint) > 0 ? hint : NULL;
    int status = whisper_full(ctx, params, input, count);
    free(input);

    jstring result = NULL;
    if (status == 0) {
        size_t cap = 1024, len = 0;
        char *text = malloc(cap);
        text[0] = 0;
        int segments = whisper_full_n_segments(ctx);
        for (int i = 0; i < segments; i++) {
            if (whisper_full_get_segment_no_speech_prob(ctx, i) > 0.8f) continue;
            const char *s = whisper_full_get_segment_text(ctx, i);
            size_t sl = strlen(s);
            if (len + sl + 1 > cap) { cap = (len + sl + 1) * 2; text = realloc(text, cap); }
            memcpy(text + len, s, sl + 1);
            len += sl;
        }
        result = (*env)->NewStringUTF(env, text);
        free(text);
    }
    (*env)->ReleaseStringUTFChars(env, language, lang);
    (*env)->ReleaseStringUTFChars(env, prompt, hint);
    return result;
}
