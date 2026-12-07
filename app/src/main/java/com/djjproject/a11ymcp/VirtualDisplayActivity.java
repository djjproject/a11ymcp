package com.djjproject.a11ymcp;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Rational;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

public class VirtualDisplayActivity extends Activity implements TextureView.SurfaceTextureListener {
    private int vdWidth = 720;
    private int vdHeight = 1560;
    private int vdDpi = 300;

    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private AspectTextureView textureView;
    private LinearLayout controlBar;
    private TextView tvInfo;
    private Surface vdSurface;
    private volatile boolean movingToMain = false;

    private static class AspectTextureView extends TextureView {
        private int ratioW = 720;
        private int ratioH = 1560;

        AspectTextureView(android.content.Context ctx) {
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

        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        int realW = Math.min(dm.widthPixels, dm.heightPixels);
        int realH = Math.max(dm.widthPixels, dm.heightPixels);
        if (realW > 0 && realH > 0) {
            vdWidth = Math.max(360, realW / 2);
            vdHeight = Math.max(640, Math.round(vdWidth * (realH / (float) realW)));
            vdDpi = Math.max(160, Math.round(dm.densityDpi * (vdWidth / (float) realW)));
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        textureView = new AspectTextureView(this);
        textureView.setAspectRatio(vdWidth, vdHeight);
        textureView.setSurfaceTextureListener(this);
        FrameLayout.LayoutParams tvLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER);
        root.addView(textureView, tvLp);

        textureView.setOnTouchListener((v, ev) -> {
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
        tvInfo.setText("가상 디스플레이 준비 중...");
        controlBar.addView(tvInfo);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        controlBar.addView(btnRow);

        Button btnPip = new Button(this);
        btnPip.setText("PiP 모드");
        btnPip.setOnClickListener(v -> enterPip());
        btnRow.addView(btnPip);

        Button btnMoveMain = new Button(this);
        btnMoveMain.setText("전체화면 꺼내기");
        btnMoveMain.setOnClickListener(v -> moveAppToMain());
        btnRow.addView(btnMoveMain);

        Button btnClose = new Button(this);
        btnClose.setText("종료");
        btnClose.setOnClickListener(v -> finish());
        btnRow.addView(btnClose);

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        root.addView(controlBar, barLp);

        setContentView(root);
    }

    public void enterPip() {
        int rw = vdWidth;
        int rh = vdHeight;
        // Android PiP requires aspect ratio within [1/2.39, 2.39]
        if (rh > rw * 2.35f) {
            rh = Math.round(rw * 2.35f);
        }
        PictureInPictureParams params = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(rw, rh))
                .build();
        enterPictureInPictureMode(params);
    }

    private void moveAppToMain() {
        movingToMain = true;
        exec.execute(() -> {
            String res = ShizukuBridge.moveToMainDisplay(this, "");
            runOnUiThread(() -> {
                Toast.makeText(this, "메인 화면 이동: " + res, Toast.LENGTH_SHORT).show();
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
        if (textureView != null) {
            textureView.post(() -> textureView.requestLayout());
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (textureView != null) {
            textureView.post(() -> textureView.requestLayout());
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
    public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture, int width, int height) {
        surfaceTexture.setDefaultBufferSize(vdWidth, vdHeight);
        vdSurface = new Surface(surfaceTexture);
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
                        tvInfo.setText("가상 디스플레이 실행 중 (displayId=" + did + ")");
                        if (autoPip) {
                            enterPip();
                        }
                    } else {
                        tvInfo.setText("가상 디스플레이 실패: " + obj.optString("error", res));
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> tvInfo.setText("오류: " + res));
            }
        });
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
        surface.setDefaultBufferSize(vdWidth, vdHeight);
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        new Thread(() -> ShizukuBridge.destroyVirtualDisplay(getApplicationContext())).start();
        if (vdSurface != null) {
            vdSurface.release();
            vdSurface = null;
        }
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surface) {
    }

    @Override
    protected void onDestroy() {
        new Thread(() -> ShizukuBridge.destroyVirtualDisplay(getApplicationContext())).start();
        exec.shutdownNow();
        super.onDestroy();
    }
}
