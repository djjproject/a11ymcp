#include <android/log.h>
#include <jni.h>
#include <stdlib.h>

extern char* tsnetStart(const char* stateDir, const char* hostname, const char* authKey, const char* targetUrl, int useFunnel);
extern void tsnetStop(void);
extern char* tsnetGetStatus(void);

void androidLog(const char* msg) {
    if (msg) {
        __android_log_write(ANDROID_LOG_INFO, "TsnetJNI", msg);
    }
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_TsnetBridge_nativeStart(JNIEnv* env, jclass clazz, jstring jStateDir, jstring jHostname, jstring jAuthKey, jstring jTargetUrl, jboolean jUseFunnel) {
    (void)clazz;
    const char* stateDir = jStateDir ? (*env)->GetStringUTFChars(env, jStateDir, NULL) : "";
    const char* hostname = jHostname ? (*env)->GetStringUTFChars(env, jHostname, NULL) : "a11y-mcp";
    const char* authKey = jAuthKey ? (*env)->GetStringUTFChars(env, jAuthKey, NULL) : "";
    const char* targetUrl = jTargetUrl ? (*env)->GetStringUTFChars(env, jTargetUrl, NULL) : "http://127.0.0.1:8765";

    char* res = tsnetStart(stateDir, hostname, authKey, targetUrl, jUseFunnel == JNI_TRUE ? 1 : 0);

    if (jStateDir) (*env)->ReleaseStringUTFChars(env, jStateDir, stateDir);
    if (jHostname) (*env)->ReleaseStringUTFChars(env, jHostname, hostname);
    if (jAuthKey) (*env)->ReleaseStringUTFChars(env, jAuthKey, authKey);
    if (jTargetUrl) (*env)->ReleaseStringUTFChars(env, jTargetUrl, targetUrl);

    jstring out = (*env)->NewStringUTF(env, res ? res : "");
    free(res);
    return out;
}

JNIEXPORT void JNICALL
Java_com_djjproject_a11ymcp_TsnetBridge_nativeStop(JNIEnv* env, jclass clazz) {
    (void)env;
    (void)clazz;
    tsnetStop();
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_TsnetBridge_nativeGetStatus(JNIEnv* env, jclass clazz) {
    (void)clazz;
    char* res = tsnetGetStatus();
    jstring out = (*env)->NewStringUTF(env, res ? res : "{}");
    free(res);
    return out;
}
