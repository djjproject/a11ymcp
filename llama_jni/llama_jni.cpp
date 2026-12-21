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
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_mutex;
std::mutex g_log_mutex;
bool g_backend_inited = false;
bool g_gpu_available = false;
std::string g_gpu_name;
std::string g_last_error;

llama_model * g_model = nullptr;
llama_context * g_ctx = nullptr;
std::string g_model_path;
std::string g_active_backend = "none";
int g_active_n_ctx = 0;
int g_active_n_threads = 4;

void llama_log_cb(enum ggml_log_level level, const char * text, void *) {
    if (!text || !*text) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        LOGE("%s", text);
        std::lock_guard<std::mutex> lk(g_log_mutex);
        std::string msg(text);
        while (!msg.empty() && (msg.back() == '\n' || msg.back() == '\r')) {
            msg.pop_back();
        }
        if (!msg.empty()) {
            g_last_error = msg;
        }
    } else if (level == GGML_LOG_LEVEL_WARN) {
        LOGW("%s", text);
    }
}

void clear_last_error() {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    g_last_error.clear();
}

std::string get_last_error() {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    return g_last_error;
}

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
    llama_log_set(llama_log_cb, nullptr);
    llama_backend_init();
    g_backend_inited = true;

    g_gpu_available = false;
    g_gpu_name.clear();
    size_t dev_count = ggml_backend_dev_count();
    for (size_t i = 0; i < dev_count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (!dev) continue;
        enum ggml_backend_dev_type dtype = ggml_backend_dev_type(dev);
        const char * nm = ggml_backend_dev_name(dev);
        const char * desc = ggml_backend_dev_description(dev);
        LOGI("ggml dev[%zu]: type=%d name=%s desc=%s",
             i, (int) dtype, nm ? nm : "", desc ? desc : "");
        // Mobile GPUs (Adreno, Xclipse, Mali) report GGML_BACKEND_DEVICE_TYPE_IGPU
        if (dtype == GGML_BACKEND_DEVICE_TYPE_GPU || dtype == GGML_BACKEND_DEVICE_TYPE_IGPU) {
            g_gpu_available = true;
            if (desc && *desc) {
                g_gpu_name = desc;
            } else {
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
    clear_last_error();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = n_gpu_layers;

    llama_model * model = llama_model_load_from_file(path.c_str(), mparams);
    if (!model) {
        return false;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = (uint32_t) (n_ctx > 256 ? n_ctx : 2048);
    cparams.n_batch = 512;
    cparams.n_ubatch = 512;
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
    g_active_n_threads = cparams.n_threads;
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
        // Gemma 4 Jinja2 template fallback (llama_chat_apply_template returns <= 0 on Gemma 4 Jinja)
        std::string tmpl_str(tmpl);
        if (tmpl_str.find("<|turn>") != std::string::npos) {
            std::string out;
            if (!system_prompt.empty()) {
                out += "<|turn>system\n" + system_prompt + "<turn|>\n";
            }
            out += "<|turn>user\n" + user_prompt + "<turn|>\n<|turn>model\n";
            return out;
        }
        if (tmpl_str.find("<start_of_turn>") != std::string::npos) {
            std::string combined = system_prompt.empty()
                    ? user_prompt
                    : (system_prompt + "\n\n" + user_prompt);
            return "<start_of_turn>user\n" + combined + "<end_of_turn>\n<start_of_turn>model\n";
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

static void batch_set_tokens(llama_batch_ext * batch, const llama_token * tokens, int32_t n_tokens, llama_pos pos_0, bool output_last) {
    llama_batch_ext_clear(batch);
    for (int32_t i = 0; i < n_tokens; ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos pos = pos_0 + i;
        llama_batch_ext_set_pos(batch, idx, &pos);
    }
    if (output_last && n_tokens > 0) {
        llama_batch_ext_set_output_logits(batch, n_tokens - 1, true);
    }
}

std::string run_generate_locked(const std::string & sys_prompt, const std::string & usr_prompt, int limit, float temperature) {
    clear_last_error();
    auto t0 = std::chrono::steady_clock::now();

    llama_memory_t mem = llama_get_memory(g_ctx);
    if (mem) {
        llama_memory_clear(mem, true);
    }

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    std::string full_prompt = build_prompt_locked(sys_prompt, usr_prompt);

    int32_t n_prompt = -llama_tokenize(vocab, full_prompt.c_str(), (int32_t) full_prompt.size(), nullptr, 0, true, true);
    if (n_prompt <= 0) {
        return "{\"ok\":false,\"error\":\"prompt tokenization failed\"}";
    }
    int32_t max_prompt = g_active_n_ctx - 32;
    if (max_prompt < 32) max_prompt = 32;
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
        return "{\"ok\":false,\"error\":\"tokenization returned 0 tokens\"}";
    }
    if (actual > max_prompt) {
        actual = max_prompt;
    }
    tokens.resize((size_t) actual);

    llama_batch_ext * batch = llama_batch_ext_init(g_ctx);
    if (!batch) {
        return "{\"ok\":false,\"error\":\"failed to allocate llama_batch_ext\"}";
    }

    const int32_t chunk = 512;
    for (int32_t offset = 0; offset < actual; offset += chunk) {
        int32_t n_cur = actual - offset;
        if (n_cur > chunk) n_cur = chunk;
        bool is_last = (offset + n_cur >= actual);
        batch_set_tokens(batch, tokens.data() + offset, n_cur, (llama_pos) offset, is_last);
        int32_t rc = llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) {
            llama_batch_ext_free(batch);
            std::string detail = get_last_error();
            std::ostringstream err;
            err << "prompt decode failed (rc=" << rc << ", n_tokens=" << actual << ")";
            if (!detail.empty()) {
                err << ": " << detail;
            }
            return "{\"ok\":false,\"error\":\"" + json_escape(err.str()) + "\",\"retryable_cpu\":"
                    + (g_active_backend == "vulkan" ? "true" : "false") + "}";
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

        batch_set_tokens(batch, &next_tok, 1, (llama_pos) n_pos++, true);
        if (llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            break;
        }
    }

    llama_sampler_free(smpl);
    llama_batch_ext_free(batch);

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
    return oss.str();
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
        std::string detail = get_last_error();
        std::string msg = detail.empty() ? "failed to load GGUF model" : ("failed to load GGUF model: " + detail);
        return env->NewStringUTF(("{\"ok\":false,\"error\":\"" + json_escape(msg) + "\"}").c_str());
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

    std::string sys_prompt = jstr_to_utf8(env, jSystemPrompt);
    std::string usr_prompt = jstr_to_utf8(env, jUserPrompt);
    int limit = maxTokens > 0 ? (int) maxTokens : 256;
    if (limit > 2048) limit = 2048;

    std::string res = run_generate_locked(sys_prompt, usr_prompt, limit, (float) temperature);
    // If Vulkan decode failed on a specific model/driver, automatically reload on CPU and retry once
    if (res.find("\"retryable_cpu\":true") != std::string::npos) {
        std::string saved_path = g_model_path;
        int saved_ctx = g_active_n_ctx;
        int saved_threads = g_active_n_threads;
        LOGW("Vulkan decode failed for %s, reloading on CPU fallback", saved_path.c_str());
        if (try_load_locked(saved_path, saved_ctx, 0, saved_threads)) {
            g_active_backend = "cpu_fallback";
            res = run_generate_locked(sys_prompt, usr_prompt, limit, (float) temperature);
        }
    }
    return env->NewStringUTF(res.c_str());
}

} // extern "C"
