package com.djjproject.a11ymcp;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Real-time voice command controller backed by Android SpeechRecognizer (preferring on-device STT)
 * with optional continuous listening loop, optional wake word filter, and optional TTS summary readout.
 */
public final class VoiceCommandManager {

    public enum State {
        IDLE,
        LISTENING,
        RUNNING,
        SPEAKING
    }

    public interface VoiceListener {
        void onStateChanged(State state, String detail);
        void onPartialText(String text);
        void onFinalCommand(String command);
        void onAgentStep(int step, int maxSteps, String msg);
        void onAgentFinished(boolean ok, String summary);
    }

    private static final String PREFS_NAME = "a11ymcp_ui_prefs";
    private static final String PREF_VOICE_CONTINUOUS = "llm_voice_continuous";
    private static final String PREF_VOICE_TTS = "llm_voice_tts";
    private static final String PREF_VOICE_WAKE_WORD = "llm_voice_wake_word";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<VoiceListener> listeners = new CopyOnWriteArrayList<>();

    private static SpeechRecognizer recognizer;
    private static TextToSpeech tts;
    private static boolean ttsReady = false;
    private static Context appCtx;

    private static volatile State currentState = State.IDLE;
    private static volatile boolean sessionActive = false;
    private static volatile boolean continuousSession = false;
    private static volatile boolean usingLocalWhisper = false;
    private static final AtomicInteger commandEpoch = new AtomicInteger(0);
    private static final AtomicInteger recognizerGen = new AtomicInteger(0);
    private static boolean preferStandardFallback = false;
    private static boolean readyFiredForGen = false;
    private static Runnable readyWatchdogRunnable;
    private static int consecutiveErrors = 0;

    private static final Runnable restartRunnable = () -> {
        if (!sessionActive || !continuousSession || appCtx == null) return;
        if (currentState == State.SPEAKING) return;
        startRecognizerInternal(appCtx);
    };

    private VoiceCommandManager() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isContinuousMode(Context ctx) {
        return prefs(ctx).getBoolean(PREF_VOICE_CONTINUOUS, false);
    }

    public static void setContinuousMode(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(PREF_VOICE_CONTINUOUS, enabled).apply();
        if (!enabled) {
            continuousSession = false;
        }
    }

    public static boolean isTtsEnabled(Context ctx) {
        return prefs(ctx).getBoolean(PREF_VOICE_TTS, true);
    }

    public static void setTtsEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(PREF_VOICE_TTS, enabled).apply();
        if (!enabled) {
            stopTts();
        }
    }

    public static String getWakeWord(Context ctx) {
        String w = prefs(ctx).getString(PREF_VOICE_WAKE_WORD, "");
        return w != null ? w.trim() : "";
    }

    public static void setWakeWord(Context ctx, String wakeWord) {
        prefs(ctx).edit().putString(PREF_VOICE_WAKE_WORD, wakeWord != null ? wakeWord.trim() : "").apply();
    }

    public static State getState() {
        return currentState;
    }

    public static boolean isActive() {
        return sessionActive || currentState != State.IDLE;
    }

    public static boolean isContinuousActive() {
        return sessionActive && continuousSession;
    }

    public static boolean hasAudioPermission(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    public static void addListener(VoiceListener l) {
        if (l != null && !listeners.contains(l)) {
            listeners.add(l);
        }
    }

    public static void removeListener(VoiceListener l) {
        if (l != null) {
            listeners.remove(l);
        }
    }

    public static void startListening(Context ctx, boolean continuous) {
        if (ctx == null) return;
        appCtx = ctx.getApplicationContext();
        if (!hasAudioPermission(appCtx)) {
            notifyState(State.IDLE, AppLanguage.wrap(appCtx).getString(R.string.voice_cmd_perm_required));
            return;
        }
        if (LocalLlmAgent.isRunning()) {
            commandEpoch.incrementAndGet();
            LocalLlmAgent.cancel();
        }
        MAIN.post(() -> {
            MAIN.removeCallbacks(restartRunnable);
            stopTts();
            sessionActive = true;
            continuousSession = continuous;
            consecutiveErrors = 0;
            preferStandardFallback = false;
            if (continuous && LocalWhisperStt.isReady(appCtx)) {
                startLocalWhisperContinuousLocked(appCtx);
            } else {
                usingLocalWhisper = false;
                LocalWhisperStt.stopContinuous();
                VoiceListenService.stop(appCtx);
                startRecognizerInternal(appCtx);
            }
        });
    }

    public static void stopAll() {
        MAIN.post(() -> {
            MAIN.removeCallbacks(restartRunnable);
            sessionActive = false;
            continuousSession = false;
            usingLocalWhisper = false;
            consecutiveErrors = 0;
            LocalWhisperStt.stopContinuous();
            if (appCtx != null) VoiceListenService.stop(appCtx);
            destroyRecognizerLocked();
            stopTts();
            if (LocalLlmAgent.isRunning()) {
                LocalLlmAgent.cancel();
            }
            notifyState(State.IDLE, "");
        });
    }

    public static void cancelAgentKeepListening(Context ctx) {
        MAIN.post(() -> {
            commandEpoch.incrementAndGet();
            if (LocalLlmAgent.isRunning()) {
                LocalLlmAgent.cancel();
            }
            stopTts();
            if (sessionActive && continuousSession) {
                notifyState(State.LISTENING, usingLocalWhisper && ctx != null
                        ? "중단됨 · " + LocalWhisperStt.getEngineDisplayName(ctx) + " 상시 대기 중"
                        : "중단됨 · 대기 중");
            } else {
                notifyState(State.IDLE, "");
            }
        });
    }

    public static void stopListeningOnly() {
        MAIN.post(() -> {
            MAIN.removeCallbacks(restartRunnable);
            sessionActive = false;
            continuousSession = false;
            usingLocalWhisper = false;
            consecutiveErrors = 0;
            LocalWhisperStt.stopContinuous();
            if (appCtx != null) VoiceListenService.stop(appCtx);
            destroyRecognizerLocked();
            if (!LocalLlmAgent.isRunning()) {
                notifyState(State.IDLE, "");
            }
        });
    }

    private static Locale resolveLocale(Context ctx) {
        String lang = AppLanguage.get(ctx);
        if (AppLanguage.KOREAN.equals(lang)) {
            return Locale.KOREA;
        }
        if (AppLanguage.ENGLISH.equals(lang)) {
            return Locale.US;
        }
        Locale def = Locale.getDefault();
        return def != null ? def : Locale.KOREA;
    }

    private static void cancelReadyWatchdog() {
        if (readyWatchdogRunnable != null) {
            MAIN.removeCallbacks(readyWatchdogRunnable);
            readyWatchdogRunnable = null;
        }
    }

    private static void destroyRecognizerLocked() {
        cancelReadyWatchdog();
        recognizerGen.incrementAndGet();
        readyFiredForGen = false;
        if (recognizer != null) {
            SpeechRecognizer old = recognizer;
            recognizer = null;
            try {
                old.setRecognitionListener(null);
            } catch (Throwable ignored) {
            }
            try {
                old.cancel();
            } catch (Throwable ignored) {
            }
            try {
                old.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void startLocalWhisperContinuousLocked(Context ctx) {
        destroyRecognizerLocked();
        usingLocalWhisper = true;
        VoiceListenService.start(ctx);
        String lang = AppLanguage.ENGLISH.equals(AppLanguage.get(ctx)) ? "en" : "ko";
        notifyState(State.LISTENING, LocalWhisperStt.getEngineDisplayName(ctx) + " 상시 대기 중");
        LocalWhisperStt.startContinuous(ctx, lang, new LocalWhisperStt.TranscriptCallback() {
            @Override
            public void onSpeechStart() {
                if (!sessionActive || !usingLocalWhisper) return;
                boolean busy = LocalLlmAgent.isRunning();
                if (!busy) {
                    LocalLlmAgent.preCaptureScreenAsync(ctx);
                }
                String msg = busy ? "🎙️ 새 명령 듣는 중..." : "🎙️ 듣는 중...";
                for (VoiceListener l : listeners) {
                    try { l.onPartialText(msg); } catch (Throwable ignored) {}
                }
            }

            @Override
            public void onTranscribing() {
                if (!sessionActive || !usingLocalWhisper) return;
                String msg = LocalLlmAgent.isRunning() ? "⚡ 새 명령 변환 중..." : "⚡ 음성 변환 중...";
                for (VoiceListener l : listeners) {
                    try { l.onPartialText(msg); } catch (Throwable ignored) {}
                }
            }

            @Override
            public void onTranscript(String text) {
                if (!sessionActive || !usingLocalWhisper) return;
                if (text == null || text.trim().isEmpty()) {
                    if (!LocalLlmAgent.isRunning()) {
                        notifyState(State.LISTENING, LocalWhisperStt.getEngineDisplayName(ctx) + " 상시 대기 중");
                    }
                    return;
                }
                String spoken = text.trim();
                if (isStopCommand(spoken)) {
                    if (LocalLlmAgent.isRunning()) {
                        commandEpoch.incrementAndGet();
                        LocalLlmAgent.cancel();
                        notifyState(State.LISTENING, "중단됨 · " + LocalWhisperStt.getEngineDisplayName(ctx) + " 상시 대기 중");
                    }
                    return;
                }
                String cmd = applyWakeWordFilter(ctx, spoken);
                if (cmd == null || cmd.trim().isEmpty()) {
                    return;
                }
                if (LocalLlmAgent.isRunning()) {
                    commandEpoch.incrementAndGet();
                    LocalLlmAgent.cancel();
                }
                for (VoiceListener l : listeners) {
                    try { l.onFinalCommand(cmd); } catch (Throwable ignored) {}
                }
                executeVoiceAgentCommand(ctx, cmd);
            }

            @Override
            public void onError(String message) {
                if (!usingLocalWhisper) return;
                usingLocalWhisper = false;
                sessionActive = false;
                continuousSession = false;
                VoiceListenService.stop(ctx);
                notifyState(State.IDLE, "Whisper 오류: " + message);
            }
        });
    }

    private static void startRecognizerInternal(Context ctx) {
        destroyRecognizerLocked();
        Context lctx = AppLanguage.wrap(ctx);
        final boolean useOnDevice = !preferStandardFallback
                && Build.VERSION.SDK_INT >= 31
                && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx);
        try {
            if (useOnDevice) {
                recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx);
            } else if (SpeechRecognizer.isRecognitionAvailable(ctx)) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(ctx);
            }
        } catch (Throwable ignored) {
            recognizer = null;
        }
        if (recognizer == null) {
            try {
                recognizer = SpeechRecognizer.createSpeechRecognizer(ctx);
            } catch (Throwable ignored) {
            }
        }
        if (recognizer == null) {
            sessionActive = false;
            continuousSession = false;
            notifyState(State.IDLE, lctx.getString(R.string.voice_cmd_stt_unavailable));
            return;
        }

        final int myGen = recognizerGen.incrementAndGet();
        readyFiredForGen = false;
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                if (myGen != recognizerGen.get()) return;
                readyFiredForGen = true;
                cancelReadyWatchdog();
                consecutiveErrors = 0;
                if (LocalLlmAgent.isRunning()) {
                    return;
                }
                String wake = getWakeWord(ctx);
                String status = wake.isEmpty()
                        ? lctx.getString(continuousSession ? R.string.voice_cmd_listening_continuous : R.string.voice_cmd_listening)
                        : lctx.getString(R.string.voice_cmd_listening_wake_fmt, wake);
                if (!LocalLlmAgent.isRunning()) {
                notifyState(State.LISTENING, status);
            }
            }

            @Override
            public void onBeginningOfSpeech() {
                if (!LocalLlmAgent.isRunning()) {
                    LocalLlmAgent.preCaptureScreenAsync(ctx);
                }
            }

            @Override
            public void onRmsChanged(float rmsdB) {
            }

            @Override
            public void onBufferReceived(byte[] buffer) {
            }

            @Override
            public void onEndOfSpeech() {
            }

            @Override
            public void onError(int error) {
                if (myGen != recognizerGen.get()) return;
                destroyRecognizerLocked();
                if (!sessionActive) {
                    notifyState(State.IDLE, "");
                    return;
                }
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    sessionActive = false;
                    continuousSession = false;
                    notifyState(State.IDLE, lctx.getString(R.string.voice_cmd_perm_required));
                    return;
                }
                if (continuousSession) {
                    consecutiveErrors++;
                    long delay = (error == SpeechRecognizer.ERROR_NO_MATCH
                            || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                            ? 350L
                            : Math.min(2000L, 450L * consecutiveErrors);
                    MAIN.removeCallbacks(restartRunnable);
                    MAIN.postDelayed(restartRunnable, delay);
                } else {
                    sessionActive = false;
                    String msg = (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                            ? lctx.getString(R.string.voice_cmd_no_speech)
                            : lctx.getString(R.string.voice_cmd_stt_error_fmt, error);
                    notifyState(State.IDLE, msg);
                }
            }

            @Override
            public void onResults(Bundle results) {
                if (myGen != recognizerGen.get()) return;
                destroyRecognizerLocked();
                ArrayList<String> matches = results != null
                        ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        : null;
                String spoken = (matches != null && !matches.isEmpty() && matches.get(0) != null)
                        ? matches.get(0).trim()
                        : "";
                if (spoken.isEmpty()) {
                    if (sessionActive && continuousSession) {
                        MAIN.postDelayed(restartRunnable, 350L);
                    } else {
                        sessionActive = false;
                        notifyState(State.IDLE, lctx.getString(R.string.voice_cmd_no_speech));
                    }
                    return;
                }

                String command = applyWakeWordFilter(ctx, spoken);
                if (command == null) {
                    // Utterance did not contain the configured wake word
                    notifyPartial(spoken);
                    if (sessionActive && continuousSession) {
                        String wake = getWakeWord(ctx);
                        notifyState(State.LISTENING, lctx.getString(R.string.voice_cmd_listening_wake_fmt, wake));
                        MAIN.postDelayed(restartRunnable, 350L);
                    } else {
                        sessionActive = false;
                        notifyState(State.IDLE, lctx.getString(R.string.voice_cmd_wake_missed_fmt, getWakeWord(ctx)));
                    }
                    return;
                }

                notifyPartial(command);
                if (isStopCommand(command)) {
                    commandEpoch.incrementAndGet();
                    stopTts();
                    if (LocalLlmAgent.isRunning()) {
                        LocalLlmAgent.cancel();
                    }
                    if (sessionActive && continuousSession) {
                        currentState = State.LISTENING;
                        notifyState(State.LISTENING, lctx.getString(R.string.voice_cmd_listening_continuous));
                        MAIN.removeCallbacks(restartRunnable);
                        MAIN.postDelayed(restartRunnable, 400L);
                    } else {
                        sessionActive = false;
                        notifyState(State.IDLE, "");
                    }
                    return;
                }
                for (VoiceListener l : listeners) {
                    try {
                        l.onFinalCommand(command);
                    } catch (Throwable ignored) {
                    }
                }
                if (LocalLlmAgent.isRunning()) {
                    commandEpoch.incrementAndGet();
                    stopTts();
                    LocalLlmAgent.cancel();
                    final String nextCmd = command;
                    MAIN.postDelayed(() -> executeVoiceAgentCommand(ctx, nextCmd), 250L);
                } else {
                    executeVoiceAgentCommand(ctx, command);
                }
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                ArrayList<String> partial = partialResults != null
                        ? partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        : null;
                if (partial != null && !partial.isEmpty() && partial.get(0) != null) {
                    String p = partial.get(0).trim();
                    if (!p.isEmpty()) {
                        notifyPartial(p);
                    }
                }
            }

            @Override
            public void onEvent(int eventType, Bundle params) {
            }
        });

        Locale loc = resolveLocale(ctx);
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, loc.toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.getPackageName());
        if (useOnDevice) {
            intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        }
        try {
            recognizer.startListening(intent);
            cancelReadyWatchdog();
            readyWatchdogRunnable = () -> {
                if (myGen != recognizerGen.get() || readyFiredForGen) return;
                destroyRecognizerLocked();
                if (!preferStandardFallback && useOnDevice && sessionActive && appCtx != null) {
                    preferStandardFallback = true;
                    startRecognizerInternal(appCtx);
                } else {
                    sessionActive = false;
                    continuousSession = false;
                    if (!LocalLlmAgent.isRunning()) {
                        notifyState(State.IDLE, lctx.getString(R.string.voice_cmd_stt_unavailable));
                    }
                }
            };
            MAIN.postDelayed(readyWatchdogRunnable, 3500L);
            String wake = getWakeWord(ctx);
            String status = wake.isEmpty()
                    ? lctx.getString(continuousSession ? R.string.voice_cmd_listening_continuous : R.string.voice_cmd_listening)
                    : lctx.getString(R.string.voice_cmd_listening_wake_fmt, wake);
            notifyState(State.LISTENING, status);
        } catch (Throwable t) {
            destroyRecognizerLocked();
            sessionActive = false;
            continuousSession = false;
            notifyState(State.IDLE, lctx.getString(R.string.voice_cmd_stt_unavailable));
        }
    }

    /**
     * Returns cleaned command if wake word is empty or matched; returns null if wake word is set and missed.
     */
    private static String applyWakeWordFilter(Context ctx, String spoken) {
        String wake = getWakeWord(ctx);
        if (wake.isEmpty()) {
            return spoken;
        }
        String lowerSpoken = spoken.toLowerCase(Locale.ROOT);
        String lowerWake = wake.toLowerCase(Locale.ROOT);
        int idx = lowerSpoken.indexOf(lowerWake);
        if (idx < 0) {
            return null;
        }
        String after = spoken.substring(idx + wake.length()).trim();
        // Strip leading punctuation or polite particle separator like "," or ":"
        while (!after.isEmpty() && (after.charAt(0) == ',' || after.charAt(0) == ':' || after.charAt(0) == '야' || after.charAt(0) == '아')) {
            if ((after.charAt(0) == '야' || after.charAt(0) == '아') && after.length() > 1 && after.charAt(1) != ' ') {
                break;
            }
            after = after.substring(1).trim();
        }
        return after.isEmpty() ? null : after;
    }

    private static boolean isStopCommand(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(Locale.ROOT)
                .replace(".", "").replace("!", "").replace("?", "").replace(" ", "");
        return "중지".equals(t) || "멈춰".equals(t) || "그만".equals(t) || "정지".equals(t)
                || "취소".equals(t) || "중단".equals(t)
                || "stop".equals(t) || "cancel".equals(t) || "halt".equals(t) || "pause".equals(t);
    }

    private static void executeVoiceAgentCommand(Context ctx, String goal) {
        final int myEpoch = commandEpoch.incrementAndGet();
        Context lctx = AppLanguage.wrap(ctx);
        notifyState(State.RUNNING, goal);
        // Keep microphone open in parallel during continuous mode so the user can barge in mid-action.
        if (sessionActive && continuousSession && !usingLocalWhisper) {
            MAIN.removeCallbacks(restartRunnable);
            MAIN.postDelayed(restartRunnable, 650L);
        }
        final int maxSteps = LocalLlmManager.getAgentMaxSteps(ctx);
        new Thread(() -> {
            if (LocalLlmAgent.isRunning()) {
                LocalLlmAgent.cancel();
                long waitEnd = android.os.SystemClock.uptimeMillis() + 10000L;
                while (LocalLlmAgent.isRunning() && android.os.SystemClock.uptimeMillis() < waitEnd) {
                    if (myEpoch != commandEpoch.get()) {
                        return;
                    }
                    try {
                        Thread.sleep(40L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
            if (myEpoch != commandEpoch.get()) {
                return;
            }
            JSONObject res = LocalLlmAgent.run(ctx, goal, maxSteps, 0.1f, (step, total, msg) -> {
                if (myEpoch != commandEpoch.get()) return;
                MAIN.post(() -> {
                    if (myEpoch != commandEpoch.get()) return;
                    for (VoiceListener l : listeners) {
                        try {
                            l.onAgentStep(step, total, msg);
                        } catch (Throwable ignored) {
                        }
                    }
                });
            });
            if (myEpoch != commandEpoch.get()) {
                return;
            }
            boolean ok = res != null && res.optBoolean("ok", false);
            String summary = res != null
                    ? res.optString("summary", res.optString("hint", res.optString("error", "")))
                    : "";
            if (summary.isEmpty()) {
                summary = lctx.getString(ok ? R.string.voice_cmd_done : R.string.common_failed);
            }
            final String finalSummary = summary;
            MAIN.post(() -> {
                if (myEpoch != commandEpoch.get()) {
                    return;
                }
                for (VoiceListener l : listeners) {
                    try {
                        l.onAgentFinished(ok, finalSummary);
                    } catch (Throwable ignored) {
                    }
                }
                boolean shouldResume = sessionActive && continuousSession;
                if (isTtsEnabled(ctx) && !finalSummary.isEmpty()) {
                    // Close barge-in mic while TTS speaks to prevent speaker echo feedback.
                    MAIN.removeCallbacks(restartRunnable);
                    destroyRecognizerLocked();
                    speakSummary(ctx, finalSummary, () -> {
                        if (myEpoch != commandEpoch.get()) return;
                        currentState = State.IDLE;
                        if (shouldResume && sessionActive && continuousSession) {
                            notifyState(State.LISTENING, usingLocalWhisper
                                    ? LocalWhisperStt.getEngineDisplayName(ctx) + " 상시 대기 중"
                                    : lctx.getString(R.string.voice_cmd_listening_continuous));
                            if (!usingLocalWhisper) {
                                MAIN.removeCallbacks(restartRunnable);
                                MAIN.postDelayed(restartRunnable, 400L);
                            }
                        } else {
                            sessionActive = false;
                            notifyState(State.IDLE, finalSummary);
                        }
                    });
                } else {
                    currentState = State.IDLE;
                    if (shouldResume && sessionActive && continuousSession) {
                        notifyState(State.LISTENING, usingLocalWhisper
                                ? LocalWhisperStt.getEngineDisplayName(ctx) + " 상시 대기 중"
                                : lctx.getString(R.string.voice_cmd_listening_continuous));
                        if (!usingLocalWhisper) {
                            MAIN.removeCallbacks(restartRunnable);
                            MAIN.postDelayed(restartRunnable, 450L);
                        }
                    } else {
                        sessionActive = false;
                        notifyState(State.IDLE, finalSummary);
                    }
                }
            });
        }, "voice-llm-agent").start();
    }

    private static void speakSummary(Context ctx, String text, Runnable onDone) {
        String clipped = text.length() > 160 ? text.substring(0, 160) : text;
        notifyState(State.SPEAKING, clipped);
        if (tts == null) {
            ttsReady = false;
            try {
                tts = new TextToSpeech(ctx.getApplicationContext(), status -> {
                    if (status == TextToSpeech.SUCCESS && tts != null) {
                        ttsReady = true;
                        tts.setLanguage(resolveLocale(ctx));
                        MAIN.post(() -> enqueueSpeak(clipped, onDone));
                    } else {
                        ttsReady = false;
                        if (onDone != null) MAIN.post(onDone);
                    }
                });
            } catch (Throwable t) {
                if (onDone != null) MAIN.post(onDone);
            }
            return;
        }
        if (ttsReady) {
            tts.setLanguage(resolveLocale(ctx));
            enqueueSpeak(clipped, onDone);
        } else {
            if (onDone != null) MAIN.post(onDone);
        }
    }

    private static void enqueueSpeak(String text, Runnable onDone) {
        if (tts == null || !ttsReady) {
            if (onDone != null) onDone.run();
            return;
        }
        final AtomicBoolean finished = new AtomicBoolean(false);
        final Runnable fireOnce = () -> {
            if (finished.compareAndSet(false, true) && onDone != null) {
                onDone.run();
            }
        };
        final long timeoutMs = Math.max(4000L, Math.min(12000L, (text != null ? text.length() : 0) * 140L));
        final Runnable watchdog = () -> fireOnce.run();
        final String uttId = "voice_agent_" + System.currentTimeMillis();
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {
            }

            @Override
            public void onDone(String utteranceId) {
                if (uttId.equals(utteranceId)) {
                    MAIN.removeCallbacks(watchdog);
                    MAIN.post(fireOnce);
                }
            }

            @Override
            public void onError(String utteranceId) {
                if (uttId.equals(utteranceId)) {
                    MAIN.removeCallbacks(watchdog);
                    MAIN.post(fireOnce);
                }
            }
        });
        try {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId);
            MAIN.postDelayed(watchdog, timeoutMs);
        } catch (Throwable t) {
            MAIN.removeCallbacks(watchdog);
            fireOnce.run();
        }
    }

    private static void stopTts() {
        if (tts != null) {
            try {
                tts.stop();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void notifyState(State state, String detail) {
        currentState = state;
        MAIN.post(() -> {
            for (VoiceListener l : listeners) {
                try {
                    l.onStateChanged(state, detail != null ? detail : "");
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static void notifyPartial(String text) {
        MAIN.post(() -> {
            for (VoiceListener l : listeners) {
                try {
                    l.onPartialText(text != null ? text : "");
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
