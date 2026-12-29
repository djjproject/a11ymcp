#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <algorithm>
#include <cstdint>

#include "whisper.h"

#define LOG_TAG "WhisperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static std::string trim_str(const std::string &s) {
    size_t a = 0;
    while (a < s.size() && (s[a] == ' ' || s[a] == '\t' || s[a] == '\r' || s[a] == '\n')) a++;
    size_t b = s.size();
    while (b > a && (s[b - 1] == ' ' || s[b - 1] == '\t' || s[b - 1] == '\r' || s[b - 1] == '\n')) b--;
    return s.substr(a, b - a);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_djjproject_a11ymcp_LocalWhisperStt_nativeInit(
        JNIEnv *env, jclass /*clazz*/, jstring modelPath) {
    if (modelPath == nullptr) return 0;
    const char *cpath = env->GetStringUTFChars(modelPath, nullptr);
    if (cpath == nullptr) return 0;

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = false;

    whisper_context *ctx = whisper_init_from_file_with_params(cpath, cparams);
    env->ReleaseStringUTFChars(modelPath, cpath);

    if (ctx == nullptr) {
        LOGE("whisper_init_from_file_with_params failed");
        return 0;
    }
    LOGI("whisper context initialized");
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_LocalWhisperStt_nativeTranscribe(
        JNIEnv *env, jclass /*clazz*/, jlong ctxPtr, jfloatArray pcm16k, jstring langStr, jint threads) {
    if (ctxPtr == 0 || pcm16k == nullptr) {
        return env->NewStringUTF("");
    }
    whisper_context *ctx = reinterpret_cast<whisper_context *>(ctxPtr);
    jsize nSamples = env->GetArrayLength(pcm16k);
    if (nSamples <= 0) {
        return env->NewStringUTF("");
    }

    std::vector<float> pcm(static_cast<size_t>(nSamples));
    env->GetFloatArrayRegion(pcm16k, 0, nSamples, pcm.data());

    std::string lang = "ko";
    if (langStr != nullptr) {
        const char *cl = env->GetStringUTFChars(langStr, nullptr);
        if (cl != nullptr) {
            if (cl[0] != '\0') lang = cl;
            env->ReleaseStringUTFChars(langStr, cl);
        }
    }

    whisper_full_params wparams = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wparams.n_threads = std::max(1, std::min(8, static_cast<int>(threads)));
    wparams.translate = false;
    wparams.print_progress = false;
    wparams.print_special = false;
    wparams.print_realtime = false;
    wparams.print_timestamps = false;
    wparams.no_context = true;
    wparams.no_timestamps = true;
    wparams.single_segment = true;
    wparams.suppress_blank = true;
    wparams.suppress_nst = true;
    wparams.language = (lang == "auto") ? nullptr : lang.c_str();
    wparams.detect_language = (lang == "auto");

    int rc = whisper_full(ctx, wparams, pcm.data(), static_cast<int>(pcm.size()));
    if (rc != 0) {
        LOGE("whisper_full failed: rc=%d", rc);
        return env->NewStringUTF("");
    }

    std::string out;
    int nSeg = whisper_full_n_segments(ctx);
    for (int i = 0; i < nSeg; i++) {
        const char *seg = whisper_full_get_segment_text(ctx, i);
        if (seg != nullptr) {
            out += seg;
        }
    }
    out = trim_str(out);
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_djjproject_a11ymcp_LocalWhisperStt_nativeFree(
        JNIEnv * /*env*/, jclass /*clazz*/, jlong ctxPtr) {
    if (ctxPtr != 0) {
        whisper_context *ctx = reinterpret_cast<whisper_context *>(ctxPtr);
        whisper_free(ctx);
        LOGI("whisper context freed");
    }
}
