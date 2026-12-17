package com.djjproject.a11ymcp;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

/**
 * Plays a short clear completion chime (when ringer mode is normal) and a single
 * crisp haptic click when an automation task finishes. Enabled by default.
 */
public final class CompletionCueHelper {
    public static final String PREF_COMPLETION_CUE = "completion_cue_enabled";
    private static final long DEBOUNCE_MS = 1500L;
    private static volatile long lastPlayMs = 0L;
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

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
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK));
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createOneShot(25L, VibrationEffect.DEFAULT_AMPLITUDE));
                }
            }
        } catch (Throwable ignored) {
        }

        // 2. Short clear notification tone only in normal ringer mode
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && am.getRingerMode() == AudioManager.RINGER_MODE_NORMAL) {
                final ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45);
                tg.startTone(ToneGenerator.TONE_PROP_ACK, 120);
                mainHandler.postDelayed(() -> {
                    try {
                        tg.release();
                    } catch (Throwable ignored) {
                    }
                }, 200L);
            }
        } catch (Throwable ignored) {
        }
    }
}
