#include <jni.h>
#include <android/log.h>
#include "llama.h"
#include "ggml-backend.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cstdlib>
#include <cstring>
#include <exception>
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
bool g_vulkan_available = false;
std::string g_vulkan_name;
bool g_opencl_available = false;
std::string g_opencl_name;
bool g_hexagon_available = false;
std::string g_hexagon_name;
std::string g_last_error;
std::vector<ggml_backend_dev_t> g_cpu_devices;
std::vector<ggml_backend_dev_t> g_vulkan_devices;
std::vector<ggml_backend_dev_t> g_opencl_devices;
std::vector<ggml_backend_dev_t> g_hexagon_devices;

llama_model * g_model = nullptr;
llama_context * g_ctx = nullptr;
std::vector<llama_token> g_cached_tokens;
mtmd_context * g_mtmd = nullptr;
std::string g_model_path;
std::string g_mmproj_path;
std::string g_active_backend = "none";
std::string g_requested_mode = "auto";
std::string g_fallback_trace;
int g_active_n_ctx = 0;
int g_active_n_threads = 4;
uint64_t g_native_mem_bytes = 0;
std::atomic<bool> g_cancel_requested{false};

bool llama_abort_cb(void *) {
    return g_cancel_requested.load(std::memory_order_relaxed);
}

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
            if (!g_last_error.empty()) {
                g_last_error += " | ";
            }
            g_last_error += msg;
            if (g_last_error.size() > 800) {
                g_last_error = g_last_error.substr(g_last_error.size() - 800);
            }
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

static std::string to_lower_ascii(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) {
        return (char) std::tolower(c);
    });
    return s;
}

void ensure_backend_locked() {
    if (g_backend_inited) return;
    // Improve shader compilation stability on mobile Adreno/Mali/Xclipse Vulkan drivers
    setenv("GGML_VK_DISABLE_COOPMAT", "1", 0);
    setenv("GGML_VK_DISABLE_COOPMAT2", "1", 0);
    setenv("GGML_VK_DISABLE_F16", "1", 0);
    llama_log_set(llama_log_cb, nullptr);
    llama_backend_init();
    g_backend_inited = true;

    g_gpu_available = false;
    g_gpu_name.clear();
    g_vulkan_available = false;
    g_vulkan_name.clear();
    g_opencl_available = false;
    g_opencl_name.clear();
    g_hexagon_available = false;
    g_hexagon_name.clear();
    g_cpu_devices.clear();
    g_vulkan_devices.clear();
    g_opencl_devices.clear();
    g_hexagon_devices.clear();

    size_t dev_count = ggml_backend_dev_count();
    for (size_t i = 0; i < dev_count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (!dev) continue;
        enum ggml_backend_dev_type dtype = ggml_backend_dev_type(dev);
        const char * nm = ggml_backend_dev_name(dev);
        const char * desc = ggml_backend_dev_description(dev);
        std::string nm_low = to_lower_ascii(nm ? nm : "");
        std::string desc_str = (desc && *desc) ? desc : ((nm && *nm) ? nm : "GPU");
        LOGI("ggml dev[%zu]: type=%d name=%s desc=%s",
             i, (int) dtype, nm ? nm : "", desc ? desc : "");
        if (dtype == GGML_BACKEND_DEVICE_TYPE_CPU) {
            g_cpu_devices.push_back(dev);
        } else if (dtype == GGML_BACKEND_DEVICE_TYPE_ACCEL
                || nm_low.find("htp") != std::string::npos
                || nm_low.find("hexagon") != std::string::npos) {
            g_hexagon_devices.push_back(dev);
            if (!g_hexagon_available) {
                g_hexagon_available = true;
                g_hexagon_name = desc_str;
            }
        } else if (dtype == GGML_BACKEND_DEVICE_TYPE_GPU || dtype == GGML_BACKEND_DEVICE_TYPE_IGPU) {
            // Mobile GPUs (Adreno, Xclipse, Mali) report GGML_BACKEND_DEVICE_TYPE_IGPU
            if (nm_low.find("opencl") != std::string::npos || nm_low.find("ocl") != std::string::npos || nm_low.find("gpuopencl") != std::string::npos) {
                g_opencl_devices.push_back(dev);
                if (!g_opencl_available) {
                    g_opencl_available = true;
                    g_opencl_name = desc_str;
                }
            } else {
                g_vulkan_devices.push_back(dev);
                if (!g_vulkan_available) {
                    g_vulkan_available = true;
                    g_vulkan_name = desc_str;
                }
            }
        }
    }
    if (!g_cpu_devices.empty()) {
        g_cpu_devices.push_back(nullptr);
    }
    if (!g_vulkan_devices.empty()) {
        g_vulkan_devices.push_back(nullptr);
    }
    if (!g_opencl_devices.empty()) {
        g_opencl_devices.push_back(nullptr);
    }
    if (!g_hexagon_devices.empty()) {
        g_hexagon_devices.push_back(nullptr);
    }

    if (g_opencl_available) {
        g_gpu_available = true;
        g_gpu_name = g_opencl_name;
    } else if (g_vulkan_available) {
        g_gpu_available = true;
        g_gpu_name = g_vulkan_name;
    }
    LOGI("llama backend initialized: opencl=%d(%s) vulkan=%d(%s) cpu_devs=%zu",
         g_opencl_available ? 1 : 0, g_opencl_name.c_str(),
         g_vulkan_available ? 1 : 0, g_vulkan_name.c_str(),
         g_cpu_devices.empty() ? 0 : g_cpu_devices.size() - 1);
}

void unload_locked() {
    if (g_mtmd) {
        mtmd_free(g_mtmd);
        g_mtmd = nullptr;
    }
    g_mmproj_path.clear();
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_cached_tokens.clear();
    g_model_path.clear();
    g_active_backend = "none";
    g_active_n_ctx = 0;
    g_native_mem_bytes = 0;
}

bool try_load_locked(const std::string & path, int n_ctx, const std::string & backend, int n_threads) {
    unload_locked();
    clear_last_error();

    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const bool use_hexagon = (backend == "hexagon" && g_hexagon_available);
    const bool use_opencl = (backend == "opencl" && g_opencl_available);
    const bool use_vulkan = (backend == "vulkan" && g_vulkan_available);
    const bool use_gpu = use_hexagon || use_opencl || use_vulkan;
    const int n_gpu_layers = use_gpu ? 99 : 0;

    try {
        ggml_backend_dev_t target_dev = nullptr;
        size_t dev_free_before = 0;
        size_t dev_total_before = 0;

        llama_model_params mparams = llama_model_default_params();
        mparams.n_gpu_layers = n_gpu_layers;
        if (use_hexagon && !g_hexagon_devices.empty()) {
            mparams.devices = g_hexagon_devices.data();
            target_dev = g_hexagon_devices[0];
        } else if (use_opencl && !g_opencl_devices.empty()) {
            mparams.devices = g_opencl_devices.data();
            target_dev = g_opencl_devices[0];
        } else if (use_vulkan && !g_vulkan_devices.empty()) {
            mparams.devices = g_vulkan_devices.data();
            target_dev = g_vulkan_devices[0];
        } else if (!use_gpu && !g_cpu_devices.empty()) {
            // Strictly isolate CPU mode / fallback from GPU backend scheduler
            mparams.devices = g_cpu_devices.data();
        }
        if (target_dev) {
            ggml_backend_dev_memory(target_dev, &dev_free_before, &dev_total_before);
        }

        model = llama_model_load_from_file(path.c_str(), mparams);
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
        cparams.abort_callback = llama_abort_cb;
        cparams.abort_callback_data = nullptr;
        if (use_vulkan) {
            // Adreno Vulkan drivers throw vk::Device::createComputePipeline: ErrorUnknown on FA/Q8_0 KV shaders
            cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;
        } else {
            cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
            cparams.type_k = GGML_TYPE_Q8_0;
            cparams.type_v = GGML_TYPE_Q8_0;
        }
        if (!use_gpu) {
            cparams.offload_kqv = false;
            cparams.op_offload = false;
        }

        ctx = llama_init_from_model(model, cparams);
        if (!ctx && !use_vulkan) {
            LOGW("Q8_0 KV cache init failed (backend=%s), retrying with F16 KV cache", backend.c_str());
            cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;
            cparams.type_k = GGML_TYPE_F16;
            cparams.type_v = GGML_TYPE_F16;
            ctx = llama_init_from_model(model, cparams);
        }
        if (!ctx) {
            llama_model_free(model);
            return false;
        }

        uint64_t model_bytes = llama_model_size(model);
        size_t state_bytes = llama_state_get_size(ctx);
        uint64_t gpu_delta_bytes = 0;
        if (target_dev && dev_free_before > 0) {
            size_t dev_free_after = 0;
            size_t dev_total_after = 0;
            ggml_backend_dev_memory(target_dev, &dev_free_after, &dev_total_after);
            if (dev_free_before > dev_free_after) {
                gpu_delta_bytes = (uint64_t) (dev_free_before - dev_free_after);
            }
        }
        uint64_t est_bytes = model_bytes + (uint64_t) state_bytes;
        g_native_mem_bytes = gpu_delta_bytes > est_bytes ? gpu_delta_bytes : est_bytes;

        g_model = model;
        g_ctx = ctx;
        g_model_path = path;
        g_active_n_ctx = (int) cparams.n_ctx;
        g_active_n_threads = cparams.n_threads;
        g_active_backend = use_hexagon ? "hexagon" : (use_opencl ? "opencl" : (use_vulkan ? "vulkan" : "cpu"));
        return true;
    } catch (const std::exception & e) {
        LOGE("try_load_locked exception (backend=%s): %s", backend.c_str(), e.what());
        {
            std::lock_guard<std::mutex> lk(g_log_mutex);
            g_last_error = e.what();
        }
        if (ctx) llama_free(ctx);
        if (model) llama_model_free(model);
        return false;
    } catch (...) {
        LOGE("try_load_locked unknown exception (backend=%s)", backend.c_str());
        {
            std::lock_guard<std::mutex> lk(g_log_mutex);
            g_last_error = "unknown native exception while loading model";
        }
        if (ctx) llama_free(ctx);
        if (model) llama_model_free(model);
        return false;
    }
}

std::string build_prompt_locked(const std::string & system_prompt, const std::string & user_prompt, bool enable_thinking) {
    const char * tmpl = llama_model_chat_template(g_model, nullptr);
    std::vector<llama_chat_message> msgs;
    if (!system_prompt.empty()) {
        msgs.push_back({"system", system_prompt.c_str()});
    }
    msgs.push_back({"user", user_prompt.c_str()});

    if (tmpl && *tmpl) {
        std::string tmpl_str(tmpl);
        int32_t needed = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, nullptr, 0);
        if (needed > 0) {
            std::string formatted((size_t) needed + 1, '\0');
            int32_t written = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, formatted.data(), (int32_t) formatted.size());
            if (written > 0) {
                formatted.resize((size_t) written);
                // Force-skip thinking on Qwen3 / DeepSeek-R1 style <think> templates when disabled
                if (!enable_thinking && tmpl_str.find("<think>") != std::string::npos) {
                    if (formatted.find("</think>") == std::string::npos) {
                        formatted += "<think>\n\n</think>\n\n";
                    }
                }
                return formatted;
            }
        }
        // Gemma 4 Jinja2 template fallback (llama_chat_apply_template returns <= 0 on Gemma 4 Jinja)
        if (tmpl_str.find("<|turn>") != std::string::npos) {
            std::string out;
            if (enable_thinking) {
                out += "<|turn>system\n<|think|>";
                if (!system_prompt.empty()) {
                    out += "\n" + system_prompt;
                }
                out += "<turn|>\n<|turn>user\n" + user_prompt + "<turn|>\n<|turn>model\n";
            } else {
                if (!system_prompt.empty()) {
                    out += "<|turn>system\n" + system_prompt + "<turn|>\n";
                }
                out += "<|turn>user\n" + user_prompt + "<turn|>\n<|turn>model\n<|channel>thought\n<channel|>";
            }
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
    int32_t last_idx = -1;
    for (int32_t i = 0; i < n_tokens; ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos pos = pos_0 + i;
        llama_batch_ext_set_pos(batch, idx, &pos);
        last_idx = idx;
    }
    if (output_last && last_idx >= 0) {
        llama_batch_ext_set_output_logits(batch, last_idx, true);
    }
}

std::string run_generate_locked(const std::string & sys_prompt, const std::string & usr_prompt, int limit, float temperature, bool enable_thinking) {
    clear_last_error();
    auto t0 = std::chrono::steady_clock::now();

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    std::string full_prompt = build_prompt_locked(sys_prompt, usr_prompt, enable_thinking);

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

    // Token-level KV prefix reuse: keep matching system prompt prefix in KV cache across agent steps.
    int32_t common_prefix = 0;
    const int32_t max_common = std::min((int32_t) g_cached_tokens.size(), actual - 1);
    while (common_prefix < max_common && g_cached_tokens[(size_t) common_prefix] == tokens[(size_t) common_prefix]) {
        common_prefix++;
    }

    llama_memory_t mem = llama_get_memory(g_ctx);
    if (mem) {
        if (common_prefix > 0) {
            if (!llama_memory_seq_rm(mem, 0, (llama_pos) common_prefix, -1)) {
                llama_memory_clear(mem, true);
                g_cached_tokens.clear();
                common_prefix = 0;
            }
        } else {
            llama_memory_clear(mem, true);
            g_cached_tokens.clear();
        }
    } else {
        g_cached_tokens.clear();
        common_prefix = 0;
    }

    llama_batch_ext * batch = llama_batch_ext_init(g_ctx);
    if (!batch) {
        g_cached_tokens.clear();
        return "{\"ok\":false,\"error\":\"failed to allocate llama_batch_ext\"}";
    }

    const int32_t chunk = 256;
    for (int32_t offset = common_prefix; offset < actual; offset += chunk) {
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            llama_batch_ext_free(batch);
            g_cached_tokens.clear();
            return "{\"ok\":false,\"cancelled\":true,\"error\":\"cancelled\"}";
        }
        int32_t n_cur = actual - offset;
        if (n_cur > chunk) n_cur = chunk;
        bool is_last = (offset + n_cur >= actual);
        batch_set_tokens(batch, tokens.data() + offset, n_cur, (llama_pos) offset, is_last);
        int32_t rc = llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            llama_batch_ext_free(batch);
            g_cached_tokens.clear();
            return "{\"ok\":false,\"cancelled\":true,\"error\":\"cancelled\"}";
        }
        if (rc != 0) {
            llama_batch_ext_free(batch);
            g_cached_tokens.clear();
            std::string detail = get_last_error();
            std::ostringstream err;
            err << "prompt decode failed (backend=" << g_active_backend
                << ", rc=" << rc << ", n_tokens=" << actual << ")";
            if (!detail.empty()) {
                err << ": " << detail;
            }
            return "{\"ok\":false,\"error\":\"" + json_escape(err.str()) + "\",\"backend\":\""
                    + json_escape(g_active_backend) + "\",\"retryable_cpu\":"
                    + ((g_active_backend == "vulkan" || g_active_backend == "opencl") ? "true" : "false") + "}";
        }
    }

    g_cached_tokens = tokens;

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

    // Early top-level JSON completion stop when thinking is disabled and output starts with '{'.
    bool json_eligible = true;
    bool json_started = false;
    int json_depth = 0;
    bool json_in_str = false;
    bool json_esc = false;

    bool cancelled = false;
    while (n_gen < limit && n_pos < max_pos) {
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            cancelled = true;
            break;
        }
        llama_token next_tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, next_tok)) {
            break;
        }
        char piece[256];
        int32_t n = llama_token_to_piece(vocab, next_tok, piece, sizeof(piece), 0, false);
        if (n > 0) {
            generated.append(piece, (size_t) n);
            if (!enable_thinking && json_eligible) {
                for (int32_t i = 0; i < n; i++) {
                    char c = piece[i];
                    if (!json_started) {
                        if (c == ' ' || c == '\t' || c == '\r' || c == '\n') continue;
                        if (c == '{') {
                            json_started = true;
                            json_depth = 1;
                            continue;
                        } else {
                            json_eligible = false;
                            break;
                        }
                    }
                    if (json_esc) {
                        json_esc = false;
                        continue;
                    }
                    if (c == '\\' && json_in_str) {
                        json_esc = true;
                        continue;
                    }
                    if (c == '"') {
                        json_in_str = !json_in_str;
                        continue;
                    }
                    if (!json_in_str) {
                        if (c == '{') {
                            json_depth++;
                        } else if (c == '}') {
                            json_depth--;
                        }
                    }
                }
            }
        }
        n_gen++;

        if (!enable_thinking && json_eligible && json_started && json_depth == 0) {
            break;
        }

        batch_set_tokens(batch, &next_tok, 1, (llama_pos) n_pos++, true);
        if (llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            if (g_cancel_requested.load(std::memory_order_relaxed)) {
                cancelled = true;
            }
            g_cached_tokens.clear();
            break;
        }
        g_cached_tokens.push_back(next_tok);
    }

    llama_sampler_free(smpl);
    llama_batch_ext_free(batch);

    if (cancelled || g_cancel_requested.load(std::memory_order_relaxed)) {
        g_cached_tokens.clear();
        return "{\"ok\":false,\"cancelled\":true,\"error\":\"cancelled\"}";
    }

    auto t1 = std::chrono::steady_clock::now();
    long long elapsed_ms = std::chrono::duration_cast<std::chrono::milliseconds>(t1 - t0).count();
    double tps = elapsed_ms > 0 ? ((double) n_gen * 1000.0 / (double) elapsed_ms) : 0.0;

    std::ostringstream oss;
    oss << "{"
        << "\"ok\":true,"
        << "\"text\":\"" << json_escape(generated) << "\","
        << "\"tokens_generated\":" << n_gen << ","
        << "\"cached_tokens\":" << common_prefix << ","
        << "\"elapsed_ms\":" << elapsed_ms << ","
        << "\"tok_per_sec\":" << tps << ","
        << "\"backend\":\"" << json_escape(g_active_backend) << "\","
        << "\"requested_mode\":\"" << json_escape(g_requested_mode) << "\","
        << "\"fallback_trace\":\"" << json_escape(g_fallback_trace) << "\""
        << "}";
    return oss.str();
}

bool load_mmproj_locked(const std::string & mmproj_path) {
    if (!g_model || mmproj_path.empty()) return false;
    if (g_mtmd && g_mmproj_path == mmproj_path) {
        return true;
    }
    if (g_mtmd) {
        mtmd_free(g_mtmd);
        g_mtmd = nullptr;
    }
    g_mmproj_path.clear();

    // Keep mmproj vision encoder on multi-threaded CPU to avoid blocking Android's
    // SurfaceFlinger GPU queue (OpenCL UI stutter/ANR) and reduce Adreno UMA OOM pressure.
    mtmd_context_params mparams = mtmd_context_params_default();
    mparams.use_gpu = false;
    mparams.n_threads = g_active_n_threads;
    mparams.print_timings = false;
    mparams.warmup = false;
    mparams.image_max_tokens = 256;

    g_mtmd = mtmd_init_from_file(mmproj_path.c_str(), g_model, mparams);
    if (g_mtmd) {
        g_mmproj_path = mmproj_path;
        LOGI("mtmd vision projector loaded: %s (vision=%d)",
             mmproj_path.c_str(), mtmd_support_vision(g_mtmd) ? 1 : 0);
        return true;
    }
    LOGE("mtmd_init_from_file failed for %s", mmproj_path.c_str());
    return false;
}

std::string run_generate_vision_locked(
        const std::string & sys_prompt,
        const std::string & usr_prompt,
        const unsigned char * img_data,
        size_t img_len,
        int limit,
        float temperature,
        bool enable_thinking) {
    clear_last_error();
    if (!g_mtmd || !mtmd_support_vision(g_mtmd)) {
        return "{\"ok\":false,\"error\":\"vision projector not loaded\"}";
    }
    if (!img_data || img_len == 0) {
        return "{\"ok\":false,\"error\":\"empty image buffer\"}";
    }

    auto t0 = std::chrono::steady_clock::now();
    g_cached_tokens.clear();
    llama_memory_t mem = llama_get_memory(g_ctx);
    if (mem) {
        llama_memory_clear(mem, true);
    }

    const char * marker = mtmd_default_marker();
    std::string usr_with_marker = usr_prompt;
    if (marker && *marker && usr_with_marker.find(marker) == std::string::npos) {
        usr_with_marker = std::string(marker) + "\n" + usr_with_marker;
    }
    std::string full_prompt = build_prompt_locked(sys_prompt, usr_with_marker, enable_thinking);

    mtmd_helper_init_opt hopt = mtmd_helper_init_opt_default();
    mtmd_helper_bitmap_wrapper bmp_wrap = mtmd_helper_bitmap_init_from_buf(g_mtmd, img_data, img_len, false, hopt);
    if (!bmp_wrap.bitmap) {
        return "{\"ok\":false,\"error\":\"failed to decode screenshot image\"}";
    }

    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    mtmd_input_text inp_text;
    inp_text.text = full_prompt.c_str();
    inp_text.text_len = full_prompt.size();
    inp_text.add_special = true;
    inp_text.parse_special = true;
    const mtmd_bitmap * bitmaps[1] = { bmp_wrap.bitmap };

    int32_t tok_rc = mtmd_tokenize(g_mtmd, chunks, &inp_text, bitmaps, 1);
    if (tok_rc != 0) {
        mtmd_input_chunks_free(chunks);
        mtmd_bitmap_free(bmp_wrap.bitmap);
        return "{\"ok\":false,\"error\":\"mtmd_tokenize failed (rc=" + std::to_string(tok_rc) + ")\"}";
    }

    if (g_cancel_requested.load(std::memory_order_relaxed)) {
        mtmd_input_chunks_free(chunks);
        mtmd_bitmap_free(bmp_wrap.bitmap);
        return "{\"ok\":false,\"cancelled\":true,\"error\":\"cancelled\"}";
    }

    llama_pos n_past = 0;
    int32_t eval_rc = mtmd_helper_eval_chunks(g_mtmd, g_ctx, chunks, 0, 0, 512, true, &n_past);
    mtmd_input_chunks_free(chunks);
    mtmd_bitmap_free(bmp_wrap.bitmap);

    if (g_cancel_requested.load(std::memory_order_relaxed)) {
        return "{\"ok\":false,\"cancelled\":true,\"error\":\"cancelled\"}";
    }
    if (eval_rc != 0) {
        std::string detail = get_last_error();
        std::ostringstream err;
        err << "vision prompt eval failed (backend=" << g_active_backend << ", rc=" << eval_rc << ")";
        if (!detail.empty()) err << ": " << detail;
        return "{\"ok\":false,\"error\":\"" + json_escape(err.str()) + "\",\"backend\":\""
                + json_escape(g_active_backend) + "\",\"retryable_cpu\":"
                + ((g_active_backend == "vulkan" || g_active_backend == "opencl") ? "true" : "false") + "}";
    }

    llama_batch_ext * batch = llama_batch_ext_init(g_ctx);
    if (!batch) {
        return "{\"ok\":false,\"error\":\"failed to allocate llama_batch_ext\"}";
    }

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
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
    llama_pos n_pos = n_past;
    int32_t n_gen = 0;
    llama_pos max_pos = (llama_pos) (g_active_n_ctx - 1);

    bool cancelled = false;
    while (n_gen < limit && n_pos < max_pos) {
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            cancelled = true;
            break;
        }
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

        batch_set_tokens(batch, &next_tok, 1, n_pos++, true);
        if (llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            if (g_cancel_requested.load(std::memory_order_relaxed)) {
                cancelled = true;
            }
            break;
        }
    }

    llama_sampler_free(smpl);
    llama_batch_ext_free(batch);

    if (cancelled || g_cancel_requested.load(std::memory_order_relaxed)) {
        return "{\"ok\":false,\"cancelled\":true,\"error\":\"cancelled\"}";
    }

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
        << "\"backend\":\"" << json_escape(g_active_backend) << "\","
        << "\"requested_mode\":\"" << json_escape(g_requested_mode) << "\","
        << "\"fallback_trace\":\"" << json_escape(g_fallback_trace) << "\","
        << "\"vision\":true"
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

JNIEXPORT void JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeCancelGeneration(JNIEnv *, jclass) {
    g_cancel_requested.store(true, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeResetCancel(JNIEnv *, jclass) {
    g_cancel_requested.store(false, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeSetNativeLibDir(JNIEnv * env, jclass, jstring jDir) {
    std::string dir = jstr_to_utf8(env, jDir);
    if (!dir.empty()) {
        std::string adsp = dir + ";/system/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/dsp";
        setenv("ADSP_LIBRARY_PATH", adsp.c_str(), 1);
        LOGI("Set ADSP_LIBRARY_PATH=%s", adsp.c_str());
    }
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeGetStatus(JNIEnv * env, jclass) {
    std::unique_lock<std::mutex> lock(g_mutex, std::try_to_lock);
    if (!lock.owns_lock()) {
        return env->NewStringUTF("{\"native_loaded\":true,\"busy\":true}");
    }
    ensure_backend_locked();
    std::ostringstream oss;
    oss << "{"
        << "\"native_loaded\":true,"
        << "\"gpu_available\":" << (g_gpu_available ? "true" : "false") << ","
        << "\"gpu_name\":\"" << json_escape(g_gpu_name) << "\","
        << "\"opencl_available\":" << (g_opencl_available ? "true" : "false") << ","
        << "\"opencl_name\":\"" << json_escape(g_opencl_name) << "\","
        << "\"vulkan_available\":" << (g_vulkan_available ? "true" : "false") << ","
        << "\"vulkan_name\":\"" << json_escape(g_vulkan_name) << "\","
        << "\"hexagon_available\":" << (g_hexagon_available ? "true" : "false") << ","
        << "\"hexagon_name\":\"" << json_escape(g_hexagon_name) << "\","
        << "\"model_loaded\":" << (g_model != nullptr && g_ctx != nullptr ? "true" : "false") << ","
        << "\"model_path\":\"" << json_escape(g_model_path) << "\","
        << "\"backend\":\"" << json_escape(g_active_backend) << "\","
        << "\"requested_mode\":\"" << json_escape(g_requested_mode) << "\","
        << "\"fallback_trace\":\"" << json_escape(g_fallback_trace) << "\","
        << "\"n_ctx\":" << g_active_n_ctx << ","
        << "\"native_mem_bytes\":" << g_native_mem_bytes
        << "}";
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeLoadModel(
        JNIEnv * env, jclass,
        jstring jModelPath, jint nCtx, jstring jBackendMode, jint nThreads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    ensure_backend_locked();
    std::string path = jstr_to_utf8(env, jModelPath);
    if (path.empty()) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"empty model path\"}");
    }

    std::string mode = to_lower_ascii(jstr_to_utf8(env, jBackendMode));
    if (mode.empty()) mode = "auto";
    g_requested_mode = mode;

    std::vector<std::string> candidates;
    if (mode == "hexagon") {
        if (g_hexagon_available) candidates.push_back("hexagon");
        candidates.push_back("cpu");
    } else if (mode == "opencl") {
        if (g_opencl_available) candidates.push_back("opencl");
        candidates.push_back("cpu");
    } else if (mode == "vulkan") {
        if (g_vulkan_available) candidates.push_back("vulkan");
        candidates.push_back("cpu");
    } else if (mode == "cpu") {
        candidates.push_back("cpu");
    } else {
        // auto: staged fallback (skip Vulkan first on Adreno 830 due to Qualcomm SPIR-V pipeline bug)
        std::string vk_low = to_lower_ascii(g_vulkan_name);
        bool is_adreno_830 = (vk_low.find("adreno") != std::string::npos && vk_low.find("830") != std::string::npos);
        if (g_hexagon_available) {
            candidates.push_back("hexagon");
        }
        if (is_adreno_830) {
            if (g_opencl_available) candidates.push_back("opencl");
            candidates.push_back("cpu");
        } else {
            if (g_vulkan_available) candidates.push_back("vulkan");
            if (g_opencl_available) candidates.push_back("opencl");
            candidates.push_back("cpu");
        }
    }

    bool loaded = false;
    bool fell_back = false;
    std::string tried_errors;
    std::string trace;
    g_fallback_trace.clear();
    for (size_t i = 0; i < candidates.size(); ++i) {
        const std::string & bk = candidates[i];
        LOGI("nativeLoadModel trying backend=%s (requested=%s)", bk.c_str(), mode.c_str());
        loaded = try_load_locked(path, (int) nCtx, bk, (int) nThreads);
        if (loaded) {
            if (i > 0) {
                trace += bk;
                g_fallback_trace = trace;
                if (bk == "cpu") {
                    fell_back = true;
                }
            }
            break;
        }
        trace += bk + " → ";
        std::string err = get_last_error();
        if (!err.empty()) {
            if (!tried_errors.empty()) tried_errors += " | ";
            tried_errors += bk + ": " + err;
        }
        LOGW("Backend %s load failed for %s (%s)", bk.c_str(), path.c_str(), err.c_str());
    }

    if (!loaded) {
        std::string detail = !tried_errors.empty() ? tried_errors : get_last_error();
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
        << "\"requested_mode\":\"" << json_escape(g_requested_mode) << "\","
        << "\"fallback_trace\":\"" << json_escape(g_fallback_trace) << "\","
        << "\"gpu_available\":" << (g_gpu_available ? "true" : "false") << ","
        << "\"gpu_name\":\"" << json_escape(g_gpu_name) << "\","
        << "\"opencl_available\":" << (g_opencl_available ? "true" : "false") << ","
        << "\"vulkan_available\":" << (g_vulkan_available ? "true" : "false") << ","
        << "\"n_ctx\":" << g_active_n_ctx << ","
        << "\"vision_loaded\":" << (g_mtmd != nullptr ? "true" : "false") << ","
        << "\"vision_backend\":\"" << (g_mtmd != nullptr ? "cpu" : "none") << "\","
        << "\"native_mem_bytes\":" << g_native_mem_bytes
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
        jint maxTokens, jfloat temperature, jboolean enableThinking) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"model not loaded\"}");
    }

    std::string sys_prompt = jstr_to_utf8(env, jSystemPrompt);
    std::string usr_prompt = jstr_to_utf8(env, jUserPrompt);
    int limit = maxTokens > 0 ? (int) maxTokens : 256;
    if (limit > 2048) limit = 2048;

    std::string res;
    try {
        res = run_generate_locked(sys_prompt, usr_prompt, limit, (float) temperature, enableThinking != JNI_FALSE);
    } catch (const std::exception & e) {
        LOGE("run_generate_locked exception (backend=%s): %s", g_active_backend.c_str(), e.what());
        bool retry_cpu = (g_active_backend == "vulkan" || g_active_backend == "opencl");
        res = "{\"ok\":false,\"error\":\"" + json_escape(e.what()) + "\",\"retryable_cpu\":"
                + (retry_cpu ? "true" : "false") + "}";
    } catch (...) {
        LOGE("run_generate_locked unknown exception (backend=%s)", g_active_backend.c_str());
        bool retry_cpu = (g_active_backend == "vulkan" || g_active_backend == "opencl");
        res = std::string("{\"ok\":false,\"error\":\"unknown native exception during inference\",\"retryable_cpu\":")
                + (retry_cpu ? "true" : "false") + "}";
    }
    // Staged fallback during inference: Vulkan -> OpenCL (in auto mode) -> CPU
    if (res.find("\"retryable_cpu\":true") != std::string::npos) {
        std::string saved_path = g_model_path;
        int saved_ctx = g_active_n_ctx;
        int saved_threads = g_active_n_threads;
        std::string failed_bk = g_active_backend;

        std::vector<std::string> fallbacks;
        if (failed_bk == "vulkan" && g_requested_mode == "auto" && g_opencl_available) {
            fallbacks.push_back("opencl");
        }
        fallbacks.push_back("cpu");

        std::string fb_trace = g_fallback_trace.empty() ? failed_bk : g_fallback_trace;
        for (const std::string & next_bk : fallbacks) {
            LOGW("GPU (%s) decode failed for %s, falling back to %s",
                 failed_bk.c_str(), saved_path.c_str(), next_bk.c_str());
            fb_trace += " → " + next_bk;
            if (!try_load_locked(saved_path, saved_ctx, next_bk, saved_threads)) {
                failed_bk = next_bk;
                continue;
            }
            if (next_bk == "cpu") {
                g_active_backend = "cpu_fallback";
            }
            g_fallback_trace = fb_trace;
            try {
                res = run_generate_locked(sys_prompt, usr_prompt, limit, (float) temperature, enableThinking != JNI_FALSE);
            } catch (const std::exception & e) {
                LOGE("Fallback (%s) exception: %s", next_bk.c_str(), e.what());
                res = "{\"ok\":false,\"error\":\"" + json_escape(e.what()) + "\"}";
            } catch (...) {
                LOGE("Fallback (%s) unknown exception", next_bk.c_str());
                res = "{\"ok\":false,\"error\":\"unknown native exception on fallback\"}";
            }
            if (res.find("\"ok\":true") != std::string::npos || next_bk == "cpu") {
                break;
            }
            failed_bk = next_bk;
        }
    }
    return env->NewStringUTF(res.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeLoadMmproj(
        JNIEnv * env, jclass, jstring jMmprojPath) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"model not loaded\"}");
    }
    std::string mm_path = jstr_to_utf8(env, jMmprojPath);
    bool ok = false;
    try {
        ok = load_mmproj_locked(mm_path);
    } catch (const std::exception & e) {
        return env->NewStringUTF(("{\"ok\":false,\"error\":\"" + json_escape(e.what()) + "\"}").c_str());
    } catch (...) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"unknown exception loading mmproj\"}");
    }
    if (!ok) {
        std::string err = get_last_error();
        if (err.empty()) err = "failed to load mmproj vision projector";
        return env->NewStringUTF(("{\"ok\":false,\"error\":\"" + json_escape(err) + "\"}").c_str());
    }
    std::ostringstream oss;
    oss << "{\"ok\":true,\"vision_supported\":" << (mtmd_support_vision(g_mtmd) ? "true" : "false") << "}";
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_djjproject_a11ymcp_LocalLlmManager_nativeGenerateWithImage(
        JNIEnv * env, jclass,
        jstring jSystemPrompt, jstring jUserPrompt, jbyteArray jImageBytes,
        jint maxTokens, jfloat temperature, jboolean enableThinking) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"model not loaded\"}");
    }
    if (!g_mtmd) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"vision projector not loaded\"}");
    }
    if (!jImageBytes) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"imageBytes is null\"}");
    }
    jsize len = env->GetArrayLength(jImageBytes);
    if (len <= 0) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"imageBytes is empty\"}");
    }
    std::vector<unsigned char> img_buf((size_t) len);
    env->GetByteArrayRegion(jImageBytes, 0, len, reinterpret_cast<jbyte *>(img_buf.data()));

    std::string sys_prompt = jstr_to_utf8(env, jSystemPrompt);
    std::string usr_prompt = jstr_to_utf8(env, jUserPrompt);
    int limit = maxTokens > 0 ? (int) maxTokens : 384;
    if (limit > 2048) limit = 2048;

    std::string res;
    try {
        res = run_generate_vision_locked(
                sys_prompt, usr_prompt, img_buf.data(), img_buf.size(),
                limit, (float) temperature, enableThinking != JNI_FALSE);
    } catch (const std::exception & e) {
        LOGE("nativeGenerateWithImage exception (backend=%s): %s", g_active_backend.c_str(), e.what());
        bool retry_cpu = (g_active_backend == "vulkan" || g_active_backend == "opencl");
        res = "{\"ok\":false,\"error\":\"" + json_escape(e.what()) + "\",\"retryable_cpu\":"
                + (retry_cpu ? "true" : "false") + "}";
    } catch (...) {
        LOGE("nativeGenerateWithImage unknown exception (backend=%s)", g_active_backend.c_str());
        bool retry_cpu = (g_active_backend == "vulkan" || g_active_backend == "opencl");
        res = std::string("{\"ok\":false,\"error\":\"unknown native exception during vision inference\",\"retryable_cpu\":")
                + (retry_cpu ? "true" : "false") + "}";
    }

    if (res.find("\"retryable_cpu\":true") != std::string::npos) {
        std::string saved_path = g_model_path;
        std::string saved_mmproj = g_mmproj_path;
        int saved_ctx = g_active_n_ctx;
        int saved_threads = g_active_n_threads;
        std::string failed_bk = g_active_backend;

        std::vector<std::string> fallbacks;
        if (failed_bk == "vulkan" && g_requested_mode == "auto" && g_opencl_available) {
            fallbacks.push_back("opencl");
        }
        fallbacks.push_back("cpu");

        std::string fb_trace = failed_bk;
        for (const std::string & next_bk : fallbacks) {
            LOGW("Vision %s failed during inference; retrying with %s", failed_bk.c_str(), next_bk.c_str());
            fb_trace += " → " + next_bk;
            if (!try_load_locked(saved_path, saved_ctx, next_bk, saved_threads)) {
                failed_bk = next_bk;
                continue;
            }
            if (!load_mmproj_locked(saved_mmproj)) {
                failed_bk = next_bk;
                continue;
            }
            if (next_bk == "cpu") {
                g_active_backend = "cpu_fallback";
            }
            g_fallback_trace = fb_trace;
            try {
                res = run_generate_vision_locked(
                        sys_prompt, usr_prompt, img_buf.data(), img_buf.size(),
                        limit, (float) temperature, enableThinking != JNI_FALSE);
            } catch (const std::exception & e) {
                LOGE("Vision fallback (%s) exception: %s", next_bk.c_str(), e.what());
                res = "{\"ok\":false,\"error\":\"" + json_escape(e.what()) + "\"}";
            } catch (...) {
                LOGE("Vision fallback (%s) unknown exception", next_bk.c_str());
                res = "{\"ok\":false,\"error\":\"unknown native exception on vision fallback\"}";
            }
            if (res.find("\"ok\":true") != std::string::npos || next_bk == "cpu") {
                break;
            }
            failed_bk = next_bk;
        }
    }
    return env->NewStringUTF(res.c_str());
}

} // extern "C"
