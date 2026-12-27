package com.djjproject.a11ymcp;

import android.app.Activity;
import android.content.Context;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.Rational;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

public class VirtualDisplayActivity extends Activity implements SurfaceHolder.Callback {
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    private static volatile VirtualDisplayActivity activeInstance;
    private int vdWidth = 720;
    private int vdHeight = 1560;
    private int vdDpi = 300;

    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private AspectSurfaceView surfaceView;
    private LinearLayout controlBar;
    private TextView tvInfo;
    private Surface vdSurface;
    private volatile boolean movingToMain = false;

    private static class AspectSurfaceView extends SurfaceView {
        private int ratioW = 720;
        private int ratioH = 1560;

        AspectSurfaceView(android.content.Context ctx) {
            super(ctx);
        }

        void setAspectRatio(int w, int h) {
            if (w > 0 && h > 0) {
                ratioW = w;
                ratioH = h;
                requestLayout();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int h = MeasureSpec.getSize(heightMeasureSpec);
            if (w <= 0 || h <= 0) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                return;
            }
            if (w * ratioH > h * ratioW) {
                w = Math.round(h * (ratioW / (float) ratioH));
            } else {
                h = Math.round(w * (ratioH / (float) ratioW));
            }
            setMeasuredDimension(w, h);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        activeInstance = this;

        boolean desktopMode = getIntent() != null && getIntent().hasExtra("desktop_mode")
                ? getIntent().getBooleanExtra("desktop_mode", false)
                : ShizukuBridge.isDesktopVirtualDisplay(this);

        if (desktopMode) {
            vdWidth = 1920;
            vdHeight = 1080;
            vdDpi = 240;
        } else {
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            int realW = Math.min(dm.widthPixels, dm.heightPixels);
            int realH = Math.max(dm.widthPixels, dm.heightPixels);
            if (realW > 0 && realH > 0) {
                vdWidth = realW;
                vdHeight = realH;
                vdDpi = Math.max(160, dm.densityDpi);
            }
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        surfaceView = new AspectSurfaceView(this);
        surfaceView.setAspectRatio(vdWidth, vdHeight);
        surfaceView.getHolder().addCallback(this);
        FrameLayout.LayoutParams tvLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER);
        root.addView(surfaceView, tvLp);

        surfaceView.setOnTouchListener((v, ev) -> {
            if (isInPictureInPictureMode()) {
                return false;
            }
            if (ev.getAction() == MotionEvent.ACTION_UP) {
                int vd = ShizukuBridge.getVirtualDisplayId();
                if (vd > 0 && v.getWidth() > 0 && v.getHeight() > 0) {
                    int x = Math.round(ev.getX() * vdWidth / v.getWidth());
                    int y = Math.round(ev.getY() * vdHeight / v.getHeight());
                    exec.execute(() -> ShizukuBridge.execShell(this, "input -d " + vd + " tap " + x + " " + y));
                }
            }
            return true;
        });

        controlBar = new LinearLayout(this);
        controlBar.setOrientation(LinearLayout.VERTICAL);
        controlBar.setBackgroundColor(0xAA000000);
        int pad = Math.round(10 * getResources().getDisplayMetrics().density);
        controlBar.setPadding(pad, pad, pad, pad);

        tvInfo = new TextView(this);
        tvInfo.setTextColor(Color.WHITE);
        tvInfo.setText(R.string.vd_preparing);
        controlBar.addView(tvInfo);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        controlBar.addView(btnRow);

        Button btnPip = new Button(this);
        btnPip.setText(R.string.vd_pip_mode);
        btnPip.setOnClickListener(v -> enterPip());
        btnRow.addView(btnPip);

        Button btnMoveMain = new Button(this);
        btnMoveMain.setText(R.string.vd_move_fullscreen);
        btnMoveMain.setOnClickListener(v -> moveAppToMain());
        btnRow.addView(btnMoveMain);

        Button btnClose = new Button(this);
        btnClose.setText(R.string.vd_close);
        btnClose.setOnClickListener(v -> finish());
        btnRow.addView(btnClose);

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        root.addView(controlBar, barLp);

        setContentView(root);
    }

    private PictureInPictureParams buildPipParams() {
        int rw = vdWidth;
        int rh = vdHeight;
        // Android PiP requires aspect ratio within [1/2.39, 2.39]
        if (rh > rw * 2.35f) {
            rh = Math.round(rw * 2.35f);
        }
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(rw, rh));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setSeamlessResizeEnabled(true);
        }
        if (!isInPictureInPictureMode() && surfaceView != null
                && surfaceView.getWidth() > 0 && surfaceView.getHeight() > 0) {
            Rect hint = new Rect();
            if (surfaceView.getGlobalVisibleRect(hint) && hint.width() > 0 && hint.height() > 0) {
                b.setSourceRectHint(hint);
            }
        }
        return b.build();
    }

    public void enterPip() {
        enterPictureInPictureMode(buildPipParams());
    }

    private void savePipBoundsIfInPip() {
        if (!isInPictureInPictureMode()) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Rect bounds = getWindowManager().getCurrentWindowMetrics().getBounds();
            if (bounds.width() > 0 && bounds.height() > 0) {
                getSharedPreferences("a11y_mcp_ui", MODE_PRIVATE).edit()
                        .putInt("pip_left", bounds.left)
                        .putInt("pip_top", bounds.top)
                        .putInt("pip_right", bounds.right)
                        .putInt("pip_bottom", bounds.bottom)
                        .apply();
            }
        }
    }

    private void moveAppToMain() {
        movingToMain = true;
        exec.execute(() -> {
            String res = ShizukuBridge.moveToMainDisplay(this, "");
            runOnUiThread(() -> {
                Toast.makeText(this, getString(R.string.vd_move_main_fmt, res), Toast.LENGTH_SHORT).show();
                finish();
            });
        });
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        if (controlBar != null) {
            controlBar.setVisibility(isInPictureInPictureMode ? View.GONE : View.VISIBLE);
        }
        if (isInPictureInPictureMode) {
            getWindow().getDecorView().post(this::savePipBoundsIfInPip);
        }
        if (surfaceView != null) {
            surfaceView.post(() -> surfaceView.requestLayout());
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (isInPictureInPictureMode()) {
            getWindow().getDecorView().post(this::savePipBoundsIfInPip);
        }
        if (surfaceView != null) {
            surfaceView.post(() -> surfaceView.requestLayout());
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!movingToMain && ShizukuBridge.getVirtualDisplayId() > 0) {
            enterPip();
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        holder.setFixedSize(vdWidth, vdHeight);
        vdSurface = holder.getSurface();
        exec.execute(() -> {
            String res = ShizukuBridge.createVirtualDisplay(this, vdWidth, vdHeight, vdDpi, vdSurface);
            String launchPkg = getIntent() != null ? getIntent().getStringExtra("launch_pkg") : null;
            boolean autoPip = getIntent() != null && getIntent().getBooleanExtra("enter_pip", false);
            try {
                JSONObject obj = new JSONObject(res);
                boolean ok = obj.optBoolean("ok", false);
                int did = obj.optInt("display_id", -1);
                if (ok && launchPkg != null && !launchPkg.isEmpty()) {
                    ShizukuBridge.launchOnVirtualDisplay(this, launchPkg, "");
                }
                runOnUiThread(() -> {
                    if (ok) {
                        tvInfo.setText(getString(R.string.vd_running_fmt, did, obj.optString("ime_policy", "?")));
                        if (autoPip) {
                            enterPip();
                        }
                    } else {
                        tvInfo.setText(getString(R.string.vd_failure_fmt, obj.optString("error", res)));
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> tvInfo.setText(getString(R.string.vd_error_fmt, res)));
            }
        });
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        // Keep fixed VirtualDisplay buffer size (vdWidth x vdHeight); SurfaceFlinger scales to SurfaceView bounds.
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        ShizukuBridge.destroyVirtualDisplay(getApplicationContext());
        vdSurface = null;
    }

    public static String captureScreenshotBase64() {
        VirtualDisplayActivity inst = activeInstance;
        if (inst == null || inst.vdSurface == null || !inst.vdSurface.isValid()) {
            return null;
        }
        int srcW = inst.vdWidth > 0 ? inst.vdWidth : 720;
        int srcH = inst.vdHeight > 0 ? inst.vdHeight : 1560;
        float scale = 1.0f;
        int maxDim = Math.max(srcW, srcH);
        if (maxDim > 1280) {
            scale = 1280f / maxDim;
        }
        int capW = Math.max(1, Math.round(srcW * scale));
        int capH = Math.max(1, Math.round(srcH * scale));
        Bitmap bmp = Bitmap.createBitmap(capW, capH, Bitmap.Config.ARGB_8888);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean(false);
        try {
            PixelCopy.request(inst.vdSurface, bmp, copyResult -> {
                ok.set(copyResult == PixelCopy.SUCCESS);
                latch.countDown();
            }, new Handler(Looper.getMainLooper()));
            latch.await(3, TimeUnit.SECONDS);
            if (ok.get()) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.PNG, 90, baos);
                return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                bmp.recycle();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    @Override
    protected void onDestroy() {
        if (activeInstance == this) {
            activeInstance = null;
        }
        ShizukuBridge.destroyVirtualDisplay(getApplicationContext());
        exec.shutdownNow();
        super.onDestroy();
    }
}
