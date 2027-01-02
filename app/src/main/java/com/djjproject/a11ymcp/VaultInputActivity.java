package com.djjproject.a11ymcp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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
    public static final String EXTRA_PASSWORD_ONLY = "vault_password_only";
    public static final String EXTRA_CLIENT_NAME = "vault_client_name";
    public static final String EXTRA_EDIT_MODE = "vault_edit_mode";

    private String reqId;
    private String fixedKey;
    private boolean editMode;
    private boolean hasExisting;
    private boolean resolved = false;
    private boolean visibleTracked = false;

    private EditText etKey;
    private EditText etLabel;
    private EditText etValue;
    private EditText etAllowedPkgs;
    private Switch swRequireConfirm;
    private Switch swPasswordOnly;
    private Button btnSave;

    private static final class AppEntry {
        final String label;
        final String pkg;
        final Drawable icon;

        AppEntry(String label, String pkg, Drawable icon) {
            this.label = label;
            this.pkg = pkg;
            this.icon = icon;
        }
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        reqId = getIntent().getStringExtra(EXTRA_REQ_ID);
        fixedKey = getIntent().getStringExtra(EXTRA_KEY);
        if (fixedKey == null) fixedKey = "";
        fixedKey = fixedKey.trim();
        editMode = getIntent().getBooleanExtra(EXTRA_EDIT_MODE, reqId == null);

        if (!editMode) {
            SecretVaultStore.registerPromptActivity(reqId, this);
            if (!SecretVaultStore.isPromptActive(reqId)) {
                resolved = true;
                finish();
                return;
            }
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
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }

        String label = getIntent().getStringExtra(EXTRA_LABEL);
        if (label == null) label = "";
        String hint = getIntent().getStringExtra(EXTRA_HINT);
        if (hint == null) hint = "";
        String inputTypeStr = getIntent().getStringExtra(EXTRA_INPUT_TYPE);
        if (inputTypeStr == null || inputTypeStr.trim().isEmpty()) inputTypeStr = "password";
        String initialAllowedPkgs = getIntent().getStringExtra(EXTRA_ALLOWED_PKGS);
        if (initialAllowedPkgs == null) initialAllowedPkgs = "";
        boolean requireConfirm = getIntent().hasExtra(EXTRA_REQUIRE_CONFIRM)
                ? getIntent().getBooleanExtra(EXTRA_REQUIRE_CONFIRM, true)
                : true;
        boolean passwordOnly = getIntent().hasExtra(EXTRA_PASSWORD_ONLY)
                ? getIntent().getBooleanExtra(EXTRA_PASSWORD_ONLY, true)
                : true;
        String clientName = getIntent().getStringExtra(EXTRA_CLIENT_NAME);
        if (clientName == null || clientName.trim().isEmpty()) clientName = "MCP Client";

        SecretVaultStore.SecretMeta existing = fixedKey.isEmpty()
                ? null
                : SecretVaultStore.getMeta(this, fixedKey);
        hasExisting = existing != null;
        if (existing != null) {
            if (label.isEmpty()) label = existing.label;
            if (!editMode && !existing.allowedPackages.isEmpty()) {
                // Keep existing package restrictions as default so external callers cannot widen them silently.
                initialAllowedPkgs = existing.allowedPackagesCsv();
            } else if (initialAllowedPkgs.isEmpty()) {
                initialAllowedPkgs = existing.allowedPackagesCsv();
            }
            if (!editMode && existing.requireConfirm) {
                requireConfirm = true;
            } else if (!getIntent().hasExtra(EXTRA_REQUIRE_CONFIRM)) {
                requireConfirm = existing.requireConfirm;
            }
            if (!editMode && existing.passwordOnly) {
                passwordOnly = true;
            } else if (!getIntent().hasExtra(EXTRA_PASSWORD_ONLY)) {
                passwordOnly = existing.passwordOnly;
            }
        }

        final boolean isDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

        final int colSurface = isDark ? 0xFF1D2026 : 0xFFFFFFFF;
        final int colSurfaceAlt = isDark ? 0xFF252A33 : 0xFFEFF3FA;
        final int colCardStroke = isDark ? 0xFF2E3440 : 0xFFE3E7EE;
        final int colOutline = isDark ? 0xFF44474F : 0xFFC4C7C5;
        final int colTextPrimary = isDark ? 0xFFE3E2E6 : 0xFF1F1F1F;
        final int colTextSecondary = isDark ? 0xFFAAB0BC : 0xFF5E6368;
        final int colPrimary = isDark ? 0xFFA8C7FA : 0xFF1A73E8;
        final int colOnPrimary = isDark ? 0xFF062E6F : 0xFFFFFFFF;
        final int colTonalBg = isDark ? 0xFF2B3447 : 0xFFD3E3FD;
        final int colOnTonal = isDark ? 0xFFD3E3FD : 0xFF041E49;
        final int colDeclineBg = isDark ? 0xFF282D37 : 0xFFEFF3FA;
        final int colDeclineStroke = isDark ? 0xFF3A4150 : 0xFFD0D7E2;
        final int colHandle = isDark ? 0x33FFFFFF : 0x220F172A;
        final int colRipple = isDark ? 0x33FFFFFF : 0x22000000;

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
        tvSub.setText(editMode
                ? getString(R.string.vault_secure_note)
                : getString(R.string.vault_prompt_body, clientName, fixedKey));
        tvSub.setTextColor(colTextSecondary);
        tvSub.setTextSize(12.5f);
        tvSub.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.bottomMargin = dp(8);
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
            lp.bottomMargin = dp(6);
            body.addView(tvHint, lp);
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
        final String lowType = inputTypeStr.toLowerCase(Locale.US);
        if ("pin".equals(lowType) || "number_password".equals(lowType)) {
            baseValueInputType = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        } else if ("text".equals(lowType)) {
            baseValueInputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        } else {
            baseValueInputType = InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        }

        final boolean isSecretMasked = (baseValueInputType & InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0
                || (baseValueInputType & InputType.TYPE_NUMBER_VARIATION_PASSWORD) != 0;
        final String valueHint = hasExisting && editMode
                ? getString(R.string.vault_field_value_keep_hint)
                : getString(R.string.vault_field_value_hint);
        if (!isSecretMasked) {
            etValue = addLabeledInput(body, getString(R.string.vault_field_value),
                    valueHint,
                    "",
                    baseValueInputType,
                    colTextPrimary, colTextSecondary, colSurfaceAlt, colOutline);
        } else {
            TextView tvValLabel = new TextView(this);
            tvValLabel.setText(getString(R.string.vault_field_value));
            tvValLabel.setTextColor(colTextSecondary);
            tvValLabel.setTextSize(12f);
            LinearLayout.LayoutParams valLblLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            valLblLp.topMargin = dp(8);
            valLblLp.bottomMargin = dp(4);
            body.addView(tvValLabel, valLblLp);

            FrameLayout valueBox = new FrameLayout(this);
            etValue = new EditText(this);
            etValue.setSingleLine(true);
            etValue.setGravity(Gravity.CENTER_VERTICAL);
            etValue.setIncludeFontPadding(false);
            etValue.setTextSize(14f);
            etValue.setTextColor(colTextPrimary);
            etValue.setHintTextColor(colTextSecondary);
            etValue.setHint(valueHint);
            etValue.setPadding(dp(14), dp(10), dp(48), dp(10));
            final Typeface origTf = etValue.getTypeface();
            etValue.setInputType(baseValueInputType);
            etValue.setTypeface(origTf);
            GradientDrawable valBg = new GradientDrawable();
            valBg.setColor(colSurfaceAlt);
            valBg.setCornerRadius(dp(12));
            valBg.setStroke(dp(1), colOutline);
            etValue.setBackground(valBg);
            valueBox.addView(etValue, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            final ImageButton btnToggleVal = new ImageButton(this);
            btnToggleVal.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            btnToggleVal.setPadding(dp(10), dp(10), dp(10), dp(10));
            GradientDrawable rippleMask = new GradientDrawable();
            rippleMask.setShape(GradientDrawable.OVAL);
            rippleMask.setColor(Color.WHITE);
            btnToggleVal.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(colRipple), null, rippleMask));
            btnToggleVal.setImageResource(R.drawable.ic_visibility_off);
            btnToggleVal.setColorFilter(colTextSecondary);
            btnToggleVal.setContentDescription(getString(R.string.vault_show_value));

            final boolean[] valueVisible = new boolean[]{false};
            btnToggleVal.setOnClickListener(v -> {
                valueVisible[0] = !valueVisible[0];
                int sel = etValue.getSelectionEnd();
                if (valueVisible[0]) {
                    if ("pin".equals(lowType) || "number_password".equals(lowType)) {
                        etValue.setInputType(InputType.TYPE_CLASS_NUMBER);
                    } else {
                        etValue.setInputType(InputType.TYPE_CLASS_TEXT
                                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                    }
                    btnToggleVal.setImageResource(R.drawable.ic_visibility);
                    btnToggleVal.setContentDescription(getString(R.string.vault_hide_value));
                } else {
                    etValue.setInputType(baseValueInputType);
                    btnToggleVal.setImageResource(R.drawable.ic_visibility_off);
                    btnToggleVal.setContentDescription(getString(R.string.vault_show_value));
                }
                etValue.setTypeface(origTf);
                if (sel >= 0 && sel <= etValue.length()) {
                    etValue.setSelection(sel);
                }
            });

            FrameLayout.LayoutParams eyeLp = new FrameLayout.LayoutParams(
                    dp(44), dp(44), Gravity.END | Gravity.CENTER_VERTICAL);
            eyeLp.rightMargin = dp(2);
            valueBox.addView(btnToggleVal, eyeLp);

            LinearLayout.LayoutParams vbLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
            vbLp.bottomMargin = dp(4);
            body.addView(valueBox, vbLp);
        }

        // Allowed packages row + app picker (shown in BOTH editMode and external prompt mode)
        TextView tvPkgLabel = new TextView(this);
        tvPkgLabel.setText(getString(R.string.vault_field_allowed_pkgs));
        tvPkgLabel.setTextColor(colTextSecondary);
        tvPkgLabel.setTextSize(12f);
        LinearLayout.LayoutParams pkgLblLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pkgLblLp.topMargin = dp(8);
        pkgLblLp.bottomMargin = dp(4);
        body.addView(tvPkgLabel, pkgLblLp);

        LinearLayout pkgRow = new LinearLayout(this);
        pkgRow.setOrientation(LinearLayout.HORIZONTAL);
        pkgRow.setGravity(Gravity.CENTER_VERTICAL);

        etAllowedPkgs = new EditText(this);
        etAllowedPkgs.setSingleLine(true);
        etAllowedPkgs.setGravity(Gravity.CENTER_VERTICAL);
        etAllowedPkgs.setIncludeFontPadding(false);
        etAllowedPkgs.setTextSize(13.5f);
        etAllowedPkgs.setTextColor(colTextPrimary);
        etAllowedPkgs.setHintTextColor(colTextSecondary);
        etAllowedPkgs.setHint(getString(R.string.vault_field_allowed_pkgs_hint));
        etAllowedPkgs.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etAllowedPkgs.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (!initialAllowedPkgs.isEmpty()) {
            etAllowedPkgs.setText(initialAllowedPkgs);
        }
        GradientDrawable pkgBg = new GradientDrawable();
        pkgBg.setColor(colSurfaceAlt);
        pkgBg.setCornerRadius(dp(12));
        pkgBg.setStroke(dp(1), colOutline);
        etAllowedPkgs.setBackground(pkgBg);
        LinearLayout.LayoutParams pkgEtLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        pkgEtLp.rightMargin = dp(8);
        pkgRow.addView(etAllowedPkgs, pkgEtLp);

        Button btnPickApps = makePillButton(
                getString(R.string.vault_pick_apps_btn),
                colTonalBg, 0, colOnTonal, colRipple);
        btnPickApps.setTextSize(12.5f);
        btnPickApps.setOnClickListener(v -> showAppPickerDialog(
                isDark, colSurface, colSurfaceAlt, colOutline, colPrimary, colOnPrimary, colTonalBg, colTextPrimary, colTextSecondary, colRipple));
        pkgRow.addView(btnPickApps, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)));
        body.addView(pkgRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvPkgNote = new TextView(this);
        tvPkgNote.setText(getString(R.string.vault_empty_pkgs_confirm_note));
        tvPkgNote.setTextColor(colTextSecondary);
        tvPkgNote.setTextSize(11.5f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(4);
        noteLp.bottomMargin = dp(4);
        body.addView(tvPkgNote, noteLp);

        swRequireConfirm = addToggleRow(
                body,
                getString(R.string.vault_field_require_confirm),
                requireConfirm,
                isDark,
                colSurfaceAlt,
                colOutline,
                colTextPrimary,
                colRipple);

        swPasswordOnly = addToggleRow(
                body,
                getString(R.string.vault_field_password_only),
                passwordOnly,
                isDark,
                colSurfaceAlt,
                colOutline,
                colTextPrimary,
                colRipple);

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
        btnSave = makePillButton(getString(R.string.vault_save_btn),
                colPrimary, 0, colOnPrimary, colRipple);
        btnSave.setOnClickListener(v -> handleSave(finalPromptLabel));
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        svlp.leftMargin = dp(6);
        btnRow.addView(btnSave, svlp);

        card.addView(btnRow, brlp);
        root.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        setContentView(root);
        etValue.requestFocus();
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

    private void showAppPickerDialog(
            boolean isDark,
            int colSurface,
            int colSurfaceAlt,
            int colOutline,
            int colPrimary,
            int colOnPrimary,
            int colTonalBg,
            int colTextPrimary,
            int colTextSecondary,
            int colRipple) {
        final Set<String> preSelected = new LinkedHashSet<>();
        try {
            preSelected.addAll(SecretVaultStore.parsePackagesStrict(etAllowedPkgs.getText().toString()));
        } catch (SecretVaultStore.InvalidPackageException ignored) {
            // Keep loading picker; invalid text will be overwritten if user confirms selection.
        }

        final LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(18), dp(12), dp(18), dp(6));

        final EditText etSearch = new EditText(this);
        etSearch.setSingleLine(true);
        etSearch.setGravity(Gravity.CENTER_VERTICAL);
        etSearch.setIncludeFontPadding(false);
        etSearch.setTextSize(13.5f);
        etSearch.setTextColor(colTextPrimary);
        etSearch.setHintTextColor(colTextSecondary);
        etSearch.setHint(getString(R.string.vault_picker_search_hint));
        etSearch.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable sBg = new GradientDrawable();
        sBg.setColor(colSurfaceAlt);
        sBg.setCornerRadius(dp(10));
        sBg.setStroke(dp(1), colOutline);
        etSearch.setBackground(sBg);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
        sLp.bottomMargin = dp(8);
        wrap.addView(etSearch, sLp);

        ScrollView scroll = new ScrollView(this);
        final LinearLayout listLayout = new LinearLayout(this);
        listLayout.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listLayout);

        final TextView tvStatus = new TextView(this);
        tvStatus.setText(getString(R.string.vault_picker_loading));
        tvStatus.setTextColor(colTextSecondary);
        tvStatus.setTextSize(12.5f);
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setPadding(dp(8), dp(18), dp(8), dp(18));
        listLayout.addView(tvStatus);

        wrap.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(320)));

        final Set<String> selected = new LinkedHashSet<>(preSelected);
        final List<AppEntry> allApps = new ArrayList<>();

        final Runnable renderList = () -> {
            listLayout.removeAllViews();
            String q = etSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
            int shown = 0;
            for (final AppEntry app : allApps) {
                if (!q.isEmpty()
                        && !app.label.toLowerCase(Locale.ROOT).contains(q)
                        && !app.pkg.toLowerCase(Locale.ROOT).contains(q)) {
                    continue;
                }
                shown++;
                final boolean[] isSel = new boolean[]{selected.contains(app.pkg)};

                final LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(9), dp(12), dp(9));

                final GradientDrawable rowBg = new GradientDrawable();
                rowBg.setCornerRadius(dp(12));
                rowBg.setColor(isSel[0] ? colTonalBg : colSurfaceAlt);
                rowBg.setStroke(dp(1), isSel[0] ? colPrimary : colOutline);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    row.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), rowBg, null));
                } else {
                    row.setBackground(rowBg);
                }

                ImageView ivApp = new ImageView(this);
                ivApp.setScaleType(ImageView.ScaleType.FIT_CENTER);
                if (app.icon != null) {
                    ivApp.setImageDrawable(app.icon);
                } else {
                    ivApp.setImageResource(android.R.drawable.sym_def_app_icon);
                }
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(34), dp(34));
                iconLp.rightMargin = dp(10);
                row.addView(ivApp, iconLp);

                LinearLayout infoCol = new LinearLayout(this);
                infoCol.setOrientation(LinearLayout.VERTICAL);

                TextView tvName = new TextView(this);
                tvName.setText(app.label);
                tvName.setTextColor(colTextPrimary);
                tvName.setTextSize(13f);
                tvName.setTypeface(null, Typeface.BOLD);
                tvName.setSingleLine(true);
                tvName.setEllipsize(android.text.TextUtils.TruncateAt.END);
                infoCol.addView(tvName);

                TextView tvPkg = new TextView(this);
                tvPkg.setText(app.pkg);
                tvPkg.setTextColor(colTextSecondary);
                tvPkg.setTextSize(11f);
                tvPkg.setSingleLine(true);
                tvPkg.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams pkgSubLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                pkgSubLp.topMargin = dp(1);
                infoCol.addView(tvPkg, pkgSubLp);

                LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                infoLp.rightMargin = dp(8);
                row.addView(infoCol, infoLp);

                final TextView badge = new TextView(this);
                badge.setGravity(Gravity.CENTER);
                badge.setTextSize(12.5f);
                badge.setTypeface(null, Typeface.BOLD);
                final GradientDrawable badgeBg = new GradientDrawable();
                badgeBg.setShape(GradientDrawable.OVAL);
                badge.setBackground(badgeBg);

                final Runnable applySelStyle = () -> {
                    if (isSel[0]) {
                        rowBg.setColor(colTonalBg);
                        rowBg.setStroke(dp(1), colPrimary);
                        badgeBg.setColor(colPrimary);
                        badgeBg.setStroke(0, Color.TRANSPARENT);
                        badge.setText("✓");
                        badge.setTextColor(colOnPrimary);
                    } else {
                        rowBg.setColor(colSurfaceAlt);
                        rowBg.setStroke(dp(1), colOutline);
                        badgeBg.setColor(Color.TRANSPARENT);
                        badgeBg.setStroke(dp(2), colOutline);
                        badge.setText("");
                    }
                };
                applySelStyle.run();
                row.addView(badge, new LinearLayout.LayoutParams(dp(22), dp(22)));

                row.setOnClickListener(v -> {
                    isSel[0] = !isSel[0];
                    if (isSel[0]) {
                        selected.add(app.pkg);
                    } else {
                        selected.remove(app.pkg);
                    }
                    applySelStyle.run();
                });

                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = dp(6);
                listLayout.addView(row, rowLp);
            }
            if (shown == 0) {
                TextView empty = new TextView(this);
                empty.setText(getString(R.string.vault_picker_empty));
                empty.setTextColor(colTextSecondary);
                empty.setTextSize(12.5f);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(8), dp(18), dp(8), dp(18));
                listLayout.addView(empty);
            }
        };

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                renderList.run();
            }
        });

        AlertDialog dlg = new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(R.string.vault_picker_title)
                .setView(wrap)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    List<String> sorted = new ArrayList<>(selected);
                    Collections.sort(sorted);
                    etAllowedPkgs.setText(SecretVaultStore.joinPackages(sorted));
                })
                .create();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dlg.show();

        final Context appCtx = getApplicationContext();
        SecretVaultStore.IO_EXEC.execute(() -> {
            List<AppEntry> loaded = loadLaunchableApps(appCtx);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !dlg.isShowing()) return;
                allApps.clear();
                allApps.addAll(loaded);
                renderList.run();
            });
        });
    }

    private static List<AppEntry> loadLaunchableApps(Context ctx) {
        Map<String, AppEntry> map = new LinkedHashMap<>();
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> infos = pm.queryIntentActivities(main, 0);
            if (infos != null) {
                for (ResolveInfo ri : infos) {
                    if (ri == null || ri.activityInfo == null || ri.activityInfo.packageName == null) continue;
                    String pkg = ri.activityInfo.packageName.trim();
                    if (pkg.isEmpty()
                            || "com.djjproject.a11ymcp".equals(pkg)
                            || "com.djjproject.a11ymcplite".equals(pkg)
                            || map.containsKey(pkg)) {
                        continue;
                    }
                    CharSequence cs = ri.loadLabel(pm);
                    String lbl = (cs != null && cs.length() > 0) ? cs.toString().trim() : pkg;
                    Drawable icon = null;
                    try {
                        icon = ri.loadIcon(pm);
                    } catch (Throwable ignored) {
                    }
                    map.put(pkg, new AppEntry(lbl, pkg, icon));
                }
            }
        } catch (Throwable ignored) {
        }
        List<AppEntry> out = new ArrayList<>(map.values());
        Collections.sort(out, (a, b) -> {
            int c = a.label.compareToIgnoreCase(b.label);
            return c != 0 ? c : a.pkg.compareToIgnoreCase(b.pkg);
        });
        return out;
    }

    private Switch addToggleRow(
            LinearLayout parent,
            String title,
            boolean initialChecked,
            boolean isDark,
            int colSurfaceAlt,
            int colOutline,
            int colTextPrimary,
            int colRipple) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(colSurfaceAlt);
        bg.setStroke(dp(1), colOutline);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            row.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), bg, null));
        } else {
            row.setBackground(bg);
        }

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(colTextPrimary);
        tvTitle.setTextSize(12.5f);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tLp.rightMargin = dp(10);
        row.addView(tvTitle, tLp);

        Switch sw = new Switch(this);
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        int[] thumbColors = isDark
                ? new int[]{0xFFFFFFFF, 0xFF9AA0A6}
                : new int[]{0xFFFFFFFF, 0xFFF1F3F4};
        int[] trackColors = isDark
                ? new int[]{0xFF3B82F6, 0xFF3A3F4B}
                : new int[]{0xFF1A73E8, 0xFFBDC1C6};
        sw.setThumbTintList(new ColorStateList(states, thumbColors));
        sw.setTrackTintList(new ColorStateList(states, trackColors));
        sw.setChecked(initialChecked);
        row.addView(sw);

        row.setOnClickListener(v -> sw.toggle());
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(6);
        parent.addView(row, rLp);
        return sw;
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

    private void handleSave(final String promptLabel) {
        if (!editMode && !SecretVaultStore.isPromptActive(reqId)) {
            finishFromTimeout();
            return;
        }
        final String key = editMode ? etKey.getText().toString().trim() : fixedKey;
        if (!SecretVaultStore.isValidKey(key)) {
            Toast.makeText(this, getString(R.string.vault_invalid_key), Toast.LENGTH_SHORT).show();
            return;
        }
        Editable edVal = etValue.getText();
        final String value = edVal != null ? edVal.toString() : "";
        final boolean updatingMetadataOnly = editMode && hasExisting && value.isEmpty();
        if (!updatingMetadataOnly && value.isEmpty()) {
            Toast.makeText(this, getString(R.string.vault_empty_value), Toast.LENGTH_SHORT).show();
            return;
        }

        final List<String> allowedPkgs;
        try {
            allowedPkgs = SecretVaultStore.parsePackagesStrict(etAllowedPkgs.getText().toString());
        } catch (SecretVaultStore.InvalidPackageException e) {
            Toast.makeText(this, getString(R.string.vault_invalid_package, e.invalidToken), Toast.LENGTH_SHORT).show();
            return;
        }
        if (!editMode && allowedPkgs.isEmpty()) {
            Toast.makeText(this, getString(R.string.vault_allowed_pkgs_required), Toast.LENGTH_SHORT).show();
            return;
        }

        final String label = editMode ? etLabel.getText().toString().trim() : promptLabel;
        final boolean reqConfirm = swRequireConfirm.isChecked() || allowedPkgs.isEmpty();
        final boolean pwdOnly = swPasswordOnly.isChecked();

        if (edVal != null) edVal.clear();
        if (btnSave != null) btnSave.setEnabled(false);

        final Context appCtx = getApplicationContext();
        SecretVaultStore.IO_EXEC.execute(() -> {
            if (!editMode && !SecretVaultStore.isPromptActive(reqId)) {
                runOnUiThread(this::finishFromTimeout);
                return;
            }
            boolean ok = false;
            try {
                SecretVaultStore.put(
                        appCtx,
                        key,
                        label,
                        updatingMetadataOnly ? null : value,
                        allowedPkgs,
                        reqConfirm,
                        pwdOnly);
                ok = true;
            } catch (Throwable ignored) {
                ok = false;
            }
            final boolean savedOk = ok;
            runOnUiThread(() -> {
                if (savedOk) {
                    Toast.makeText(this, getString(R.string.vault_saved_toast, key), Toast.LENGTH_SHORT).show();
                    if (visibleTracked) {
                        visibleTracked = false;
                        SecretVaultStore.onVaultUiVisible(false);
                    }
                    if (!isFinishing() && !isDestroyed()) {
                        finish();
                        overridePendingTransition(0, 0);
                    }
                    if (!resolved) {
                        resolved = true;
                        SecretVaultStore.completePrompt(reqId,
                                new SecretVaultStore.PromptResult(true, true, false, false, "", ""));
                    }
                } else {
                    if (btnSave != null) btnSave.setEnabled(true);
                    Toast.makeText(this, getString(R.string.vault_save_failed), Toast.LENGTH_SHORT).show();
                    if (!editMode && !resolved) {
                        if (visibleTracked) {
                            visibleTracked = false;
                            SecretVaultStore.onVaultUiVisible(false);
                        }
                        if (!isFinishing() && !isDestroyed()) {
                            finish();
                            overridePendingTransition(0, 0);
                        }
                        resolved = true;
                        SecretVaultStore.completePrompt(reqId,
                                new SecretVaultStore.PromptResult(false, false, false, false,
                                        "vault_save_failed", "Failed to encrypt and save secret."));
                    }
                }
            });
        });
    }

    void finishFromTimeout() {
        if (etValue != null && etValue.getText() != null) {
            etValue.getText().clear();
        }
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

    private void finishWithCancel() {
        if (etValue != null && etValue.getText() != null) {
            etValue.getText().clear();
        }
        if (visibleTracked) {
            visibleTracked = false;
            SecretVaultStore.onVaultUiVisible(false);
        }
        finish();
        overridePendingTransition(0, 0);
        if (!resolved) {
            resolved = true;
            SecretVaultStore.completePrompt(reqId,
                    new SecretVaultStore.PromptResult(false, false, true, false,
                            "user_cancelled", "User cancelled secret input."));
        }
    }

    @Override
    protected void onDestroy() {
        if (etValue != null && etValue.getText() != null) {
            etValue.getText().clear();
        }
        if (!isChangingConfigurations() && !resolved) {
            resolved = true;
            SecretVaultStore.completePrompt(reqId,
                    new SecretVaultStore.PromptResult(false, false, true, false,
                            "user_cancelled", "User cancelled secret input."));
        }
        super.onDestroy();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
