package com.djjproject.a11ymcp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import java.util.ArrayDeque;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Draggable floating voice command pill overlay that works over any app.
 * - Tap: start/stop voice command (uses Continuous Mode setting) or cancel running Local LLM Agent.
 * - Long-press: toggle Continuous Listening mode on the fly.
 * - Live caption bubble displays real-time STT partial results and agent step progress.
 */
public final class VoiceCommandOverlay {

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
            pushCaptionLine("“" + text + "”", true);
        }

        @Override
        public void onFinalCommand(String command) {
            if (tvCaption == null || command == null || command.isEmpty()) return;
            MAIN.removeCallbacks(hideCaptionRunnable);
            captionHistory.clear();
            lastCaptionTransient = false;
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
            pushCaptionLine((ok ? "✓ " : "✗ ") + (summary != null ? summary : ""), false);
            MAIN.postDelayed(hideCaptionRunnable, 6000L);
        }
    };

    private VoiceCommandOverlay() {
    }

    public static boolean isShowing() {
        return showing;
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

            tvCaption = new TextView(wmCtx);
            tvCaption.setTextSize(12f);
            tvCaption.setTextColor(Color.WHITE);
            tvCaption.setMaxLines(6);
            tvCaption.setEllipsize(TextUtils.TruncateAt.END);
            tvCaption.setMaxWidth((int) (275 * d));
            tvCaption.setPadding((int) (12 * d), (int) (7 * d), (int) (12 * d), (int) (7 * d));
            GradientDrawable capBg = new GradientDrawable();
            capBg.setColor(0xE8101622);
            capBg.setCornerRadius(14 * d);
            capBg.setStroke((int) (1 * d), 0x6638BDF8);
            tvCaption.setBackground(capBg);
            tvCaption.setVisibility(View.GONE);
            LinearLayout.LayoutParams capLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            capLp.bottomMargin = (int) (6 * d);
            rootView.addView(tvCaption, capLp);

            pillBtn = new LinearLayout(wmCtx);
            pillBtn.setOrientation(LinearLayout.HORIZONTAL);
            pillBtn.setGravity(Gravity.CENTER_VERTICAL);
            pillBtn.setPadding((int) (12 * d), (int) (9 * d), (int) (10 * d), (int) (9 * d));
            pillBtn.setElevation(6 * d);

            tvMicIcon = new TextView(wmCtx);
            tvMicIcon.setText("🎤");
            tvMicIcon.setTextSize(15f);
            pillBtn.addView(tvMicIcon);

            tvPillLabel = new TextView(wmCtx);
            tvPillLabel.setTextSize(12f);
            tvPillLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvPillLabel.setTextColor(Color.WHITE);
            tvPillLabel.setSingleLine(true);
            LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lblLp.leftMargin = (int) (6 * d);
            pillBtn.addView(tvPillLabel, lblLp);

            tvCloseBtn = new TextView(wmCtx);
            tvCloseBtn.setText("✕");
            tvCloseBtn.setTextSize(12f);
            tvCloseBtn.setTextColor(0xBBFFFFFF);
            tvCloseBtn.setPadding((int) (10 * d), (int) (2 * d), (int) (2 * d), (int) (2 * d));
            tvCloseBtn.setOnClickListener(v -> hide());
            pillBtn.addView(tvCloseBtn);

            rootView.addView(pillBtn, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    windowType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.x = (int) (14 * d);
            lp.y = (int) (260 * d);

            final float touchSlop = 10f * d;
            final boolean[] dragging = new boolean[]{false};
            final boolean[] longPressed = new boolean[]{false};
            final float[] downRawX = new float[1];
            final float[] downRawY = new float[1];
            final int[] startX = new int[1];
            final int[] startY = new int[1];
            final Runnable longPressRunnable = () -> {
                // Disabled: overlay button operates strictly in tap-to-listen single-shot mode.
            };

            pillBtn.setOnTouchListener((v, ev) -> {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dragging[0] = false;
                        longPressed[0] = false;
                        downRawX[0] = ev.getRawX();
                        downRawY[0] = ev.getRawY();
                        startX[0] = lp.x;
                        startY[0] = lp.y;
                        MAIN.removeCallbacks(longPressRunnable);
                        MAIN.postDelayed(longPressRunnable, 550L);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = ev.getRawX() - downRawX[0];
                        float dy = ev.getRawY() - downRawY[0];
                        if (!dragging[0] && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragging[0] = true;
                            MAIN.removeCallbacks(longPressRunnable);
                        }
                        if (dragging[0] && wm != null && rootView != null) {
                            lp.x = Math.max(0, startX[0] - (int) dx);
                            lp.y = Math.max((int) (40 * d), startY[0] + (int) dy);
                            try {
                                wm.updateViewLayout(rootView, lp);
                            } catch (Throwable ignored) {
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        MAIN.removeCallbacks(longPressRunnable);
                        if (ev.getActionMasked() == MotionEvent.ACTION_UP && !dragging[0] && !longPressed[0]) {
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
        } else if (st == VoiceCommandManager.State.RUNNING || st == VoiceCommandManager.State.SPEAKING) {
            VoiceCommandManager.stopAll();
        } else {
            VoiceCommandManager.setContinuousMode(hostCtx, false);
            VoiceCommandManager.startListening(hostCtx, false);
        }
    }

    private static void pushCaptionLine(String line, boolean transientLine) {
        if (tvCaption == null || line == null || line.isEmpty()) return;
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
        boolean cont = VoiceCommandManager.isContinuousMode(hostCtx);

        int bgColor;
        boolean isVision = LocalLlmManager.isActiveModelVisionCapable(lctx);
        int strokeColor;
        String label;
        switch (state) {
            case LISTENING:
                bgColor = 0xEB0C2A42;
                strokeColor = cont ? 0xFF22D3EE : 0xFF38BDF8;
                label = cont
                        ? lctx.getString(R.string.voice_cmd_pill_continuous)
                        : lctx.getString(R.string.voice_cmd_pill_listening);
                tvMicIcon.setText("🎙️");
                break;
            case RUNNING:
                bgColor = 0xEB2A1C0A;
                strokeColor = 0xFFF59E0B;
                label = lctx.getString(R.string.voice_cmd_pill_running);
                tvMicIcon.setText(isVision ? "👁" : "⚡");
                break;
            case SPEAKING:
                bgColor = 0xEB102A1E;
                strokeColor = 0xFF34D399;
                label = lctx.getString(R.string.voice_cmd_pill_speaking);
                tvMicIcon.setText("🔊");
                break;
            case IDLE:
            default:
                bgColor = 0xE6111827;
                strokeColor = cont ? 0x9922D3EE : 0x5594A3B8;
                label = cont
                        ? lctx.getString(R.string.voice_cmd_pill_ready_cont)
                        : lctx.getString(R.string.voice_cmd_pill_ready);
                tvMicIcon.setText(isVision ? "👁" : "🎤");
                break;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(22 * d);
        bg.setStroke((int) (1.5f * d), strokeColor);
        pillBtn.setBackground(bg);
        tvPillLabel.setText(isVision ? ("Vision · " + label) : label);

        if (detail != null && !detail.isEmpty() && tvCaption != null) {
            MAIN.removeCallbacks(hideCaptionRunnable);
            tvCaption.setVisibility(View.VISIBLE);
            tvCaption.setText(detail);
            if (state == VoiceCommandManager.State.IDLE) {
                MAIN.postDelayed(hideCaptionRunnable, 3200L);
            }
        }
    }
}
