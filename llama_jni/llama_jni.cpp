#include <jni.h>
#include <android/log.h>
#include "llama.h"
#include "ggml-backend.h"

#include <chrono>
#include <cstring>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#define LOG_TAG "A11yLlamaJni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_mutex;
bool g_backend_inited = false;
bool g_gpu_available = false;
std::string g_gpu_name;

llama_model * g_model = nullptr;
llama_context * g_ctx = nullptr;
std::string g_model_path;
std::string g_active_backend = "none";
int g_active_n_ctx = 0;

std::string json_escape(const std::string & s) {
    std::string out;
    out.reserve(s.size() + 16);
    for (unsigned char c : s) {
        switch (c) {
            case '"':  out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    snprintf(buf, sizeof(buf), "\\u%04x", (unsigned int) c);
                    out += buf;
                } else {
                    out.push_back((char) c);
                }
                break;
        }
    }
    return out;
}

void ensure_backend_locked() {
    if (g_backend_inited) return;
    llama_backend_init();
    g_backend_inited = true;

    g_gpu_available = false;
    g_gpu_name.clear();
    size_t dev_count = ggml_backend_dev_count();
    for (size_t i = 0; i < dev_count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (!dev) continue;
        if (ggml_backend_dev_type(dev) == GGML_BACKEND_DEVICE_TYPE_GPU) {
            g_gpu_available = true;
            const char * desc = ggml_backend_dev_description(dev);
            if (desc && *desc) {
                g_gpu_name = desc;
            } else {
                const char * nm = ggml_backend_dev_name(dev);
                g_gpu_name = (nm && *nm) ? nm : "Vulkan GPU";
            }
            break;
        }
    }
    LOGI("llama backend initialized: gpu_available=%d gpu_name=%s",
         g_gpu_available ? 1 : 0, g_gpu_name.c_str());
}

void unload_locked() {
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_model_path.clear();
    g_active_backend = "none";
    g_active_n_ctx = 0;
}

bool try_load_locked(const std::string & path, int n_ctx, int n_gpu_layers, int n_threads) {
    unload_locked();
    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = n_gpu_layers;
    mparams.use_mmap = true;
    mparams.use_mlock = false;

    llama_model * model = llama_model_load_from_file(path.c_str(), mparams);
    if (!model) {
        return false;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t) (n_ctx > 256 ? n_ctx : 2048);
    cparams.n_batch = 512;
    cparams.n_ubatch = 256;
    cparams.n_threads = n_threads > 0 ? n_threads : 4;
    cparams.n_threads_batch = n_threads > 0 ? n_threads : 4;
    cparams.no_perf = true;

    llama_context * ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        llama_model_free(model);
        return false;
    }

    g_model = model;
    g_ctx = ctx;
    g_model_path = path;
    g_active_n_ctx = (int) cparams.n_ctx;
    g_active_backend = (n_gpu_layers > 0 && g_gpu_available) ? "vulkan" : "cpu";
    return true;
}

std::string build_prompt_locked(const std::string & system_prompt, const std::string & user_prompt) {
    const char * tmpl = llama_model_chat_template(g_model, nullptr);
    std::vector<llama_chat_message> msgs;
    if (!system_prompt.empty()) {
        msgs.push_back({"system", system_prompt.c_str()});
    }
    msgs.push_back({"user", user_prompt.c_str()});

    if (tmpl && *tmpl) {
        int32_t needed = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, nullptr, 0);
        if (needed > 0) {
            std::string formatted((size_t) needed + 1, '\0');
            int32_t written = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, formatted.data(), (int32_t) formatted.size());
            if (written > 0) {
                formatted.resize((size_t) written);
                return formatted;
            }
        }
    }

    // Clean generic fallback when model has no embedded chat template
    std::string fallback;
    if (!system_prompt.empty()) {
        fallback += "System: " + system_prompt + "\n\n";
    }
    fallback += "User: " + user_prompt + "\nAssistant: ";
    return fallback;
}

std::string jstr_to_utf8(JNIEnv * env, jstring jstr) {
    if (!jstr) return "";
    const char * chars = env->GetStringUTFChars(jstr, nullptr);
    if (!chars) return "";
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeGetStatus(JNIEnv * env, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    ensure_backend_locked();
    std::ostringstream oss;
    oss << "{"
        << "\"native_loaded\":true,"
        << "\"gpu_available\":" << (g_gpu_available ? "true" : "false") << ","
        << "\"gpu_name\":\"" << json_escape(g_gpu_name) << "\","
        << "\"model_loaded\":" << (g_model != nullptr && g_ctx != nullptr ? "true" : "false") << ","
        << "\"model_path\":\"" << json_escape(g_model_path) << "\","
        << "\"backend\":\"" << json_escape(g_active_backend) << "\","
        << "\"n_ctx\":" << g_active_n_ctx
        << "}";
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeLoadModel(
        JNIEnv * env, jclass,
        jstring jModelPath, jint nCtx, jboolean preferGpu, jint nThreads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    ensure_backend_locked();
    std::string path = jstr_to_utf8(env, jModelPath);
    if (path.empty()) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"empty model path\"}");
    }

    bool want_gpu = (preferGpu == JNI_TRUE) && g_gpu_available;
    bool loaded = false;
    bool fell_back = false;

    if (want_gpu) {
        loaded = try_load_locked(path, (int) nCtx, 99, (int) nThreads);
        if (!loaded) {
            LOGW("Vulkan GPU load failed for %s, falling back to CPU", path.c_str());
            fell_back = true;
            loaded = try_load_locked(path, (int) nCtx, 0, (int) nThreads);
        }
    } else {
        loaded = try_load_locked(path, (int) nCtx, 0, (int) nThreads);
    }

    if (!loaded) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"failed to load GGUF model\"}");
    }
    if (fell_back) {
        g_active_backend = "cpu_fallback";
    }

    std::ostringstream oss;
    oss << "{"
        << "\"ok\":true,"
        << "\"backend\":\"" << json_escape(g_active_backend) << "\","
        << "\"gpu_available\":" << (g_gpu_available ? "true" : "false") << ","
        << "\"gpu_name\":\"" << json_escape(g_gpu_name) << "\","
        << "\"n_ctx\":" << g_active_n_ctx
        << "}";
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT void JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeUnload(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    unload_locked();
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeGenerate(
        JNIEnv * env, jclass,
        jstring jSystemPrompt, jstring jUserPrompt,
        jint maxTokens, jfloat temperature) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"model not loaded\"}");
    }

    auto t0 = std::chrono::steady_clock::now();
    std::string sys_prompt = jstr_to_utf8(env, jSystemPrompt);
    std::string usr_prompt = jstr_to_utf8(env, jUserPrompt);
    int limit = maxTokens > 0 ? (int) maxTokens : 256;
    if (limit > 2048) limit = 2048;

    llama_memory_clear(llama_get_memory(g_ctx), true);

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    std::string full_prompt = build_prompt_locked(sys_prompt, usr_prompt);

    int32_t n_prompt = -llama_tokenize(vocab, full_prompt.c_str(), (int32_t) full_prompt.size(), nullptr, 0, true, true);
    if (n_prompt <= 0) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"prompt tokenization failed\"}");
    }
    int32_t max_prompt = g_active_n_ctx - 32;
    if (n_prompt > max_prompt) {
        n_prompt = max_prompt;
    }

    std::vector<llama_token> tokens((size_t) n_prompt);
    int32_t actual = llama_tokenize(vocab, full_prompt.c_str(), (int32_t) full_prompt.size(), tokens.data(), (int32_t) tokens.size(), true, true);
    if (actual < 0) {
        tokens.resize((size_t) (-actual));
        actual = llama_tokenize(vocab, full_prompt.c_str(), (int32_t) full_prompt.size(), tokens.data(), (int32_t) tokens.size(), true, true);
    }
    if (actual <= 0) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"tokenization returned 0 tokens\"}");
    }
    if (actual > max_prompt) {
        actual = max_prompt;
    }
    tokens.resize((size_t) actual);

    // Prefill in chunks up to 512
    const int32_t chunk = 512;
    llama_batch batch = llama_batch_init(chunk, 0, 1);
    for (int32_t offset = 0; offset < actual; offset += chunk) {
        int32_t n_cur = actual - offset;
        if (n_cur > chunk) n_cur = chunk;
        batch.n_tokens = n_cur;
        for (int32_t i = 0; i < n_cur; ++i) {
            batch.token[i] = tokens[(size_t) (offset + i)];
            batch.pos[i] = offset + i;
            batch.n_seq_id[i] = 1;
            batch.seq_id[i][0] = 0;
            batch.logits[i] = (offset + i == actual - 1) ? 1 : 0;
        }
        if (llama_decode(g_ctx, batch) != 0) {
            llama_batch_free(batch);
            return env->NewStringUTF("{\"ok\":false,\"error\":\"prompt decode failed\"}");
        }
    }

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (temperature <= 0.05f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.90f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    std::string generated;
    int32_t n_pos = actual;
    int32_t n_gen = 0;
    int32_t max_pos = g_active_n_ctx - 1;

    while (n_gen < limit && n_pos < max_pos) {
        llama_token next_tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, next_tok)) {
            break;
        }
        char piece[256];
        int32_t n = llama_token_to_piece(vocab, next_tok, piece, sizeof(piece), 0, false);
        if (n > 0) {
            generated.append(piece, (size_t) n);
        }
        n_gen++;

        batch.n_tokens = 1;
        batch.token[0] = next_tok;
        batch.pos[0] = n_pos++;
        batch.n_seq_id[0] = 1;
        batch.seq_id[0][0] = 0;
        batch.logits[0] = 1;
        if (llama_decode(g_ctx, batch) != 0) {
            break;
        }
    }

    llama_sampler_free(smpl);
    llama_batch_free(batch);

    auto t1 = std::chrono::steady_clock::now();
    long long elapsed_ms = std::chrono::duration_cast<std::chrono::milliseconds>(t1 - t0).count();
    double tps = elapsed_ms > 0 ? ((double) n_gen * 1000.0 / (double) elapsed_ms) : 0.0;

    std::ostringstream oss;
    oss << "{"
        << "\"ok\":true,"
        << "\"text\":\"" << json_escape(generated) << "\","
        << "\"tokens_generated\":" << n_gen << ","
        << "\"elapsed_ms\":" << elapsed_ms << ","
        << "\"tok_per_sec\":" << tps << ","
        << "\"backend\":\"" << json_escape(g_active_backend) << "\""
        << "}";
    return env->NewStringUTF(oss.str().c_str());
}

} // extern "C"
