/* The few TinyASR calls the app needs, as the native methods of TinyAsr.kt. Built by scripts/build-tinyasr.sh.
 * Every call must come from the same thread (TinyASR objects aren't thread-safe). */
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "tinyasr.h"
#include "tinylid.h"

#define FN(name) Java_io_github_amandhakar_agentapp_TinyAsr_##name

static void fail(JNIEnv *env, const char *message) {
    jclass type = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (type != NULL) (*env)->ThrowNew(env, type, message);
}

/* As advised in tinyasr.h: mixing big and little cores is slower than the big ones alone. */
static int pin_to_big_cores(void) {
    int cap[CPU_SETSIZE], n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++) {
        if (max > 0 && cap[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }
    if (big > 0) sched_setaffinity(0, sizeof set, &set);
    return big;
}

/* Bytes, not a Java string: NewStringUTF expects Java's own variant of UTF-8. */
static jbyteArray utf8(JNIEnv *env, const char *json) {
    if (json == NULL) json = "[]";
    jsize length = (jsize) strlen(json);
    jbyteArray out = (*env)->NewByteArray(env, length);
    if (out != NULL) (*env)->SetByteArrayRegion(env, out, 0, length, (const jbyte *) json);
    return out;
}

JNIEXPORT jlong JNICALL FN(load)(JNIEnv *env, jobject self, jstring asr, jstring vad) {
    const char *asr_path = (*env)->GetStringUTFChars(env, asr, NULL);
    const char *vad_path = (*env)->GetStringUTFChars(env, vad, NULL);
    char err[512] = "";
    int big = pin_to_big_cores();
    tinyasr_models *m = tinyasr_load_file(asr_path, vad_path, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, asr, asr_path);
    (*env)->ReleaseStringUTFChars(env, vad, vad_path);
    if (m == NULL) fail(env, err);
    else tinyasr_set_threads(m, big > 0 ? (uint32_t) big : 1);
    return (jlong) (intptr_t) m;
}

JNIEXPORT void JNICALL FN(free)(JNIEnv *env, jobject self, jlong model) {
    tinyasr_free((tinyasr_models *) (intptr_t) model);
}

JNIEXPORT jlong JNICALL FN(newSession)(JNIEnv *env, jobject self, jlong model, jstring language) {
    const char *lang = (*env)->GetStringUTFChars(env, language, NULL);
    char err[512] = "";
    tinyasr_session *s = tinyasr_session_new((const tinyasr_models *) (intptr_t) model, lang, NULL, 0, 0, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, language, lang);
    if (s == NULL) fail(env, err);
    return (jlong) (intptr_t) s;
}

JNIEXPORT jbyteArray JNICALL FN(push)(JNIEnv *env, jobject self, jlong session, jfloatArray pcm, jint count) {
    jfloat *samples = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (samples == NULL) return NULL;
    jbyteArray out = utf8(env, tinyasr_session_push((tinyasr_session *) (intptr_t) session, samples, (size_t) count));
    (*env)->ReleaseFloatArrayElements(env, pcm, samples, JNI_ABORT);
    return out;
}

JNIEXPORT jbyteArray JNICALL FN(finish)(JNIEnv *env, jobject self, jlong session) {
    return utf8(env, tinyasr_session_finish((tinyasr_session *) (intptr_t) session));
}

JNIEXPORT void JNICALL FN(freeSession)(JNIEnv *env, jobject self, jlong session) {
    tinyasr_session_free((tinyasr_session *) (intptr_t) session);
}

JNIEXPORT jlong JNICALL FN(newFile)(JNIEnv *env, jobject self, jlong model, jstring language) {
    const char *lang = (*env)->GetStringUTFChars(env, language, NULL);
    char err[512] = "";
    tinyasr_file *f = tinyasr_file_new((const tinyasr_models *) (intptr_t) model, lang, 0, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, language, lang);
    if (f == NULL) fail(env, err);
    return (jlong) (intptr_t) f;
}

JNIEXPORT void JNICALL FN(filePush)(JNIEnv *env, jobject self, jlong file, jfloatArray pcm, jint count) {
    jfloat *samples = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (samples == NULL) return;
    tinyasr_file_push((tinyasr_file *) (intptr_t) file, samples, (size_t) count);
    (*env)->ReleaseFloatArrayElements(env, pcm, samples, JNI_ABORT);
}

JNIEXPORT void JNICALL FN(fileFinish)(JNIEnv *env, jobject self, jlong file) {
    tinyasr_file_finish((tinyasr_file *) (intptr_t) file);
}

JNIEXPORT jbyteArray JNICALL FN(fileNext)(JNIEnv *env, jobject self, jlong file) {
    const char *json = tinyasr_file_next((tinyasr_file *) (intptr_t) file);
    return json == NULL ? NULL : utf8(env, json);
}

JNIEXPORT void JNICALL FN(freeFile)(JNIEnv *env, jobject self, jlong file) {
    tinyasr_file_free((tinyasr_file *) (intptr_t) file);
}

/* Language identification (tinylid), used before a recognition when the language isn't chosen. */

static uint8_t *slurp(JNIEnv *env, jstring path, size_t *len) {
    const char *name = (*env)->GetStringUTFChars(env, path, NULL);
    FILE *f = fopen(name, "rb");
    (*env)->ReleaseStringUTFChars(env, path, name);
    if (f == NULL) return NULL;
    uint8_t *data = NULL;
    long size = 0;
    if (fseek(f, 0, SEEK_END) == 0 && (size = ftell(f)) > 0 && fseek(f, 0, SEEK_SET) == 0) {
        data = malloc((size_t) size);
        if (data != NULL && fread(data, 1, (size_t) size, f) != (size_t) size) {
            free(data);
            data = NULL;
        }
    }
    fclose(f);
    *len = data == NULL ? 0 : (size_t) size;
    return data;
}

JNIEXPORT jlong JNICALL FN(lidLoad)(JNIEnv *env, jobject self, jstring model, jstring vad) {
    size_t model_len = 0, vad_len = 0;
    uint8_t *model_data = slurp(env, model, &model_len);
    uint8_t *vad_data = slurp(env, vad, &vad_len);
    TinylidModel *m = NULL;
    int big = pin_to_big_cores();
    if (model_data != NULL && vad_data != NULL) {
        m = tinylid_load(model_data, model_len);
        if (m != NULL && tinylid_set_vad(m, vad_data, vad_len) != 0) {
            tinylid_free(m);
            m = NULL;
        }
    }
    free(model_data);
    free(vad_data);
    if (m == NULL) fail(env, "The language detector couldn't be loaded");
    else tinylid_set_threads(m, big > 0 ? (uint32_t) big : 1);
    return (jlong) (intptr_t) m;
}

/* How many of the samples are speech. */
JNIEXPORT jint JNICALL FN(lidSpeech)(JNIEnv *env, jobject self, jlong lid, jfloatArray pcm, jint count) {
    float *out = malloc((size_t) (count > 0 ? count : 1) * sizeof *out);
    if (out == NULL) return 0;
    jfloat *samples = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (samples == NULL) {
        free(out);
        return 0;
    }
    int64_t n = tinylid_speech((const TinylidModel *) (intptr_t) lid, samples, (size_t) count, out);
    (*env)->ReleaseFloatArrayElements(env, pcm, samples, JNI_ABORT);
    free(out);
    return n < 0 ? 0 : (jint) n;
}

/* The code among candidates (comma separated) that is spoken, or null when there is no speech. */
JNIEXPORT jstring JNICALL FN(lidDetect)(JNIEnv *env, jobject self, jlong lid, jfloatArray pcm, jint count,
                                        jstring candidates) {
    jfloat *samples = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (samples == NULL) return NULL;
    const char *list = (*env)->GetStringUTFChars(env, candidates, NULL);
    char lang[32] = "";
    float p = 0;
    int found = tinylid_detect((const TinylidModel *) (intptr_t) lid, samples, (size_t) count, list, lang, sizeof lang, &p);
    (*env)->ReleaseStringUTFChars(env, candidates, list);
    (*env)->ReleaseFloatArrayElements(env, pcm, samples, JNI_ABORT);
    return found == 1 ? (*env)->NewStringUTF(env, lang) : NULL;
}

JNIEXPORT void JNICALL FN(lidFree)(JNIEnv *env, jobject self, jlong lid) {
    tinylid_free((TinylidModel *) (intptr_t) lid);
}
