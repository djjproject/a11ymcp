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
import android.text.TextUtils;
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

/**
 * Floating bottom-sheet confirmation dialog shown before executing a sensitive MCP click
 * (e.g. transfer, payment, account deletion) when SensitiveActionGuard is enabled.
 * Styled to match the app's Material 3 dark/light surface palette with safe bottom insets.
 */
public class SensitiveActionConfirmActivity extends Activity {
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    public static final String EXTRA_REQ_ID = "req_id";
    public static final String EXTRA_TARGET_LABEL = "target_label";
    public static final String EXTRA_KEYWORD = "keyword";
    public static final String EXTRA_CLIENT_NAME = "client_name";

    private String reqId;
    private boolean resolved = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        reqId = getIntent().getStringExtra(EXTRA_REQ_ID);
        String target = getIntent().getStringExtra(EXTRA_TARGET_LABEL);
        String kw = getIntent().getStringExtra(EXTRA_KEYWORD);
        String client = getIntent().getStringExtra(EXTRA_CLIENT_NAME);
        if (target == null) target = "";
        if (kw == null) kw = "";
        if (client == null || client.isEmpty()) client = "MCP AI";

        boolean isDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

        int colSurface = isDark ? 0xFF1D2026 : 0xFFFFFFFF;
        int colSurfaceAlt = isDark ? 0xFF252A33 : 0xFFEFF3FA;
        int colCardStroke = isDark ? 0xFF2E3440 : 0xFFE3E7EE;
        int colBoxStroke = isDark ? 0x1FFFFFFF : 0x140F172A;
        int colTextPrimary = isDark ? 0xFFE3E2E6 : 0xFF1F1F1F;
        int colTextSecondary = isDark ? 0xFFAAB0BC : 0xFF5E6368;
        int colAmber = isDark ? 0xFFFDD663 : 0xFFB06000;
        int colAmberBg = isDark ? 0x26FDD663 : 0x1AB06000;
        int colHandle = isDark ? 0x33FFFFFF : 0x220F172A;
        int colDeclineBg = isDark ? 0xFF282D37 : 0xFFEFF3FA;
        int colDeclineStroke = isDark ? 0xFF3A4150 : 0xFFD0D7E2;
        int colApproveBg = isDark ? 0xFF8C1D18 : 0xFFD93025;
        int colApproveStroke = isDark ? 0x66F28B82 : 0x00000000;
        int colApproveText = isDark ? 0xFFFCE8E6 : 0xFFFFFFFF;
        int colRipple = isDark ? 0x33FFFFFF : 0x22000000;

        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.BOTTOM;
            lp.dimAmount = 0.58f;
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setAttributes(lp);
        }

        // Outer container providing clean horizontal & bottom margins + nav bar safe-area inset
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

        // Floating rounded card matching MainActivity surfaces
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

        // Subtle drag handle indicator
        View handle = new View(this);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(colHandle);
        handleBg.setCornerRadius(dp(2));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(36), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(14);
        card.addView(handle, hlp);

        // Header row: safety icon badge + title + keyword pill
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconWrap = new FrameLayout(this);
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setShape(GradientDrawable.OVAL);
        iconBg.setColor(colAmberBg);
        iconWrap.setBackground(iconBg);
        ImageView ivIcon = new ImageView(this);
        ivIcon.setImageResource(R.drawable.ic_sub_safety);
        ivIcon.setColorFilter(colAmber);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER);
        iconWrap.addView(ivIcon, ilp);
        LinearLayout.LayoutParams iwlp = new LinearLayout.LayoutParams(dp(34), dp(34));
        iwlp.rightMargin = dp(10);
        header.addView(iconWrap, iwlp);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(getString(R.string.sensitive_confirm_title));
        tvTitle.setTextColor(colTextPrimary);
        tvTitle.setTextSize(16.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(tvTitle, tlp);

        if (!kw.trim().isEmpty()) {
            TextView tvKw = new TextView(this);
            tvKw.setText(kw.trim());
            tvKw.setTextColor(colAmber);
            tvKw.setTextSize(11.5f);
            tvKw.setTypeface(null, Typeface.BOLD);
            tvKw.setSingleLine(true);
            tvKw.setEllipsize(TextUtils.TruncateAt.END);
            tvKw.setMaxWidth(dp(110));
            tvKw.setPadding(dp(10), dp(4), dp(10), dp(4));
            GradientDrawable kwBg = new GradientDrawable();
            kwBg.setColor(colAmberBg);
            kwBg.setCornerRadius(dp(999));
            tvKw.setBackground(kwBg);
            LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            klp.leftMargin = dp(8);
            header.addView(tvKw, klp);
        }
        card.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Details box matching MainActivity secondary card
        LinearLayout infoBox = new LinearLayout(this);
        infoBox.setOrientation(LinearLayout.VERTICAL);
        infoBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setColor(colSurfaceAlt);
        boxBg.setCornerRadius(dp(14));
        boxBg.setStroke(dp(1), colBoxStroke);
        infoBox.setBackground(boxBg);
        LinearLayout.LayoutParams iblp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        iblp.topMargin = dp(14);

        TextView tvClient = new TextView(this);
        tvClient.setText(client);
        tvClient.setTextColor(colTextSecondary);
        tvClient.setTextSize(12f);
        tvClient.setTypeface(null, Typeface.BOLD);
        infoBox.addView(tvClient);

        TextView tvBody = new TextView(this);
        tvBody.setText(getString(R.string.sensitive_confirm_body, client, target, kw));
        tvBody.setTextColor(colTextPrimary);
        tvBody.setTextSize(13.5f);
        tvBody.setLineSpacing(dp(3), 1.0f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(4);
        infoBox.addView(tvBody, blp);

        card.addView(infoBox, iblp);

        // Action buttons row
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(16);
        card.addView(row, rlp);

        Button btnDecline = makeBtn(
                getString(R.string.sensitive_confirm_decline),
                colDeclineBg, colDeclineStroke, colTextPrimary, colRipple);
        btnDecline.setOnClickListener(v -> finishWithResult(false));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(48), 1f);
        lp1.rightMargin = dp(10);
        row.addView(btnDecline, lp1);

        Button btnApprove = makeBtn(
                getString(R.string.sensitive_confirm_approve),
                colApproveBg, colApproveStroke, colApproveText, colRipple);
        btnApprove.setOnClickListener(v -> finishWithResult(true));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, dp(48), 1f);
        row.addView(btnApprove, lp2);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        root.addView(card, clp);

        setContentView(root);
    }

    private Button makeBtn(String text, int bgColor, int strokeColor, int fgColor, int rippleColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fgColor);
        b.setTextSize(14.5f);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(dp(12), 0, dp(12), 0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            b.setStateListAnimator(null);
        }
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(14));
        if (strokeColor != 0) {
            gd.setStroke(dp(1), strokeColor);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), gd, null));
        } else {
            b.setBackground(gd);
        }
        return b;
    }

    private void finishWithResult(boolean approved) {
        if (!resolved) {
            resolved = true;
            SensitiveActionGuard.complete(reqId, approved);
        }
        finish();
    }

    @Override
    public void onBackPressed() {
        finishWithResult(false);
    }

    @Override
    protected void onDestroy() {
        if (!resolved) {
            resolved = true;
            SensitiveActionGuard.complete(reqId, false);
        }
        super.onDestroy();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
