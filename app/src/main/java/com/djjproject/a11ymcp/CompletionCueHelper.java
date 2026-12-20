package com.djjproject.a11ymcp;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plays a refined stereo completion chime (Glass / Velvet / Pulse) when ringer mode is normal,
 * paired with a matching haptic pulse when an automation task finishes.
 */
public final class CompletionCueHelper {
    public static final String PREF_COMPLETION_CUE = "completion_cue_enabled";
    public static final String PREF_COMPLETION_SOUND = "completion_cue_sound";

    public static final String STYLE_GLASS = "glass";
    public static final String STYLE_VELVET = "velvet";
    public static final String STYLE_PULSE = "pulse";
    public static final String STYLE_OFF = "off";

    private static final long DEBOUNCE_MS = 1500L;
    private static final int SAMPLE_RATE = 44100;
    private static volatile long lastPlayMs = 0L;
    private static final ConcurrentHashMap<String, short[]> PCM_CACHE = new ConcurrentHashMap<>();

    private CompletionCueHelper() {
    }

    public static String normalizeStyle(String style) {
        if (STYLE_VELVET.equals(style)) return STYLE_VELVET;
        if (STYLE_PULSE.equals(style)) return STYLE_PULSE;
        if (STYLE_OFF.equals(style)) return STYLE_OFF;
        return STYLE_GLASS;
    }

    public static String getSoundStyle(Context ctx) {
        if (ctx == null) return STYLE_GLASS;
        android.content.SharedPreferences sp = ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE);
        if (sp.contains(PREF_COMPLETION_SOUND)) {
            return normalizeStyle(sp.getString(PREF_COMPLETION_SOUND, STYLE_GLASS));
        }
        return sp.getBoolean(PREF_COMPLETION_CUE, true) ? STYLE_GLASS : STYLE_OFF;
    }

    public static void setSoundStyle(Context ctx, String style) {
        if (ctx == null) return;
        String norm = normalizeStyle(style);
        boolean enabled = !STYLE_OFF.equals(norm);
        ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_COMPLETION_SOUND, norm)
                .putBoolean(PREF_COMPLETION_CUE, enabled)
                .apply();
    }

    public static boolean isEnabled(Context ctx) {
        return !STYLE_OFF.equals(getSoundStyle(ctx));
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        if (!enabled) {
            setSoundStyle(ctx, STYLE_OFF);
        } else {
            String cur = getSoundStyle(ctx);
            setSoundStyle(ctx, STYLE_OFF.equals(cur) ? STYLE_GLASS : cur);
        }
    }

    public static void play(Context rawCtx) {
        playInternal(rawCtx, null, false);
    }

    public static void playPreview(Context rawCtx, String style) {
        playInternal(rawCtx, normalizeStyle(style), true);
    }

    private static void playInternal(Context rawCtx, String overrideStyle, boolean bypassDebounce) {
        if (rawCtx == null) return;
        final String style = overrideStyle != null ? overrideStyle : getSoundStyle(rawCtx);
        if (STYLE_OFF.equals(style)) return;

        long now = SystemClock.elapsedRealtime();
        if (!bypassDebounce && now - lastPlayMs < DEBOUNCE_MS) return;
        lastPlayMs = now;
        final Context ctx = rawCtx.getApplicationContext();

        // 1. Style-matched haptic feedback
        try {
            Vibrator vib = null;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) vib = vm.getDefaultVibrator();
            } else {
                vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vib != null && vib.hasVibrator()) {
                long[] timings;
                int[] amps;
                if (STYLE_PULSE.equals(style)) {
                    timings = new long[]{0L, 70L, 65L, 125L};
                    amps = new int[]{0, 200, 0, 255};
                } else if (STYLE_VELVET.equals(style)) {
                    timings = new long[]{0L, 110L, 75L, 185L};
                    amps = new int[]{0, 175, 0, 235};
                } else {
                    timings = new long[]{0L, 85L, 75L, 145L};
                    amps = new int[]{0, 185, 0, 245};
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (vib.hasAmplitudeControl()) {
                        vib.vibrate(VibrationEffect.createWaveform(timings, amps, -1));
                    } else {
                        vib.vibrate(VibrationEffect.createWaveform(timings, -1));
                    }
                } else {
                    vib.vibrate(timings, -1);
                }
            }
        } catch (Throwable ignored) {
        }

        // 2. Stereo synthesized chime in normal ringer mode on background thread
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && am.getRingerMode() == AudioManager.RINGER_MODE_NORMAL) {
                new Thread(() -> {
                    AudioTrack track = null;
                    try {
                        short[] pcm = getOrBuildPcm(style);
                        int frames = pcm.length / 2;
                        long durationMs = (frames * 1000L) / SAMPLE_RATE;
                        track = new AudioTrack.Builder()
                                .setAudioAttributes(new AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                        .build())
                                .setAudioFormat(new AudioFormat.Builder()
                                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                        .setSampleRate(SAMPLE_RATE)
                                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                        .build())
                                .setBufferSizeInBytes(pcm.length * 2)
                                .setTransferMode(AudioTrack.MODE_STATIC)
                                .build();
                        track.write(pcm, 0, pcm.length);
                        track.play();
                        Thread.sleep(durationMs + 120L);
                    } catch (Throwable ignored) {
                    } finally {
                        if (track != null) {
                            try {
                                track.stop();
                            } catch (Throwable ignored) {
                            }
                            try {
                                track.release();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }, "completion-cue").start();
            }
        } catch (Throwable ignored) {
        }
    }

    private static short[] getOrBuildPcm(String style) {
        short[] cached = PCM_CACHE.get(style);
        if (cached != null) return cached;

        short[] built;
        if (STYLE_VELVET.equals(style)) {
            built = buildVelvetChord();
        } else if (STYLE_PULSE.equals(style)) {
            built = buildPulseBlip();
        } else {
            built = buildGlassChime();
        }
        PCM_CACHE.put(style, built);
        return built;
    }

    /**
     * Glass: Airy crystalline major-9th arpeggio (E5 -> B5 -> F#6) with delicate glass
     * overtones, subtle stereo width, and a soft reverberant shimmer tail (~780ms).
     */
    private static short[] buildGlassChime() {
        int frames = (int) (SAMPLE_RATE * 0.78);
        double[] left = new double[frames];
        double[] right = new double[frames];

        // Warm foundation E5 (659.25 Hz)
        addGlassTone(left, right, 0.010, 0.420, 659.25, 0.62, 6.2, -0.18);
        // Bright fifth B5 (987.77 Hz)
        addGlassTone(left, right, 0.075, 0.500, 987.77, 0.78, 5.2, 0.16);
        // Crystalline major-9th F#6 (1479.98 Hz)
        addGlassTone(left, right, 0.145, 0.580, 1479.98, 0.70, 4.6, 0.04);
        // Subtle octave shimmer E6 (1318.51 Hz) softly blooming under F#6
        addGlassTone(left, right, 0.145, 0.520, 1318.51, 0.24, 5.8, -0.12);

        applyAiryStereoReverb(left, right, 0.24);
        return masterStereoPcm(left, right, 0.66);
    }

    /**
     * Velvet: Lush Fender Rhodes-style rolled Cmaj9 chord (C5 -> E5 -> G5 -> B5 -> D6)
     * with soft tine attack and silky warm sustain (~860ms).
     */
    private static short[] buildVelvetChord() {
        int frames = (int) (SAMPLE_RATE * 0.86);
        double[] left = new double[frames];
        double[] right = new double[frames];

        addRhodesTone(left, right, 0.010, 0.620, 523.25, 0.65, 3.8, -0.25); // C5
        addRhodesTone(left, right, 0.048, 0.620, 659.25, 0.58, 3.9, 0.20);  // E5
        addRhodesTone(left, right, 0.088, 0.620, 783.99, 0.60, 4.0, -0.12); // G5
        addRhodesTone(left, right, 0.130, 0.640, 987.77, 0.64, 4.1, 0.24);  // B5
        addRhodesTone(left, right, 0.172, 0.640, 1174.66, 0.42, 4.5, 0.02); // D6

        applyAiryStereoReverb(left, right, 0.22);
        return masterStereoPcm(left, right, 0.65);
    }

    /**
     * Pulse: Ultra-clean minimalist two-step harmonic pluck (A5 -> E6 with warm A4 body),
     * crisp, modern, and unobtrusive (~440ms).
     */
    private static short[] buildPulseBlip() {
        int frames = (int) (SAMPLE_RATE * 0.44);
        double[] left = new double[frames];
        double[] right = new double[frames];

        // Step 1: A5 (880.0 Hz) + soft A4 body (440.0 Hz)
        addPluckTone(left, right, 0.008, 0.190, 880.00, 0.78, 13.5, -0.14);
        addPluckTone(left, right, 0.008, 0.170, 440.00, 0.25, 15.0, -0.05);
        // Step 2: E6 (1318.51 Hz) + subtle E5 body (659.25 Hz)
        addPluckTone(left, right, 0.082, 0.320, 1318.51, 0.88, 9.2, 0.14);
        addPluckTone(left, right, 0.082, 0.260, 659.25, 0.24, 11.0, 0.06);

        applyAiryStereoReverb(left, right, 0.15);
        return masterStereoPcm(left, right, 0.66);
    }

    private static void addGlassTone(
            double[] left, double[] right,
            double startSec, double durSec, double freqHz,
            double amp, double decay, double pan) {
        int startIdx = (int) Math.round(startSec * SAMPLE_RATE);
        int len = (int) Math.round(durSec * SAMPLE_RATE);
        double twoPi = 2.0 * Math.PI;
        double attackSec = 0.011;
        double fadeOutSec = 0.045;
        double gainL = Math.cos((pan + 1.0) * Math.PI * 0.25);
        double gainR = Math.sin((pan + 1.0) * Math.PI * 0.25);
        // Slight L/R detune (+/- 0.55 Hz) creates natural stereo sheen
        double fL = freqHz - 0.55;
        double fR = freqHz + 0.55;

        for (int j = 0; j < len; j++) {
            int idx = startIdx + j;
            if (idx >= left.length) break;
            double t = j / (double) SAMPLE_RATE;
            double env = smoothEnvelope(t, durSec, attackSec, fadeOutSec, decay);

            double h2Env = Math.exp(-decay * 1.9 * t);
            double bellEnv = Math.exp(-decay * 3.8 * t);
            double sL = Math.sin(twoPi * fL * t)
                    + 0.14 * Math.sin(twoPi * (fL * 2.0) * t) * h2Env
                    + 0.05 * Math.sin(twoPi * (fL * 2.756) * t) * bellEnv;
            double sR = Math.sin(twoPi * fR * t)
                    + 0.14 * Math.sin(twoPi * (fR * 2.0) * t) * h2Env
                    + 0.05 * Math.sin(twoPi * (fR * 2.756) * t) * bellEnv;

            left[idx] += amp * env * gainL * sL;
            right[idx] += amp * env * gainR * sR;
        }
    }

    private static void addRhodesTone(
            double[] left, double[] right,
            double startSec, double durSec, double freqHz,
            double amp, double decay, double pan) {
        int startIdx = (int) Math.round(startSec * SAMPLE_RATE);
        int len = (int) Math.round(durSec * SAMPLE_RATE);
        double twoPi = 2.0 * Math.PI;
        double attackSec = 0.014;
        double fadeOutSec = 0.060;
        double gainL = Math.cos((pan + 1.0) * Math.PI * 0.25);
        double gainR = Math.sin((pan + 1.0) * Math.PI * 0.25);
        double fL = freqHz - 0.45;
        double fR = freqHz + 0.45;

        for (int j = 0; j < len; j++) {
            int idx = startIdx + j;
            if (idx >= left.length) break;
            double t = j / (double) SAMPLE_RATE;
            double env = smoothEnvelope(t, durSec, attackSec, fadeOutSec, decay);

            // Subtle Rhodes tine ping (FM-like bright transient that melts into warm sine)
            double tineEnv = Math.exp(-26.0 * t);
            double warm2 = Math.exp(-decay * 1.6 * t);
            double trem = 1.0 + 0.03 * Math.sin(twoPi * 5.2 * t);
            double sL = Math.sin(twoPi * fL * t)
                    + 0.18 * Math.sin(twoPi * (fL * 2.0) * t) * warm2
                    + 0.09 * Math.sin(twoPi * (fL * 4.0) * t) * tineEnv;
            double sR = Math.sin(twoPi * fR * t)
                    + 0.18 * Math.sin(twoPi * (fR * 2.0) * t) * warm2
                    + 0.09 * Math.sin(twoPi * (fR * 4.0) * t) * tineEnv;

            left[idx] += amp * env * trem * gainL * sL;
            right[idx] += amp * env * trem * gainR * sR;
        }
    }

    private static void addPluckTone(
            double[] left, double[] right,
            double startSec, double durSec, double freqHz,
            double amp, double decay, double pan) {
        int startIdx = (int) Math.round(startSec * SAMPLE_RATE);
        int len = (int) Math.round(durSec * SAMPLE_RATE);
        double twoPi = 2.0 * Math.PI;
        double attackSec = 0.004;
        double fadeOutSec = 0.025;
        double gainL = Math.cos((pan + 1.0) * Math.PI * 0.25);
        double gainR = Math.sin((pan + 1.0) * Math.PI * 0.25);

        for (int j = 0; j < len; j++) {
            int idx = startIdx + j;
            if (idx >= left.length) break;
            double t = j / (double) SAMPLE_RATE;
            double env = smoothEnvelope(t, durSec, attackSec, fadeOutSec, decay);

            // Slight pitch settle (+0.4% -> 0%) for organic tactile pluck feel
            double phase = twoPi * freqHz * (t + 0.004 * (1.0 - Math.exp(-65.0 * t)) / 65.0);
            double wave = Math.sin(phase)
                    + 0.16 * Math.sin(phase * 2.0) * Math.exp(-decay * 2.0 * t)
                    + 0.05 * Math.sin(phase * 3.0) * Math.exp(-decay * 3.2 * t);

            left[idx] += amp * env * gainL * wave;
            right[idx] += amp * env * gainR * wave;
        }
    }

    private static double smoothEnvelope(
            double t, double durSec, double attackSec, double fadeOutSec, double decay) {
        double env;
        if (t < attackSec) {
            env = 0.5 * (1.0 - Math.cos(Math.PI * t / attackSec));
        } else {
            env = Math.exp(-decay * (t - attackSec));
        }
        double rem = durSec - t;
        if (rem < fadeOutSec) {
            double u = Math.max(0.0, rem / fadeOutSec);
            env *= 0.5 * (1.0 - Math.cos(Math.PI * u));
        }
        return env;
    }

    private static void applyAiryStereoReverb(double[] left, double[] right, double wet) {
        int n = left.length;
        double[] wetL = new double[n];
        double[] wetR = new double[n];
        int[] delaysL = new int[]{(int) (SAMPLE_RATE * 0.023), (int) (SAMPLE_RATE * 0.059), (int) (SAMPLE_RATE * 0.107)};
        int[] delaysR = new int[]{(int) (SAMPLE_RATE * 0.031), (int) (SAMPLE_RATE * 0.071), (int) (SAMPLE_RATE * 0.127)};
        double[] gains = new double[]{0.46, 0.28, 0.16};

        for (int i = 0; i < n; i++) {
            double sumL = 0.0;
            double sumR = 0.0;
            for (int k = 0; k < gains.length; k++) {
                int idxL = i - delaysL[k];
                if (idxL >= 0) {
                    sumL += (left[idxL] * 0.65 + right[idxL] * 0.35) * gains[k];
                }
                int idxR = i - delaysR[k];
                if (idxR >= 0) {
                    sumR += (right[idxR] * 0.65 + left[idxR] * 0.35) * gains[k];
                }
            }
            wetL[i] = sumL;
            wetR[i] = sumR;
        }
        // Gentle 1-pole low-pass on wet tail so reflections stay warm and silky
        double lpL = 0.0;
        double lpR = 0.0;
        for (int i = 0; i < n; i++) {
            lpL = lpL * 0.58 + wetL[i] * 0.42;
            lpR = lpR * 0.58 + wetR[i] * 0.42;
            left[i] += lpL * wet;
            right[i] += lpR * wet;
        }
    }

    private static short[] masterStereoPcm(double[] left, double[] right, double targetPeak) {
        int n = left.length;
        double peak = 0.0;
        for (int i = 0; i < n; i++) {
            double aL = Math.abs(left[i]);
            double aR = Math.abs(right[i]);
            if (aL > peak) peak = aL;
            if (aR > peak) peak = aR;
        }
        double scale = peak > 1e-9 ? (targetPeak / peak) : 0.0;
        double drive = 1.15;
        double normDiv = Math.tanh(drive);

        short[] pcm = new short[n * 2];
        for (int i = 0; i < n; i++) {
            double sL = Math.tanh(left[i] * scale * drive) / normDiv;
            double sR = Math.tanh(right[i] * scale * drive) / normDiv;
            pcm[i * 2] = (short) Math.round(Math.max(-1.0, Math.min(1.0, sL)) * Short.MAX_VALUE);
            pcm[i * 2 + 1] = (short) Math.round(Math.max(-1.0, Math.min(1.0, sR)) * Short.MAX_VALUE);
        }
        return pcm;
    }
}
