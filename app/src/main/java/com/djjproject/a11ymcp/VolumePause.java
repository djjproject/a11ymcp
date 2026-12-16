package com.djjproject.a11ymcp;

import android.content.Context;
import android.view.KeyEvent;

/**
 * State machine for the physical Volume Down triple-press killswitch.
 * Triggers pause when Volume Down is pressed and released 3 times within 1,200ms.
 */
public final class VolumePause {
    public static final String PREFS = ShizukuBridge.UI_PREFS;
    public static final String KEY_KILLSWITCH_ENABLED = "volume_down_killswitch";
    private static final long WINDOW_MS = 1200L;
    private static final int REQUIRED_PRESSES = 3;

    private int activeDeviceId = Integer.MIN_VALUE;
    private boolean waitingForUp = false;
    private int pressCount = 0;
    private long firstPressMs = 0L;

    public static boolean isKillswitchEnabled(Context ctx) {
        if (ctx == null) return false;
        return ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_KILLSWITCH_ENABLED, false);
    }

    public static void setKillswitchEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_KILLSWITCH_ENABLED, enabled)
                .apply();
    }

    public synchronized void reset() {
        activeDeviceId = Integer.MIN_VALUE;
        waitingForUp = false;
        pressCount = 0;
        firstPressMs = 0L;
    }

    public synchronized boolean onKeyEvent(KeyEvent event) {
        if (event == null || event.getKeyCode() != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return false;
        }
        int action = event.getAction();
        if (event.isCanceled() || (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() != 0)) {
            if (event.isCanceled()) {
                reset();
            }
            return false;
        }
        int devId = event.getDeviceId();
        if (activeDeviceId != devId) {
            reset();
            activeDeviceId = devId;
        }
        long now = event.getEventTime();
        if (action == KeyEvent.ACTION_DOWN) {
            if (pressCount == 0 || (now - firstPressMs) > WINDOW_MS) {
                pressCount = 0;
                firstPressMs = now;
            }
            waitingForUp = true;
            return false;
        }
        if (action == KeyEvent.ACTION_UP && waitingForUp) {
            waitingForUp = false;
            if ((now - firstPressMs) > WINDOW_MS) {
                pressCount = 1;
                firstPressMs = now;
                return false;
            }
            pressCount++;
            if (pressCount >= REQUIRED_PRESSES) {
                reset();
                return true;
            }
        }
        return false;
    }
}
