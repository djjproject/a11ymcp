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

/**
 * Plays a warm two-note marimba chime (G5 -> C6, when ringer mode is normal)
 * and a single crisp haptic click when an automation task finishes. Enabled by default.
 */
public final class CompletionCueHelper {
    public static final String PREF_COMPLETION_CUE = "completion_cue_enabled";
    private static final long DEBOUNCE_MS = 1500L;
    private static final int SAMPLE_RATE = 44100;
    private static volatile long lastPlayMs = 0L;
    private static volatile short[] cachedPcm = null;

    private CompletionCueHelper() {
    }

    public static boolean isEnabled(Context ctx) {
        if (ctx == null) return true;
        return ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_COMPLETION_CUE, true);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_COMPLETION_CUE, enabled)
                .apply();
    }

    public static void play(Context rawCtx) {
        if (rawCtx == null || !isEnabled(rawCtx)) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastPlayMs < DEBOUNCE_MS) return;
        lastPlayMs = now;
        final Context ctx = rawCtx.getApplicationContext();

        // 1. Single crisp haptic click
        try {
            Vibrator vib = null;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) vib = vm.getDefaultVibrator();
            } else {
                vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vib != null && vib.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (vib.hasAmplitudeControl()) {
                        vib.vibrate(VibrationEffect.createWaveform(
                                new long[]{0L, 45L, 55L, 70L},
                                new int[]{0, 180, 0, 230},
                                -1));
                    } else {
                        vib.vibrate(VibrationEffect.createWaveform(
                                new long[]{0L, 50L, 55L, 75L},
                                -1));
                    }
                } else {
                    vib.vibrate(new long[]{0L, 50L, 55L, 75L}, -1);
                }
            }
        } catch (Throwable ignored) {
        }

        // 2. Warm two-note marimba chime (G5 -> C6) only in normal ringer mode on background thread
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && am.getRingerMode() == AudioManager.RINGER_MODE_NORMAL) {
                new Thread(() -> {
                    AudioTrack track = null;
                    try {
                        short[] pcm = getOrBuildPcm();
                        track = new AudioTrack.Builder()
                                .setAudioAttributes(new AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                        .build())
                                .setAudioFormat(new AudioFormat.Builder()
                                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                        .setSampleRate(SAMPLE_RATE)
                                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                        .build())
                                .setBufferSizeInBytes(pcm.length * 2)
                                .setTransferMode(AudioTrack.MODE_STATIC)
                                .build();
                        track.write(pcm, 0, pcm.length);
                        track.play();
                        Thread.sleep(550L);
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

    private static short[] getOrBuildPcm() {
        short[] existing = cachedPcm;
        if (existing != null) return existing;

        final int totalSamples = (int) (SAMPLE_RATE * 0.50); // 500ms = 22,050 samples
        double[] buf = new double[totalSamples];

        // Note 1: G5 (783.99 Hz), start 20ms, duration 230ms, amp 0.85, decay 11.0, h2 0.08, h3 0.02
        addMarimbaNote(buf, 0.020, 0.230, 783.99, 0.85, 11.0, 0.08, 0.02);
        // Note 2: C6 (1046.50 Hz), start 120ms, duration 350ms, amp 1.00, decay 8.5, h2 0.10, h3 0.02
        addMarimbaNote(buf, 0.120, 0.350, 1046.50, 1.00, 8.5, 0.10, 0.02);

        double peak = 0.0;
        for (double v : buf) {
            double a = Math.abs(v);
            if (a > peak) peak = a;
        }
        double scale = peak > 1e-9 ? (0.70 / peak) : 0.0;

        short[] pcm = new short[totalSamples];
        for (int i = 0; i < totalSamples; i++) {
            double norm = buf[i] * scale;
            double clamped = Math.max(-1.0, Math.min(1.0, norm));
            pcm[i] = (short) Math.round(clamped * Short.MAX_VALUE);
        }
        cachedPcm = pcm;
        return pcm;
    }

    private static void addMarimbaNote(
            double[] buf,
            double startSec,
            double durSec,
            double freqHz,
            double amp,
            double decay,
            double h2,
            double h3) {
        int startIdx = (int) Math.round(startSec * SAMPLE_RATE);
        int len = (int) Math.round(durSec * SAMPLE_RATE);
        double twoPi = 2.0 * Math.PI;
        double attackSec = 0.008;
        double fadeOutSec = 0.015;

        for (int j = 0; j < len; j++) {
            int idx = startIdx + j;
            if (idx >= buf.length) break;
            double t = j / (double) SAMPLE_RATE;

            double env;
            if (t < attackSec) {
                env = t / attackSec;
            } else {
                env = Math.exp(-decay * (t - attackSec));
            }
            double rem = durSec - t;
            if (rem < fadeOutSec) {
                env *= Math.max(0.0, rem / fadeOutSec);
            }

            double wave = Math.sin(twoPi * freqHz * t)
                    + h2 * Math.sin(twoPi * (freqHz * 2.0) * t) * Math.exp(-decay * 1.4 * t)
                    + h3 * Math.sin(twoPi * (freqHz * 3.0) * t) * Math.exp(-decay * 2.2 * t);
            buf[idx] += amp * env * wave;
        }
    }
}
