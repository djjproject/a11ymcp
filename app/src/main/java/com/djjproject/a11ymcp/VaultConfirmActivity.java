package com.djjproject.a11ymcp;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Dedicated FLAG_SECURE bottom-sheet confirmation dialog for blind secret fill requests.
 * Shows caller client name, secret key/label, resolved target app name + package, and
 * warns explicitly when filling into a non-password editable field.
 */
public class VaultConfirmActivity extends Activity {
    public static final String EXTRA_REQ_ID = "req_id";
    public static final String EXTRA_KEY = "vault_key";
    public static final String EXTRA_LABEL = "vault_label";
    public static final String EXTRA_TARGET_PKG = "vault_target_pkg";
    public static final String EXTRA_TARGET_APP = "vault_target_app";
    public static final String EXTRA_IS_PASSWORD_FIELD = "vault_is_password_field";
    public static final String EXTRA_CLIENT_NAME = "vault_client_name";

    private String reqId;
    private boolean resolved = false;
    private boolean visibleTracked = false;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        reqId = getIntent().getStringExtra(EXTRA_REQ_ID);
        SecretVaultStore.registerConfirmActivity(reqId, this);
        if (!SecretVaultStore.isConfirmActive(reqId)) {
            resolved = true;
            finish();
            return;
        }

        Window w = getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.BOTTOM;
            lp.dimAmount = 0.58f;
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setAttributes(lp);
        }

        String key = getIntent().getStringExtra(EXTRA_KEY);
        String label = getIntent().getStringExtra(EXTRA_LABEL);
        String targetPkg = getIntent().getStringExtra(EXTRA_TARGET_PKG);
        String targetApp = getIntent().getStringExtra(EXTRA_TARGET_APP);
        boolean isPasswordField = getIntent().getBooleanExtra(EXTRA_IS_PASSWORD_FIELD, true);
        String clientName = getIntent().getStringExtra(EXTRA_CLIENT_NAME);

        if (key == null) key = "";
        if (label == null) label = "";
        if (targetPkg == null) targetPkg = "";
        if (targetApp == null) targetApp = "";
        if (clientName == null || clientName.trim().isEmpty()) clientName = "MCP Client";

        String keyDisplay = label.isEmpty() ? key : (label + " (" + key + ")");
        String targetDisplay = (!targetApp.isEmpty() && !targetApp.equals(targetPkg))
                ? (targetApp + " (" + targetPkg + ")")
                : targetPkg;

        boolean isDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

        int colSurface = isDark ? 0xFF1D2026 : 0xFFFFFFFF;
        int colSurfaceAlt = isDark ? 0xFF252A33 : 0xFFEFF3FA;
        int colCardStroke = isDark ? 0xFF2E3440 : 0xFFE3E7EE;
        int colTextPrimary = isDark ? 0xFFE3E2E6 : 0xFF1F1F1F;
        int colTextSecondary = isDark ? 0xFFAAB0BC : 0xFF5E6368;
        int colPrimary = isDark ? 0xFFA8C7FA : 0xFF1A73E8;
        int colOnPrimary = isDark ? 0xFF062E6F : 0xFFFFFFFF;
        int colTonalBg = isDark ? 0xFF2B3447 : 0xFFD3E3FD;
        int colOnTonal = isDark ? 0xFFD3E3FD : 0xFF041E49;
        int colAmber = isDark ? 0xFFFDD663 : 0xFFB06000;
        int colAmberBg = isDark ? 0x26FDD663 : 0x1AB06000;
        int colDeclineBg = isDark ? 0xFF282D37 : 0xFFEFF3FA;
        int colDeclineStroke = isDark ? 0xFF3A4150 : 0xFFD0D7E2;
        int colHandle = isDark ? 0x33FFFFFF : 0x220F172A;
        int colRipple = isDark ? 0x33FFFFFF : 0x22000000;

        FrameLayout root = new FrameLayout(this);
        final int baseSidePad = dp(16);
        final int baseTopPad = dp(12);
        final int baseBottomPad = dp(24);
        root.setPadding(baseSidePad, baseTopPad, baseSidePad, baseBottomPad);
        root.setOnClickListener(v -> finishWithResult(false));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                int navBottom = 0;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    navBottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                } else {
                    @SuppressWarnings("deprecation")
                    int legacyBottom = insets.getSystemWindowInsetBottom();
                    navBottom = legacyBottom;
                }
                v.setPadding(baseSidePad, baseTopPad, baseSidePad, baseBottomPad + navBottom);
                return insets;
            });
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setPadding(dp(20), dp(12), dp(20), dp(20));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(colSurface);
        cardBg.setCornerRadius(dp(24));
        cardBg.setStroke(dp(1), colCardStroke);
        card.setBackground(cardBg);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            card.setElevation(dp(12));
        }

        View handle = new View(this);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(colHandle);
        handleBg.setCornerRadius(dp(2));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(36), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(14);
        card.addView(handle, hlp);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconWrap = new FrameLayout(this);
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setShape(GradientDrawable.OVAL);
        iconBg.setColor(isPasswordField ? colTonalBg : colAmberBg);
        iconWrap.setBackground(iconBg);
        ImageView ivIcon = new ImageView(this);
        ivIcon.setImageResource(R.drawable.ic_sub_safety);
        ivIcon.setColorFilter(isPasswordField ? colOnTonal : colAmber);
        iconWrap.addView(ivIcon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        LinearLayout.LayoutParams iwlp = new LinearLayout.LayoutParams(dp(34), dp(34));
        iwlp.rightMargin = dp(10);
        header.addView(iconWrap, iwlp);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(getString(R.string.vault_confirm_title));
        tvTitle.setTextColor(colTextPrimary);
        tvTitle.setTextSize(16.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        header.addView(tvTitle, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(header);

        LinearLayout infoBox = new LinearLayout(this);
        infoBox.setOrientation(LinearLayout.VERTICAL);
        infoBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable infoBg = new GradientDrawable();
        infoBg.setColor(colSurfaceAlt);
        infoBg.setCornerRadius(dp(14));
        infoBox.setBackground(infoBg);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(12);
        ilp.bottomMargin = dp(10);

        TextView tvBody = new TextView(this);
        tvBody.setText(getString(R.string.vault_confirm_body, clientName, keyDisplay, targetDisplay));
        tvBody.setTextColor(colTextPrimary);
        tvBody.setTextSize(13.5f);
        tvBody.setLineSpacing(dp(3), 1f);
        infoBox.addView(tvBody);
        card.addView(infoBox, ilp);

        if (!isPasswordField) {
            TextView tvWarn = new TextView(this);
            tvWarn.setText(getString(R.string.vault_confirm_non_password_warn));
            tvWarn.setTextColor(colAmber);
            tvWarn.setTextSize(12f);
            tvWarn.setPadding(dp(12), dp(8), dp(12), dp(8));
            GradientDrawable warnBg = new GradientDrawable();
            warnBg.setColor(colAmberBg);
            warnBg.setCornerRadius(dp(10));
            tvWarn.setBackground(warnBg);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            wlp.bottomMargin = dp(10);
            card.addView(tvWarn, wlp);
        }

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = dp(6);

        Button btnDecline = makePillButton(getString(R.string.sensitive_confirm_decline),
                colDeclineBg, colDeclineStroke, colTextPrimary, colRipple);
        btnDecline.setOnClickListener(v -> finishWithResult(false));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        dlp.rightMargin = dp(6);
        btnRow.addView(btnDecline, dlp);

        Button btnApprove = makePillButton(getString(R.string.vault_confirm_approve),
                colPrimary, 0, colOnPrimary, colRipple);
        btnApprove.setOnClickListener(v -> {
            if (!SecretVaultStore.isConfirmActive(reqId)) {
                finishFromTimeout();
                return;
            }
            finishWithResult(true);
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        alp.leftMargin = dp(6);
        btnRow.addView(btnApprove, alp);

        card.addView(btnRow, brlp);
        root.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        setContentView(root);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!visibleTracked) {
            visibleTracked = true;
            SecretVaultStore.onVaultUiVisible(true);
        }
    }

    @Override
    protected void onPause() {
        if (isFinishing() && visibleTracked) {
            visibleTracked = false;
            SecretVaultStore.onVaultUiVisible(false);
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (visibleTracked) {
            visibleTracked = false;
            SecretVaultStore.onVaultUiVisible(false);
        }
        super.onStop();
    }

    void finishFromTimeout() {
        if (resolved || isFinishing() || isDestroyed()) return;
        resolved = true;
        if (visibleTracked) {
            visibleTracked = false;
            SecretVaultStore.onVaultUiVisible(false);
        }
        Toast.makeText(this, getString(R.string.vault_prompt_expired), Toast.LENGTH_SHORT).show();
        finish();
        overridePendingTransition(0, 0);
    }

    private void finishWithResult(boolean approved) {
        if (visibleTracked) {
            visibleTracked = false;
            SecretVaultStore.onVaultUiVisible(false);
        }
        finish();
        overridePendingTransition(0, 0);
        if (!resolved) {
            resolved = true;
            SecretVaultStore.completeConfirm(reqId, new SecretVaultStore.ConfirmResult(
                    approved,
                    !approved,
                    false,
                    approved ? "" : "user_declined",
                    approved ? "" : "User declined secret fill request."));
        }
    }

    @Override
    protected void onDestroy() {
        if (!isChangingConfigurations() && !resolved) {
            resolved = true;
            SecretVaultStore.completeConfirm(reqId, new SecretVaultStore.ConfirmResult(
                    false, true, false, "user_declined", "User declined secret fill request."));
        }
        super.onDestroy();
    }

    private Button makePillButton(String text, int bgColor, int strokeColor, int textColor, int rippleColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14f);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(textColor);
        b.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(bgColor);
        shape.setCornerRadius(dp(24));
        if (Color.alpha(strokeColor) > 0) {
            shape.setStroke(dp(1), strokeColor);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), shape, null));
            b.setStateListAnimator(null);
        } else {
            b.setBackground(shape);
        }
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
