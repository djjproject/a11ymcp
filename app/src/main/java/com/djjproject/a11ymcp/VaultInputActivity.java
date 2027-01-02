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
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/**
 * FLAG_SECURE bottom-sheet input Activity for storing/updating secrets directly into
 * {@link SecretVaultStore} without ever passing the entered value back to MCP callers.
 */
public class VaultInputActivity extends Activity {
    public static final String EXTRA_REQ_ID = "req_id";
    public static final String EXTRA_KEY = "vault_key";
    public static final String EXTRA_LABEL = "vault_label";
    public static final String EXTRA_HINT = "vault_hint";
    public static final String EXTRA_INPUT_TYPE = "vault_input_type";
    public static final String EXTRA_ALLOWED_PKGS = "vault_allowed_pkgs";
    public static final String EXTRA_REQUIRE_CONFIRM = "vault_require_confirm";
    public static final String EXTRA_CLIENT_NAME = "vault_client_name";
    public static final String EXTRA_EDIT_MODE = "vault_edit_mode";

    private String reqId;
    private String fixedKey;
    private String initialAllowedPkgs;
    private boolean editMode;
    private boolean hasExisting;
    private boolean resolved = false;

    private EditText etKey;
    private EditText etLabel;
    private EditText etValue;
    private EditText etAllowedPkgs;
    private CheckBox cbRequireConfirm;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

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
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }

        reqId = getIntent().getStringExtra(EXTRA_REQ_ID);
        fixedKey = getIntent().getStringExtra(EXTRA_KEY);
        if (fixedKey == null) fixedKey = "";
        fixedKey = fixedKey.trim();

        editMode = getIntent().getBooleanExtra(EXTRA_EDIT_MODE, reqId == null);
        String label = getIntent().getStringExtra(EXTRA_LABEL);
        if (label == null) label = "";
        String hint = getIntent().getStringExtra(EXTRA_HINT);
        if (hint == null) hint = "";
        String inputTypeStr = getIntent().getStringExtra(EXTRA_INPUT_TYPE);
        if (inputTypeStr == null || inputTypeStr.trim().isEmpty()) inputTypeStr = "password";
        initialAllowedPkgs = getIntent().getStringExtra(EXTRA_ALLOWED_PKGS);
        if (initialAllowedPkgs == null) initialAllowedPkgs = "";
        boolean requireConfirm = getIntent().getBooleanExtra(EXTRA_REQUIRE_CONFIRM, false);
        String clientName = getIntent().getStringExtra(EXTRA_CLIENT_NAME);
        if (clientName == null || clientName.trim().isEmpty()) clientName = "MCP Client";

        SecretVaultStore.SecretMeta existing = fixedKey.isEmpty()
                ? null
                : SecretVaultStore.getMeta(this, fixedKey);
        hasExisting = existing != null;
        if (existing != null) {
            if (label.isEmpty()) label = existing.label;
            if (!editMode && !existing.allowedPackages.isEmpty()) {
                // Keep existing package restrictions when prompted externally so callers cannot widen scope
                initialAllowedPkgs = existing.allowedPackagesCsv();
            } else if (initialAllowedPkgs.isEmpty()) {
                initialAllowedPkgs = existing.allowedPackagesCsv();
            }
            if (!editMode && existing.requireConfirm) {
                requireConfirm = true;
            } else if (!getIntent().hasExtra(EXTRA_REQUIRE_CONFIRM)) {
                requireConfirm = existing.requireConfirm;
            }
        }

        boolean isDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

        int colSurface = isDark ? 0xFF1D2026 : 0xFFFFFFFF;
        int colSurfaceAlt = isDark ? 0xFF252A33 : 0xFFEFF3FA;
        int colCardStroke = isDark ? 0xFF2E3440 : 0xFFE3E7EE;
        int colOutline = isDark ? 0xFF44474F : 0xFFC4C7C5;
        int colTextPrimary = isDark ? 0xFFE3E2E6 : 0xFF1F1F1F;
        int colTextSecondary = isDark ? 0xFFAAB0BC : 0xFF5E6368;
        int colPrimary = isDark ? 0xFFA8C7FA : 0xFF1A73E8;
        int colOnPrimary = isDark ? 0xFF062E6F : 0xFFFFFFFF;
        int colTonalBg = isDark ? 0xFF2B3447 : 0xFFD3E3FD;
        int colOnTonal = isDark ? 0xFFD3E3FD : 0xFF041E49;
        int colDeclineBg = isDark ? 0xFF282D37 : 0xFFEFF3FA;
        int colDeclineStroke = isDark ? 0xFF3A4150 : 0xFFD0D7E2;
        int colHandle = isDark ? 0x33FFFFFF : 0x220F172A;
        int colRipple = isDark ? 0x33FFFFFF : 0x22000000;

        FrameLayout root = new FrameLayout(this);
        final int baseSidePad = dp(16);
        final int baseTopPad = dp(12);
        final int baseBottomPad = dp(20);
        root.setPadding(baseSidePad, baseTopPad, baseSidePad, baseBottomPad);
        root.setOnClickListener(v -> finishWithCancel());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                int navBottom = 0;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    navBottom = Math.max(
                            insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                            insets.getInsets(WindowInsets.Type.ime()).bottom);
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
        card.setPadding(dp(20), dp(12), dp(20), dp(18));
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
        hlp.bottomMargin = dp(12);
        card.addView(handle, hlp);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconWrap = new FrameLayout(this);
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setShape(GradientDrawable.OVAL);
        iconBg.setColor(colTonalBg);
        iconWrap.setBackground(iconBg);
        ImageView ivIcon = new ImageView(this);
        ivIcon.setImageResource(R.drawable.ic_sub_safety);
        ivIcon.setColorFilter(colOnTonal);
        iconWrap.addView(ivIcon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        LinearLayout.LayoutParams iwlp = new LinearLayout.LayoutParams(dp(34), dp(34));
        iwlp.rightMargin = dp(10);
        header.addView(iconWrap, iwlp);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(editMode
                ? getString(hasExisting ? R.string.vault_edit_title : R.string.vault_add_title)
                : getString(R.string.vault_prompt_title));
        tvTitle.setTextColor(colTextPrimary);
        tvTitle.setTextSize(16.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        header.addView(tvTitle, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(header);

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(10), 0, dp(4));
        scroll.addView(body);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        slp.topMargin = dp(4);
        card.addView(scroll, slp);

        TextView tvSub = new TextView(this);
        if (editMode) {
            tvSub.setText(getString(R.string.vault_secure_note));
        } else {
            tvSub.setText(getString(R.string.vault_prompt_body, clientName, fixedKey));
        }
        tvSub.setTextColor(colTextSecondary);
        tvSub.setTextSize(12.5f);
        tvSub.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.bottomMargin = dp(10);
        body.addView(tvSub, subLp);

        if (!editMode && !label.isEmpty()) {
            TextView tvLblInfo = new TextView(this);
            tvLblInfo.setText(label);
            tvLblInfo.setTextColor(colTextPrimary);
            tvLblInfo.setTextSize(13.5f);
            tvLblInfo.setTypeface(null, Typeface.BOLD);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(4);
            body.addView(tvLblInfo, lp);
        }

        if (!editMode && !hint.isEmpty()) {
            TextView tvHint = new TextView(this);
            tvHint.setText(hint);
            tvHint.setTextColor(colTextSecondary);
            tvHint.setTextSize(12f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            body.addView(tvHint, lp);
        }

        if (!editMode && !initialAllowedPkgs.isEmpty()) {
            TextView tvPkgBadge = new TextView(this);
            tvPkgBadge.setText(getString(R.string.vault_allowed_pkgs_badge, initialAllowedPkgs));
            tvPkgBadge.setTextColor(colOnTonal);
            tvPkgBadge.setTextSize(11.5f);
            tvPkgBadge.setPadding(dp(10), dp(5), dp(10), dp(5));
            tvPkgBadge.setMaxLines(2);
            tvPkgBadge.setEllipsize(TextUtils.TruncateAt.END);
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(colTonalBg);
            badgeBg.setCornerRadius(dp(10));
            tvPkgBadge.setBackground(badgeBg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(10);
            body.addView(tvPkgBadge, lp);
        }

        if (editMode) {
            etKey = addLabeledInput(body, getString(R.string.vault_field_key),
                    "e.g. naver_pw", fixedKey,
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                    colTextPrimary, colTextSecondary, colSurfaceAlt, colOutline);
            if (hasExisting) {
                etKey.setEnabled(false);
                etKey.setAlpha(0.7f);
            }
            etLabel = addLabeledInput(body, getString(R.string.vault_field_label),
                    getString(R.string.vault_field_label_hint), label,
                    InputType.TYPE_CLASS_TEXT,
                    colTextPrimary, colTextSecondary, colSurfaceAlt, colOutline);
        }

        final int baseValueInputType;
        String lowType = inputTypeStr.toLowerCase(java.util.Locale.US);
        if ("pin".equals(lowType) || "number_password".equals(lowType)) {
            baseValueInputType = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        } else if ("text".equals(lowType)) {
            baseValueInputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        } else {
            baseValueInputType = InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        }

        etValue = addLabeledInput(body, getString(R.string.vault_field_value),
                hasExisting && editMode
                        ? getString(R.string.vault_field_value_keep_hint)
                        : getString(R.string.vault_field_value_hint),
                "",
                baseValueInputType,
                colTextPrimary, colTextSecondary, colSurfaceAlt, colOutline);

        boolean isSecretMasked = (baseValueInputType & InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0
                || (baseValueInputType & InputType.TYPE_NUMBER_VARIATION_PASSWORD) != 0;
        if (isSecretMasked) {
            CheckBox cbShow = new CheckBox(this);
            cbShow.setText(getString(R.string.vault_show_value));
            cbShow.setTextColor(colTextSecondary);
            cbShow.setTextSize(12f);
            cbShow.setOnCheckedChangeListener((btn, checked) -> {
                int sel = etValue.getSelectionEnd();
                if (checked) {
                    if ("pin".equals(lowType) || "number_password".equals(lowType)) {
                        etValue.setInputType(InputType.TYPE_CLASS_NUMBER);
                    } else {
                        etValue.setInputType(InputType.TYPE_CLASS_TEXT
                                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                    }
                } else {
                    etValue.setInputType(baseValueInputType);
                }
                if (sel >= 0 && sel <= etValue.length()) {
                    etValue.setSelection(sel);
                }
            });
            body.addView(cbShow);
        }

        if (editMode) {
            etAllowedPkgs = addLabeledInput(body, getString(R.string.vault_field_allowed_pkgs),
                    getString(R.string.vault_field_allowed_pkgs_hint), initialAllowedPkgs,
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                    colTextPrimary, colTextSecondary, colSurfaceAlt, colOutline);

            cbRequireConfirm = new CheckBox(this);
            cbRequireConfirm.setText(getString(R.string.vault_field_require_confirm));
            cbRequireConfirm.setTextColor(colTextPrimary);
            cbRequireConfirm.setTextSize(12.5f);
            cbRequireConfirm.setChecked(requireConfirm);
            body.addView(cbRequireConfirm);
        }

        // Action row (cancel / save)
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = dp(12);

        Button btnCancel = makePillButton(getString(android.R.string.cancel),
                colDeclineBg, colDeclineStroke, colTextPrimary, colRipple);
        btnCancel.setOnClickListener(v -> finishWithCancel());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        clp.rightMargin = dp(6);
        btnRow.addView(btnCancel, clp);

        final String finalPromptLabel = label;
        final boolean finalPromptRequireConfirm = requireConfirm;
        Button btnSave = makePillButton(getString(R.string.vault_save_btn),
                colPrimary, 0, colOnPrimary, colRipple);
        btnSave.setOnClickListener(v -> handleSave(finalPromptLabel, finalPromptRequireConfirm));
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        svlp.leftMargin = dp(6);
        btnRow.addView(btnSave, svlp);

        card.addView(btnRow, brlp);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        root.addView(card, cardLp);
        setContentView(root);
        etValue.requestFocus();
    }

    private EditText addLabeledInput(
            LinearLayout parent,
            String fieldLabel,
            String hint,
            String initialValue,
            int inputType,
            int colTextPrimary,
            int colTextSecondary,
            int colSurfaceAlt,
            int colOutline) {
        TextView tv = new TextView(this);
        tv.setText(fieldLabel);
        tv.setTextColor(colTextSecondary);
        tv.setTextSize(12f);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(8);
        llp.bottomMargin = dp(4);
        parent.addView(tv, llp);

        EditText et = new EditText(this);
        et.setSingleLine(true);
        et.setGravity(Gravity.CENTER_VERTICAL);
        et.setIncludeFontPadding(false);
        et.setTextSize(14f);
        et.setTextColor(colTextPrimary);
        et.setHintTextColor(colTextSecondary);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setPadding(dp(14), dp(10), dp(14), dp(10));
        if (initialValue != null && !initialValue.isEmpty()) {
            et.setText(initialValue);
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(colSurfaceAlt);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), colOutline);
        et.setBackground(bg);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
        parent.addView(et, elp);
        return et;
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

    private void handleSave(String promptLabel, boolean promptRequireConfirm) {
        String key = editMode ? etKey.getText().toString().trim() : fixedKey;
        if (!SecretVaultStore.isValidKey(key)) {
            Toast.makeText(this, getString(R.string.vault_invalid_key), Toast.LENGTH_SHORT).show();
            return;
        }
        Editable edVal = etValue.getText();
        String value = edVal != null ? edVal.toString() : "";
        boolean updatingMetadataOnly = editMode && hasExisting && value.isEmpty();
        if (!updatingMetadataOnly && value.isEmpty()) {
            Toast.makeText(this, getString(R.string.vault_empty_value), Toast.LENGTH_SHORT).show();
            return;
        }
        String label = editMode ? etLabel.getText().toString().trim() : promptLabel;
        List<String> allowedPkgs = SecretVaultStore.parsePackagesList(
                editMode ? etAllowedPkgs.getText().toString() : initialAllowedPkgs);
        boolean reqConfirm = editMode ? cbRequireConfirm.isChecked() : promptRequireConfirm;

        try {
            SecretVaultStore.put(
                    this,
                    key,
                    label,
                    updatingMetadataOnly ? null : value,
                    allowedPkgs,
                    reqConfirm);
            if (edVal != null) edVal.clear();
            Toast.makeText(this, getString(R.string.vault_saved_toast, key), Toast.LENGTH_SHORT).show();
            if (!resolved) {
                resolved = true;
                SecretVaultStore.completePrompt(reqId,
                        new SecretVaultStore.PromptResult(true, true, false, false, "", ""));
            }
            finish();
        } catch (Throwable t) {
            if (edVal != null) edVal.clear();
            Toast.makeText(this, getString(R.string.vault_save_failed), Toast.LENGTH_SHORT).show();
            if (!editMode && !resolved) {
                resolved = true;
                SecretVaultStore.completePrompt(reqId,
                        new SecretVaultStore.PromptResult(false, false, false, false,
                                "vault_save_failed", t.getMessage()));
                finish();
            }
        }
    }

    private void finishWithCancel() {
        if (etValue != null && etValue.getText() != null) {
            etValue.getText().clear();
        }
        if (!resolved) {
            resolved = true;
            SecretVaultStore.completePrompt(reqId,
                    new SecretVaultStore.PromptResult(true, false, true, false, "", ""));
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        if (etValue != null && etValue.getText() != null) {
            etValue.getText().clear();
        }
        if (!resolved) {
            resolved = true;
            SecretVaultStore.completePrompt(reqId,
                    new SecretVaultStore.PromptResult(true, false, true, false, "", ""));
        }
        super.onDestroy();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
