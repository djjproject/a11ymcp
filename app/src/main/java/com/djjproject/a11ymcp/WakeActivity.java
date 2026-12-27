package com.djjproject.a11ymcp;

import android.app.Activity;
import android.content.Context;
import android.app.KeyguardManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Window;
import android.view.WindowManager;

/**
 * Short-lived transparent activity used as a fallback to wake the screen
 * on Android 13+ / Samsung One UI when background WakeLocks are ignored.
 */
public class WakeActivity extends Activity {
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable finishTask = this::finishQuietly;

    @SuppressWarnings("deprecation")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        Window win = getWindow();
        if (win != null) {
            win.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            boolean blackMode = EdgeLightingOverlay.isBlackModeEnabled(this);
            if (blackMode) {
                win.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
                WindowManager.LayoutParams lp = win.getAttributes();
                lp.screenBrightness = 0.01f;
                win.setAttributes(lp);
            } else {
                win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            }
        }
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && km != null && km.isKeyguardLocked() && !km.isDeviceLocked()) {
            try {
                km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                    @Override
                    public void onDismissSucceeded() {
                        handler.postDelayed(finishTask, 120L);
                    }

                    @Override
                    public void onDismissError() {
                        handler.postDelayed(finishTask, 120L);
                    }

                    @Override
                    public void onDismissCancelled() {
                        handler.postDelayed(finishTask, 120L);
                    }
                });
                return;
            } catch (Throwable ignored) {
            }
        }
        handler.postDelayed(finishTask, 120L);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(finishTask);
        super.onDestroy();
    }

    private void finishQuietly() {
        if (!isFinishing()) {
            finish();
            overridePendingTransition(0, 0);
        }
    }
}
