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

static const char *KO_INITIAL_PROMPT =
        "스마트폰 음성 명령입니다. 네이버 지도, 구글 지도, 카카오톡, 유튜브, 설정, "
        "홈 화면으로 가 줘, 뒤로가기, 최근 앱, 열어줘, 눌러줘, 검색해 줘, 알려줘.";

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
    // Always run Whisper on ARMv8.2-A FP16+DotProd CPU: Adreno Vulkan ggml-vulkan
    // shaders can silently corrupt Whisper encoder logits into multilingual gibberish.
    cparams.use_gpu = false;
    cparams.flash_attn = false;

    whisper_context *ctx = whisper_init_from_file_with_params(cpath, cparams);
    env->ReleaseStringUTFChars(modelPath, cpath);

    if (ctx == nullptr) {
        LOGE("whisper_init_from_file_with_params failed");
        return 0;
    }
    LOGI("whisper context initialized (cpu armv8.2 fp16+dotprod)");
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
    wparams.n_threads = std::max(1, std::min(6, static_cast<int>(threads)));
    wparams.greedy.best_of = 1;
    wparams.max_tokens = 64;
    // Dynamic audio_ctx: short voice commands (1-3s) don't need 10s+ encoder context.
    // Floor at 256 (~5.12s window, multiple of 64) with +96 frames (~1.92s) safety margin.
    const int audioFrames = static_cast<int>((pcm.size() + 319) / 320);
    const int audioCtx = ((audioFrames + 96 + 63) / 64) * 64;
    wparams.audio_ctx = std::max(256, std::min(1500, audioCtx));
    wparams.temperature = 0.0f;
    // Disable multi-pass fallback decoding retries to keep real-time command latency low.
    wparams.temperature_inc = 0.0f;
    wparams.no_speech_thold = 0.6f;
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
    if (lang == "ko") {
        wparams.initial_prompt = KO_INITIAL_PROMPT;
    }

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
