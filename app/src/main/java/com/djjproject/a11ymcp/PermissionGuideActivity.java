package com.djjproject.a11ymcp;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Rational;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Picture-in-Picture (PiP) onboarding guide that floats above Android System Settings
 * while the user enables Accessibility, Overlay, or Notification Listener permission,
 * then automatically returns to MainActivity once granted.
 */
public class PermissionGuideActivity extends Activity {
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    public static final String EXTRA_KIND = "guide_kind";
    public static final String KIND_ACCESSIBILITY = "accessibility";
    public static final String KIND_OVERLAY = "overlay";
    public static final String KIND_NOTIFICATION = "notification";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String kind = KIND_ACCESSIBILITY;
    private boolean launchedSettings = false;
    private boolean finished = false;
    private long startedAtMs = 0L;

    public static void launch(Context ctx, String kind) {
        if (ctx == null) return;
        try {
            Intent i = new Intent(ctx, PermissionGuideActivity.class);
            i.putExtra(EXTRA_KIND, kind);
            if (!(ctx instanceof Activity)) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            ctx.startActivity(i);
        } catch (Throwable t) {
            openSettingsDirect(ctx, kind);
        }
    }

    private static void openSettingsDirect(Context ctx, String kind) {
        try {
            Intent s = buildSettingsIntent(ctx, kind);
            if (!(ctx instanceof Activity)) {
                s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            ctx.startActivity(s);
        } catch (Throwable ignored) {
        }
    }

    private static Intent buildSettingsIntent(Context ctx, String kind) {
        if (KIND_OVERLAY.equals(kind)) {
            return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + ctx.getPackageName()));
        }
        if (KIND_NOTIFICATION.equals(kind)) {
            return new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        }
        Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        try {
            android.content.ComponentName cn = new android.content.ComponentName(
                    ctx.getPackageName(), McpAccessibilityService.class.getName());
            String flat = cn.flattenToString();
            Bundle args = new Bundle();
            args.putString(":settings:fragment_args_key", flat);
            intent.putExtra(":settings:fragment_args_key", flat);
            intent.putExtra(":settings:show_fragment_args", args);
        } catch (Throwable ignored) {
        }
        return intent;
    }

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (finished || isFinishing()) return;
            if (isPermissionGranted()) {
                finished = true;
                Toast.makeText(getApplicationContext(),
                        getString(R.string.pip_guide_granted_return), Toast.LENGTH_SHORT).show();
                try {
                    Intent back = new Intent(PermissionGuideActivity.this, MainActivity.class);
                    back.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(back);
                } catch (Throwable ignored) {
                }
                finish();
                return;
            }
            if (System.currentTimeMillis() - startedAtMs > 180_000L) {
                finished = true;
                finish();
                return;
            }
            handler.postDelayed(this, 500L);
        }
    };

    private boolean isPermissionGranted() {
        if (KIND_OVERLAY.equals(kind)) {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        }
        if (KIND_NOTIFICATION.equals(kind)) {
            String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            return flat != null && flat.contains(getPackageName());
        }
        return McpAccessibilityService.getInstance() != null;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String k = getIntent() != null ? getIntent().getStringExtra(EXTRA_KIND) : null;
        if (k != null && !k.isEmpty()) kind = k;
        startedAtMs = System.currentTimeMillis();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = dp(14);
        root.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#181C24"));
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), Color.parseColor("#3B82F6"));
        root.setBackground(bg);

        TextView tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.parseColor("#93C5FD"));
        tvTitle.setTextSize(13f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);

        TextView tvSteps = new TextView(this);
        tvSteps.setTextColor(Color.WHITE);
        tvSteps.setTextSize(12f);
        tvSteps.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(6);

        if (KIND_OVERLAY.equals(kind)) {
            tvTitle.setText(R.string.pip_guide_overlay_title);
            tvSteps.setText(R.string.pip_guide_overlay_steps);
        } else if (KIND_NOTIFICATION.equals(kind)) {
            tvTitle.setText(R.string.pip_guide_noti_title);
            tvSteps.setText(R.string.pip_guide_noti_steps);
        } else {
            tvTitle.setText(R.string.pip_guide_a11y_title);
            tvSteps.setText(R.string.pip_guide_a11y_steps);
        }

        root.addView(tvTitle);
        root.addView(tvSteps, slp);
        setContentView(root);

        if (!launchedSettings) {
            launchedSettings = true;
            handler.postDelayed(() -> {
                if (isFinishing()) return;
                enterPipSafe();
                try {
                    Intent s = buildSettingsIntent(this, kind);
                    s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(s);
                } catch (Throwable ignored) {
                }
            }, 120L);
        }
        handler.postDelayed(pollTask, 600L);
    }

    private void enterPipSafe() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                PictureInPictureParams.Builder b = new PictureInPictureParams.Builder()
                        .setAspectRatio(new Rational(16, 9));
                enterPictureInPictureMode(b.build());
                return;
            } catch (Throwable ignored) {
            }
        }
        // Fallback for devices with PiP disabled
        int toastRes = KIND_OVERLAY.equals(kind) ? R.string.pip_guide_overlay_steps
                : (KIND_NOTIFICATION.equals(kind) ? R.string.pip_guide_noti_steps : R.string.pip_guide_a11y_steps);
        Toast.makeText(getApplicationContext(), getString(toastRes), Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        finished = true;
        handler.removeCallbacks(pollTask);
        super.onDestroy();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
