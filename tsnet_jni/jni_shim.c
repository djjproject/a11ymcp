#include <android/log.h>
#include <jni.h>
#include <stdlib.h>

extern char* tsnetStart(const char* stateDir, const char* hostname, const char* authKey, const char* targetUrl, int useFunnel);
extern void tsnetStop(void);
extern void tsnetSetSystemDns(const char* dnsCsv);
extern char* tsnetGetStatus(void);
extern char* tsnetSendWebhook(const char* url, const char* body, const char* headersJson);
extern char* wadbPair(const char* keyDir, const char* host, int port, const char* code);
extern char* wadbExec(const char* keyDir, const char* host, int port, const char* cmd);
extern char* tsnetRunScript(const char* runId, const char* code, long long timeoutMs,
                            const char* rpcUrl, const char* internalToken,
                            const char* initialVarsJson, const char* envJson);
extern void tsnetInterruptScript(const char* runId, const char* reason);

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

JNIEXPORT void JNICALL
Java_com_djjproject_a11ymcp_TsnetBridge_nativeSetSystemDns(JNIEnv* env, jclass clazz, jstring jDnsCsv) {
    (void)clazz;
    const char* csv = jDnsCsv ? (*env)->GetStringUTFChars(env, jDnsCsv, NULL) : "";
    tsnetSetSystemDns(csv);
    if (jDnsCsv) (*env)->ReleaseStringUTFChars(env, jDnsCsv, csv);
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_TsnetBridge_nativeGetStatus(JNIEnv* env, jclass clazz) {
    (void)clazz;
    char* res = tsnetGetStatus();
    jstring out = (*env)->NewStringUTF(env, res ? res : "{}");
    free(res);
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_TsnetBridge_nativeSendWebhook(JNIEnv* env, jclass clazz, jstring jUrl, jstring jBody, jstring jHeadersJson) {
    (void)clazz;
    const char* url = jUrl ? (*env)->GetStringUTFChars(env, jUrl, NULL) : "";
    const char* body = jBody ? (*env)->GetStringUTFChars(env, jBody, NULL) : "";
    const char* hdrs = jHeadersJson ? (*env)->GetStringUTFChars(env, jHeadersJson, NULL) : "{}";

    char* res = tsnetSendWebhook(url, body, hdrs);

    if (jUrl) (*env)->ReleaseStringUTFChars(env, jUrl, url);
    if (jBody) (*env)->ReleaseStringUTFChars(env, jBody, body);
    if (jHeadersJson) (*env)->ReleaseStringUTFChars(env, jHeadersJson, hdrs);

    jstring out = (*env)->NewStringUTF(env, res ? res : "{\"ok\":false,\"error\":\"null\"}");
    free(res);
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_WadbClient_nativePair(JNIEnv* env, jclass clazz, jstring jKeyDir, jstring jHost, jint jPort, jstring jCode) {
    (void)clazz;
    const char* keyDir = jKeyDir ? (*env)->GetStringUTFChars(env, jKeyDir, NULL) : "";
    const char* host = jHost ? (*env)->GetStringUTFChars(env, jHost, NULL) : "127.0.0.1";
    const char* code = jCode ? (*env)->GetStringUTFChars(env, jCode, NULL) : "";

    char* res = wadbPair(keyDir, host, (int)jPort, code);

    if (jKeyDir) (*env)->ReleaseStringUTFChars(env, jKeyDir, keyDir);
    if (jHost) (*env)->ReleaseStringUTFChars(env, jHost, host);
    if (jCode) (*env)->ReleaseStringUTFChars(env, jCode, code);

    jstring out = (*env)->NewStringUTF(env, res ? res : "{\"ok\":false,\"error\":\"null\"}");
    free(res);
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_WadbClient_nativeExec(JNIEnv* env, jclass clazz, jstring jKeyDir, jstring jHost, jint jPort, jstring jCmd) {
    (void)clazz;
    const char* keyDir = jKeyDir ? (*env)->GetStringUTFChars(env, jKeyDir, NULL) : "";
    const char* host = jHost ? (*env)->GetStringUTFChars(env, jHost, NULL) : "127.0.0.1";
    const char* cmd = jCmd ? (*env)->GetStringUTFChars(env, jCmd, NULL) : "";

    char* res = wadbExec(keyDir, host, (int)jPort, cmd);

    if (jKeyDir) (*env)->ReleaseStringUTFChars(env, jKeyDir, keyDir);
    if (jHost) (*env)->ReleaseStringUTFChars(env, jHost, host);
    if (jCmd) (*env)->ReleaseStringUTFChars(env, jCmd, cmd);

    jstring out = (*env)->NewStringUTF(env, res ? res : "{\"exit\":-1,\"stderr\":\"null\"}");
    free(res);
    return out;
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_TsnetBridge_nativeRunScript(
        JNIEnv* env, jclass clazz,
        jstring jRunId, jstring jCode, jlong jTimeoutMs,
        jstring jRpcUrl, jstring jToken, jstring jVarsJson, jstring jEnvJson) {
    (void)clazz;
    const char* runId = jRunId ? (*env)->GetStringUTFChars(env, jRunId, NULL) : "";
    const char* code = jCode ? (*env)->GetStringUTFChars(env, jCode, NULL) : "";
    const char* rpcUrl = jRpcUrl ? (*env)->GetStringUTFChars(env, jRpcUrl, NULL) : "";
    const char* tok = jToken ? (*env)->GetStringUTFChars(env, jToken, NULL) : "";
    const char* vars = jVarsJson ? (*env)->GetStringUTFChars(env, jVarsJson, NULL) : "{}";
    const char* envJ = jEnvJson ? (*env)->GetStringUTFChars(env, jEnvJson, NULL) : "{}";

    char* res = tsnetRunScript(runId, code, (long long)jTimeoutMs, rpcUrl, tok, vars, envJ);

    if (jRunId) (*env)->ReleaseStringUTFChars(env, jRunId, runId);
    if (jCode) (*env)->ReleaseStringUTFChars(env, jCode, code);
    if (jRpcUrl) (*env)->ReleaseStringUTFChars(env, jRpcUrl, rpcUrl);
    if (jToken) (*env)->ReleaseStringUTFChars(env, jToken, tok);
    if (jVarsJson) (*env)->ReleaseStringUTFChars(env, jVarsJson, vars);
    if (jEnvJson) (*env)->ReleaseStringUTFChars(env, jEnvJson, envJ);

    jstring out = (*env)->NewStringUTF(env, res ? res : "{\"ok\":false,\"error\":\"null\"}");
    free(res);
    return out;
}

JNIEXPORT void JNICALL
Java_com_djjproject_a11ymcp_TsnetBridge_nativeInterruptScript(
        JNIEnv* env, jclass clazz, jstring jRunId, jstring jReason) {
    (void)clazz;
    const char* runId = jRunId ? (*env)->GetStringUTFChars(env, jRunId, NULL) : "";
    const char* reason = jReason ? (*env)->GetStringUTFChars(env, jReason, NULL) : "stopped_by_user";
    tsnetInterruptScript(runId, reason);
    if (jRunId) (*env)->ReleaseStringUTFChars(env, jRunId, runId);
    if (jReason) (*env)->ReleaseStringUTFChars(env, jReason, reason);
}
