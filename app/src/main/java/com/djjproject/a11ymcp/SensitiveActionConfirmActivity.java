package com.djjproject.a11ymcp;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Bottom-sheet style confirmation dialog shown before executing a sensitive MCP click
 * (e.g. transfer, payment, account deletion) when SensitiveActionGuard is enabled.
 */
public class SensitiveActionConfirmActivity extends Activity {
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

        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.BOTTOM;
            lp.dimAmount = 0.55f;
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setAttributes(lp);
        }

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        sheet.setPadding(pad, dp(22), pad, dp(24));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#1A1E27"));
        bg.setCornerRadii(new float[]{dp(20), dp(20), dp(20), dp(20), 0, 0, 0, 0});
        bg.setStroke(dp(1), Color.parseColor("#F59E0B"));
        sheet.setBackground(bg);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(getString(R.string.sensitive_confirm_title));
        tvTitle.setTextColor(Color.parseColor("#FBBF24"));
        tvTitle.setTextSize(17f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        sheet.addView(tvTitle);

        TextView tvBody = new TextView(this);
        tvBody.setText(getString(R.string.sensitive_confirm_body, client, target, kw));
        tvBody.setTextColor(Color.parseColor("#E5E7EB"));
        tvBody.setTextSize(14f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(10);
        sheet.addView(tvBody, blp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(18);
        sheet.addView(row, rlp);

        Button btnDecline = makeBtn(getString(R.string.sensitive_confirm_decline), "#374151", "#F9FAFB");
        btnDecline.setOnClickListener(v -> finishWithResult(false));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        lp1.rightMargin = dp(10);
        row.addView(btnDecline, lp1);

        Button btnApprove = makeBtn(getString(R.string.sensitive_confirm_approve), "#EF4444", "#FFFFFF");
        btnApprove.setOnClickListener(v -> finishWithResult(true));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        row.addView(btnApprove, lp2);

        setContentView(sheet);
    }

    private Button makeBtn(String text, String bgHex, String fgHex) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor(fgHex));
        b.setTextSize(14f);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(12));
        b.setBackground(gd);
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
