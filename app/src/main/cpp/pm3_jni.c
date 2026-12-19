#include <android/log.h>
#include <errno.h>
#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#include "pm3_bridge.h"

#define LOG_TAG "Pm3Jni"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

int pm3x_send_input(const char *data);

static JavaVM *g_vm = NULL;
static pthread_key_t g_env_key;
static pthread_once_t g_key_once = PTHREAD_ONCE_INIT;

static void detach_current_thread(void *value) {
    (void)value;
    if (g_vm != NULL) {
        (*g_vm)->DetachCurrentThread(g_vm);
    }
}

static void create_env_key(void) {
    pthread_key_create(&g_env_key, detach_current_thread);
}

static JNIEnv *attach_thread_env(void) {
    if (g_vm == NULL) return NULL;
    pthread_once(&g_key_once, create_env_key);
    JNIEnv *env = NULL;
    jint res = (*g_vm)->GetEnv(g_vm, (void **)&env, JNI_VERSION_1_6);
    if (res == JNI_OK && env != NULL) {
        return env;
    }
    if (res == JNI_EDETACHED) {
        if ((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) == JNI_OK && env != NULL) {
            pthread_setspecific(g_env_key, (void *)1);
            return env;
        }
    }
    return NULL;
}

jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    g_vm = vm;
    pthread_once(&g_key_once, create_env_key);
    return JNI_VERSION_1_6;
}

static jbyteArray bytes_from_cstr(JNIEnv *env, const char *str) {
    const char *safe = str != NULL ? str : "";
    jsize len = (jsize)strlen(safe);
    jbyteArray arr = (*env)->NewByteArray(env, len);
    if (arr != NULL && len > 0) {
        (*env)->SetByteArrayRegion(env, arr, 0, len, (const jbyte *)safe);
    }
    return arr;
}

typedef struct {
    jobject callback_global;
    jmethodID on_chunk_method;
} pm3_stream_ctx_t;

static void pm3_jni_chunk_callback(void *userdata, const char *data, size_t len) {
    if (userdata == NULL || data == NULL || len == 0) return;
    pm3_stream_ctx_t *ctx = (pm3_stream_ctx_t *)userdata;
    JNIEnv *env = attach_thread_env();
    if (env == NULL) return;

    jbyteArray chunk = (*env)->NewByteArray(env, (jsize)len);
    if (chunk == NULL) return;
    (*env)->SetByteArrayRegion(env, chunk, 0, (jsize)len, (const jbyte *)data);
    (*env)->CallVoidMethod(env, ctx->callback_global, ctx->on_chunk_method, chunk);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
    }
    (*env)->DeleteLocalRef(env, chunk);
}

JNIEXPORT void JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativeSetHome(
    JNIEnv *env,
    jobject thiz,
    jstring dir
) {
    (void)thiz;
    if (dir == NULL) return;
    const char *cdir = (*env)->GetStringUTFChars(env, dir, NULL);
    if (cdir == NULL) return;

    pm3x_set_home(cdir);

    size_t len = strlen(cdir);
    char *pm3dir = (char *)malloc(len + 16);
    if (pm3dir != NULL) {
        snprintf(pm3dir, len + 16, "%s/.proxmark3", cdir);
        mkdir(pm3dir, 0755);
        if (chdir(pm3dir) != 0) {
            LOGE("Failed to chdir to %s: %d", pm3dir, errno);
        }
        free(pm3dir);
    }

    (*env)->ReleaseStringUTFChars(env, dir, cdir);
}

JNIEXPORT jint JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativeOpen(
    JNIEnv *env,
    jobject thiz,
    jstring port
) {
    (void)thiz;
    if (port == NULL) {
        return (jint)pm3x_open("");
    }
    const char *cport = (*env)->GetStringUTFChars(env, port, NULL);
    if (cport == NULL) return PM3X_E_INVALID_ARG;
    int status = pm3x_open(cport);
    (*env)->ReleaseStringUTFChars(env, port, cport);
    return (jint)status;
}

JNIEXPORT jint JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativeClose(
    JNIEnv *env,
    jobject thiz
) {
    (void)env;
    (void)thiz;
    return (jint)pm3x_close();
}

JNIEXPORT jboolean JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativeIsOpen(
    JNIEnv *env,
    jobject thiz
) {
    (void)env;
    (void)thiz;
    return pm3x_is_open() != 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativeIsOffline(
    JNIEnv *env,
    jobject thiz
) {
    (void)env;
    (void)thiz;
    return pm3x_is_offline() != 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jbyteArray JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativePortBytes(
    JNIEnv *env,
    jobject thiz
) {
    (void)thiz;
    return bytes_from_cstr(env, pm3x_port());
}

JNIEXPORT jbyteArray JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativeVersionBytes(
    JNIEnv *env,
    jobject thiz
) {
    (void)thiz;
    return bytes_from_cstr(env, pm3x_version());
}

JNIEXPORT jbyteArray JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativeLastErrorBytes(
    JNIEnv *env,
    jobject thiz
) {
    (void)thiz;
    return bytes_from_cstr(env, pm3x_last_error());
}

JNIEXPORT jint JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativeSendInput(
    JNIEnv *env,
    jobject thiz,
    jstring data
) {
    (void)thiz;
    if (data == NULL) return PM3X_E_INVALID_ARG;
    const char *cdata = (*env)->GetStringUTFChars(env, data, NULL);
    if (cdata == NULL) return PM3X_E_INVALID_ARG;
    int status = pm3x_send_input(cdata);
    (*env)->ReleaseStringUTFChars(env, data, cdata);
    return (jint)status;
}

JNIEXPORT jbyteArray JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativeExecute(
    JNIEnv *env,
    jobject thiz,
    jstring command,
    jintArray statusOut
) {
    (void)thiz;
    if (command == NULL) {
        if (statusOut != NULL) {
            jint st = PM3X_E_INVALID_ARG;
            (*env)->SetIntArrayRegion(env, statusOut, 0, 1, &st);
        }
        return bytes_from_cstr(env, "");
    }
    const char *ccmd = (*env)->GetStringUTFChars(env, command, NULL);
    if (ccmd == NULL) return NULL;

    char *out = NULL;
    int status = pm3x_execute(ccmd, &out);
    (*env)->ReleaseStringUTFChars(env, command, ccmd);

    if (statusOut != NULL) {
        jint st = (jint)status;
        (*env)->SetIntArrayRegion(env, statusOut, 0, 1, &st);
    }

    jbyteArray result = bytes_from_cstr(env, out);
    pm3x_free(out);
    return result;
}

JNIEXPORT jint JNICALL
Java_com_rockybukake_proxmarkfield_core_nativebridge_Pm3Native_nativeExecuteStream(
    JNIEnv *env,
    jobject thiz,
    jstring command,
    jobject callback
) {
    (void)thiz;
    if (command == NULL || callback == NULL) return PM3X_E_INVALID_ARG;

    jclass cls = (*env)->GetObjectClass(env, callback);
    if (cls == NULL) return PM3X_E_INTERNAL;
    jmethodID method = (*env)->GetMethodID(env, cls, "onChunk", "([B)V");
    (*env)->DeleteLocalRef(env, cls);
    if (method == NULL) return PM3X_E_INTERNAL;

    jobject global_cb = (*env)->NewGlobalRef(env, callback);
    if (global_cb == NULL) return PM3X_E_INTERNAL;

    pm3_stream_ctx_t ctx = {
        .callback_global = global_cb,
        .on_chunk_method = method,
    };

    const char *ccmd = (*env)->GetStringUTFChars(env, command, NULL);
    if (ccmd == NULL) {
        (*env)->DeleteGlobalRef(env, global_cb);
        return PM3X_E_INVALID_ARG;
    }

    int status = pm3x_execute_stream(ccmd, pm3_jni_chunk_callback, &ctx);

    (*env)->ReleaseStringUTFChars(env, command, ccmd);
    (*env)->DeleteGlobalRef(env, global_cb);
    return (jint)status;
}
