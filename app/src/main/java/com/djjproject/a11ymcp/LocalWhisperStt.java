package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * On-device continuous AudioRecord + Adaptive VAD + whisper.cpp STT engine.
 * Supports 3 accuracy tiers (base 57MB, small 181MB, large-v3-turbo 547MB)
 * with automatic PCM peak normalization and leading/trailing silence padding.
 */
public final class LocalWhisperStt {

    public static final String TIER_SENSEVOICE = "sensevoice";
    public static final String TIER_BASE = "base";
    public static final String TIER_SMALL = "small";
    public static final String TIER_TURBO = "turbo";

    private static final String SENSEVOICE_BASE_URL =
            "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/";
    private static final String SENSEVOICE_MODEL_FILE = "model.int8.onnx";
    private static final String SENSEVOICE_TOKENS_FILE = "tokens.txt";
    private static final long SENSEVOICE_MIN_MODEL_BYTES = 180L * 1024L * 1024L;
    private static final long SENSEVOICE_MIN_TOKENS_BYTES = 50L * 1024L;

    private static final String PREF_NAME = "a11ymcp_prefs";
    private static final String PREF_TIER = "whisper_stt_model_tier";

    private static final int SAMPLE_RATE = 16000;
    private static final int FRAME_SAMPLES = 320; // 20ms at 16kHz
    private static final int PRE_ROLL_FRAMES = 15; // 300ms pre-speech buffer
    private static final int START_SPEECH_FRAMES = 3; // 60ms consecutive speech
    private static final int END_SILENCE_FRAMES = 20; // 400ms silence to finalize utterance rapidly
    private static final int MAX_TRAILING_SILENCE_KEEP = 6; // keep at most 120ms tail silence for Whisper
    private static final int MIN_SPEECH_FRAMES = 10; // 200ms minimum voiced frames
    private static final int MAX_UTTERANCE_FRAMES = 300; // 6s max single utterance
    private static final int PAD_SILENCE_SAMPLES = 1600; // 100ms leading & trailing silence pad

    public interface DownloadListener {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
        void onComplete(boolean ok, String message);
    }

    public interface TranscriptCallback {
        void onSpeechStart();
        void onTranscribing();
        void onTranscript(String text);
        void onError(String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object NATIVE_LOCK = new Object();
    private static boolean nativeLoaded = false;
    private static boolean sherpaNativeLoaded = false;
    private static long nativeCtx = 0L;
    private static String loadedModelPath = "";
    private static OfflineRecognizer sherpaRecognizer = null;
    private static String loadedSherpaKey = "";

    private static final AtomicBoolean downloading = new AtomicBoolean(false);
    private static final AtomicBoolean listening = new AtomicBoolean(false);
    private static volatile Thread captureThread = null;
    private static final ExecutorService decodeExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "whisper-stt-decode");
        t.setDaemon(true);
        t.setPriority(Math.min(Thread.MAX_PRIORITY, Thread.NORM_PRIORITY + 2));
        return t;
    });

    static {
        try {
            System.loadLibrary("whisper_jni");
            nativeLoaded = true;
        } catch (Throwable ignored) {
            nativeLoaded = false;
        }
        try {
            System.loadLibrary("sherpa-onnx-jni");
            sherpaNativeLoaded = true;
        } catch (Throwable ignored) {
            sherpaNativeLoaded = false;
        }
    }

    private static native long nativeInit(String modelPath);
    private static native String nativeTranscribe(long ctxPtr, float[] pcm16k, String lang, int threads);
    private static native void nativeFree(long ctxPtr);

    private LocalWhisperStt() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static String getSelectedTier(Context ctx) {
        if (ctx == null) return TIER_SMALL;
        String saved = prefs(ctx).getString(PREF_TIER, "");
        if (TIER_SENSEVOICE.equals(saved) || TIER_BASE.equals(saved)
                || TIER_SMALL.equals(saved) || TIER_TURBO.equals(saved)) {
            return saved;
        }
        if (isTierDownloaded(ctx, TIER_SENSEVOICE)) return TIER_SENSEVOICE;
        if (isTierDownloaded(ctx, TIER_SMALL)) return TIER_SMALL;
        if (isTierDownloaded(ctx, TIER_BASE)) return TIER_BASE;
        return sherpaNativeLoaded ? TIER_SENSEVOICE : TIER_SMALL;
    }

    public static void setSelectedTier(Context ctx, String tier) {
        if (ctx == null) return;
        String norm = TIER_SMALL;
        if (TIER_SENSEVOICE.equals(tier) || TIER_BASE.equals(tier)
                || TIER_SMALL.equals(tier) || TIER_TURBO.equals(tier)) {
            norm = tier;
        }
        String prev = getSelectedTier(ctx);
        prefs(ctx).edit().putString(PREF_TIER, norm).apply();
        if (!norm.equals(prev)) {
            unload();
        }
    }

    public static String getEngineDisplayName(Context ctx) {
        return TIER_SENSEVOICE.equals(getSelectedTier(ctx)) ? "SenseVoice" : "Whisper";
    }

    public static String getFilenameForTier(String tier) {
        if (TIER_SENSEVOICE.equals(tier)) return SENSEVOICE_MODEL_FILE;
        if (TIER_TURBO.equals(tier)) return "ggml-large-v3-turbo-q5_0.bin";
        if (TIER_SMALL.equals(tier)) return "ggml-small-q5_1.bin";
        return "ggml-base-q5_1.bin";
    }

    public static String getUrlForTier(String tier) {
        if (TIER_SENSEVOICE.equals(tier)) return SENSEVOICE_BASE_URL + SENSEVOICE_MODEL_FILE;
        return "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/" + getFilenameForTier(tier);
    }

    public static long getMinValidBytesForTier(String tier) {
        if (TIER_SENSEVOICE.equals(tier)) return SENSEVOICE_MIN_MODEL_BYTES;
        if (TIER_TURBO.equals(tier)) return 450L * 1024L * 1024L;
        if (TIER_SMALL.equals(tier)) return 150L * 1024L * 1024L;
        return 40L * 1024L * 1024L;
    }

    public static String getDisplayLabelForTier(String tier) {
        if (TIER_SENSEVOICE.equals(tier)) return "SenseVoice Small (228MB)";
        if (TIER_TURBO.equals(tier)) return "Whisper Turbo (547MB)";
        if (TIER_SMALL.equals(tier)) return "Whisper Small (181MB)";
        return "Whisper Base (57MB)";
    }

    public static boolean isNativeAvailable() {
        return nativeLoaded || sherpaNativeLoaded;
    }

    public static boolean isNativeAvailableForTier(String tier) {
        if (TIER_SENSEVOICE.equals(tier)) return sherpaNativeLoaded;
        return nativeLoaded;
    }

    public static boolean isNativeAvailable(Context ctx) {
        return isNativeAvailableForTier(getSelectedTier(ctx));
    }

    public static File getModelFileForTier(Context ctx, String tier) {
        if (TIER_SENSEVOICE.equals(tier)) {
            File dir = new File(ctx.getApplicationContext().getFilesDir(), "sensevoice_models");
            return new File(dir, SENSEVOICE_MODEL_FILE);
        }
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "whisper_models");
        return new File(dir, getFilenameForTier(tier));
    }

    public static File getSenseVoiceTokensFile(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "sensevoice_models");
        return new File(dir, SENSEVOICE_TOKENS_FILE);
    }

    public static File getModelFile(Context ctx) {
        return getModelFileForTier(ctx, getSelectedTier(ctx));
    }

    public static boolean isTierDownloaded(Context ctx, String tier) {
        if (ctx == null) return false;
        File f = getModelFileForTier(ctx, tier);
        if (!f.isFile() || f.length() < getMinValidBytesForTier(tier)) return false;
        if (TIER_SENSEVOICE.equals(tier)) {
            File tok = getSenseVoiceTokensFile(ctx);
            return tok.isFile() && tok.length() >= SENSEVOICE_MIN_TOKENS_BYTES;
        }
        return true;
    }

    public static boolean isModelDownloaded(Context ctx) {
        return isTierDownloaded(ctx, getSelectedTier(ctx));
    }

    public static boolean isReady(Context ctx) {
        String tier = getSelectedTier(ctx);
        return isNativeAvailableForTier(tier) && isTierDownloaded(ctx, tier);
    }

    public static boolean isDownloading() {
        return downloading.get();
    }

    public static boolean isListening() {
        return listening.get();
    }

    public static void downloadModel(Context ctx, DownloadListener listener) {
        if (ctx == null) return;
        if (!downloading.compareAndSet(false, true)) {
            return;
        }
        final Context app = ctx.getApplicationContext();
        final String tier = getSelectedTier(app);
        final String urlStr = getUrlForTier(tier);
        final long minBytes = getMinValidBytesForTier(tier);
        final String label = getDisplayLabelForTier(tier);

        new Thread(() -> {
            HttpURLConnection conn = null;
            File target = getModelFileForTier(app, tier);
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            File part = new File(parent, target.getName() + ".part");
            try {
                if (TIER_SENSEVOICE.equals(tier)) {
                    File tokTarget = getSenseVoiceTokensFile(app);
                    if (!tokTarget.isFile() || tokTarget.length() < SENSEVOICE_MIN_TOKENS_BYTES) {
                        downloadFileToTarget(SENSEVOICE_BASE_URL + SENSEVOICE_TOKENS_FILE, tokTarget, SENSEVOICE_MIN_TOKENS_BYTES);
                    }
                }
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "A11yMCP-Android");
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IllegalStateException("HTTP " + code);
                }
                long total = conn.getContentLengthLong();
                long done = 0L;
                int lastPct = -1;
                try (InputStream in = new BufferedInputStream(conn.getInputStream(), 65536);
                     FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) Math.min(100, (done * 100L) / total) : -1;
                        if (pct != lastPct && listener != null) {
                            lastPct = pct;
                            final int fp = pct;
                            final long fd = done;
                            final long ft = total;
                            MAIN.post(() -> listener.onProgress(fp, fd, ft));
                        }
                    }
                    out.flush();
                }
                if (part.length() < minBytes) {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    throw new IllegalStateException("Downloaded file too small: " + part.length());
                }
                if (target.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                }
                if (!part.renameTo(target)) {
                    throw new IllegalStateException("Failed to finalize model file");
                }
                unload();
                if (listener != null) {
                    MAIN.post(() -> listener.onComplete(true, label + " 준비 완료"));
                }
            } catch (Throwable t) {
                if (part.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                }
                String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                if (listener != null) {
                    MAIN.post(() -> listener.onComplete(false, msg));
                }
            } finally {
                if (conn != null) conn.disconnect();
                downloading.set(false);
            }
        }, "whisper-model-dl").start();
    }

    private static void downloadFileToTarget(String urlStr, File target, long minBytes) throws Exception {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        File part = new File(parent, target.getName() + ".part");
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", "A11yMCP-Android");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code);
            }
            try (InputStream in = new BufferedInputStream(conn.getInputStream(), 32768);
                 FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                out.flush();
            }
            if (part.length() < minBytes) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                throw new IllegalStateException("Downloaded file too small: " + part.length());
            }
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            if (!part.renameTo(target)) {
                throw new IllegalStateException("Failed to finalize " + target.getName());
            }
        } finally {
            if (conn != null) conn.disconnect();
            if (part.exists()) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    private static boolean ensureModelLoadedLocked(Context ctx, String lang) {
        String tier = getSelectedTier(ctx);
        if (TIER_SENSEVOICE.equals(tier)) {
            if (!sherpaNativeLoaded) return false;
            File modelFile = getModelFileForTier(ctx, TIER_SENSEVOICE);
            File tokensFile = getSenseVoiceTokensFile(ctx);
            if (!modelFile.isFile() || modelFile.length() < SENSEVOICE_MIN_MODEL_BYTES) return false;
            if (!tokensFile.isFile() || tokensFile.length() < SENSEVOICE_MIN_TOKENS_BYTES) return false;
            String useLang = ("en".equalsIgnoreCase(lang) || "ko".equalsIgnoreCase(lang))
                    ? lang.toLowerCase(Locale.US) : "auto";
            String key = modelFile.getAbsolutePath() + "|" + useLang;
            if (sherpaRecognizer != null && key.equals(loadedSherpaKey)) {
                return true;
            }
            releaseSherpaLocked();
            releaseWhisperLocked();
            try {
                int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
                OfflineSenseVoiceModelConfig sv = new OfflineSenseVoiceModelConfig();
                sv.setModel(modelFile.getAbsolutePath());
                sv.setLanguage(useLang);
                sv.setUseInverseTextNormalization(true);

                OfflineModelConfig mc = new OfflineModelConfig();
                mc.setSenseVoice(sv);
                mc.setTokens(tokensFile.getAbsolutePath());
                mc.setNumThreads(threads);
                mc.setProvider("cpu");
                mc.setDebug(false);

                FeatureConfig fc = new FeatureConfig();
                fc.setSampleRate(SAMPLE_RATE);
                fc.setFeatureDim(80);

                OfflineRecognizerConfig rc = new OfflineRecognizerConfig();
                rc.setFeatConfig(fc);
                rc.setModelConfig(mc);
                rc.setDecodingMethod("greedy_search");

                sherpaRecognizer = new OfflineRecognizer(null, rc);
                loadedSherpaKey = key;
                return true;
            } catch (Throwable t) {
                releaseSherpaLocked();
                return false;
            }
        }
        if (!nativeLoaded) return false;
        File f = getModelFileForTier(ctx, tier);
        if (!f.isFile() || f.length() < getMinValidBytesForTier(tier)) return false;
        String abs = f.getAbsolutePath();
        if (nativeCtx != 0L && abs.equals(loadedModelPath)) {
            return true;
        }
        releaseSherpaLocked();
        releaseWhisperLocked();
        nativeCtx = nativeInit(abs);
        if (nativeCtx != 0L) {
            loadedModelPath = abs;
            return true;
        }
        return false;
    }

    private static void releaseWhisperLocked() {
        if (nativeCtx != 0L) {
            try { nativeFree(nativeCtx); } catch (Throwable ignored) {}
            nativeCtx = 0L;
            loadedModelPath = "";
        }
    }

    private static void releaseSherpaLocked() {
        if (sherpaRecognizer != null) {
            try { sherpaRecognizer.release(); } catch (Throwable ignored) {}
            sherpaRecognizer = null;
            loadedSherpaKey = "";
        }
    }

    public static void unload() {
        synchronized (NATIVE_LOCK) {
            releaseWhisperLocked();
            releaseSherpaLocked();
        }
    }

    public static void startContinuous(Context ctx, String lang, TranscriptCallback cb) {
        if (ctx == null || cb == null) return;
        if (!isReady(ctx)) {
            MAIN.post(() -> cb.onError("Whisper STT 모델이 준비되지 않았습니다."));
            return;
        }
        if (listening.getAndSet(true)) {
            return;
        }
        final Context app = ctx.getApplicationContext();
        final String useLang = (lang != null && !lang.trim().isEmpty()) ? lang.trim() : "ko";

        Thread t = new Thread(() -> runCaptureLoop(app, useLang, cb), "whisper-vad-capture");
        captureThread = t;
        t.start();
    }

    public static void stopContinuous() {
        listening.set(false);
        Thread t = captureThread;
        captureThread = null;
        if (t != null) {
            t.interrupt();
        }
    }

    private static void runCaptureLoop(Context ctx, String lang, TranscriptCallback cb) {
        synchronized (NATIVE_LOCK) {
            if (!ensureModelLoadedLocked(ctx, lang)) {
                listening.set(false);
                MAIN.post(() -> cb.onError(getEngineDisplayName(ctx) + " 모델 로드 실패"));
                return;
            }
        }

        int minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufBytes = Math.max(minBuf * 2, FRAME_SAMPLES * 2 * 10);
        AudioRecord recorder = null;
        try {
            recorder = new AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes);
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IllegalStateException("AudioRecord init failed");
            }
            recorder.startRecording();

            short[] frameBuf = new short[FRAME_SAMPLES];
            ArrayDeque<float[]> preRoll = new ArrayDeque<>(PRE_ROLL_FRAMES + 2);
            List<float[]> speechFrames = new ArrayList<>(128);

            float noiseFloor = 0.007f;
            float speechPeakRms = 0f;
            boolean inSpeech = false;
            int voicedStreak = 0;
            int silenceStreak = 0;
            int resumeVoicedStreak = 0;
            int speechVoicedCount = 0;

            while (listening.get() && !Thread.currentThread().isInterrupted()) {
                int read = recorder.read(frameBuf, 0, FRAME_SAMPLES);
                if (read <= 0) {
                    continue;
                }

                // Ignore mic frames while TTS is speaking so we don't transcribe our own voice
                if (VoiceCommandManager.getState() == VoiceCommandManager.State.SPEAKING) {
                    inSpeech = false;
                    voicedStreak = 0;
                    silenceStreak = 0;
                    speechVoicedCount = 0;
                    speechFrames.clear();
                    preRoll.clear();
                    continue;
                }

                float[] fFrame = new float[read];
                double sumSq = 0.0;
                for (int i = 0; i < read; i++) {
                    float v = frameBuf[i] / 32768.0f;
                    fFrame[i] = v;
                    sumSq += v * v;
                }
                float rms = (float) Math.sqrt(sumSq / read);

                float startThresh = Math.max(0.013f, noiseFloor * 2.5f);
                float endThresh = Math.max(0.009f, noiseFloor * 1.8f);

                if (!inSpeech) {
                    preRoll.addLast(fFrame);
                    while (preRoll.size() > PRE_ROLL_FRAMES) {
                        preRoll.removeFirst();
                    }
                    if (rms > startThresh) {
                        voicedStreak++;
                        if (voicedStreak >= START_SPEECH_FRAMES) {
                            inSpeech = true;
                            speechPeakRms = rms;
                            silenceStreak = 0;
                            resumeVoicedStreak = 0;
                            speechVoicedCount = voicedStreak;
                            speechFrames.clear();
                            speechFrames.addAll(preRoll);
                            preRoll.clear();
                            MAIN.post(cb::onSpeechStart);
                        }
                    } else {
                        voicedStreak = 0;
                        noiseFloor = noiseFloor * 0.96f + rms * 0.04f;
                        if (noiseFloor < 0.0035f) noiseFloor = 0.0035f;
                        if (noiseFloor > 0.030f) noiseFloor = 0.030f;
                    }
                } else {
                    speechFrames.add(fFrame);
                    if (rms > speechPeakRms) {
                        speechPeakRms = rms;
                    }
                    // Dynamic end threshold relative to utterance peak so AGC / room hum never traps VAD in "listening"
                    float dynEndThresh = Math.max(endThresh, Math.min(0.055f, speechPeakRms * 0.28f));
                    if (rms > dynEndThresh) {
                        speechVoicedCount++;
                        resumeVoicedStreak++;
                        if (resumeVoicedStreak >= 2) {
                            silenceStreak = 0;
                        }
                    } else {
                        resumeVoicedStreak = 0;
                        silenceStreak++;
                    }

                    boolean reachedEnd = (silenceStreak >= END_SILENCE_FRAMES)
                            || (speechFrames.size() >= MAX_UTTERANCE_FRAMES);
                    if (reachedEnd) {
                        inSpeech = false;
                        voicedStreak = 0;
                        resumeVoicedStreak = 0;
                        speechPeakRms = 0f;
                        int voiced = speechVoicedCount;
                        int trailingSilence = silenceStreak;
                        speechVoicedCount = 0;
                        silenceStreak = 0;

                        if (voiced >= MIN_SPEECH_FRAMES) {
                            int trimCount = Math.max(0, trailingSilence - MAX_TRAILING_SILENCE_KEEP);
                            if (trimCount > 0 && speechFrames.size() > trimCount + MIN_SPEECH_FRAMES) {
                                speechFrames.subList(speechFrames.size() - trimCount, speechFrames.size()).clear();
                            }
                            float[] pcm = flattenAndNormalize(speechFrames);
                            speechFrames.clear();
                            MAIN.post(cb::onTranscribing);
                            submitDecode(ctx, pcm, lang, cb);
                        } else {
                            speechFrames.clear();
                            MAIN.post(() -> cb.onTranscript(""));
                        }
                    }
                }
            }
        } catch (Throwable t) {
            if (listening.get()) {
                String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                MAIN.post(() -> cb.onError(err));
            }
        } finally {
            if (recorder != null) {
                try {
                    if (recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop();
                    }
                } catch (Throwable ignored) {
                }
                try {
                    recorder.release();
                } catch (Throwable ignored) {
                }
            }
            listening.set(false);
        }
    }

    /**
     * Concatenates speech frames, applies gentle peak normalization (critical for low-gain Android
     * VOICE_RECOGNITION streams), and adds 200ms leading & trailing silence padding for Whisper.
     */
    private static float[] flattenAndNormalize(List<float[]> frames) {
        int total = 0;
        float peak = 0f;
        for (float[] f : frames) {
            total += f.length;
            for (float v : f) {
                float av = Math.abs(v);
                if (av > peak) peak = av;
            }
        }
        float gain = 1.0f;
        if (peak >= 0.015f && peak < 0.80f) {
            gain = Math.min(8.0f, 0.85f / peak);
        }
        float[] out = new float[PAD_SILENCE_SAMPLES + total + PAD_SILENCE_SAMPLES];
        int pos = PAD_SILENCE_SAMPLES;
        for (float[] f : frames) {
            if (gain == 1.0f) {
                System.arraycopy(f, 0, out, pos, f.length);
                pos += f.length;
            } else {
                for (float v : f) {
                    float s = v * gain;
                    if (s > 0.99f) s = 0.99f;
                    else if (s < -0.99f) s = -0.99f;
                    out[pos++] = s;
                }
            }
        }
        return out;
    }

    private static void submitDecode(Context ctx, float[] pcm, String lang, TranscriptCallback cb) {
        decodeExec.execute(() -> {
            if (!listening.get()) return;
            String text = "";
            synchronized (NATIVE_LOCK) {
                if (ensureModelLoadedLocked(ctx, lang)) {
                    if (TIER_SENSEVOICE.equals(getSelectedTier(ctx)) && sherpaRecognizer != null) {
                        OfflineStream stream = null;
                        try {
                            stream = sherpaRecognizer.createStream();
                            stream.acceptWaveform(pcm, SAMPLE_RATE);
                            sherpaRecognizer.decode(stream);
                            OfflineRecognizerResult res = sherpaRecognizer.getResult(stream);
                            text = (res != null && res.getText() != null) ? res.getText() : "";
                        } catch (Throwable ignored) {
                            text = "";
                        } finally {
                            if (stream != null) {
                                try { stream.release(); } catch (Throwable ignored) {}
                            }
                        }
                    } else if (nativeCtx != 0L) {
                        // Cap at 4 threads on typical 8-core Android SoCs to stay on Prime+Performance cores.
                        int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
                        text = nativeTranscribe(nativeCtx, pcm, lang, threads);
                    }
                }
            }
            String clean = cleanTranscript(text);
            if (listening.get()) {
                MAIN.post(() -> cb.onTranscript(clean));
            }
        });
    }

    private static String cleanTranscript(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = s.replaceAll("<\\|[^|]+\\|>", "")
                .replaceAll("\\[[^\\]]*\\]", "")
                .replaceAll("\\([^\\)]*\\)", "")
                .trim();
        if (s.isEmpty()) return "";
        String low = s.toLowerCase(Locale.US);
        if (low.equals("you") || low.equals("thank you.") || low.equals("thanks for watching.")
                || low.equals("mbc 뉴스") || s.equals("시청해 주셔서 감사합니다.")
                || s.equals("구독과 좋아요") || s.equals("감사합니다.") || s.equals("고맙습니다.")
                || s.startsWith("스마트폰 음성 명령입니다")) {
            return "";
        }
        String bare = s.replaceAll("[\\p{Punct}\\s]+", "");
        if (bare.isEmpty()) {
            return "";
        }
        // Drop single-character ambient noise / filler syllables (e.g. "그.", "어.", "아.", "음.")
        // except the explicit 1-char command "홈".
        if (bare.length() == 1 && !"홈".equals(bare)) {
            return "";
        }
        return s;
    }
}
