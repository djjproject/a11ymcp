package com.djjproject.a11ymcp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Top-center Dynamic Island-style capsule overlay for Local LLM voice/vision control.
 * - Tap capsule: start single-shot voice recognition, or stop/cancel if listening/running.
 * - Expandable card underneath shows last 2 previous steps + active step, or a full readable answer card.
 */
public final class VoiceCommandOverlay {

    public static final String WINDOW_TITLE = "A11yMCP VoiceCommandOverlay";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static WindowManager wm;
    private static WindowManager.LayoutParams lp;
    private static LinearLayout rootView;
    private static LinearLayout pillBtn;
    private static TextView tvMicIcon;
    private static TextView tvPillLabel;
    private static TextView tvCloseBtn;
    private static TextView tvCaption;
    private static Context hostCtx;
    private static boolean showing = false;
    private static final AtomicInteger passthroughDepth = new AtomicInteger(0);
    private static volatile boolean touchPassthrough = false;
    private static volatile long ignoreTouchUntilMs = 0L;
    private static final ArrayDeque<String> captionHistory = new ArrayDeque<>();
    private static boolean lastCaptionTransient = false;

    private static final Runnable hideCaptionRunnable = () -> {
        if (tvCaption != null && VoiceCommandManager.getState() == VoiceCommandManager.State.IDLE) {
            tvCaption.setVisibility(View.GONE);
        }
    };

    private static final VoiceCommandManager.VoiceListener listener = new VoiceCommandManager.VoiceListener() {
        @Override
        public void onStateChanged(VoiceCommandManager.State state, String detail) {
            updateVisuals(state, detail);
        }

        @Override
        public void onPartialText(String text) {
            if (tvCaption == null || text == null || text.isEmpty()) return;
            MAIN.removeCallbacks(hideCaptionRunnable);
            if (tvPillLabel != null) {
                tvPillLabel.setText("“" + text + "”");
            }
            pushCaptionLine("“" + text + "”", true);
        }

        @Override
        public void onFinalCommand(String command) {
            if (tvCaption == null || command == null || command.isEmpty()) return;
            MAIN.removeCallbacks(hideCaptionRunnable);
            captionHistory.clear();
            lastCaptionTransient = false;
            if (tvPillLabel != null) {
                tvPillLabel.setText(command);
            }
            pushCaptionLine("▶ " + command, false);
        }

        @Override
        public void onAgentStep(int step, int maxSteps, String msg) {
            if (tvCaption == null) return;
            MAIN.removeCallbacks(hideCaptionRunnable);
            String m = msg != null ? msg.trim() : "";
            boolean isTransient = m.contains("화면을 보는 중") || m.contains("Watching screen") || m.contains("분석 중");
            pushCaptionLine("[" + step + "/" + maxSteps + "] " + m, isTransient);
        }

        @Override
        public void onAgentFinished(boolean ok, String summary) {
            if (tvCaption == null) return;
            MAIN.removeCallbacks(hideCaptionRunnable);
            String s = summary != null ? summary.trim() : "";
            if (s.length() > 60) {
                // Show full readable answer card below the top capsule (SkyDive style)
                captionHistory.clear();
                lastCaptionTransient = false;
                tvCaption.setMaxLines(10);
                tvCaption.setVisibility(View.VISIBLE);
                tvCaption.setText((ok ? "✓ " : "✗ ") + s);
                MAIN.postDelayed(hideCaptionRunnable, 9000L);
            } else {
                tvCaption.setMaxLines(6);
                pushCaptionLine((ok ? "✓ " : "✗ ") + s, false);
                MAIN.postDelayed(hideCaptionRunnable, 6000L);
            }
        }
    };

    private VoiceCommandOverlay() {
    }

    public static boolean isShowing() {
        return showing;
    }

    public static void setTemporarilyHidden(boolean hidden) {
        if (!showing || rootView == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (rootView != null) {
                rootView.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
            }
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        MAIN.post(() -> {
            try {
                if (rootView != null) {
                    rootView.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
                }
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(200L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean isHumanTouch(MotionEvent ev) {
        if (ev == null) return false;
        if (touchPassthrough || SystemClock.uptimeMillis() < ignoreTouchUntilMs) return false;
        if ((ev.getSource() & InputDevice.SOURCE_TOUCHSCREEN) != InputDevice.SOURCE_TOUCHSCREEN) return false;
        if (ev.getPointerCount() > 0 && ev.getTouchMajor(0) <= 0f && ev.getSize(0) <= 0f) return false;
        return true;
    }

    private static boolean applyPassthroughFlagOnMain(boolean enable) {
        if (!showing || wm == null || rootView == null || lp == null) return false;
        int prev = lp.flags;
        if (enable) {
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        if (lp.flags == prev) return false;
        try {
            wm.updateViewLayout(rootView, lp);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void setTouchPassthrough(boolean passthrough) {
        if (passthrough) {
            passthroughDepth.incrementAndGet();
            touchPassthrough = true;
            ignoreTouchUntilMs = Long.MAX_VALUE;
            if (!showing || rootView == null) return;
            if (Looper.myLooper() == Looper.getMainLooper()) {
                applyPassthroughFlagOnMain(true);
                return;
            }
            final boolean[] changed = new boolean[]{false};
            CountDownLatch latch = new CountDownLatch(1);
            MAIN.post(() -> {
                try {
                    changed[0] = applyPassthroughFlagOnMain(true);
                } finally {
                    latch.countDown();
                }
            });
            try {
                latch.await(200L, TimeUnit.MILLISECONDS);
                if (changed[0]) {
                    Thread.sleep(65L);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        } else {
            int rem = passthroughDepth.decrementAndGet();
            if (rem < 0) {
                passthroughDepth.set(0);
                rem = 0;
            }
            if (rem > 0) return;
            touchPassthrough = false;
            ignoreTouchUntilMs = SystemClock.uptimeMillis() + 600L;
            if (!showing || rootView == null) return;
            MAIN.post(() -> applyPassthroughFlagOnMain(false));
        }
    }

    public static boolean show(Context ctx) {
        if (ctx == null) return false;
        Context app = ctx.getApplicationContext();
        if (!VoiceCommandManager.hasAudioPermission(app)) {
            Toast.makeText(app, AppLanguage.wrap(app).getString(R.string.voice_cmd_perm_required), Toast.LENGTH_SHORT).show();
            return false;
        }
        int windowType;
        Context wmCtx;
        if (Build.VERSION.SDK_INT >= 26 && Settings.canDrawOverlays(app)) {
            windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            wmCtx = app;
        } else {
            McpAccessibilityService svc = McpAccessibilityService.getInstance();
            if (svc != null) {
                windowType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
                wmCtx = svc;
            } else {
                Toast.makeText(app, AppLanguage.wrap(app).getString(R.string.voice_cmd_overlay_perm_required), Toast.LENGTH_LONG).show();
                return false;
            }
        }

        MAIN.post(() -> {
            if (showing && rootView != null) {
                updateVisuals(VoiceCommandManager.getState(), "");
                return;
            }
            hostCtx = wmCtx;
            wm = (WindowManager) wmCtx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;

            final float d = wmCtx.getResources().getDisplayMetrics().density;

            rootView = new LinearLayout(wmCtx);
            rootView.setOrientation(LinearLayout.VERTICAL);
            rootView.setGravity(Gravity.END);
            rootView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

            // Top Dynamic Island-style capsule bar
            pillBtn = new LinearLayout(wmCtx);
            pillBtn.setOrientation(LinearLayout.HORIZONTAL);
            pillBtn.setGravity(Gravity.CENTER_VERTICAL);
            pillBtn.setPadding((int) (14 * d), (int) (8 * d), (int) (10 * d), (int) (8 * d));
            pillBtn.setElevation(8 * d);

            tvMicIcon = new TextView(wmCtx);
            tvMicIcon.setText("👁");
            tvMicIcon.setTextSize(14f);
            pillBtn.addView(tvMicIcon);

            tvPillLabel = new TextView(wmCtx);
            tvPillLabel.setTextSize(12.5f);
            tvPillLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvPillLabel.setTextColor(Color.WHITE);
            tvPillLabel.setSingleLine(true);
            tvPillLabel.setEllipsize(TextUtils.TruncateAt.END);
            tvPillLabel.setMaxWidth((int) (230 * d));
            LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lblLp.leftMargin = (int) (7 * d);
            pillBtn.addView(tvPillLabel, lblLp);

            tvCloseBtn = new TextView(wmCtx);
            tvCloseBtn.setText("✕");
            tvCloseBtn.setTextSize(12f);
            tvCloseBtn.setTextColor(0x99FFFFFF);
            tvCloseBtn.setPadding((int) (10 * d), (int) (2 * d), (int) (4 * d), (int) (2 * d));
            tvCloseBtn.setOnTouchListener((v, ev) -> {
                if (!isHumanTouch(ev)) return true;
                if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                    hide();
                }
                return true;
            });
            pillBtn.addView(tvCloseBtn);

            rootView.addView(pillBtn, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            // Expandable card directly BELOW the top capsule (for step history & Vision answer readout)
            tvCaption = new TextView(wmCtx);
            tvCaption.setTextSize(12.5f);
            tvCaption.setLineSpacing(2f * d, 1.0f);
            tvCaption.setTextColor(Color.WHITE);
            tvCaption.setMaxLines(6);
            tvCaption.setEllipsize(TextUtils.TruncateAt.END);
            tvCaption.setMaxWidth((int) (300 * d));
            tvCaption.setPadding((int) (14 * d), (int) (9 * d), (int) (14 * d), (int) (9 * d));
            GradientDrawable capBg = new GradientDrawable();
            capBg.setColor(0xF00E131E);
            capBg.setCornerRadius(16 * d);
            capBg.setStroke((int) (1 * d), 0x5538BDF8);
            tvCaption.setBackground(capBg);
            tvCaption.setElevation(6 * d);
            tvCaption.setVisibility(View.GONE);
            tvCaption.setOnTouchListener((v, ev) -> {
                if (!isHumanTouch(ev)) return true;
                if (ev.getActionMasked() == MotionEvent.ACTION_UP
                        && VoiceCommandManager.getState() == VoiceCommandManager.State.IDLE) {
                    tvCaption.setVisibility(View.GONE);
                }
                return true;
            });
            LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            capLp.topMargin = (int) (6 * d);
            rootView.addView(tvCaption, capLp);

            int statusBarH = (int) (34 * d);
            int resId = wmCtx.getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (resId > 0) {
                statusBarH = wmCtx.getResources().getDimensionPixelSize(resId);
            }

            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    windowType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.setTitle(WINDOW_TITLE);
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.x = (int) (10 * d);
            lp.y = statusBarH + (int) (120 * d);

            final float touchSlop = 18f * d;
            final boolean[] dragging = new boolean[]{false};
            final float[] downRawX = new float[1];
            final float[] downRawY = new float[1];
            final int[] startX = new int[1];
            final int[] startY = new int[1];

            pillBtn.setOnTouchListener((v, ev) -> {
                if (!isHumanTouch(ev)) return true;
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dragging[0] = false;
                        downRawX[0] = ev.getRawX();
                        downRawY[0] = ev.getRawY();
                        startX[0] = lp.x;
                        startY[0] = lp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = ev.getRawX() - downRawX[0];
                        float dy = ev.getRawY() - downRawY[0];
                        if (!dragging[0] && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragging[0] = true;
                        }
                        if (dragging[0] && wm != null && rootView != null) {
                            lp.x = Math.max(0, startX[0] - (int) dx);
                            lp.y = Math.max((int) (24 * d), startY[0] + (int) dy);
                            try {
                                wm.updateViewLayout(rootView, lp);
                            } catch (Throwable ignored) {
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (ev.getActionMasked() == MotionEvent.ACTION_UP && !dragging[0]) {
                            handlePillTap();
                        }
                        return true;
                    default:
                        return false;
                }
            });

            try {
                wm.addView(rootView, lp);
                showing = true;
                VoiceCommandManager.addListener(listener);
                updateVisuals(VoiceCommandManager.getState(), "");
            } catch (Throwable t) {
                rootView = null;
                showing = false;
            }
        });
        return true;
    }

    private static void handlePillTap() {
        if (hostCtx == null) return;
        VoiceCommandManager.State st = VoiceCommandManager.getState();
        if (st == VoiceCommandManager.State.LISTENING) {
            VoiceCommandManager.stopListeningOnly();
        } else if (st == VoiceCommandManager.State.RUNNING) {
            if (VoiceCommandManager.isContinuousActive()) {
                VoiceCommandManager.cancelAgentKeepListening(hostCtx);
            } else {
                VoiceCommandManager.stopAll();
            }
        } else {
            // IDLE or SPEAKING: if Local Whisper STT is ready & continuous mode is enabled, use true continuous VAD
            boolean useCont = VoiceCommandManager.isContinuousMode(hostCtx) && LocalWhisperStt.isReady(hostCtx);
            VoiceCommandManager.startListening(hostCtx, useCont);
        }
    }

    private static void pushCaptionLine(String line, boolean transientLine) {
        if (tvCaption == null || line == null || line.isEmpty()) return;
        tvCaption.setMaxLines(6);
        if (lastCaptionTransient && !captionHistory.isEmpty()) {
            captionHistory.removeLast();
        }
        captionHistory.addLast(line);
        while (captionHistory.size() > 3) {
            captionHistory.removeFirst();
        }
        lastCaptionTransient = transientLine;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int idx = 0;
        int total = captionHistory.size();
        for (String item : captionHistory) {
            if (idx > 0) sb.append("\n");
            int start = sb.length();
            sb.append(item);
            int color = (idx == total - 1) ? 0xFFFFFFFF : 0xA8CBD5E1;
            sb.setSpan(new ForegroundColorSpan(color), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            idx++;
        }
        tvCaption.setVisibility(View.VISIBLE);
        tvCaption.setText(sb);
    }

    public static void hide() {
        MAIN.post(() -> {
            MAIN.removeCallbacks(hideCaptionRunnable);
            VoiceCommandManager.removeListener(listener);
            VoiceCommandManager.stopAll();
            if (wm != null && rootView != null) {
                try {
                    wm.removeViewImmediate(rootView);
                } catch (Throwable ignored) {
                }
            }
            rootView = null;
            pillBtn = null;
            tvMicIcon = null;
            tvPillLabel = null;
            tvCloseBtn = null;
            tvCaption = null;
            captionHistory.clear();
            lastCaptionTransient = false;
            showing = false;
        });
    }

    private static void updateVisuals(VoiceCommandManager.State state, String detail) {
        if (!showing || pillBtn == null || tvPillLabel == null || hostCtx == null) return;
        Context lctx = AppLanguage.wrap(hostCtx);
        float d = hostCtx.getResources().getDisplayMetrics().density;

        int bgColor;
        boolean isVision = LocalLlmManager.isActiveModelVisionCapable(lctx);
        int strokeColor;
        String label;
        switch (state) {
            case LISTENING:
                bgColor = 0xF209192B;
                strokeColor = 0xFF38BDF8;
                label = lctx.getString(R.string.voice_cmd_pill_listening);
                tvMicIcon.setText("🎙️");
                break;
            case RUNNING:
                bgColor = 0xF21B1508;
                strokeColor = 0xFFF59E0B;
                label = (detail != null && !detail.trim().isEmpty())
                        ? detail.trim()
                        : lctx.getString(R.string.voice_cmd_pill_running);
                tvMicIcon.setText(isVision ? "👁" : "⚡");
                break;
            case SPEAKING:
                bgColor = 0xF2081F1A;
                strokeColor = 0xFF34D399;
                label = lctx.getString(R.string.voice_cmd_pill_speaking);
                tvMicIcon.setText("🔊");
                break;
            case IDLE:
            default:
                bgColor = 0xEB0B0F17;
                strokeColor = isVision ? 0x9938BDF8 : 0x7794A3B8;
                label = isVision ? "Vision · " + lctx.getString(R.string.voice_cmd_pill_ready)
                        : lctx.getString(R.string.voice_cmd_pill_ready);
                tvMicIcon.setText(isVision ? "👁" : "🎤");
                break;
        }

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(999 * d);
        bg.setStroke((int) (1.2f * d), strokeColor);
        pillBtn.setBackground(bg);
        tvPillLabel.setText(label);

        if (detail != null && !detail.isEmpty() && tvCaption != null && state == VoiceCommandManager.State.IDLE) {
            MAIN.removeCallbacks(hideCaptionRunnable);
            tvCaption.setVisibility(View.VISIBLE);
            tvCaption.setText(detail);
            MAIN.postDelayed(hideCaptionRunnable, 4000L);
        }
    }
}
