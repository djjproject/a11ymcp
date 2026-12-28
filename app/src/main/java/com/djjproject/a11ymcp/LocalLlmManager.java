package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Manages on-device GGUF LLM models and llama.cpp JNI inference (Vulkan GPU with CPU fallback).
 * Models are lazily loaded on demand and automatically unloaded after idle timeout to save RAM.
 */
public final class LocalLlmManager {

    private static final String PREFS_NAME = "a11ymcp_ui_prefs";
    private static final String PREF_ACTIVE_MODEL = "llm_active_model";
    private static final String PREF_GPU_MODE = "llm_gpu_mode"; // "auto" | "vulkan" | "opencl" | "cpu"
    private static final String PREF_IDLE_UNLOAD_SEC = "llm_idle_unload_sec";
    private static final String PREF_CONTEXT_SIZE = "llm_context_size";
    private static final String PREF_AGENT_MAX_STEPS = "llm_agent_max_steps";
    private static final String PREF_THINKING_MODE = "llm_thinking_mode";
    private static final String PREF_GPU_IN_FLIGHT = "llm_gpu_in_flight";
    private static final String PREF_VULKAN_CRASHED = "llm_vulkan_crashed";
    private static final String PREF_OPENCL_CRASHED = "llm_opencl_crashed";

    public static final String GPU_MODE_AUTO = "auto";
    public static final String GPU_MODE_HEXAGON = "hexagon";
    public static final String GPU_MODE_VULKAN = "vulkan";
    public static final String GPU_MODE_OPENCL = "opencl";
    public static final String GPU_MODE_CPU = "cpu";

    public static final class ModelPreset {
        public final String id;
        public final String displayName;
        public final String fileName;
        public final String url;
        public final long approxBytes;
        public final String sizeLabel;
        public final String badge;
        public final String recommendedSpec;
        public final String description;
        public final String mmprojFileName;
        public final String mmprojUrl;

        public ModelPreset(String id, String displayName, String fileName, String url,
                           long approxBytes, String sizeLabel, String badge,
                           String recommendedSpec, String description) {
            this(id, displayName, fileName, url, approxBytes, sizeLabel, badge, recommendedSpec, description, "", "");
        }

        public ModelPreset(String id, String displayName, String fileName, String url,
                           long approxBytes, String sizeLabel, String badge,
                           String recommendedSpec, String description,
                           String mmprojFileName, String mmprojUrl) {
            this.id = id;
            this.displayName = displayName;
            this.fileName = fileName;
            this.url = url;
            this.approxBytes = approxBytes;
            this.sizeLabel = sizeLabel;
            this.badge = badge;
            this.recommendedSpec = recommendedSpec;
            this.description = description;
            this.mmprojFileName = mmprojFileName != null ? mmprojFileName : "";
            this.mmprojUrl = mmprojUrl != null ? mmprojUrl : "";
        }

        public boolean isVisionModel() {
            return !mmprojFileName.isEmpty() && !mmprojUrl.isEmpty();
        }

        public String getLocalizedDisplayName(Context ctx) {
            if (ctx != null && "exaone-3.5-2.4b".equals(id)) {
                return AppLanguage.wrap(ctx).getString(R.string.llm_preset_exaone_2_4b_title);
            }
            return displayName;
        }

        public String getLocalizedBadge(Context ctx) {
            if (ctx == null) return badge;
            Context lctx = AppLanguage.wrap(ctx);
            switch (id) {
                case "hammer2.1-1.5b": return lctx.getString(R.string.llm_preset_hammer_1_5b_badge);
                case "mcp-dispatch-qwen3-1.7b": return lctx.getString(R.string.llm_preset_mcp_dispatch_badge);
                case "qwen3-1.7b": return lctx.getString(R.string.llm_preset_qwen3_1_7b_badge);
                case "qwen2.5-1.5b": return lctx.getString(R.string.llm_preset_qwen2_5_1_5b_badge);
                case "exaone-3.5-2.4b": return lctx.getString(R.string.llm_preset_exaone_2_4b_badge);
                case "hammer2.1-3b": return lctx.getString(R.string.llm_preset_hammer_3b_badge);
                case "qwen3-4b": return lctx.getString(R.string.llm_preset_qwen3_4b_badge);
                case "gemma-4-e2b": return lctx.getString(R.string.llm_preset_gemma4_e2b_badge);
                case "gemma-4-e4b": return lctx.getString(R.string.llm_preset_gemma4_e4b_badge);
                case "sico-gui-2b": return lctx.getString(R.string.llm_preset_sico_2b_badge);
                case "sico-gui-4b": return lctx.getString(R.string.llm_preset_sico_4b_badge);
                default: return badge;
            }
        }

        public String getLocalizedRecommendedSpec(Context ctx) {
            if (ctx == null) return recommendedSpec;
            Context lctx = AppLanguage.wrap(ctx);
            switch (id) {
                case "hammer2.1-1.5b": return lctx.getString(R.string.llm_preset_hammer_1_5b_spec);
                case "mcp-dispatch-qwen3-1.7b": return lctx.getString(R.string.llm_preset_mcp_dispatch_spec);
                case "qwen3-1.7b": return lctx.getString(R.string.llm_preset_qwen3_1_7b_spec);
                case "qwen2.5-1.5b": return lctx.getString(R.string.llm_preset_qwen2_5_1_5b_spec);
                case "exaone-3.5-2.4b": return lctx.getString(R.string.llm_preset_exaone_2_4b_spec);
                case "hammer2.1-3b": return lctx.getString(R.string.llm_preset_hammer_3b_spec);
                case "qwen3-4b": return lctx.getString(R.string.llm_preset_qwen3_4b_spec);
                case "gemma-4-e2b": return lctx.getString(R.string.llm_preset_gemma4_e2b_spec);
                case "gemma-4-e4b": return lctx.getString(R.string.llm_preset_gemma4_e4b_spec);
                case "sico-gui-2b": return lctx.getString(R.string.llm_preset_sico_2b_spec);
                case "sico-gui-4b": return lctx.getString(R.string.llm_preset_sico_4b_spec);
                default: return recommendedSpec;
            }
        }

        public String getLocalizedDescription(Context ctx) {
            if (ctx == null) return description;
            Context lctx = AppLanguage.wrap(ctx);
            switch (id) {
                case "hammer2.1-1.5b": return lctx.getString(R.string.llm_preset_hammer_1_5b_desc);
                case "mcp-dispatch-qwen3-1.7b": return lctx.getString(R.string.llm_preset_mcp_dispatch_desc);
                case "qwen3-1.7b": return lctx.getString(R.string.llm_preset_qwen3_1_7b_desc);
                case "qwen2.5-1.5b": return lctx.getString(R.string.llm_preset_qwen2_5_1_5b_desc);
                case "exaone-3.5-2.4b": return lctx.getString(R.string.llm_preset_exaone_2_4b_desc);
                case "hammer2.1-3b": return lctx.getString(R.string.llm_preset_hammer_3b_desc);
                case "qwen3-4b": return lctx.getString(R.string.llm_preset_qwen3_4b_desc);
                case "gemma-4-e2b": return lctx.getString(R.string.llm_preset_gemma4_e2b_desc);
                case "gemma-4-e4b": return lctx.getString(R.string.llm_preset_gemma4_e4b_desc);
                case "sico-gui-2b": return lctx.getString(R.string.llm_preset_sico_2b_desc);
                case "sico-gui-4b": return lctx.getString(R.string.llm_preset_sico_4b_desc);
                default: return description;
            }
        }
    }

    public static final List<ModelPreset> PRESETS = Collections.unmodifiableList(Arrays.asList(
            new ModelPreset(
                    "hammer2.1-1.5b",
                    "Hammer 2.1 1.5B (Q4_K_M)",
                    "Hammer2.1-1.5b.Q4_K_M.gguf",
                    "https://huggingface.co/mradermacher/Hammer2.1-1.5b-GGUF/resolve/main/Hammer2.1-1.5b.Q4_K_M.gguf",
                    985701504L,
                    "0.92 GB",
                    "MCP·툴 호출 경량",
                    "권장 폰: RAM 6GB+ · 여유 저장공간 1.5GB+",
                    "Function Calling 전용 모델 · MCP 툴 선택, JSON 인자 추출, 불가능한 요청 거절에 최적화"
            ),
            new ModelPreset(
                    "mcp-dispatch-qwen3-1.7b",
                    "mcp-dispatch Qwen3 1.7B (Q4_K_M)",
                    "mcp-dispatch-qwen3-1.7b.Q4_K_M.gguf",
                    "https://huggingface.co/vivekparikh-ideas/mcp-dispatch-qwen3-1.7b-GGUF/resolve/main/mcp-dispatch-qwen3-1.7b.Q4_K_M.gguf",
                    1107405600L,
                    "1.03 GB",
                    "MCP 전용 라우터",
                    "권장 폰: RAM 6GB+ · 여유 저장공간 1.5GB+",
                    "MCP tools/call JSON-RPC 생성 특화 · 후보 툴 3~5개 중 정확한 호출·누락 인자 확인용 (영문 스키마 최적)"
            ),
            new ModelPreset(
                    "qwen3-1.7b",
                    "Qwen 3 1.7B (Q4_K_M)",
                    "Qwen3-1.7B-Q4_K_M.gguf",
                    "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf",
                    1107409472L,
                    "1.03 GB",
                    "한국어·툴 균형 경량",
                    "권장 폰: RAM 8GB+ · 여유 저장공간 1.5GB+",
                    "최신 Qwen3 경량 모델 · 한국어 루틴 지시 이해, 요약, JSON/툴 호출을 고르게 처리하는 만능 경량 추천"
            ),
            new ModelPreset(
                    "qwen2.5-1.5b",
                    "Qwen 2.5 1.5B Instruct (Q4_K_M)",
                    "qwen2.5-1.5b-instruct-q4_k_m.gguf",
                    "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
                    1117782016L,
                    "1.04 GB",
                    "초경량 안정형",
                    "권장 폰: RAM 6GB+ · 여유 저장공간 1.5GB+",
                    "가볍고 빠른 응답 · 단순 알림 분류, 키워드 추출, 예외 팝업 yes/no 판단 등 저사양 루틴용"
            ),
            new ModelPreset(
                    "exaone-3.5-2.4b",
                    "EXAONE 3.5 2.4B 한국어 (Q4_K_M)",
                    "EXAONE-3.5-2.4B-Instruct-Q4_K_M.gguf",
                    "https://huggingface.co/LGAI-EXAONE/EXAONE-3.5-2.4B-Instruct-GGUF/resolve/main/EXAONE-3.5-2.4B-Instruct-Q4_K_M.gguf",
                    1645215744L,
                    "1.53 GB",
                    "한국어 특화",
                    "권장 폰: RAM 8GB+ · 여유 저장공간 2.5GB+",
                    "LG AI Research 한국어 특화 · 한국어 문자·알림·화면 OCR 텍스트 요약 및 자연스러운 문장 생성에 최적"
            ),
            new ModelPreset(
                    "hammer2.1-3b",
                    "Hammer 2.1 3B (Q4_K_M)",
                    "Hammer2.1-3b.Q4_K_M.gguf",
                    "https://huggingface.co/mradermacher/Hammer2.1-3b-GGUF/resolve/main/Hammer2.1-3b.Q4_K_M.gguf",
                    1929442272L,
                    "1.80 GB",
                    "MCP·툴 호출 고정확",
                    "권장 폰: RAM 8GB+ · 여유 저장공간 2.5GB+",
                    "중급 Function Calling 전용 · 파라미터가 많거나 조건이 복잡한 MCP 툴 호출 정확도 강화용"
            ),
            new ModelPreset(
                    "qwen3-4b",
                    "Qwen 3 4B (Q4_K_M)",
                    "Qwen3-4B-Q4_K_M.gguf",
                    "https://huggingface.co/unsloth/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
                    2497281312L,
                    "2.33 GB",
                    "고성능 한국어·에이전트",
                    "권장 폰: RAM 12GB+ · 여유 저장공간 3.5GB+",
                    "복합 한국어 지시 해석, 다단계 루틴 판단, 구조화 JSON 출력까지 가장 균형 잡힌 중형 추천 모델"
            ),
            new ModelPreset(
                    "gemma-4-e2b",
                    "Gemma 4 E2B IT (Q4_K_M)",
                    "gemma-4-E2B-it-Q4_K_M.gguf",
                    "https://huggingface.co/unsloth/gemma-4-E2B-it-GGUF/resolve/main/gemma-4-E2B-it-Q4_K_M.gguf",
                    3106930688L,
                    "2.89 GB",
                    "고성능 범용",
                    "권장 폰: RAM 12GB+ · 여유 저장공간 4GB+",
                    "Google 최신 범용 모델 · 긴 문맥 요약·일반 대화 품질 우수 (복잡한 툴 호출은 Qwen3/Hammer 추천)"
            ),
            new ModelPreset(
                    "gemma-4-e4b",
                    "Gemma 4 E4B IT (Q4_K_M)",
                    "gemma-4-E4B-it-Q4_K_M.gguf",
                    "https://huggingface.co/unsloth/gemma-4-E4B-it-GGUF/resolve/main/gemma-4-E4B-it-Q4_K_M.gguf",
                    4977590272L,
                    "4.64 GB",
                    "최고 품질 대형",
                    "권장 폰: RAM 16GB+ · 여유 저장공간 6GB+",
                    "플래그십 폰 전용 대형 모델 · 정밀한 문서 요약, 복잡한 추론, 긴 화면/로그 분석에 최적화"
            ),
            new ModelPreset(
                    "sico-gui-2b",
                    "Sico-GUI 2B Vision (Q4_K_M + mmproj)",
                    "Sico-GUI-2B-Q4_K_M.gguf",
                    "https://huggingface.co/Xylolabs/Sico-GUI-2B-GGUF/resolve/main/Sico-GUI-2B-Q4_K_M.gguf",
                    1596297216L,
                    "1.59 GB (Vision)",
                    "화면 인식 GUI 경량",
                    "권장 폰: RAM 8GB+ · 여유 저장공간 2.5GB+",
                    "Microsoft Android 비전 GUI 에이전트 · 스크린샷을 직접 보고 좌표 탭·입력·질문 응답 (본체+mmproj 자동 다운로드)",
                    "mmproj-Sico-GUI-2B-Q8_0.gguf",
                    "https://huggingface.co/Xylolabs/Sico-GUI-2B-GGUF/resolve/main/mmproj-Q8_0.gguf"
            ),
            new ModelPreset(
                    "sico-gui-4b",
                    "Sico-GUI 4B Vision (Q4_K_M + mmproj)",
                    "Sico-GUI-4B-Q4_K_M.gguf",
                    "https://huggingface.co/bartowski/Sico-GUI-4B-GGUF/resolve/main/Sico-GUI-4B-Q4_K_M.gguf",
                    3409006816L,
                    "3.41 GB (Vision)",
                    "화면 인식 GUI 고정확",
                    "권장 폰: RAM 12GB+ · 여유 저장공간 4.5GB+",
                    "Microsoft Android 비전 GUI 에이전트 4B (AndroidWorld 54.3%) · 웹뷰/앱 화면을 직접 보고 정밀 조작 (본체+mmproj 자동 다운로드)",
                    "mmproj-Sico-GUI-4B-f16.gguf",
                    "https://huggingface.co/bartowski/Sico-GUI-4B-GGUF/resolve/main/mmproj-Sico-GUI-4B-f16.gguf"
            )
    ));

    public interface DownloadListener {
        void onProgress(String fileName, long downloadedBytes, long totalBytes, int percent);
        void onComplete(String fileName, File file);
        void onError(String fileName, String errorMessage);
    }

    private static volatile boolean nativeLoaded = false;
    private static volatile String nativeLoadError = "";
    private static volatile boolean nativeChecked = false;

    private static final Object INFER_LOCK = new Object();
    private static String loadedModelPath = "";
    private static int loadedCtxSize = 0;
    private static String loadedGpuMode = "";
    private static volatile String lastBackend = "";
    private static volatile String lastFallbackTrace = "";
    private static volatile String runtimeState = "unloaded"; // "unloaded" | "loading" | "generating" | "loaded"
    private static volatile boolean modelCurrentlyLoaded = false;
    private static volatile long loadedModelBytes = 0L;
    private static volatile long unloadAtEpochMs = 0L;
    private static volatile long rssBeforeLoadMb = 0L;
    private static volatile long pssBeforeLoadMb = 0L;
    private static volatile long modelActualRamMb = 0L;
    private static volatile long nativeModelMemMb = 0L;
    private static volatile boolean gpuAvailCached = false;
    private static volatile String gpuNameCached = "";
    private static volatile boolean hexagonAvailCached = false;
    private static volatile String hexagonNameCached = "";
    private static volatile boolean openclAvailCached = false;
    private static volatile String openclNameCached = "";
    private static volatile boolean vulkanAvailCached = false;
    private static volatile String vulkanNameCached = "";

    private static final ScheduledExecutorService UNLOAD_SCHEDULER =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "local-llm-unload");
                t.setDaemon(true);
                return t;
            });
    private static ScheduledFuture<?> pendingUnload = null;

    private static final Object DOWNLOAD_LOCK = new Object();
    private static final AtomicBoolean downloading = new AtomicBoolean(false);
    private static final AtomicBoolean downloadCancelRequested = new AtomicBoolean(false);
    private static volatile String activeDownloadFile = "";
    private static volatile int activeDownloadPercent = 0;
    private static volatile HttpURLConnection activeDownloadConn = null;
    private static volatile Thread activeDownloadThread = null;

    private LocalLlmManager() {
    }

    private static final AtomicBoolean generationCancelRequested = new AtomicBoolean(false);

    private static native String nativeGetStatus();
    private static native String nativeLoadModel(String modelPath, int nCtx, String backendMode, int nThreads);
    private static native void nativeUnload();
    private static native String nativeGenerate(String systemPrompt, String userPrompt, int maxTokens, float temperature, boolean enableThinking);
    private static native String nativeLoadMmproj(String mmprojPath);
    private static native String nativeGenerateWithImage(String systemPrompt, String userPrompt, byte[] imageBytes, int maxTokens, float temperature, boolean enableThinking);
    private static native void nativeCancelGeneration();
    private static native void nativeResetCancel();
    private static native void nativeSetNativeLibDir(String dir);

    public static void cancelGeneration() {
        generationCancelRequested.set(true);
        if (nativeLoaded) {
            try {
                nativeCancelGeneration();
            } catch (Throwable ignored) {
            }
        }
    }

    public static void clearCancelFlag() {
        generationCancelRequested.set(false);
        if (nativeLoaded) {
            try {
                nativeResetCancel();
            } catch (Throwable ignored) {
            }
        }
    }

    private static volatile boolean adspPathSet = false;

    public static void ensureAdspLibraryPath(Context ctx) {
        if (adspPathSet || !nativeLoaded || ctx == null) return;
        try {
            if (ctx.getApplicationInfo() != null && ctx.getApplicationInfo().nativeLibraryDir != null) {
                nativeSetNativeLibDir(ctx.getApplicationInfo().nativeLibraryDir);
                adspPathSet = true;
            }
        } catch (Throwable ignored) {}
    }

    public static synchronized boolean ensureNativeLoaded() {
        if (nativeChecked) {
            return nativeLoaded;
        }
        nativeChecked = true;
        try {
            System.loadLibrary("llama_jni");
            nativeLoaded = true;
            nativeLoadError = "";
        } catch (Throwable t) {
            nativeLoaded = false;
            nativeLoadError = t.getMessage() != null ? t.getMessage() : t.toString();
        }
        return nativeLoaded;
    }

    public static File getModelsDir(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "llm_models");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String getActiveModelName(Context ctx) {
        String name = prefs(ctx).getString(PREF_ACTIVE_MODEL, "");
        if (name != null && !name.trim().isEmpty()) {
            File f = resolveModelFile(ctx, name);
            if (f != null && f.isFile() && f.length() > 1024 * 1024) {
                return name;
            }
        }
        List<File> installed = listInstalledModels(ctx);
        if (!installed.isEmpty()) {
            String first = installed.get(0).getName();
            setActiveModelName(ctx, first);
            return first;
        }
        return "";
    }

    public static void setActiveModelName(Context ctx, String fileNameOrPath) {
        prefs(ctx).edit().putString(PREF_ACTIVE_MODEL, fileNameOrPath != null ? fileNameOrPath.trim() : "").apply();
    }

    public static String getGpuMode(Context ctx) {
        String m = prefs(ctx).getString(PREF_GPU_MODE, GPU_MODE_AUTO);
        if (GPU_MODE_HEXAGON.equals(m) || GPU_MODE_OPENCL.equals(m) || GPU_MODE_VULKAN.equals(m) || GPU_MODE_CPU.equals(m)) {
            return m;
        }
        return GPU_MODE_AUTO;
    }

    public static void setGpuMode(Context ctx, String mode) {
        String norm = GPU_MODE_AUTO;
        if (GPU_MODE_HEXAGON.equals(mode) || GPU_MODE_OPENCL.equals(mode) || GPU_MODE_VULKAN.equals(mode) || GPU_MODE_CPU.equals(mode)) {
            norm = mode;
        }
        prefs(ctx).edit()
                .putString(PREF_GPU_MODE, norm)
                .putString(PREF_GPU_IN_FLIGHT, "")
                .putBoolean(PREF_VULKAN_CRASHED, false)
                .putBoolean(PREF_OPENCL_CRASHED, false)
                .apply();
    }

    public static int getIdleUnloadSec(Context ctx) {
        int sec = prefs(ctx).getInt(PREF_IDLE_UNLOAD_SEC, 60);
        if (sec != 0 && sec != 30 && sec != 60 && sec != 180) {
            return 60;
        }
        return sec;
    }

    public static void setIdleUnloadSec(Context ctx, int sec) {
        prefs(ctx).edit().putInt(PREF_IDLE_UNLOAD_SEC, Math.max(0, sec)).apply();
    }

    public static int getContextSize(Context ctx) {
        int n = prefs(ctx).getInt(PREF_CONTEXT_SIZE, 2048);
        return n >= 4096 ? 4096 : 2048;
    }

    public static void setContextSize(Context ctx, int nCtx) {
        prefs(ctx).edit().putInt(PREF_CONTEXT_SIZE, nCtx >= 4096 ? 4096 : 2048).apply();
    }

    public static int getAgentMaxSteps(Context ctx) {
        int n = prefs(ctx).getInt(PREF_AGENT_MAX_STEPS, 6);
        return Math.max(1, Math.min(30, n));
    }

    public static void setAgentMaxSteps(Context ctx, int steps) {
        prefs(ctx).edit().putInt(PREF_AGENT_MAX_STEPS, Math.max(1, Math.min(30, steps))).apply();
    }

    public static boolean isThinkingModeEnabled(Context ctx) {
        return prefs(ctx).getBoolean(PREF_THINKING_MODE, false);
    }

    public static void setThinkingModeEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(PREF_THINKING_MODE, enabled).apply();
    }

    public static File resolveModelFile(Context ctx, String nameOrPath) {
        if (nameOrPath == null || nameOrPath.trim().isEmpty()) return null;
        String trimmed = nameOrPath.trim();
        File direct = new File(trimmed);
        if (direct.isAbsolute() && direct.isFile()) {
            return direct;
        }
        File inDir = new File(getModelsDir(ctx), trimmed);
        if (inDir.isFile()) {
            return inDir;
        }
        return null;
    }

    public static void cleanupStalePartFiles(Context ctx) {
        if (downloading.get()) return;
        File dir = getModelsDir(ctx);
        File[] parts = dir.listFiles((d, name) -> name != null && name.toLowerCase(Locale.US).endsWith(".part"));
        if (parts != null) {
            for (File p : parts) {
                try {
                    p.delete();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static List<File> listInstalledModels(Context ctx) {
        cleanupStalePartFiles(ctx);
        File dir = getModelsDir(ctx);
        File[] files = dir.listFiles((d, name) -> name != null
                && name.toLowerCase(Locale.US).endsWith(".gguf")
                && !name.toLowerCase(Locale.US).startsWith("mmproj-"));
        List<File> out = new ArrayList<>();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.length() > 1024 * 1024) {
                    out.add(f);
                }
            }
            out.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        }
        return out;
    }

    public static ModelPreset findPresetByFileName(String fileName) {
        if (fileName == null || fileName.isEmpty()) return null;
        for (ModelPreset p : PRESETS) {
            if (p.fileName.equalsIgnoreCase(fileName)) {
                return p;
            }
        }
        return null;
    }

    public static File findMmprojForModel(Context ctx, String modelFileName) {
        if (ctx == null || modelFileName == null || modelFileName.trim().isEmpty()) return null;
        File dir = getModelsDir(ctx);
        ModelPreset preset = findPresetByFileName(modelFileName.trim());
        if (preset != null && preset.isVisionModel()) {
            File mm = new File(dir, preset.mmprojFileName);
            if (mm.isFile() && mm.length() > 1024 * 1024) {
                return mm;
            }
        }
        String base = modelFileName.trim();
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) base = base.substring(slash + 1);
        if (base.toLowerCase(Locale.US).endsWith(".gguf")) {
            String stem = base.substring(0, base.length() - 5);
            File sibling = new File(dir, "mmproj-" + stem + ".gguf");
            if (sibling.isFile() && sibling.length() > 1024 * 1024) {
                return sibling;
            }
        }
        return null;
    }

    public static boolean isActiveModelVisionCapable(Context ctx) {
        String active = getActiveModelName(ctx);
        return findMmprojForModel(ctx, active) != null;
    }

    public static boolean isPresetInstalled(Context ctx, ModelPreset preset) {
        File f = new File(getModelsDir(ctx), preset.fileName);
        if (!(f.isFile() && f.length() > 1024 * 1024)) return false;
        if (preset.isVisionModel()) {
            File mm = new File(getModelsDir(ctx), preset.mmprojFileName);
            return mm.isFile() && mm.length() > 1024 * 1024;
        }
        return true;
    }

    public static boolean deleteModel(Context ctx, String fileName) {
        File f = resolveModelFile(ctx, fileName);
        if (f == null || !f.exists()) return false;
        synchronized (INFER_LOCK) {
            if (f.getAbsolutePath().equals(loadedModelPath)) {
                unloadNow();
            }
        }
        boolean deleted = f.delete();
        File mm = findMmprojForModel(ctx, fileName);
        if (mm != null && mm.exists()) {
            try { mm.delete(); } catch (Throwable ignored) {}
        }
        if (deleted && fileName.equals(prefs(ctx).getString(PREF_ACTIVE_MODEL, ""))) {
            prefs(ctx).edit().remove(PREF_ACTIVE_MODEL).apply();
        }
        return deleted;
    }

    public static boolean isDownloading() {
        return downloading.get();
    }

    public static String getActiveDownloadFile() {
        return activeDownloadFile;
    }

    public static int getActiveDownloadPercent() {
        return activeDownloadPercent;
    }

    public static void cancelDownload() {
        downloadCancelRequested.set(true);
        final HttpURLConnection conn;
        final Thread th;
        synchronized (DOWNLOAD_LOCK) {
            conn = activeDownloadConn;
            th = activeDownloadThread;
        }
        if (th != null) {
            try {
                th.interrupt();
            } catch (Throwable ignored) {
            }
        }
        if (conn != null) {
            new Thread(() -> {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }, "local-llm-dl-cancel").start();
        }
    }

    public static void downloadModelAsync(Context ctx, String urlStr, String fileName, DownloadListener listener) {
        if (!downloading.compareAndSet(false, true)) {
            if (listener != null) {
                listener.onError(fileName, AppLanguage.wrap(ctx).getString(R.string.llm_error_model_download_running));
            }
            return;
        }
        downloadCancelRequested.set(false);
        String safeName = sanitizeFileName(fileName);
        activeDownloadFile = safeName;
        activeDownloadPercent = 0;

        Context appCtx = AppLanguage.wrap(ctx.getApplicationContext());
        Thread t = new Thread(() -> {
            synchronized (DOWNLOAD_LOCK) {
                activeDownloadThread = Thread.currentThread();
            }
            File target = new File(getModelsDir(appCtx), safeName);
            File part = new File(getModelsDir(appCtx), safeName + ".part");
            if (part.exists()) {
                part.delete();
            }
            HttpURLConnection conn = null;
            File completedFile = null;
            String errorMsg = null;
            try {
                URL currentUrl = new URL(urlStr);
                int redirects = 0;
                while (redirects < 6) {
                    if (downloadCancelRequested.get()) {
                        throw new InterruptedException("cancelled");
                    }
                    conn = (HttpURLConnection) currentUrl.openConnection();
                    synchronized (DOWNLOAD_LOCK) {
                        activeDownloadConn = conn;
                    }
                    if (downloadCancelRequested.get()) {
                        throw new InterruptedException("cancelled");
                    }
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(15000);
                    conn.setRequestProperty("User-Agent", "A11yMCP-LocalLLM/1.0");
                    int code = conn.getResponseCode();
                    if (downloadCancelRequested.get()) {
                        throw new InterruptedException("cancelled");
                    }
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        String loc = conn.getHeaderField("Location");
                        conn.disconnect();
                        synchronized (DOWNLOAD_LOCK) {
                            if (activeDownloadConn == conn) activeDownloadConn = null;
                        }
                        if (loc == null || loc.isEmpty()) {
                            throw new RuntimeException("Redirect without Location header");
                        }
                        currentUrl = new URL(currentUrl, loc);
                        redirects++;
                        continue;
                    }
                    if (code < 200 || code >= 300) {
                        throw new RuntimeException("HTTP " + code);
                    }
                    break;
                }
                if (conn == null) {
                    throw new RuntimeException("Connection failed");
                }

                long totalBytes = conn.getContentLengthLong();
                long downloaded = 0L;
                long lastEmitMs = 0L;
                byte[] buf = new byte[64 * 1024];
                try (InputStream is = new BufferedInputStream(conn.getInputStream(), 64 * 1024);
                     FileOutputStream fos = new FileOutputStream(part)) {
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        if (downloadCancelRequested.get()) {
                            throw new InterruptedException("cancelled");
                        }
                        fos.write(buf, 0, n);
                        downloaded += n;
                        long now = System.currentTimeMillis();
                        if (now - lastEmitMs >= 250L) {
                            lastEmitMs = now;
                            int pct = totalBytes > 0 ? (int) Math.min(100L, (downloaded * 100L) / totalBytes) : -1;
                            activeDownloadPercent = Math.max(0, pct);
                            if (listener != null && !downloadCancelRequested.get()) {
                                listener.onProgress(safeName, downloaded, totalBytes, pct);
                            }
                        }
                    }
                    if (downloadCancelRequested.get()) {
                        throw new InterruptedException("cancelled");
                    }
                    fos.flush();
                }

                if (target.exists()) {
                    target.delete();
                }
                if (!part.renameTo(target)) {
                    throw new RuntimeException("Failed to finalize model file");
                }
                ModelPreset matchedPreset = findPresetByFileName(safeName);
                if (matchedPreset != null && matchedPreset.isVisionModel()) {
                    File mmTarget = new File(getModelsDir(appCtx), matchedPreset.mmprojFileName);
                    if (!(mmTarget.isFile() && mmTarget.length() > 1024 * 1024)) {
                        File mmPart = new File(getModelsDir(appCtx), matchedPreset.mmprojFileName + ".part");
                        if (mmPart.exists()) mmPart.delete();
                        activeDownloadFile = matchedPreset.mmprojFileName;
                        activeDownloadPercent = 0;
                        HttpURLConnection mmConn = null;
                        try {
                            URL mmUrl = new URL(matchedPreset.mmprojUrl);
                            int mmRedir = 0;
                            while (mmRedir < 6) {
                                if (downloadCancelRequested.get()) throw new InterruptedException("cancelled");
                                mmConn = (HttpURLConnection) mmUrl.openConnection();
                                synchronized (DOWNLOAD_LOCK) { activeDownloadConn = mmConn; }
                                mmConn.setInstanceFollowRedirects(false);
                                mmConn.setConnectTimeout(15000);
                                mmConn.setReadTimeout(15000);
                                mmConn.setRequestProperty("User-Agent", "A11yMCP-LocalLLM/1.0");
                                int mc = mmConn.getResponseCode();
                                if (mc == 301 || mc == 302 || mc == 303 || mc == 307 || mc == 308) {
                                    String loc = mmConn.getHeaderField("Location");
                                    mmConn.disconnect();
                                    if (loc == null || loc.isEmpty()) throw new RuntimeException("mmproj redirect missing Location");
                                    mmUrl = new URL(mmUrl, loc);
                                    mmRedir++;
                                    continue;
                                }
                                if (mc < 200 || mc >= 300) throw new RuntimeException("mmproj HTTP " + mc);
                                break;
                            }
                            long mmTotal = mmConn.getContentLengthLong();
                            long mmDown = 0L;
                            long mmEmit = 0L;
                            try (InputStream mis = new BufferedInputStream(mmConn.getInputStream(), 64 * 1024);
                                 FileOutputStream mfos = new FileOutputStream(mmPart)) {
                                int mn;
                                while ((mn = mis.read(buf)) != -1) {
                                    if (downloadCancelRequested.get()) throw new InterruptedException("cancelled");
                                    mfos.write(buf, 0, mn);
                                    mmDown += mn;
                                    long now = System.currentTimeMillis();
                                    if (now - mmEmit >= 250L) {
                                        mmEmit = now;
                                        int mpct = mmTotal > 0 ? (int) Math.min(100L, (mmDown * 100L) / mmTotal) : -1;
                                        activeDownloadPercent = Math.max(0, mpct);
                                        if (listener != null && !downloadCancelRequested.get()) {
                                            listener.onProgress(matchedPreset.mmprojFileName, mmDown, mmTotal, mpct);
                                        }
                                    }
                                }
                                mfos.flush();
                            }
                            if (mmTarget.exists()) mmTarget.delete();
                            if (!mmPart.renameTo(mmTarget)) {
                                throw new RuntimeException("Failed to finalize mmproj file");
                            }
                        } finally {
                            if (mmConn != null) {
                                try { mmConn.disconnect(); } catch (Throwable ignored) {}
                            }
                            if (mmPart.exists()) {
                                try { mmPart.delete(); } catch (Throwable ignored) {}
                            }
                        }
                    }
                }
                if (getActiveModelName(appCtx).isEmpty()) {
                    setActiveModelName(appCtx, target.getName());
                }
                activeDownloadPercent = 100;
                completedFile = target;
            } catch (InterruptedException ie) {
                if (part.exists()) part.delete();
                errorMsg = appCtx.getString(R.string.llm_error_download_cancelled);
            } catch (Throwable err) {
                if (part.exists()) part.delete();
                if (downloadCancelRequested.get()) {
                    errorMsg = appCtx.getString(R.string.llm_error_download_cancelled);
                } else {
                    errorMsg = err.getMessage() != null ? err.getMessage() : err.toString();
                }
            } finally {
                synchronized (DOWNLOAD_LOCK) {
                    activeDownloadConn = null;
                    activeDownloadThread = null;
                }
                if (conn != null) {
                    try {
                        conn.disconnect();
                    } catch (Throwable ignored) {
                    }
                }
                activeDownloadFile = "";
                activeDownloadPercent = 0;
                downloading.set(false);
            }
            if (listener != null) {
                if (completedFile != null) {
                    listener.onComplete(safeName, completedFile);
                } else {
                    listener.onError(safeName, errorMsg != null ? errorMsg : appCtx.getString(R.string.llm_error_download_failed));
                }
            }
        }, "local-llm-download");
        t.start();
    }

    public static void importModelFromUriAsync(Context ctx, Uri uri, DownloadListener listener) {
        if (!downloading.compareAndSet(false, true)) {
            if (listener != null) {
                listener.onError("", AppLanguage.wrap(ctx).getString(R.string.llm_error_model_operation_running));
            }
            return;
        }
        downloadCancelRequested.set(false);
        Context appCtx = AppLanguage.wrap(ctx.getApplicationContext());
        Thread t = new Thread(() -> {
            synchronized (DOWNLOAD_LOCK) {
                activeDownloadThread = Thread.currentThread();
            }
            String displayName = queryUriFileName(appCtx, uri);
            if (displayName == null || displayName.trim().isEmpty()) {
                displayName = "custom_" + System.currentTimeMillis() + ".gguf";
            }
            if (!displayName.toLowerCase(Locale.US).endsWith(".gguf")) {
                displayName = displayName + ".gguf";
            }
            String safeName = sanitizeFileName(displayName);
            activeDownloadFile = safeName;
            activeDownloadPercent = 0;
            File target = new File(getModelsDir(appCtx), safeName);
            File part = new File(getModelsDir(appCtx), safeName + ".part");
            File completedFile = null;
            String errorMsg = null;
            try (InputStream is = appCtx.getContentResolver().openInputStream(uri)) {
                if (is == null) {
                    throw new RuntimeException(appCtx.getString(R.string.llm_error_file_open));
                }
                long total = queryUriFileSize(appCtx, uri);
                long copied = 0L;
                long lastEmit = 0L;
                byte[] buf = new byte[64 * 1024];
                try (FileOutputStream fos = new FileOutputStream(part)) {
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        if (downloadCancelRequested.get()) {
                            throw new InterruptedException("cancelled");
                        }
                        fos.write(buf, 0, n);
                        copied += n;
                        long now = System.currentTimeMillis();
                        if (now - lastEmit >= 250L) {
                            lastEmit = now;
                            int pct = total > 0 ? (int) Math.min(100L, (copied * 100L) / total) : -1;
                            activeDownloadPercent = Math.max(0, pct);
                            if (listener != null && !downloadCancelRequested.get()) {
                                listener.onProgress(safeName, copied, total, pct);
                            }
                        }
                    }
                    if (downloadCancelRequested.get()) {
                        throw new InterruptedException("cancelled");
                    }
                    fos.flush();
                }
                if (target.exists()) target.delete();
                if (!part.renameTo(target)) {
                    throw new RuntimeException(appCtx.getString(R.string.llm_error_file_save));
                }
                setActiveModelName(appCtx, target.getName());
                completedFile = target;
            } catch (InterruptedException ie) {
                if (part.exists()) part.delete();
                errorMsg = appCtx.getString(R.string.llm_error_import_cancelled);
            } catch (Throwable err) {
                if (part.exists()) part.delete();
                if (downloadCancelRequested.get()) {
                    errorMsg = appCtx.getString(R.string.llm_error_import_cancelled);
                } else {
                    errorMsg = err.getMessage() != null ? err.getMessage() : err.toString();
                }
            } finally {
                synchronized (DOWNLOAD_LOCK) {
                    activeDownloadThread = null;
                }
                activeDownloadFile = "";
                activeDownloadPercent = 0;
                downloading.set(false);
            }
            if (listener != null) {
                if (completedFile != null) {
                    listener.onComplete(safeName, completedFile);
                } else {
                    listener.onError(safeName, errorMsg != null ? errorMsg : appCtx.getString(R.string.llm_error_import_failed));
                }
            }
        }, "local-llm-import");
        t.start();
    }

    public static boolean isInferenceBusy() {
        String st = runtimeState;
        return "loading".equals(st) || "generating".equals(st);
    }

    public static void unloadAsync(Runnable onDone) {
        Thread t = new Thread(() -> {
            try {
                unloadNow();
            } catch (Throwable ignored) {
            } finally {
                if (onDone != null) {
                    try {
                        onDone.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "local-llm-unload");
        t.setDaemon(true);
        t.start();
    }

    public static void deleteModelAsync(Context ctx, String fileName, Runnable onDone) {
        final Context appCtx = AppLanguage.wrap(ctx.getApplicationContext());
        Thread t = new Thread(() -> {
            try {
                deleteModel(appCtx, fileName);
            } catch (Throwable ignored) {
            } finally {
                if (onDone != null) {
                    try {
                        onDone.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "local-llm-delete");
        t.setDaemon(true);
        t.start();
    }

    public static void unloadNow() {
        synchronized (INFER_LOCK) {
            cancelScheduledUnloadLocked();
            if (nativeLoaded) {
                try {
                    nativeUnload();
                } catch (Throwable ignored) {
                }
            }
            loadedModelPath = "";
            loadedCtxSize = 0;
            loadedGpuMode = "";
            modelCurrentlyLoaded = false;
            loadedModelBytes = 0L;
            unloadAtEpochMs = 0L;
            rssBeforeLoadMb = 0L;
            pssBeforeLoadMb = 0L;
            modelActualRamMb = 0L;
            nativeModelMemMb = 0L;
            runtimeState = "unloaded";
        }
    }

    private static void cancelScheduledUnloadLocked() {
        if (pendingUnload != null) {
            pendingUnload.cancel(false);
            pendingUnload = null;
        }
        unloadAtEpochMs = 0L;
    }

    private static void scheduleIdleUnloadLocked(Context ctx) {
        cancelScheduledUnloadLocked();
        int sec = getIdleUnloadSec(ctx);
        if (sec <= 0) return;
        unloadAtEpochMs = System.currentTimeMillis() + (sec * 1000L);
        pendingUnload = UNLOAD_SCHEDULER.schedule(LocalLlmManager::unloadNow, sec, TimeUnit.SECONDS);
    }

    public static long getProcessPssMb(Context ctx) {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    ctx.getApplicationContext().getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                android.os.Debug.MemoryInfo[] infos = am.getProcessMemoryInfo(
                        new int[]{android.os.Process.myPid()});
                if (infos != null && infos.length > 0 && infos[0] != null) {
                    return infos[0].getTotalPss() / 1024L;
                }
            }
        } catch (Throwable ignored) {
        }
        return -1L;
    }

    public static long getProcessRssMb() {
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader("/proc/self/status"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("VmRSS:")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2) {
                        return Long.parseLong(parts[1]) / 1024L;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return -1L;
    }

    public static long getDeviceAvailRamMb(Context ctx) {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    ctx.getApplicationContext().getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return mi.availMem / (1024L * 1024L);
            }
        } catch (Throwable ignored) {
        }
        return -1L;
    }

    /**
     * Non-blocking snapshot safe to call from the UI thread refresh ticker even while
     * native inference holds g_mutex / INFER_LOCK.
     */
    public static JSONObject getLiveStatusJson(Context ctx) {
        JSONObject out = new JSONObject();
        try {
            boolean hasNative = nativeChecked ? nativeLoaded : ensureNativeLoaded();
            out.put("ok", true);
            out.put("native_loaded", hasNative);
            if (!hasNative) {
                out.put("native_error", nativeLoadError);
            }
            out.put("gpu_available", gpuAvailCached);
            out.put("gpu_name", gpuNameCached);
            out.put("hexagon_available", hexagonAvailCached);
            out.put("hexagon_name", hexagonNameCached);
            out.put("opencl_available", openclAvailCached);
            out.put("opencl_name", openclNameCached);
            out.put("vulkan_available", vulkanAvailCached);
            out.put("vulkan_name", vulkanNameCached);
            out.put("model_loaded", modelCurrentlyLoaded);
            out.put("runtime_state", runtimeState);
            out.put("loaded_backend", modelCurrentlyLoaded ? (lastBackend.isEmpty() ? loadedGpuMode : lastBackend) : "none");
            out.put("last_backend", lastBackend);
            out.put("fallback_trace", lastFallbackTrace);
            out.put("loaded_model_mb", loadedModelBytes > 0 ? Math.round(loadedModelBytes / (1024.0 * 1024.0)) : 0);
            long rssMb = getProcessRssMb();
            long availMb = getDeviceAvailRamMb(ctx);
            long rssDeltaMb = (modelCurrentlyLoaded && rssBeforeLoadMb > 0 && rssMb > rssBeforeLoadMb)
                    ? (rssMb - rssBeforeLoadMb) : 0L;
            long actualModelRamMb = modelCurrentlyLoaded ? Math.max(Math.max(modelActualRamMb, rssDeltaMb), nativeModelMemMb) : 0L;
            out.put("app_rss_mb", rssMb);
            out.put("app_rss_delta_mb", rssDeltaMb);
            out.put("model_ram_mb", actualModelRamMb);
            out.put("device_avail_mb", availMb);
            long remainSec = 0L;
            if (modelCurrentlyLoaded && unloadAtEpochMs > 0L) {
                remainSec = Math.max(0L, (unloadAtEpochMs - System.currentTimeMillis() + 999L) / 1000L);
            }
            out.put("unload_remain_sec", remainSec);
            out.put("vulkan_crashed", prefs(ctx).getBoolean(PREF_VULKAN_CRASHED, false));
            out.put("opencl_crashed", prefs(ctx).getBoolean(PREF_OPENCL_CRASHED, false));
            out.put("active_model", getActiveModelName(ctx));
            out.put("gpu_mode", getGpuMode(ctx));
            out.put("idle_unload_sec", getIdleUnloadSec(ctx));
            out.put("context_size", getContextSize(ctx));
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.toString());
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    public static JSONObject getStatusJson(Context ctx) {
        if (isInferenceBusy()) {
            JSONObject out = getLiveStatusJson(ctx);
            try {
                String active = out.optString("active_model", "");
                out.put("downloading", downloading.get());
                if (downloading.get()) {
                    out.put("downloading_file", activeDownloadFile);
                    out.put("downloading_percent", activeDownloadPercent);
                }
                JSONArray models = new JSONArray();
                for (File f : listInstalledModels(ctx)) {
                    JSONObject m = new JSONObject();
                    m.put("name", f.getName());
                    m.put("size_mb", Math.round(f.length() / (1024.0 * 1024.0)));
                    m.put("active", f.getName().equals(active));
                    models.put(m);
                }
                out.put("installed_models", models);
            } catch (Throwable ignored) {
            }
            return out;
        }
        JSONObject out = new JSONObject();
        try {
            boolean hasNative = ensureNativeLoaded();
            out.put("ok", true);
            out.put("native_loaded", hasNative);
            if (!hasNative) {
                out.put("native_error", nativeLoadError);
            } else {
                ensureAdspLibraryPath(ctx);
                JSONObject st = new JSONObject(nativeGetStatus());
                if (st.optBoolean("busy", false)) {
                    return getLiveStatusJson(ctx);
                }
                gpuAvailCached = st.optBoolean("gpu_available", false);
                gpuNameCached = st.optString("gpu_name", "");
                hexagonAvailCached = st.optBoolean("hexagon_available", false);
                hexagonNameCached = st.optString("hexagon_name", "");
                openclAvailCached = st.optBoolean("opencl_available", false);
                openclNameCached = st.optString("opencl_name", "");
                vulkanAvailCached = st.optBoolean("vulkan_available", false);
                vulkanNameCached = st.optString("vulkan_name", "");
                modelCurrentlyLoaded = st.optBoolean("model_loaded", false);
                long nativeBytesSt = st.optLong("native_mem_bytes", 0L);
                if (modelCurrentlyLoaded && nativeBytesSt > 0L) {
                    nativeModelMemMb = Math.round(nativeBytesSt / (1024.0 * 1024.0));
                } else if (!modelCurrentlyLoaded) {
                    nativeModelMemMb = 0L;
                }
                if (!modelCurrentlyLoaded && "loaded".equals(runtimeState)) {
                    runtimeState = "unloaded";
                }
                out.put("gpu_available", gpuAvailCached);
                out.put("gpu_name", gpuNameCached);
                out.put("hexagon_available", hexagonAvailCached);
                out.put("hexagon_name", hexagonNameCached);
                out.put("opencl_available", openclAvailCached);
                out.put("opencl_name", openclNameCached);
                out.put("vulkan_available", vulkanAvailCached);
                out.put("vulkan_name", vulkanNameCached);
                out.put("model_loaded", modelCurrentlyLoaded);
                out.put("runtime_state", runtimeState);
                out.put("loaded_backend", st.optString("backend", "none"));
                out.put("requested_mode", st.optString("requested_mode", getGpuMode(ctx)));
                out.put("fallback_trace", st.optString("fallback_trace", lastFallbackTrace));
                out.put("last_backend", lastBackend);
                out.put("loaded_model_mb", loadedModelBytes > 0 ? Math.round(loadedModelBytes / (1024.0 * 1024.0)) : 0);
                long rssMb = getProcessRssMb();
                long availMb = getDeviceAvailRamMb(ctx);
                long rssDeltaMb = (modelCurrentlyLoaded && rssBeforeLoadMb > 0 && rssMb > rssBeforeLoadMb)
                        ? (rssMb - rssBeforeLoadMb) : 0L;
                long actualModelRamMb = modelCurrentlyLoaded ? Math.max(Math.max(modelActualRamMb, rssDeltaMb), nativeModelMemMb) : 0L;
                out.put("app_rss_mb", rssMb);
                out.put("app_rss_delta_mb", rssDeltaMb);
                out.put("model_ram_mb", actualModelRamMb);
                out.put("device_avail_mb", availMb);
                long remainSec = 0L;
                if (modelCurrentlyLoaded && unloadAtEpochMs > 0L) {
                    remainSec = Math.max(0L, (unloadAtEpochMs - System.currentTimeMillis() + 999L) / 1000L);
                }
                out.put("unload_remain_sec", remainSec);
                out.put("vulkan_crashed", prefs(ctx).getBoolean(PREF_VULKAN_CRASHED, false));
                out.put("opencl_crashed", prefs(ctx).getBoolean(PREF_OPENCL_CRASHED, false));
                out.put("loaded_n_ctx", st.optInt("n_ctx", 0));
            }
            String active = getActiveModelName(ctx);
            out.put("active_model", active);
            out.put("gpu_mode", getGpuMode(ctx));
            out.put("idle_unload_sec", getIdleUnloadSec(ctx));
            out.put("context_size", getContextSize(ctx));
            out.put("thinking_mode", isThinkingModeEnabled(ctx));
            out.put("downloading", downloading.get());
            if (downloading.get()) {
                out.put("downloading_file", activeDownloadFile);
                out.put("downloading_percent", activeDownloadPercent);
            }
            JSONArray models = new JSONArray();
            for (File f : listInstalledModels(ctx)) {
                JSONObject m = new JSONObject();
                m.put("name", f.getName());
                m.put("size_mb", Math.round(f.length() / (1024.0 * 1024.0)));
                m.put("active", f.getName().equals(active));
                models.put(m);
            }
            out.put("installed_models", models);
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error", t.toString());
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    public static JSONObject generate(Context ctx, String systemPrompt, String userPrompt,
                                      int maxTokens, float temperature, boolean jsonMode) {
        JSONObject out = new JSONObject();
        try {
            if (userPrompt == null || userPrompt.trim().isEmpty()) {
                out.put("ok", false);
                out.put("error_code", "invalid_prompt");
                out.put("error", AppLanguage.wrap(ctx).getString(R.string.llm_error_invalid_prompt));
                out.put("hint", AppLanguage.wrap(ctx).getString(R.string.llm_error_invalid_prompt));
                return out;
            }
            if (!ensureNativeLoaded()) {
                out.put("ok", false);
                out.put("error_code", "native_llm_unavailable");
                out.put("error", "native_llm_unavailable");
                out.put("hint", AppLanguage.wrap(ctx).getString(R.string.llm_hint_engine_missing));
                return out;
            }
            String activeName = getActiveModelName(ctx);
            File modelFile = resolveModelFile(ctx, activeName);
            if (modelFile == null || !modelFile.isFile()) {
                out.put("ok", false);
                out.put("error_code", "local_llm_model_not_installed");
                out.put("error", "local_llm_model_not_installed");
                out.put("hint", AppLanguage.wrap(ctx).getString(R.string.llm_hint_no_models));
                return out;
            }

            String sys = systemPrompt != null ? systemPrompt.trim() : "";
            if (jsonMode) {
                String jsonInst = "Return ONLY a valid compact JSON object with no markdown fences or extra explanation.";
                sys = sys.isEmpty() ? jsonInst : (sys + "\n" + jsonInst);
            }

            int nCtx = getContextSize(ctx);
            String gpuMode = getGpuMode(ctx);
            SharedPreferences sp = prefs(ctx);
            String inFlight = sp.getString(PREF_GPU_IN_FLIGHT, "");
            if (GPU_MODE_VULKAN.equals(inFlight)) {
                sp.edit().putString(PREF_GPU_IN_FLIGHT, "").putBoolean(PREF_VULKAN_CRASHED, true).commit();
            } else if (GPU_MODE_OPENCL.equals(inFlight)) {
                sp.edit().putString(PREF_GPU_IN_FLIGHT, "").putBoolean(PREF_OPENCL_CRASHED, true).commit();
            }
            String effectiveMode = gpuMode;
            if (GPU_MODE_AUTO.equals(gpuMode)) {
                boolean vulkanCrashed = sp.getBoolean(PREF_VULKAN_CRASHED, false);
                boolean openclCrashed = sp.getBoolean(PREF_OPENCL_CRASHED, false);
                if (vulkanCrashed && openclCrashed) {
                    effectiveMode = GPU_MODE_CPU;
                } else if (vulkanCrashed) {
                    effectiveMode = GPU_MODE_OPENCL;
                } else if (openclCrashed) {
                    effectiveMode = GPU_MODE_VULKAN;
                }
            }
            int cores = Runtime.getRuntime().availableProcessors();
            int threads = (cores >= 8) ? 6 : Math.max(2, Math.min(6, cores / 2));

            if (generationCancelRequested.get()) {
                out.put("ok", false);
                out.put("cancelled", true);
                out.put("error_code", "cancelled");
                out.put("error", "cancelled");
                return out;
            }
            synchronized (INFER_LOCK) {
                if (generationCancelRequested.get()) {
                    out.put("ok", false);
                    out.put("cancelled", true);
                    out.put("error_code", "cancelled");
                    out.put("error", "cancelled");
                    return out;
                }
                cancelScheduledUnloadLocked();
                String absPath = modelFile.getAbsolutePath();
                if (!absPath.equals(loadedModelPath) || loadedCtxSize != nCtx || !effectiveMode.equals(loadedGpuMode)) {
                    runtimeState = "loading";
                    rssBeforeLoadMb = getProcessRssMb();
                    pssBeforeLoadMb = getProcessPssMb(ctx);
                    modelActualRamMb = 0L;
                    boolean trackGpu = !GPU_MODE_CPU.equals(effectiveMode);
                    if (trackGpu) {
                        sp.edit().putString(PREF_GPU_IN_FLIGHT, effectiveMode).commit();
                    }
                    ensureAdspLibraryPath(ctx);
                    String loadRaw = nativeLoadModel(absPath, nCtx, effectiveMode, threads);
                    if (trackGpu) {
                        sp.edit().putString(PREF_GPU_IN_FLIGHT, "").commit();
                    }
                    JSONObject loadRes = new JSONObject(loadRaw);
                    if (!loadRes.optBoolean("ok", false)) {
                        loadedModelPath = "";
                        modelCurrentlyLoaded = false;
                        loadedModelBytes = 0L;
                        runtimeState = "unloaded";
                        out.put("ok", false);
                        out.put("error_code", "model_load_failed");
                        out.put("error", "model_load_failed");
                        out.put("detail", loadRes.optString("error", ""));
                        out.put("hint", AppLanguage.wrap(ctx).getString(R.string.llm_error_model_load_failed));
                        return out;
                    }
                    loadedModelPath = absPath;
                    loadedCtxSize = nCtx;
                    loadedGpuMode = effectiveMode;
                    modelCurrentlyLoaded = true;
                    loadedModelBytes = modelFile.length();
                    long nativeBytes = loadRes.optLong("native_mem_bytes", 0L);
                    nativeModelMemMb = nativeBytes > 0L ? Math.round(nativeBytes / (1024.0 * 1024.0)) : 0L;
                    long rssAfter = getProcessRssMb();
                    long pssAfter = getProcessPssMb(ctx);
                    long rssDelta = (rssBeforeLoadMb > 0 && rssAfter > rssBeforeLoadMb) ? (rssAfter - rssBeforeLoadMb) : 0L;
                    long pssDelta = (pssBeforeLoadMb > 0 && pssAfter > pssBeforeLoadMb) ? (pssAfter - pssBeforeLoadMb) : 0L;
                    modelActualRamMb = Math.max(rssDelta, pssDelta);
                    lastBackend = loadRes.optString("backend", effectiveMode);
                    lastFallbackTrace = loadRes.optString("fallback_trace", "");
                }

                if (generationCancelRequested.get()) {
                    runtimeState = modelCurrentlyLoaded ? "loaded" : "unloaded";
                    out.put("ok", false);
                    out.put("cancelled", true);
                    out.put("error", "cancelled");
                    return out;
                }
                runtimeState = "generating";
                int clampedMax = Math.max(16, Math.min(2048, maxTokens <= 0 ? 256 : maxTokens));
                float clampedTemp = Math.max(0.0f, Math.min(2.0f, temperature));
                boolean trackGpu = !GPU_MODE_CPU.equals(effectiveMode);
                if (trackGpu) {
                    sp.edit().putString(PREF_GPU_IN_FLIGHT, effectiveMode).commit();
                }
                String genRaw;
                try {
                    boolean enableThinking = isThinkingModeEnabled(ctx);
                    genRaw = nativeGenerate(sys, userPrompt.trim(), clampedMax, clampedTemp, enableThinking);
                } finally {
                    clearCancelFlag();
                    if (trackGpu) {
                        sp.edit().putString(PREF_GPU_IN_FLIGHT, "").commit();
                    }
                }
                runtimeState = modelCurrentlyLoaded ? "loaded" : "unloaded";
                if (modelCurrentlyLoaded) {
                    long rssNow = getProcessRssMb();
                    long pssNow = getProcessPssMb(ctx);
                    long rssDelta = (rssBeforeLoadMb > 0 && rssNow > rssBeforeLoadMb) ? (rssNow - rssBeforeLoadMb) : 0L;
                    long pssDelta = (pssBeforeLoadMb > 0 && pssNow > pssBeforeLoadMb) ? (pssNow - pssBeforeLoadMb) : 0L;
                    long measured = Math.max(rssDelta, pssDelta);
                    if (measured > 0L) {
                        modelActualRamMb = measured;
                    }
                }
                JSONObject genRes = new JSONObject(genRaw);
                if (genRes.optBoolean("ok", false)) {
                    lastBackend = genRes.optString("backend", lastBackend);
                    String fb = genRes.optString("fallback_trace", "");
                    if (!fb.isEmpty()) {
                        lastFallbackTrace = fb;
                    } else if (GPU_MODE_AUTO.equals(gpuMode) && sp.getBoolean(PREF_VULKAN_CRASHED, false) && !lastBackend.isEmpty()) {
                        lastFallbackTrace = AppLanguage.wrap(ctx).getString(R.string.local_llm_vulkan_skip_fmt, lastBackend);
                        genRes.put("fallback_trace", lastFallbackTrace);
                    }
                }
                scheduleIdleUnloadLocked(ctx);

                if (!genRes.optBoolean("ok", false)) {
                    if (!genRes.has("error_code")) {
                        String nativeError = genRes.optString("error", "");
                        genRes.put("error_code", "local_llm_inference_failed");
                        genRes.put("error", "local_llm_inference_failed");
                        if (!nativeError.isEmpty()) genRes.put("detail", nativeError);
                    }
                    if (!genRes.has("hint")) {
                        genRes.put("hint", AppLanguage.wrap(ctx).getString(R.string.llm_error_inference_failed));
                    }
                    return genRes;
                }
                String text = genRes.optString("text", "").trim();
                if (jsonMode) {
                    text = stripCodeFences(text);
                }
                genRes.put("text", text);
                genRes.put("model", modelFile.getName());
                return genRes;
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error_code", "local_llm_internal_error");
                out.put("error", "local_llm_internal_error");
                out.put("hint", AppLanguage.wrap(ctx).getString(R.string.llm_error_internal));
                out.put("detail", t.getClass().getSimpleName());
            } catch (Exception ignored) {
            }
            return out;
        }
    }

    public static JSONObject generateWithImage(Context ctx, String systemPrompt, String userPrompt,
                                               byte[] imageBytes, int maxTokens, float temperature) {
        JSONObject out = new JSONObject();
        try {
            if (imageBytes == null || imageBytes.length == 0) {
                out.put("ok", false);
                out.put("error_code", "invalid_image");
                out.put("error", "empty screenshot image");
                return out;
            }
            if (!ensureNativeLoaded()) {
                out.put("ok", false);
                out.put("error_code", "native_llm_unavailable");
                out.put("error", "native_llm_unavailable");
                out.put("hint", AppLanguage.wrap(ctx).getString(R.string.llm_hint_engine_missing));
                return out;
            }
            String activeName = getActiveModelName(ctx);
            File modelFile = resolveModelFile(ctx, activeName);
            if (modelFile == null || !modelFile.isFile()) {
                out.put("ok", false);
                out.put("error_code", "local_llm_model_not_installed");
                out.put("error", "local_llm_model_not_installed");
                out.put("hint", AppLanguage.wrap(ctx).getString(R.string.llm_hint_no_models));
                return out;
            }
            File mmprojFile = findMmprojForModel(ctx, modelFile.getName());
            if (mmprojFile == null || !mmprojFile.isFile()) {
                out.put("ok", false);
                out.put("error_code", "mmproj_missing");
                out.put("error", "vision mmproj file not found");
                return out;
            }

            // Vision models require at least 4096 context to fit image patches + GUI prompt
            int nCtx = Math.max(4096, getContextSize(ctx));
            String gpuMode = getGpuMode(ctx);
            SharedPreferences sp = prefs(ctx);
            String effectiveMode = gpuMode;
            if (GPU_MODE_AUTO.equals(gpuMode)) {
                boolean vulkanCrashed = sp.getBoolean(PREF_VULKAN_CRASHED, false);
                boolean openclCrashed = sp.getBoolean(PREF_OPENCL_CRASHED, false);
                if (vulkanCrashed && openclCrashed) effectiveMode = GPU_MODE_CPU;
                else if (vulkanCrashed) effectiveMode = GPU_MODE_OPENCL;
                else if (openclCrashed) effectiveMode = GPU_MODE_VULKAN;
            }
            int cores = Runtime.getRuntime().availableProcessors();
            int threads = (cores >= 8) ? 6 : Math.max(2, Math.min(6, cores / 2));

            synchronized (INFER_LOCK) {
                if (generationCancelRequested.get()) {
                    out.put("ok", false);
                    out.put("cancelled", true);
                    out.put("error", "cancelled");
                    return out;
                }
                cancelScheduledUnloadLocked();
                String absPath = modelFile.getAbsolutePath();
                if (!absPath.equals(loadedModelPath) || loadedCtxSize != nCtx || !effectiveMode.equals(loadedGpuMode)) {
                    runtimeState = "loading";
                    rssBeforeLoadMb = getProcessRssMb();
                    pssBeforeLoadMb = getProcessPssMb(ctx);
                    modelActualRamMb = 0L;
                    ensureAdspLibraryPath(ctx);
                    String loadRaw = nativeLoadModel(absPath, nCtx, effectiveMode, threads);
                    JSONObject loadRes = new JSONObject(loadRaw);
                    if (!loadRes.optBoolean("ok", false)) {
                        loadedModelPath = "";
                        modelCurrentlyLoaded = false;
                        runtimeState = "unloaded";
                        out.put("ok", false);
                        out.put("error_code", "model_load_failed");
                        out.put("error", loadRes.optString("error", "model_load_failed"));
                        out.put("hint", AppLanguage.wrap(ctx).getString(R.string.llm_error_model_load_failed));
                        return out;
                    }
                    loadedModelPath = absPath;
                    loadedCtxSize = nCtx;
                    loadedGpuMode = effectiveMode;
                    modelCurrentlyLoaded = true;
                    loadedModelBytes = modelFile.length() + mmprojFile.length();
                    lastBackend = loadRes.optString("backend", effectiveMode);
                    lastFallbackTrace = loadRes.optString("fallback_trace", "");
                }

                String mmRaw = nativeLoadMmproj(mmprojFile.getAbsolutePath());
                JSONObject mmRes = new JSONObject(mmRaw);
                if (!mmRes.optBoolean("ok", false)) {
                    out.put("ok", false);
                    out.put("error_code", "mmproj_load_failed");
                    out.put("error", mmRes.optString("error", "mmproj_load_failed"));
                    return out;
                }

                runtimeState = "generating";
                int clampedMax = Math.max(32, Math.min(2048, maxTokens <= 0 ? 512 : maxTokens));
                float clampedTemp = Math.max(0.0f, Math.min(2.0f, temperature));
                boolean enableThinking = isThinkingModeEnabled(ctx);
                String genRaw;
                try {
                    genRaw = nativeGenerateWithImage(
                            systemPrompt != null ? systemPrompt : "",
                            userPrompt != null ? userPrompt : "",
                            imageBytes, clampedMax, clampedTemp, enableThinking);
                } finally {
                    clearCancelFlag();
                }
                runtimeState = modelCurrentlyLoaded ? "loaded" : "unloaded";
                JSONObject genRes = new JSONObject(genRaw);
                if (genRes.optBoolean("ok", false)) {
                    lastBackend = genRes.optString("backend", lastBackend);
                }
                scheduleIdleUnloadLocked(ctx);
                genRes.put("model", modelFile.getName());
                return genRes;
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("error_code", "local_llm_vision_error");
                out.put("error", t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            } catch (Exception ignored) {
            }
            return out;
        }
    }

    private static String stripCodeFences(String s) {
        String trimmed = s.trim();
        if (trimmed.startsWith("```")) {
            int nl = trimmed.indexOf('\n');
            if (nl > 0) {
                trimmed = trimmed.substring(nl + 1).trim();
            }
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3).trim();
            }
        }
        return trimmed;
    }

    private static String sanitizeFileName(String name) {
        String base = name != null ? name.trim() : "model.gguf";
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) base = base.substring(slash + 1);
        base = base.replaceAll("[^A-Za-z0-9._\\-]", "_");
        if (base.isEmpty()) base = "model.gguf";
        if (!base.toLowerCase(Locale.US).endsWith(".gguf")) base = base + ".gguf";
        return base;
    }

    private static String queryUriFileName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                return c.getString(0);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static long queryUriFileSize(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                return c.getLong(0);
            }
        } catch (Throwable ignored) {
        }
        return -1L;
    }
}
