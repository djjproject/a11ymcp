package com.djjproject.a11ymcp;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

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
 * Runs completely offline without Android SpeechRecognizer beeps or session timeouts.
 */
public final class LocalWhisperStt {

    public static final String MODEL_FILENAME = "ggml-base-q5_1.bin";
    public static final String MODEL_URL =
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin";
    private static final long MIN_VALID_BYTES = 40L * 1024L * 1024L;
    private static final int SAMPLE_RATE = 16000;
    private static final int FRAME_SAMPLES = 320; // 20ms at 16kHz
    private static final int PRE_ROLL_FRAMES = 15; // 300ms pre-speech buffer
    private static final int START_SPEECH_FRAMES = 3; // 60ms consecutive speech
    private static final int END_SILENCE_FRAMES = 35; // 700ms silence to finalize utterance
    private static final int MIN_SPEECH_FRAMES = 12; // 240ms minimum voiced frames
    private static final int MAX_UTTERANCE_FRAMES = 500; // 10s max single utterance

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
    private static long nativeCtx = 0L;

    private static final AtomicBoolean downloading = new AtomicBoolean(false);
    private static final AtomicBoolean listening = new AtomicBoolean(false);
    private static volatile Thread captureThread = null;
    private static final ExecutorService decodeExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "whisper-stt-decode");
        t.setDaemon(true);
        return t;
    });

    static {
        try {
            System.loadLibrary("whisper_jni");
            nativeLoaded = true;
        } catch (Throwable ignored) {
            nativeLoaded = false;
        }
    }

    private static native long nativeInit(String modelPath);
    private static native String nativeTranscribe(long ctxPtr, float[] pcm16k, String lang, int threads);
    private static native void nativeFree(long ctxPtr);

    private LocalWhisperStt() {
    }

    public static boolean isNativeAvailable() {
        return nativeLoaded;
    }

    public static File getModelFile(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "whisper_models");
        return new File(dir, MODEL_FILENAME);
    }

    public static boolean isModelDownloaded(Context ctx) {
        if (ctx == null) return false;
        File f = getModelFile(ctx);
        return f.isFile() && f.length() >= MIN_VALID_BYTES;
    }

    public static boolean isReady(Context ctx) {
        return isNativeAvailable() && isModelDownloaded(ctx);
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
        new Thread(() -> {
            HttpURLConnection conn = null;
            File target = getModelFile(app);
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            File part = new File(parent, MODEL_FILENAME + ".part");
            try {
                URL url = new URL(MODEL_URL);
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
                try (InputStream in = new BufferedInputStream(conn.getInputStream(), 32768);
                     FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[32768];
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
                if (part.length() < MIN_VALID_BYTES) {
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
                if (listener != null) {
                    MAIN.post(() -> listener.onComplete(true, "Whisper Base (57MB) 준비 완료"));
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

    private static boolean ensureModelLoadedLocked(Context ctx) {
        if (!nativeLoaded) return false;
        if (nativeCtx != 0L) return true;
        File f = getModelFile(ctx);
        if (!f.isFile() || f.length() < MIN_VALID_BYTES) return false;
        nativeCtx = nativeInit(f.getAbsolutePath());
        return nativeCtx != 0L;
    }

    public static void unload() {
        synchronized (NATIVE_LOCK) {
            if (nativeCtx != 0L) {
                try {
                    nativeFree(nativeCtx);
                } catch (Throwable ignored) {
                }
                nativeCtx = 0L;
            }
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
            if (!ensureModelLoadedLocked(ctx)) {
                listening.set(false);
                MAIN.post(() -> cb.onError("Whisper 모델 로드 실패"));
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

            float noiseFloor = 0.008f;
            boolean inSpeech = false;
            int voicedStreak = 0;
            int silenceStreak = 0;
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

                float startThresh = Math.max(0.015f, noiseFloor * 2.6f);
                float endThresh = Math.max(0.011f, noiseFloor * 1.85f);

                if (!inSpeech) {
                    preRoll.addLast(fFrame);
                    while (preRoll.size() > PRE_ROLL_FRAMES) {
                        preRoll.removeFirst();
                    }
                    if (rms > startThresh) {
                        voicedStreak++;
                        if (voicedStreak >= START_SPEECH_FRAMES) {
                            inSpeech = true;
                            silenceStreak = 0;
                            speechVoicedCount = voicedStreak;
                            speechFrames.clear();
                            speechFrames.addAll(preRoll);
                            preRoll.clear();
                            MAIN.post(cb::onSpeechStart);
                        }
                    } else {
                        voicedStreak = 0;
                        // Smoothly adapt ambient noise floor
                        noiseFloor = noiseFloor * 0.96f + rms * 0.04f;
                        if (noiseFloor < 0.004f) noiseFloor = 0.004f;
                        if (noiseFloor > 0.032f) noiseFloor = 0.032f;
                    }
                } else {
                    speechFrames.add(fFrame);
                    if (rms > endThresh) {
                        silenceStreak = 0;
                        speechVoicedCount++;
                    } else {
                        silenceStreak++;
                    }

                    boolean reachedEnd = (silenceStreak >= END_SILENCE_FRAMES)
                            || (speechFrames.size() >= MAX_UTTERANCE_FRAMES);
                    if (reachedEnd) {
                        inSpeech = false;
                        voicedStreak = 0;
                        int voiced = speechVoicedCount;
                        speechVoicedCount = 0;
                        silenceStreak = 0;

                        if (voiced >= MIN_SPEECH_FRAMES) {
                            float[] pcm = flattenFrames(speechFrames);
                            speechFrames.clear();
                            MAIN.post(cb::onTranscribing);
                            submitDecode(ctx, pcm, lang, cb);
                        } else {
                            speechFrames.clear();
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

    private static float[] flattenFrames(List<float[]> frames) {
        int total = 0;
        for (float[] f : frames) total += f.length;
        float[] out = new float[total];
        int pos = 0;
        for (float[] f : frames) {
            System.arraycopy(f, 0, out, pos, f.length);
            pos += f.length;
        }
        return out;
    }

    private static void submitDecode(Context ctx, float[] pcm, String lang, TranscriptCallback cb) {
        decodeExec.execute(() -> {
            if (!listening.get()) return;
            String text = "";
            synchronized (NATIVE_LOCK) {
                if (ensureModelLoadedLocked(ctx)) {
                    int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
                    text = nativeTranscribe(nativeCtx, pcm, lang, threads);
                }
            }
            String clean = cleanTranscript(text);
            if (!clean.isEmpty() && listening.get()) {
                MAIN.post(() -> cb.onTranscript(clean));
            }
        });
    }

    private static String cleanTranscript(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        // Strip Whisper bracketed non-speech tokens like [BLANK_AUDIO], (음악), (박수)
        s = s.replaceAll("\\[[^\\]]*\\]", "").replaceAll("\\([^\\)]*\\)", "").trim();
        if (s.isEmpty()) return "";
        String low = s.toLowerCase(Locale.US);
        // Filter common Whisper silence hallucinations
        if (low.equals("you") || low.equals("thank you.") || low.equals("thanks for watching.")
                || low.equals("mbc 뉴스") || s.equals("시청해 주셔서 감사합니다.")
                || s.equals("구독과 좋아요") || s.equals("감사합니다.") || s.equals("고맙습니다.")) {
            return "";
        }
        // Ignore pure punctuation
        if (s.replaceAll("[\\p{Punct}\\s]+", "").isEmpty()) {
            return "";
        }
        return s;
    }
}
