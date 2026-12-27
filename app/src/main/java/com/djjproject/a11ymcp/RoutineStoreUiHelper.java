package com.djjproject.a11ymcp;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/**
 * Material 3 UI for the GitHub-backed Routine Store:
 * - Catalog browse & search, SHA-256 verified install/update
 * - Routine detail with 1-5 star rating & comments
 * - GitHub Device Flow OAuth login
 * - Routine sharing/submission to djjproject/a11ymcp-routines
 */
public final class RoutineStoreUiHelper {
    private static final ExecutorService EXEC = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final class Palette {
        final boolean dark;
        final int bg;
        final int surface;
        final int surface2;
        final int outline;
        final int primary;
        final int onPrimary;
        final int textPrimary;
        final int textSecondary;
        final int warnBg;
        final int warnText;
        final int starOn;
        final int starOff;

        Palette(boolean dark) {
            this.dark = dark;
            if (dark) {
                bg = 0xFF101318;
                surface = 0xFF191D24;
                surface2 = 0xFF222834;
                outline = 0xFF2F3746;
                primary = 0xFF60A5FA;
                onPrimary = 0xFF0B1220;
                textPrimary = 0xFFF1F5F9;
                textSecondary = 0xFF94A3B8;
                warnBg = 0xFF3B2412;
                warnText = 0xFFFBBF24;
                starOn = 0xFFFBBF24;
                starOff = 0xFF475569;
            } else {
                bg = 0xFFF5F7FB;
                surface = 0xFFFFFFFF;
                surface2 = 0xFFEEF2F8;
                outline = 0xFFD5DCE8;
                primary = 0xFF2563EB;
                onPrimary = 0xFFFFFFFF;
                textPrimary = 0xFF0F172A;
                textSecondary = 0xFF64748B;
                warnBg = 0xFFFEF3C7;
                warnText = 0xFFB45309;
                starOn = 0xFFF59E0B;
                starOff = 0xFFCBD5E1;
            }
        }
    }

    private RoutineStoreUiHelper() {
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable roundedBg(int fill, int stroke, int radiusPx, int strokeWidthPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) {
            gd.setStroke(strokeWidthPx, stroke);
        }
        return gd;
    }

    private static Button makePillBtn(Context ctx, Palette pal, String text, boolean filled) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        b.setTypeface(null, Typeface.BOLD);
        b.setMinHeight(dp(ctx, 38));
        b.setMinimumHeight(dp(ctx, 38));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8));
        if (filled) {
            b.setTextColor(pal.onPrimary);
            b.setBackground(roundedBg(pal.primary, 0, dp(ctx, 18), 0));
        } else {
            b.setTextColor(pal.textPrimary);
            b.setBackground(roundedBg(pal.surface2, pal.outline, dp(ctx, 18), dp(ctx, 1)));
        }
        return b;
    }

    private static Button makeCloseBtn(Context ctx, Palette pal, Runnable onClick) {
        Button close = new Button(ctx);
        close.setText("✕");
        close.setAllCaps(false);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        close.setTextColor(pal.textPrimary);
        close.setPadding(0, 0, 0, 0);
        close.setMinWidth(0);
        close.setMinimumWidth(0);
        close.setMinHeight(0);
        close.setMinimumHeight(0);
        close.setGravity(Gravity.CENTER);
        close.setBackground(roundedBg(pal.surface2, pal.outline, dp(ctx, 18), dp(ctx, 1)));
        close.setOnClickListener(v -> onClick.run());
        return close;
    }

    private static EditText makeInput(Context ctx, Palette pal, String hint, boolean multiline) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setTextColor(pal.textPrimary);
        et.setHintTextColor(pal.textSecondary);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        et.setIncludeFontPadding(false);
        et.setBackground(roundedBg(pal.surface, pal.outline, dp(ctx, 12), dp(ctx, 1)));
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        if (multiline) {
            et.setGravity(Gravity.TOP | Gravity.START);
            et.setMinLines(3);
            et.setMaxLines(6);
        } else {
            et.setSingleLine(true);
            et.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        }
        return et;
    }

    private static void showCentered(AlertDialog dlg) {
        if (dlg == null) return;
        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setGravity(Gravity.CENTER);
        }
    }

    private static Dialog createFullscreenDialog(Activity act, Palette pal, View content) {
        Dialog dlg = new Dialog(act, pal.dark
                ? android.R.style.Theme_DeviceDefault_NoActionBar
                : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(content);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        return dlg;
    }

    private static String getCategoryLabel(Context ctx, String key) {
        if (key == null || key.trim().isEmpty()) return ctx.getString(R.string.cat_store_general);
        switch (key.trim().toLowerCase(Locale.US)) {
            case "all": return ctx.getString(R.string.cat_store_all);
            case "mine": return ctx.getString(R.string.cat_store_mine);
            case "finance": return ctx.getString(R.string.cat_store_finance);
            case "shopping": return ctx.getString(R.string.cat_store_shopping);
            case "voucher": return ctx.getString(R.string.cat_store_voucher);
            case "utility": return ctx.getString(R.string.cat_store_utility);
            case "notification": return ctx.getString(R.string.cat_store_notification);
            case "system": return ctx.getString(R.string.cat_store_system);
            case "tutorial": return ctx.getString(R.string.cat_store_tutorial);
            default: return ctx.getString(R.string.cat_store_general);
        }
    }

    public static final class PullRefreshScrollView extends ScrollView {
        private TextView hintView;
        private Runnable onRefresh;
        private String pullText = "";
        private String releaseText = "";
        private final float thresholdPx;
        private final float slopPx;
        private float startX = -1f;
        private float startY = -1f;
        private boolean pulling = false;
        private boolean ready = false;

        public PullRefreshScrollView(Context ctx) {
            super(ctx);
            thresholdPx = dp(ctx, 64);
            slopPx = dp(ctx, 14);
        }

        public void configurePullRefresh(TextView hint, String pullMsg, String releaseMsg, Runnable refreshAction) {
            this.hintView = hint;
            this.pullText = pullMsg;
            this.releaseText = releaseMsg;
            this.onRefresh = refreshAction;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            int actEv = ev.getActionMasked();
            if (actEv == MotionEvent.ACTION_DOWN) {
                if (getScrollY() <= 0) {
                    startX = ev.getRawX();
                    startY = ev.getRawY();
                } else {
                    startY = -1f;
                }
                pulling = false;
                ready = false;
            } else if (actEv == MotionEvent.ACTION_MOVE) {
                if (getScrollY() > 0) {
                    startY = -1f;
                    pulling = false;
                    ready = false;
                    if (hintView != null && hintView.getVisibility() == View.VISIBLE) {
                        hintView.setVisibility(View.GONE);
                    }
                } else if (startY >= 0f) {
                    float dx = Math.abs(ev.getRawX() - startX);
                    float dy = ev.getRawY() - startY;
                    if (!pulling && dy > slopPx && dy > dx * 1.25f) {
                        pulling = true;
                        MotionEvent cancel = MotionEvent.obtain(ev);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                    }
                    if (pulling) {
                        if (dy > slopPx) {
                            ready = dy >= thresholdPx;
                            if (hintView != null) {
                                hintView.setVisibility(View.VISIBLE);
                                hintView.setText(ready ? releaseText : pullText);
                            }
                        } else {
                            ready = false;
                            if (hintView != null) hintView.setVisibility(View.GONE);
                        }
                        return true;
                    }
                }
            } else if (actEv == MotionEvent.ACTION_UP || actEv == MotionEvent.ACTION_CANCEL) {
                boolean wasPulling = pulling;
                boolean doRefresh = (actEv == MotionEvent.ACTION_UP) && ready;
                startY = -1f;
                pulling = false;
                ready = false;
                if (hintView != null) hintView.setVisibility(View.GONE);
                if (doRefresh && onRefresh != null) {
                    onRefresh.run();
                }
                if (wasPulling) {
                    return true;
                }
            }
            return super.dispatchTouchEvent(ev);
        }
    }

    private static final class ChipWrapLayout extends ViewGroup {
        private final int hGap;
        private final int vGap;

        ChipWrapLayout(Context ctx, int hGapPx, int vGapPx) {
            super(ctx);
            this.hGap = hGapPx;
            this.vGap = vGapPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int maxW = MeasureSpec.getSize(widthMeasureSpec);
            int x = 0;
            int y = 0;
            int rowH = 0;
            int childWSpec = MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST);
            int childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                if (c.getVisibility() == View.GONE) continue;
                c.measure(childWSpec, childHSpec);
                int cw = c.getMeasuredWidth();
                int ch = c.getMeasuredHeight();
                if (x > 0 && x + cw > maxW) {
                    x = 0;
                    y += rowH + vGap;
                    rowH = 0;
                }
                x += cw + hGap;
                if (ch > rowH) rowH = ch;
            }
            setMeasuredDimension(maxW, y + rowH);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int maxW = r - l;
            int x = 0;
            int y = 0;
            int rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                if (c.getVisibility() == View.GONE) continue;
                int cw = c.getMeasuredWidth();
                int ch = c.getMeasuredHeight();
                if (x > 0 && x + cw > maxW) {
                    x = 0;
                    y += rowH + vGap;
                    rowH = 0;
                }
                c.layout(x, y, x + cw, y + ch);
                x += cw + hGap;
                if (ch > rowH) rowH = ch;
            }
        }
    }

    public static Runnable populateStoreTab(Activity act, boolean isDark, ScrollView scrollView, LinearLayout host, Runnable onInstalled) {
        final Palette pal = new Palette(isDark);
        host.removeAllViews();

        final TextView tvPullHint = new TextView(act);
        tvPullHint.setVisibility(View.GONE);
        tvPullHint.setGravity(Gravity.CENTER);
        tvPullHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvPullHint.setTextColor(pal.primary);
        tvPullHint.setPadding(0, dp(act, 2), 0, dp(act, 6));
        host.addView(tvPullHint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout topCard = new LinearLayout(act);
        topCard.setOrientation(LinearLayout.VERTICAL);
        topCard.setBackground(roundedBg(pal.surface, pal.outline, dp(act, 14), dp(act, 1)));
        topCard.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));

        // Row 1: Compact Title + Status + Refresh icon + GitHub Auth
        LinearLayout headerRow = new LinearLayout(act);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        final TextView tvStatus = new TextView(act);
        tvStatus.setText(act.getString(R.string.title_routine_store) + " · " + act.getString(R.string.msg_store_loading));
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvStatus.setTypeface(null, Typeface.BOLD);
        tvStatus.setTextColor(pal.textPrimary);
        tvStatus.setSingleLine(true);
        tvStatus.setEllipsize(TextUtils.TruncateAt.END);
        headerRow.addView(tvStatus, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageButton btnRefresh = new ImageButton(act);
        btnRefresh.setImageResource(R.drawable.ic_ver_check);
        btnRefresh.setColorFilter(pal.textPrimary, PorterDuff.Mode.SRC_IN);
        btnRefresh.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int refPad = dp(act, 9);
        btnRefresh.setPadding(refPad, refPad, refPad, refPad);
        btnRefresh.setContentDescription(act.getString(R.string.btn_refresh));
        btnRefresh.setBackground(roundedBg(pal.surface2, pal.outline, dp(act, 18), dp(act, 1)));
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(dp(act, 36), dp(act, 36));
        refLp.leftMargin = dp(act, 6);
        headerRow.addView(btnRefresh, refLp);

        final Button btnAuth = makePillBtn(act, pal, "", false);
        btnAuth.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnAuth.setMinHeight(dp(act, 36));
        btnAuth.setMinimumHeight(dp(act, 36));
        btnAuth.setPadding(dp(act, 12), dp(act, 6), dp(act, 12), dp(act, 6));
        Runnable refreshAuthLabel = () -> {
            if (RoutineStoreHelper.isLoggedIn(act)) {
                btnAuth.setText("@" + RoutineStoreHelper.getGithubUser(act));
            } else {
                btnAuth.setText(act.getString(R.string.btn_store_github_login));
            }
        };
        refreshAuthLabel.run();
        LinearLayout.LayoutParams authLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 36));
        authLp.leftMargin = dp(act, 6);
        headerRow.addView(btnAuth, authLp);
        topCard.addView(headerRow);

        // Row 2: Slim search bar
        final EditText etSearch = makeInput(act, pal, act.getString(R.string.hint_store_search), false);
        etSearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        etSearch.setPadding(dp(act, 12), dp(act, 8), dp(act, 12), dp(act, 8));
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = dp(act, 8);
        topCard.addView(etSearch, srLp);

        // Row 3: Clean 1-line filter bar: [전체 (N)] [내 루틴 (N)] [카테고리: ... ▾]
        final String[] catKeys = RoutineStoreHelper.STORE_CATEGORIES;
        final String[] activeFilter = new String[] { "all" }; // "all", "mine", or category key
        LinearLayout filterRow = new LinearLayout(act);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.topMargin = dp(act, 8);

        final TextView chipAll = new TextView(act);
        final TextView chipMine = new TextView(act);
        final TextView chipCat = new TextView(act);
        for (TextView c : new TextView[]{chipAll, chipMine, chipCat}) {
            c.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            c.setGravity(Gravity.CENTER);
            c.setSingleLine(true);
            c.setEllipsize(TextUtils.TruncateAt.END);
            c.setIncludeFontPadding(false);
            c.setPadding(dp(act, 6), dp(act, 8), dp(act, 6), dp(act, 8));
        }
        LinearLayout.LayoutParams fAllLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        fAllLp.rightMargin = dp(act, 8);
        LinearLayout.LayoutParams fMineLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        fMineLp.rightMargin = dp(act, 8);
        LinearLayout.LayoutParams fCatLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        filterRow.addView(chipAll, fAllLp);
        filterRow.addView(chipMine, fMineLp);
        filterRow.addView(chipCat, fCatLp);
        topCard.addView(filterRow, csLp);
        host.addView(topCard);

        final LinearLayout listBox = new LinearLayout(act);
        listBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lbLp.topMargin = dp(act, 10);
        host.addView(listBox, lbLp);

        final List<RoutineStoreHelper.StoreRoutine> allItems = new ArrayList<>();

        final Runnable updateChipStyles = () -> {
            String myUser = RoutineStoreHelper.getGithubUser(act);
            int allCnt = allItems.size();
            int mineCnt = 0;
            int catCnt = 0;
            String cur = activeFilter[0];
            boolean isCatMode = !"all".equals(cur) && !"mine".equals(cur);
            for (RoutineStoreHelper.StoreRoutine item : allItems) {
                if (!myUser.isEmpty() && myUser.equalsIgnoreCase(item.author)) mineCnt++;
                if (isCatMode) {
                    String ic = (item.category != null && !item.category.isEmpty() && !"none".equalsIgnoreCase(item.category)) ? item.category : "general";
                    if (cur.equalsIgnoreCase(ic)) catCnt++;
                }
            }

            chipAll.setText(act.getString(R.string.cat_store_all) + " (" + allCnt + ")");
            chipMine.setText(act.getString(R.string.cat_store_mine) + " (" + mineCnt + ")");
            chipCat.setText(isCatMode
                    ? (getCategoryLabel(act, cur) + " (" + catCnt + ") ▾")
                    : (act.getString(R.string.label_store_category) + " ▾"));

            boolean selAll = "all".equals(cur);
            boolean selMine = "mine".equals(cur);
            chipAll.setTextColor(selAll ? pal.onPrimary : pal.textSecondary);
            chipAll.setTypeface(null, selAll ? Typeface.BOLD : Typeface.NORMAL);
            chipAll.setBackground(roundedBg(selAll ? pal.primary : pal.surface2, selAll ? 0 : pal.outline, dp(act, 16), selAll ? 0 : dp(act, 1)));

            chipMine.setTextColor(selMine ? pal.onPrimary : pal.textSecondary);
            chipMine.setTypeface(null, selMine ? Typeface.BOLD : Typeface.NORMAL);
            chipMine.setBackground(roundedBg(selMine ? pal.primary : pal.surface2, selMine ? 0 : pal.outline, dp(act, 16), selMine ? 0 : dp(act, 1)));

            chipCat.setTextColor(isCatMode ? pal.onPrimary : pal.textSecondary);
            chipCat.setTypeface(null, isCatMode ? Typeface.BOLD : Typeface.NORMAL);
            chipCat.setBackground(roundedBg(isCatMode ? pal.primary : pal.surface2, isCatMode ? 0 : pal.outline, dp(act, 16), isCatMode ? 0 : dp(act, 1)));
        };

        final Runnable[] renderRef = new Runnable[1];
        chipAll.setOnClickListener(v -> {
            activeFilter[0] = "all";
            if (renderRef[0] != null) renderRef[0].run();
        });
        chipMine.setOnClickListener(v -> {
            if (!RoutineStoreHelper.isLoggedIn(act)) {
                showGithubLoginDialog(act, isDark, () -> {
                    refreshAuthLabel.run();
                    if (RoutineStoreHelper.isLoggedIn(act)) {
                        activeFilter[0] = "mine";
                        if (renderRef[0] != null) renderRef[0].run();
                    }
                });
                return;
            }
            activeFilter[0] = "mine";
            if (renderRef[0] != null) renderRef[0].run();
        });
        chipCat.setOnClickListener(v -> {
            int dlgTheme = isDark
                    ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                    : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
            String[] keys = new String[catKeys.length + 1];
            String[] labels = new String[catKeys.length + 1];
            keys[0] = "all";
            labels[0] = act.getString(R.string.cat_store_all) + " (" + allItems.size() + ")";
            int checkedIdx = "all".equals(activeFilter[0]) ? 0 : -1;
            for (int i = 0; i < catKeys.length; i++) {
                String ck = catKeys[i];
                keys[i + 1] = ck;
                int c = 0;
                for (RoutineStoreHelper.StoreRoutine it : allItems) {
                    String ic = (it.category != null && !it.category.isEmpty() && !"none".equalsIgnoreCase(it.category)) ? it.category : "general";
                    if (ck.equalsIgnoreCase(ic)) c++;
                }
                labels[i + 1] = getCategoryLabel(act, ck) + " (" + c + ")";
                if (ck.equalsIgnoreCase(activeFilter[0])) checkedIdx = i + 1;
            }
            showCentered(new AlertDialog.Builder(act, dlgTheme)
                    .setTitle(act.getString(R.string.label_store_category))
                    .setSingleChoiceItems(labels, checkedIdx, (d, which) -> {
                        activeFilter[0] = keys[which];
                        d.dismiss();
                        if (renderRef[0] != null) renderRef[0].run();
                    })
                    .setNegativeButton(act.getString(R.string.btn_cancel), null)
                    .create());
        });
        updateChipStyles.run();

        renderRef[0] = () -> {
            refreshAuthLabel.run();
            updateChipStyles.run();
            listBox.removeAllViews();
            String q = etSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
            String curFilter = activeFilter[0];
            String myUser = RoutineStoreHelper.getGithubUser(act);
            int shown = 0;
            for (RoutineStoreHelper.StoreRoutine item : allItems) {
                if ("mine".equals(curFilter)) {
                    if (myUser.isEmpty() || !myUser.equalsIgnoreCase(item.author)) continue;
                } else if (!"all".equals(curFilter)) {
                    String ic = (item.category != null && !item.category.isEmpty() && !"none".equalsIgnoreCase(item.category)) ? item.category : "general";
                    if (!curFilter.equalsIgnoreCase(ic)) continue;
                }
                if (!q.isEmpty() && !matchesQuery(item, q)) continue;
                shown++;
                listBox.addView(buildStoreItemCard(act, pal, item, isDark, () -> {
                    if (onInstalled != null) onInstalled.run();
                    renderRef[0].run();
                }, refreshAuthLabel));
            }
            if (shown == 0 && !allItems.isEmpty()) {
                TextView empty = new TextView(act);
                empty.setText(act.getString("mine".equals(curFilter) ? R.string.msg_store_no_mine : R.string.msg_store_no_match));
                empty.setTextColor(pal.textSecondary);
                empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                empty.setPadding(dp(act, 8), dp(act, 16), dp(act, 8), dp(act, 16));
                listBox.addView(empty);
            }
            if (!allItems.isEmpty()) {
                tvStatus.setText(act.getString(R.string.title_routine_store) + " (" + shown + ")");
            }
        };

        Runnable loadCatalog = () -> {
            refreshAuthLabel.run();
            tvStatus.setText(act.getString(R.string.title_routine_store) + " · " + act.getString(R.string.msg_store_loading));
            EXEC.execute(() -> {
                try {
                    List<RoutineStoreHelper.StoreRoutine> fetched = RoutineStoreHelper.fetchCatalog();
                    MAIN.post(() -> {
                        allItems.clear();
                        allItems.addAll(fetched);
                        if (fetched.isEmpty()) {
                            tvStatus.setText(act.getString(R.string.title_routine_store) + " (0)");
                        }
                        renderRef[0].run();
                    });
                } catch (Throwable t) {
                    MAIN.post(() -> tvStatus.setText(act.getString(R.string.msg_store_load_failed_fmt, String.valueOf(t.getMessage()))));
                }
            });
        };

        btnAuth.setOnClickListener(v -> showGithubLoginDialog(act, isDark, refreshAuthLabel));
        btnRefresh.setOnClickListener(v -> loadCatalog.run());
        if (scrollView instanceof PullRefreshScrollView) {
            ((PullRefreshScrollView) scrollView).configurePullRefresh(
                    tvPullHint,
                    act.getString(R.string.msg_store_pull_refresh),
                    act.getString(R.string.msg_store_release_refresh),
                    loadCatalog);
        }
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { renderRef[0].run(); }
        });

        return loadCatalog;
    }

    public static void showStoreDialog(Activity act, boolean isDark, Runnable onRoutinesChanged) {
        final Palette pal = new Palette(isDark);
        final LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(pal.bg);
        root.setPadding(dp(act, 16), dp(act, 14), dp(act, 16), dp(act, 14));

        final Dialog[] dlgRef = new Dialog[1];

        // Header
        LinearLayout header = new LinearLayout(act);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(act);
        tvTitle.setText(act.getString(R.string.title_routine_store));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextColor(pal.textPrimary);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Button btnAuth = makePillBtn(act, pal, "", false);
        LinearLayout.LayoutParams authLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        authLp.rightMargin = dp(act, 8);
        header.addView(btnAuth, authLp);

        Button btnClose = makeCloseBtn(act, pal, () -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        header.addView(btnClose, new LinearLayout.LayoutParams(dp(act, 36), dp(act, 36)));
        root.addView(header);

        Runnable refreshAuthLabel = () -> {
            if (RoutineStoreHelper.isLoggedIn(act)) {
                btnAuth.setText("@" + RoutineStoreHelper.getGithubUser(act));
            } else {
                btnAuth.setText(act.getString(R.string.btn_store_github_login));
            }
        };
        refreshAuthLabel.run();
        btnAuth.setOnClickListener(v -> showGithubLoginDialog(act, isDark, refreshAuthLabel));

        // Search + Refresh row
        LinearLayout searchRow = new LinearLayout(act);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = dp(act, 10);
        srLp.bottomMargin = dp(act, 8);

        final EditText etSearch = makeInput(act, pal, act.getString(R.string.hint_store_search), false);
        searchRow.addView(etSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnRefresh = makePillBtn(act, pal, act.getString(R.string.btn_refresh), false);
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        refLp.leftMargin = dp(act, 8);
        searchRow.addView(btnRefresh, refLp);
        root.addView(searchRow, srLp);

        final TextView tvStatus = new TextView(act);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvStatus.setTextColor(pal.textSecondary);
        tvStatus.setText(act.getString(R.string.msg_store_loading));
        tvStatus.setPadding(dp(act, 2), dp(act, 2), dp(act, 2), dp(act, 8));
        root.addView(tvStatus);

        ScrollView scroll = new ScrollView(act);
        final LinearLayout listBox = new LinearLayout(act);
        listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final List<RoutineStoreHelper.StoreRoutine> allItems = new ArrayList<>();
        final Runnable[] renderRef = new Runnable[1];

        renderRef[0] = () -> {
            listBox.removeAllViews();
            String q = etSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
            int shown = 0;
            for (RoutineStoreHelper.StoreRoutine item : allItems) {
                if (!q.isEmpty() && !matchesQuery(item, q)) continue;
                shown++;
                listBox.addView(buildStoreItemCard(act, pal, item, isDark, () -> {
                    if (onRoutinesChanged != null) onRoutinesChanged.run();
                    renderRef[0].run();
                }, refreshAuthLabel));
            }
            if (allItems.isEmpty()) {
                return;
            }
            if (shown == 0) {
                TextView empty = new TextView(act);
                empty.setText(act.getString(R.string.msg_store_no_match));
                empty.setTextColor(pal.textSecondary);
                empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                empty.setPadding(dp(act, 8), dp(act, 24), dp(act, 8), dp(act, 24));
                empty.setGravity(Gravity.CENTER);
                listBox.addView(empty);
            } else {
                tvStatus.setText(act.getString(R.string.msg_store_count_fmt, shown));
            }
        };

        Runnable loadCatalog = () -> {
            tvStatus.setText(act.getString(R.string.msg_store_loading));
            EXEC.execute(() -> {
                try {
                    List<RoutineStoreHelper.StoreRoutine> fetched = RoutineStoreHelper.fetchCatalog();
                    MAIN.post(() -> {
                        allItems.clear();
                        allItems.addAll(fetched);
                        if (fetched.isEmpty()) {
                            tvStatus.setText(act.getString(R.string.msg_store_empty));
                        }
                        renderRef[0].run();
                    });
                } catch (Throwable t) {
                    MAIN.post(() -> tvStatus.setText(act.getString(R.string.msg_store_load_failed_fmt, String.valueOf(t.getMessage()))));
                }
            });
        };

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { renderRef[0].run(); }
        });
        btnRefresh.setOnClickListener(v -> loadCatalog.run());

        dlgRef[0] = createFullscreenDialog(act, pal, root);
        dlgRef[0].show();
        loadCatalog.run();
    }

    private static boolean matchesQuery(RoutineStoreHelper.StoreRoutine item, String q) {
        if (item.name.toLowerCase(Locale.ROOT).contains(q)) return true;
        if (item.description.toLowerCase(Locale.ROOT).contains(q)) return true;
        if (item.author.toLowerCase(Locale.ROOT).contains(q)) return true;
        if (item.targetPackage.toLowerCase(Locale.ROOT).contains(q)) return true;
        for (String t : item.tags) {
            if (t.toLowerCase(Locale.ROOT).contains(q)) return true;
        }
        return false;
    }

    private static View buildStoreItemCard(
            Activity act, Palette pal, RoutineStoreHelper.StoreRoutine item, boolean isDark,
            Runnable onInstalled, Runnable onAuthChanged) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg(pal.surface, pal.outline, dp(act, 14), dp(act, 1)));
        card.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.bottomMargin = dp(act, 10);
        card.setLayoutParams(cLp);

        LinearLayout topRow = new LinearLayout(act);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvName = new TextView(act);
        tvName.setText(item.name);
        tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tvName.setTypeface(null, Typeface.BOLD);
        tvName.setTextColor(pal.textPrimary);
        tvName.setMaxLines(1);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        topRow.addView(tvName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        AutomationStore.Routine installed = AutomationStore.findByStoreId(act, item.id);
        boolean isInstalled = installed != null;
        boolean isMine = RoutineStoreHelper.isLoggedIn(act)
                && RoutineStoreHelper.getGithubUser(act).equalsIgnoreCase(item.author);
        boolean hasUpdate = isInstalled
                && (installed.storeVersion > 0 ? installed.storeVersion < item.storeVersion : !isMine);
        String btnLabel = hasUpdate
                ? act.getString(R.string.btn_store_update)
                : (isInstalled ? act.getString(R.string.btn_store_go_routine) : act.getString(R.string.btn_store_install));
        Button btnInstall = makePillBtn(act, pal, btnLabel, !isInstalled || hasUpdate);
        btnInstall.setOnClickListener(v -> {
            if (isInstalled && !hasUpdate && installed != null && act instanceof MainActivity) {
                ((MainActivity) act).navigateToRoutineAndHighlight(installed.id);
                return;
            }
            installRoutineAsync(act, item, btnInstall, null, onInstalled);
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.leftMargin = dp(act, 8);
        topRow.addView(btnInstall, bLp);
        card.addView(topRow);

        String ratingText = item.ratingCount > 0
                ? String.format(Locale.US, "★ %.1f (%d)", item.avgRating, item.ratingCount)
                : act.getString(R.string.msg_store_no_rating);
        TextView tvMeta = new TextView(act);
        String forkMeta = item.forkCount > 0 ? (" · 🍴 " + item.forkCount) : "";
        tvMeta.setText("@" + item.author + " · v" + item.storeVersion + " · " + ratingText + " · 💬 " + item.commentCount + forkMeta);
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvMeta.setTextColor(pal.textSecondary);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.topMargin = dp(act, 3);
        card.addView(tvMeta, mLp);

        if (item.forkedFrom != null && !item.forkedFrom.isEmpty()) {
            TextView tvFork = new TextView(act);
            String forkLabel = act.getString(R.string.label_store_forked_from_fmt,
                    item.forkedFromAuthor != null && !item.forkedFromAuthor.isEmpty() ? item.forkedFromAuthor : item.forkedFrom);
            if (item.forkRootId != null && !item.forkRootId.isEmpty() && !item.forkRootId.equals(item.forkedFrom)) {
                String rootLabel = (item.forkRootAuthor != null && !item.forkRootAuthor.isEmpty()) ? item.forkRootAuthor : item.forkRootId;
                forkLabel += act.getString(R.string.store_fork_original_author_fmt, rootLabel);
            }
            tvFork.setText(forkLabel);
            tvFork.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvFork.setTextColor(pal.primary);
            LinearLayout.LayoutParams fkLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fkLp.topMargin = dp(act, 4);
            card.addView(tvFork, fkLp);
        }

        if (!item.description.isEmpty()) {
            TextView tvDesc = new TextView(act);
            tvDesc.setText(item.description);
            tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tvDesc.setTextColor(pal.textPrimary);
            tvDesc.setMaxLines(2);
            tvDesc.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.topMargin = dp(act, 6);
            card.addView(tvDesc, dLp);
        }

        String badgeSummary = formatTagsAndRisks(act, item);
        if (!badgeSummary.isEmpty()) {
            TextView tvBadges = new TextView(act);
            tvBadges.setText(badgeSummary);
            tvBadges.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            tvBadges.setTextColor(item.riskFlags.isEmpty() ? pal.textSecondary : pal.warnText);
            LinearLayout.LayoutParams tgLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tgLp.topMargin = dp(act, 6);
            card.addView(tvBadges, tgLp);
        }

        card.setOnClickListener(v -> showRoutineDetailDialog(act, isDark, item, onInstalled, onAuthChanged));
        return card;
    }

    private static String formatTagsAndRisks(Context context, RoutineStoreHelper.StoreRoutine item) {
        StringBuilder sb = new StringBuilder();
        if (item.linkedTaskCount > 0) {
            sb.append(context.getString(R.string.store_linked_task_badge_fmt, item.linkedTaskCount));
        }
        if (item.linkedTriggerCount > 0) {
            if (sb.length() > 0) sb.append("  ");
            sb.append(context.getString(R.string.store_linked_trigger_badge_fmt, item.linkedTriggerCount));
        }
        for (String rf : item.riskFlags) {
            if (sb.length() > 0) sb.append("  ");
            sb.append("⚠ ").append(rf);
        }
        for (String t : item.tags) {
            if (sb.length() > 0) sb.append("  ");
            sb.append("#").append(t);
        }
        return sb.toString();
    }

    private static View buildLinkedRow(Context act, Palette pal, String title, String sub) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(roundedBg(pal.surface2, pal.outline, dp(act, 10), dp(act, 1)));
        row.setPadding(dp(act, 12), dp(act, 8), dp(act, 12), dp(act, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(act, 7);
        row.setLayoutParams(lp);

        TextView tvT = new TextView(act);
        tvT.setText(title);
        tvT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvT.setTypeface(null, Typeface.BOLD);
        tvT.setTextColor(pal.textPrimary);
        row.addView(tvT);

        if (sub != null && !sub.isEmpty()) {
            TextView tvS = new TextView(act);
            tvS.setText(sub);
            tvS.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvS.setTextColor(pal.textSecondary);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(act, 2);
            row.addView(tvS, slp);
        }
        return row;
    }

    private static void installRoutineAsync(
            Activity act, RoutineStoreHelper.StoreRoutine item, Button btn, Dialog detailDlgToClose, Runnable onInstalled) {
        AutomationStore.Routine existing = AutomationStore.findByStoreId(act, item.id);
        if (existing != null) {
            boolean isDark = (act.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            int theme = isDark
                    ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                    : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
            showCentered(new AlertDialog.Builder(act, theme)
                    .setTitle(act.getString(R.string.dlg_store_exists_title))
                    .setMessage(act.getString(R.string.dlg_store_exists_msg_fmt, item.name))
                    .setPositiveButton(act.getString(R.string.btn_store_overwrite), (d, w) ->
                            doInstallRoutineAsync(act, item, btn, true, detailDlgToClose, onInstalled))
                    .setNeutralButton(act.getString(R.string.btn_store_add_new), (d, w) ->
                            doInstallRoutineAsync(act, item, btn, false, detailDlgToClose, onInstalled))
                    .setNegativeButton(act.getString(R.string.btn_cancel), null)
                    .create());
            return;
        }
        doInstallRoutineAsync(act, item, btn, true, detailDlgToClose, onInstalled);
    }

    private static void doInstallRoutineAsync(
            Activity act, RoutineStoreHelper.StoreRoutine item, Button btn, boolean overwriteExisting, Dialog detailDlgToClose, Runnable onInstalled) {
        btn.setEnabled(false);
        btn.setText("...");
        EXEC.execute(() -> {
            try {
                RoutineStoreHelper.InstallResult res = RoutineStoreHelper.installRoutineWithLinked(act, item, overwriteExisting);
                MAIN.post(() -> {
                    String msg = (res.linkedTasksInstalled > 0 || res.linkedTriggersInstalled > 0)
                            ? act.getString(R.string.toast_store_installed_linked_fmt, item.name, res.linkedTasksInstalled, res.linkedTriggersInstalled)
                            : act.getString(R.string.toast_store_installed_fmt, item.name);
                    Toast.makeText(act, msg, Toast.LENGTH_LONG).show();
                    btn.setEnabled(true);
                    btn.setText(act.getString(R.string.btn_store_go_routine));
                    final String installedLocalId = (res.routine != null) ? res.routine.id : null;
                    btn.setOnClickListener(v -> {
                        if (detailDlgToClose != null && detailDlgToClose.isShowing()) {
                            detailDlgToClose.dismiss();
                        }
                        if (act instanceof MainActivity && installedLocalId != null) {
                            ((MainActivity) act).navigateToRoutineAndHighlight(installedLocalId);
                        }
                    });
                    if (onInstalled != null) onInstalled.run();
                });
            } catch (Throwable t) {
                MAIN.post(() -> {
                    btn.setEnabled(true);
                    btn.setText(act.getString(R.string.btn_store_install));
                    Toast.makeText(act, act.getString(R.string.toast_store_install_failed_fmt, String.valueOf(t.getMessage())), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    public static void openRoutineById(Activity act, boolean isDark, String routineId, Runnable onInstalled) {
        if (act == null || routineId == null || routineId.trim().isEmpty()) return;
        final String targetId = routineId.trim();
        Toast.makeText(act, act.getString(R.string.msg_store_loading), Toast.LENGTH_SHORT).show();
        EXEC.execute(() -> {
            try {
                List<RoutineStoreHelper.StoreRoutine> items = RoutineStoreHelper.fetchCatalog();
                RoutineStoreHelper.StoreRoutine found = null;
                for (RoutineStoreHelper.StoreRoutine it : items) {
                    if (targetId.equalsIgnoreCase(it.id)) {
                        found = it;
                        break;
                    }
                }
                final RoutineStoreHelper.StoreRoutine match = found;
                MAIN.post(() -> {
                    if (match != null) {
                        showRoutineDetailDialog(act, isDark, match, onInstalled, null);
                    } else {
                        Toast.makeText(act, act.getString(R.string.toast_store_routine_not_found), Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Throwable t) {
                MAIN.post(() -> Toast.makeText(act, act.getString(R.string.msg_store_load_failed_fmt, String.valueOf(t.getMessage())), Toast.LENGTH_LONG).show());
            }
        });
    }

    private static void showCodePreviewDialog(Activity act, boolean isDark, RoutineStoreHelper.StoreRoutine item) {
        final Palette pal = new Palette(isDark);
        final Dialog[] dlgRef = new Dialog[1];

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(pal.bg);
        root.setPadding(dp(act, 14), dp(act, 14), dp(act, 14), dp(act, 14));

        LinearLayout header = new LinearLayout(act);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, dp(act, 6), 0, dp(act, 10));

        TextView tvTitle = new TextView(act);
        tvTitle.setText(item.name + " · " + act.getString(R.string.btn_store_preview_code));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextColor(pal.textPrimary);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final String[] loadedCode = new String[] { "" };
        Button btnCopy = makePillBtn(act, pal, act.getString(R.string.btn_copy), false);
        btnCopy.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnCopy.setMinHeight(dp(act, 34));
        btnCopy.setMinimumHeight(dp(act, 34));
        btnCopy.setPadding(dp(act, 12), dp(act, 4), dp(act, 12), dp(act, 4));
        btnCopy.setOnClickListener(v -> {
            if (!loadedCode[0].isEmpty()) {
                copyText(act, loadedCode[0]);
                Toast.makeText(act, act.getString(R.string.toast_copied, item.name), Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 34));
        cpLp.leftMargin = dp(act, 8);
        header.addView(btnCopy, cpLp);

        Button btnClose = makeCloseBtn(act, pal, () -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(dp(act, 34), dp(act, 34));
        clLp.leftMargin = dp(act, 8);
        header.addView(btnClose, clLp);
        root.addView(header);

        ScrollView vScroll = new ScrollView(act);
        vScroll.setFillViewport(true);
        vScroll.setBackground(roundedBg(pal.surface, pal.outline, dp(act, 12), dp(act, 1)));
        HorizontalScrollView hScroll = new HorizontalScrollView(act);
        hScroll.setFillViewport(true);
        hScroll.setHorizontalScrollBarEnabled(true);

        final TextView tvCode = new TextView(act);
        tvCode.setTypeface(Typeface.MONOSPACE);
        tvCode.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvCode.setTextColor(pal.textPrimary);
        tvCode.setHorizontallyScrolling(true);
        tvCode.setText(act.getString(R.string.msg_store_loading));
        tvCode.setPadding(dp(act, 12), dp(act, 12), dp(act, 12), dp(act, 12));

        hScroll.addView(tvCode, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        vScroll.addView(hScroll, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(vScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dlgRef[0] = createFullscreenDialog(act, pal, root);
        dlgRef[0].show();

        EXEC.execute(() -> {
            try {
                JSONObject full = RoutineStoreHelper.fetchRoutineJson(item);
                String code = full.optString("code", "");
                loadedCode[0] = code;
                MAIN.post(() -> tvCode.setText(code));
            } catch (Throwable t) {
                MAIN.post(() -> tvCode.setText("Error: " + t.getMessage()));
            }
        });
    }

    private static void showRoutineDetailDialog(
            Activity act, boolean isDark, RoutineStoreHelper.StoreRoutine item,
            Runnable onInstalled, Runnable onAuthChanged) {
        final Palette pal = new Palette(isDark);
        final Dialog[] dlgRef = new Dialog[1];

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(pal.bg);
        root.setPadding(dp(act, 16), dp(act, 14), dp(act, 16), dp(act, 14));

        // Header
        LinearLayout header = new LinearLayout(act);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvTitle = new TextView(act);
        tvTitle.setText(item.name);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextColor(pal.textPrimary);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnShareLink = makePillBtn(act, pal, act.getString(R.string.btn_store_share_link), false);
        btnShareLink.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnShareLink.setMinHeight(dp(act, 34));
        btnShareLink.setMinimumHeight(dp(act, 34));
        btnShareLink.setPadding(dp(act, 12), dp(act, 4), dp(act, 12), dp(act, 4));
        btnShareLink.setOnClickListener(v -> {
            String shareUrl = RoutineStoreHelper.STORE_PAGES_BASE + "/r/" + item.id + "/";
            String shareText = act.getString(R.string.store_share_prefix_fmt, item.name, shareUrl);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, shareText);
            try {
                act.startActivity(Intent.createChooser(send, act.getString(R.string.btn_store_share_link)));
            } catch (Throwable ignored) {
                copyText(act, shareUrl);
                Toast.makeText(act, act.getString(R.string.toast_copied, shareUrl), Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams slLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 34));
        slLp.leftMargin = dp(act, 8);
        header.addView(btnShareLink, slLp);

        Button btnClose = makeCloseBtn(act, pal, () -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
        });
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(dp(act, 34), dp(act, 34));
        clLp.leftMargin = dp(act, 8);
        header.addView(btnClose, clLp);
        root.addView(header);

        ScrollView scroll = new ScrollView(act);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(act, 10), 0, dp(act, 16));
        scroll.addView(body, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Meta & Description card
        LinearLayout infoCard = new LinearLayout(act);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setBackground(roundedBg(pal.surface, pal.outline, dp(act, 14), dp(act, 1)));
        infoCard.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));

        final TextView tvRatingSummary = new TextView(act);
        tvRatingSummary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvRatingSummary.setTextColor(pal.textSecondary);
        tvRatingSummary.setText("@" + item.author + " · v" + item.storeVersion + " · "
                + (item.ratingCount > 0 ? String.format(Locale.US, "★ %.1f (%d)", item.avgRating, item.ratingCount) : act.getString(R.string.msg_store_no_rating)));
        infoCard.addView(tvRatingSummary);

        if (item.forkedFrom != null && !item.forkedFrom.isEmpty()) {
            TextView tvFork = new TextView(act);
            tvFork.setText(act.getString(R.string.label_store_forked_from_fmt,
                    item.forkedFromAuthor != null && !item.forkedFromAuthor.isEmpty() ? item.forkedFromAuthor : item.forkedFrom));
            tvFork.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvFork.setTextColor(pal.primary);
            LinearLayout.LayoutParams fkLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fkLp.topMargin = dp(act, 6);
            tvFork.setOnClickListener(v -> {
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                openRoutineById(act, isDark, item.forkedFrom, onInstalled);
            });
            infoCard.addView(tvFork, fkLp);

            if (item.forkRootId != null && !item.forkRootId.isEmpty() && !item.forkRootId.equals(item.forkedFrom)) {
                TextView tvRoot = new TextView(act);
                String rootAuthor = (item.forkRootAuthor != null && !item.forkRootAuthor.isEmpty()) ? item.forkRootAuthor : item.forkRootId;
                tvRoot.setText(act.getString(R.string.store_view_original_fmt, rootAuthor));
                tvRoot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                tvRoot.setTextColor(pal.textSecondary);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.topMargin = dp(act, 3);
                tvRoot.setOnClickListener(v -> {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    openRoutineById(act, isDark, item.forkRootId, onInstalled);
                });
                infoCard.addView(tvRoot, rLp);
            }
        }

        if (!item.description.isEmpty()) {
            TextView tvDesc = new TextView(act);
            tvDesc.setText(item.description);
            tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tvDesc.setTextColor(pal.textPrimary);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.topMargin = dp(act, 8);
            infoCard.addView(tvDesc, dLp);
        }

        if (!item.usedTools.isEmpty()) {
            TextView tvTools = new TextView(act);
            tvTools.setText(act.getString(R.string.label_store_used_tools) + ": " + TextUtils.join(", ", item.usedTools));
            tvTools.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvTools.setTextColor(pal.textSecondary);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tLp.topMargin = dp(act, 8);
            infoCard.addView(tvTools, tLp);
        }

        if (!item.riskFlags.isEmpty()) {
            TextView tvWarn = new TextView(act);
            tvWarn.setText("⚠ " + act.getString(R.string.msg_store_risk_warn_fmt, TextUtils.join(", ", item.riskFlags)));
            tvWarn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvWarn.setTextColor(pal.warnText);
            tvWarn.setBackground(roundedBg(pal.warnBg, 0, dp(act, 8), 0));
            tvWarn.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wLp.topMargin = dp(act, 8);
            infoCard.addView(tvWarn, wLp);
        }

        AutomationStore.Routine installed = AutomationStore.findByStoreId(act, item.id);
        boolean isInstalled = installed != null;
        boolean isMine = RoutineStoreHelper.isLoggedIn(act)
                && RoutineStoreHelper.getGithubUser(act).equalsIgnoreCase(item.author);
        boolean hasUpdate = isInstalled
                && (installed.storeVersion > 0 ? installed.storeVersion < item.storeVersion : !isMine);
        Button btnInstall = makePillBtn(act, pal,
                hasUpdate ? act.getString(R.string.btn_store_update)
                        : (isInstalled ? act.getString(R.string.btn_store_go_routine) : act.getString(R.string.btn_store_install)),
                !isInstalled || hasUpdate);
        btnInstall.setOnClickListener(v -> {
            if (isInstalled && !hasUpdate && installed != null && act instanceof MainActivity) {
                if (dlgRef[0] != null && dlgRef[0].isShowing()) dlgRef[0].dismiss();
                ((MainActivity) act).navigateToRoutineAndHighlight(installed.id);
                return;
            }
            installRoutineAsync(act, item, btnInstall, dlgRef[0], onInstalled);
        });

        Button btnPreview = makePillBtn(act, pal, act.getString(R.string.btn_store_preview_code), false);
        btnPreview.setOnClickListener(v -> showCodePreviewDialog(act, isDark, item));

        if (isMine) {
            // My own routine: clean 2x2 grid (Row 1: Go to Routine | Code Preview, Row 2: Category | Delete)
            LinearLayout actionRow = new LinearLayout(act);
            actionRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            arLp.topMargin = dp(act, 12);
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(0, dp(act, 40), 1f);
            iLp.rightMargin = dp(act, 8);
            actionRow.addView(btnInstall, iLp);
            actionRow.addView(btnPreview, new LinearLayout.LayoutParams(0, dp(act, 40), 1f));
            infoCard.addView(actionRow, arLp);
        } else {
            // Other user's routine: Row 1 = Full-width Primary CTA, Row 2 = 50:50 (Code Preview | Fork & Edit)
            LinearLayout.LayoutParams ctaLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 42));
            ctaLp.topMargin = dp(act, 12);
            infoCard.addView(btnInstall, ctaLp);

            LinearLayout secRow = new LinearLayout(act);
            secRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            srLp.topMargin = dp(act, 8);

            LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(0, dp(act, 40), 1f);
            pvLp.rightMargin = dp(act, 8);
            secRow.addView(btnPreview, pvLp);

            Button btnFork = makePillBtn(act, pal, act.getString(R.string.btn_store_fork), false);
            btnFork.setOnClickListener(v -> {
                btnFork.setEnabled(false);
                btnFork.setText("...");
                EXEC.execute(() -> {
                    try {
                        RoutineStoreHelper.InstallResult res = RoutineStoreHelper.forkRoutine(act, item);
                        MAIN.post(() -> {
                            btnFork.setEnabled(true);
                            btnFork.setText(act.getString(R.string.btn_store_fork));
                            Toast.makeText(act, act.getString(R.string.toast_store_forked_fmt, item.name), Toast.LENGTH_LONG).show();
                            if (onInstalled != null) onInstalled.run();
                            if (dlgRef[0] != null && dlgRef[0].isShowing()) dlgRef[0].dismiss();
                            if (act instanceof MainActivity && res.routine != null && res.routine.id != null) {
                                ((MainActivity) act).navigateToRoutineAndHighlight(res.routine.id);
                            }
                        });
                    } catch (Throwable t) {
                        MAIN.post(() -> {
                            btnFork.setEnabled(true);
                            btnFork.setText(act.getString(R.string.btn_store_fork));
                            Toast.makeText(act, String.valueOf(t.getMessage()), Toast.LENGTH_LONG).show();
                        });
                    }
                });
            });
            secRow.addView(btnFork, new LinearLayout.LayoutParams(0, dp(act, 40), 1f));
            infoCard.addView(secRow, srLp);
        }

        if (RoutineStoreHelper.isLoggedIn(act)
                && RoutineStoreHelper.getGithubUser(act).equalsIgnoreCase(item.author)) {
            LinearLayout ownerRow = new LinearLayout(act);
            ownerRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams orLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            orLp.topMargin = dp(act, 10);

            Button btnEditCat = makePillBtn(act, pal,
                    act.getString(R.string.btn_store_edit_category_fmt, getCategoryLabel(act, item.category)), false);
            btnEditCat.setOnClickListener(v -> {
                int dlgTheme = isDark
                        ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
                String[] cats = RoutineStoreHelper.STORE_CATEGORIES;
                String[] labels = new String[cats.length];
                int curIdx = cats.length - 1;
                for (int i = 0; i < cats.length; i++) {
                    labels[i] = getCategoryLabel(act, cats[i]);
                    if (cats[i].equalsIgnoreCase(item.category)) curIdx = i;
                }
                final int[] selIdx = new int[] { curIdx };
                showCentered(new AlertDialog.Builder(act, dlgTheme)
                        .setTitle(act.getString(R.string.dlg_store_edit_category_title))
                        .setSingleChoiceItems(labels, curIdx, (d, which) -> selIdx[0] = which)
                        .setPositiveButton(act.getString(R.string.btn_store_submit), (d, w) -> {
                            String chosen = cats[selIdx[0]];
                            btnEditCat.setEnabled(false);
                            EXEC.execute(() -> {
                                try {
                                    RoutineStoreHelper.requestUpdateCategory(act, item, chosen);
                                    item.category = chosen;
                                    MAIN.post(() -> {
                                        btnEditCat.setEnabled(true);
                                        btnEditCat.setText(act.getString(R.string.btn_store_edit_category_fmt, getCategoryLabel(act, chosen)));
                                        if (onInstalled != null) onInstalled.run();
                                        Toast.makeText(act, act.getString(R.string.toast_store_category_updated), Toast.LENGTH_LONG).show();
                                    });
                                } catch (Throwable t) {
                                    MAIN.post(() -> {
                                        btnEditCat.setEnabled(true);
                                        Toast.makeText(act, String.valueOf(t.getMessage()), Toast.LENGTH_LONG).show();
                                    });
                                }
                            });
                        })
                        .setNegativeButton(act.getString(R.string.btn_cancel), null)
                        .create());
            });
            LinearLayout.LayoutParams ecLp = new LinearLayout.LayoutParams(0, dp(act, 40), 1f);
            ecLp.rightMargin = dp(act, 8);
            ownerRow.addView(btnEditCat, ecLp);

            Button btnDeleteMine = makePillBtn(act, pal, act.getString(R.string.btn_store_delete_mine), false);
            btnDeleteMine.setTextColor(pal.warnText);
            btnDeleteMine.setBackground(roundedBg(pal.warnBg, pal.warnText, dp(act, 18), dp(act, 1)));
            btnDeleteMine.setOnClickListener(v -> {
                int dlgTheme = isDark
                        ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
                showCentered(new AlertDialog.Builder(act, dlgTheme)
                        .setTitle(act.getString(R.string.dlg_store_delete_title))
                        .setMessage(act.getString(R.string.dlg_store_delete_msg_fmt, item.name))
                        .setPositiveButton(act.getString(R.string.btn_store_delete_mine), (d, w) -> {
                            btnDeleteMine.setEnabled(false);
                            EXEC.execute(() -> {
                                try {
                                    RoutineStoreHelper.requestDeleteRoutine(act, item);
                                    MAIN.post(() -> {
                                        Toast.makeText(act, act.getString(R.string.toast_store_delete_requested), Toast.LENGTH_LONG).show();
                                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                                    });
                                } catch (Throwable t) {
                                    MAIN.post(() -> {
                                        btnDeleteMine.setEnabled(true);
                                        Toast.makeText(act, String.valueOf(t.getMessage()), Toast.LENGTH_LONG).show();
                                    });
                                }
                            });
                        })
                        .setNegativeButton(act.getString(R.string.btn_cancel), null)
                        .create());
            });
            ownerRow.addView(btnDeleteMine, new LinearLayout.LayoutParams(0, dp(act, 40), 1f));
            infoCard.addView(ownerRow, orLp);
        }

        body.addView(infoCard);

        // Linked Scheduled Tasks & Notification Triggers preview card
        if (item.linkedTaskCount > 0 || item.linkedTriggerCount > 0) {
            LinearLayout linkedCard = new LinearLayout(act);
            linkedCard.setOrientation(LinearLayout.VERTICAL);
            linkedCard.setBackground(roundedBg(pal.surface, pal.outline, dp(act, 14), dp(act, 1)));
            linkedCard.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));
            LinearLayout.LayoutParams lcLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lcLp.topMargin = dp(act, 12);

            TextView tvLinkedTitle = new TextView(act);
            tvLinkedTitle.setText(act.getString(R.string.store_linked_items_title_fmt, item.linkedTaskCount, item.linkedTriggerCount));
            tvLinkedTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tvLinkedTitle.setTypeface(null, Typeface.BOLD);
            tvLinkedTitle.setTextColor(pal.textPrimary);
            linkedCard.addView(tvLinkedTitle);

            final LinearLayout linkedItemsBox = new LinearLayout(act);
            linkedItemsBox.setOrientation(LinearLayout.VERTICAL);
            TextView tvLoadingLinked = new TextView(act);
            tvLoadingLinked.setText(act.getString(R.string.msg_store_loading));
            tvLoadingLinked.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvLoadingLinked.setTextColor(pal.textSecondary);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = dp(act, 6);
            linkedItemsBox.addView(tvLoadingLinked, llp);
            linkedCard.addView(linkedItemsBox);

            TextView tvLinkedNote = new TextView(act);
            tvLinkedNote.setText(R.string.store_linked_items_disabled_note);
            tvLinkedNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            tvLinkedNote.setTextColor(pal.textSecondary);
            LinearLayout.LayoutParams lnp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lnp.topMargin = dp(act, 8);
            linkedCard.addView(tvLinkedNote, lnp);

            body.addView(linkedCard, lcLp);

            EXEC.execute(() -> {
                try {
                    JSONObject full = RoutineStoreHelper.fetchRoutineJson(item);
                    org.json.JSONArray tArr = full.optJSONArray("scheduled_tasks");
                    org.json.JSONArray trArr = full.optJSONArray("notification_triggers");
                    MAIN.post(() -> {
                        linkedItemsBox.removeAllViews();
                        String[] dayNames = new String[]{"", act.getString(R.string.day_sun), act.getString(R.string.day_mon), act.getString(R.string.day_tue), act.getString(R.string.day_wed), act.getString(R.string.day_thu), act.getString(R.string.day_fri), act.getString(R.string.day_sat)};
                        if (tArr != null) {
                            for (int i = 0; i < tArr.length(); i++) {
                                JSONObject to = tArr.optJSONObject(i);
                                if (to == null) continue;
                                String tName = to.optString("name", act.getString(R.string.store_linked_task_fallback));
                                String st = to.optString("schedule_type", "daily");
                                String hhmm = String.format(Locale.US, "%02d:%02d", to.optInt("hour", 0), to.optInt("minute", 0));
                                String desc;
                                if ("daily".equals(st)) desc = act.getString(R.string.store_linked_schedule_daily_fmt, hhmm);
                                else if ("weekly".equals(st)) {
                                    StringBuilder ds = new StringBuilder();
                                    org.json.JSONArray da = to.optJSONArray("days_of_week");
                                    if (da != null) {
                                        for (int j = 0; j < da.length(); j++) {
                                            int d = da.optInt(j, 0);
                                            if (ds.length() > 0) ds.append(",");
                                            ds.append(d >= 1 && d <= 7 ? dayNames[d] : String.valueOf(d));
                                        }
                                    }
                                    desc = act.getString(R.string.store_linked_schedule_weekly_fmt, ds.toString(), hhmm);
                                } else if ("interval".equals(st)) {
                                    desc = act.getString(R.string.store_linked_schedule_interval_fmt, to.optInt("interval_minutes", 60));
                                } else {
                                    desc = act.getString(R.string.store_linked_schedule_once);
                                }
                                linkedItemsBox.addView(buildLinkedRow(act, pal, "⏰ " + tName, desc));
                            }
                        }
                        if (trArr != null) {
                            for (int i = 0; i < trArr.length(); i++) {
                                JSONObject tro = trArr.optJSONObject(i);
                                if (tro == null) continue;
                                String trName = tro.optString("name", act.getString(R.string.store_linked_trigger_fallback));
                                String trDesc = tro.optString("description", "").trim();
                                if (trDesc.isEmpty()) {
                                    StringBuilder sb = new StringBuilder();
                                    String tt = tro.optString("trigger_type", "");
                                    String pkg = tro.optString("package_name", "");
                                    JSONObject cfg = tro.optJSONObject("config");
                                    String ev = cfg != null ? cfg.optString("event", "") : "";
                                    if (!tt.isEmpty()) sb.append(tt);
                                    if (!pkg.isEmpty()) { if (sb.length() > 0) sb.append(" · "); sb.append(pkg); }
                                    if (!ev.isEmpty()) { if (sb.length() > 0) sb.append(" · "); sb.append(ev); }
                                    trDesc = sb.length() > 0 ? sb.toString() : act.getString(R.string.store_linked_event_trigger_fallback);
                                }
                                linkedItemsBox.addView(buildLinkedRow(act, pal, "⚡ " + trName, trDesc));
                            }
                        }
                    });
                } catch (Throwable ignored) {}
            });
        }

        // Forked versions list card (when other users forked this routine)
        if (item.forks != null && !item.forks.isEmpty()) {
            LinearLayout forksCard = new LinearLayout(act);
            forksCard.setOrientation(LinearLayout.VERTICAL);
            forksCard.setBackground(roundedBg(pal.surface, pal.outline, dp(act, 14), dp(act, 1)));
            forksCard.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));
            LinearLayout.LayoutParams fcLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fcLp.topMargin = dp(act, 12);

            TextView tvForksTitle = new TextView(act);
            tvForksTitle.setText(act.getString(R.string.store_forks_title_fmt, item.forks.size()));
            tvForksTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tvForksTitle.setTypeface(null, Typeface.BOLD);
            tvForksTitle.setTextColor(pal.textPrimary);
            forksCard.addView(tvForksTitle);

            for (RoutineStoreHelper.StoreRoutine.ForkRef fk : item.forks) {
                LinearLayout fkRow = new LinearLayout(act);
                fkRow.setOrientation(LinearLayout.VERTICAL);
                fkRow.setBackground(roundedBg(pal.surface2, pal.outline, dp(act, 10), dp(act, 1)));
                fkRow.setPadding(dp(act, 12), dp(act, 9), dp(act, 12), dp(act, 9));
                LinearLayout.LayoutParams frLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                frLp.topMargin = dp(act, 8);

                TextView tvFkName = new TextView(act);
                tvFkName.setText(fk.name);
                tvFkName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                tvFkName.setTypeface(null, Typeface.BOLD);
                tvFkName.setTextColor(pal.textPrimary);
                fkRow.addView(tvFkName);

                String fkRating = fk.ratingCount > 0
                        ? String.format(Locale.US, "★ %.1f (%d)", fk.avgRating, fk.ratingCount)
                        : act.getString(R.string.msg_store_no_rating);
                TextView tvFkMeta = new TextView(act);
                tvFkMeta.setText("@" + fk.author + " · v" + fk.storeVersion + " · " + fkRating);
                tvFkMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                tvFkMeta.setTextColor(pal.textSecondary);
                LinearLayout.LayoutParams fmLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                fmLp.topMargin = dp(act, 2);
                fkRow.addView(tvFkMeta, fmLp);

                fkRow.setOnClickListener(v -> {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    openRoutineById(act, isDark, fk.id, onInstalled);
                });
                forksCard.addView(fkRow, frLp);
            }
            body.addView(forksCard, fcLp);
        }

        // Rating & Comment composer card
        LinearLayout rateCard = new LinearLayout(act);
        rateCard.setOrientation(LinearLayout.VERTICAL);
        rateCard.setBackground(roundedBg(pal.surface, pal.outline, dp(act, 14), dp(act, 1)));
        rateCard.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rcLp.topMargin = dp(act, 12);

        TextView tvRateTitle = new TextView(act);
        tvRateTitle.setText(act.getString(R.string.title_store_rate_comment));
        tvRateTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvRateTitle.setTypeface(null, Typeface.BOLD);
        tvRateTitle.setTextColor(pal.textPrimary);
        rateCard.addView(tvRateTitle);

        // 5-star row
        final int[] selectedRating = new int[]{5};
        LinearLayout starRow = new LinearLayout(act);
        starRow.setOrientation(LinearLayout.HORIZONTAL);
        starRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(act, 6);
        final TextView[] stars = new TextView[5];
        Runnable updateStars = () -> {
            for (int i = 0; i < 5; i++) {
                stars[i].setTextColor(i < selectedRating[0] ? pal.starOn : pal.starOff);
            }
        };
        for (int i = 0; i < 5; i++) {
            final int score = i + 1;
            TextView st = new TextView(act);
            st.setText("★");
            st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f);
            st.setPadding(dp(act, 4), dp(act, 2), dp(act, 6), dp(act, 2));
            st.setOnClickListener(v -> {
                selectedRating[0] = score;
                updateStars.run();
            });
            stars[i] = st;
            starRow.addView(st);
        }
        updateStars.run();
        rateCard.addView(starRow, stLp);

        final EditText etComment = makeInput(act, pal, act.getString(R.string.hint_store_comment), true);
        LinearLayout.LayoutParams ecLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ecLp.topMargin = dp(act, 8);
        rateCard.addView(etComment, ecLp);

        LinearLayout postRow = new LinearLayout(act);
        postRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.topMargin = dp(act, 10);

        final Button btnPost = makePillBtn(act, pal, act.getString(R.string.btn_store_post_review), true);
        Button btnWeb = makePillBtn(act, pal, act.getString(R.string.btn_store_open_github), false);
        LinearLayout.LayoutParams bpLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bpLp.rightMargin = dp(act, 8);
        postRow.addView(btnPost, bpLp);
        postRow.addView(btnWeb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rateCard.addView(postRow, prLp);
        body.addView(rateCard, rcLp);

        // Comments list card
        final LinearLayout commentsBox = new LinearLayout(act);
        commentsBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.topMargin = dp(act, 12);
        body.addView(commentsBox, cbLp);

        final Runnable[] loadCommentsRef = new Runnable[1];
        loadCommentsRef[0] = () -> {
            commentsBox.removeAllViews();
            TextView loading = new TextView(act);
            loading.setText(act.getString(R.string.msg_store_loading));
            loading.setTextColor(pal.textSecondary);
            loading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            commentsBox.addView(loading);
            EXEC.execute(() -> {
                try {
                    RoutineStoreHelper.CommentsResult cr = RoutineStoreHelper.fetchComments(act, item, true);
                    MAIN.post(() -> {
                        commentsBox.removeAllViews();
                        if (cr.issueNumber > 0) item.issueNumber = cr.issueNumber;
                        if (cr.ratingCount > 0) {
                            tvRatingSummary.setText("@" + item.author + " · v" + item.storeVersion + " · "
                                    + String.format(Locale.US, "★ %.1f (%d)", cr.avgRating, cr.ratingCount));
                        }
                        if (cr.comments.isEmpty()) {
                            TextView empty = new TextView(act);
                            empty.setText(act.getString(R.string.msg_store_no_comments));
                            empty.setTextColor(pal.textSecondary);
                            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                            empty.setPadding(dp(act, 4), dp(act, 8), dp(act, 4), dp(act, 8));
                            commentsBox.addView(empty);
                            return;
                        }
                        for (RoutineStoreHelper.StoreComment sc : cr.comments) {
                            LinearLayout cc = new LinearLayout(act);
                            cc.setOrientation(LinearLayout.VERTICAL);
                            cc.setBackground(roundedBg(pal.surface, pal.outline, dp(act, 12), dp(act, 1)));
                            cc.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
                            LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                            ccLp.bottomMargin = dp(act, 8);
                            cc.setLayoutParams(ccLp);

                            String starStr = sc.rating > 0 ? (" · " + repeatStar(sc.rating)) : "";
                            String dateStr = sc.createdAt.length() >= 10 ? (" · " + sc.createdAt.substring(0, 10)) : "";
                            TextView head = new TextView(act);
                            head.setText("@" + sc.author + starStr + dateStr);
                            head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                            head.setTypeface(null, Typeface.BOLD);
                            head.setTextColor(sc.rating > 0 ? pal.starOn : pal.textSecondary);
                            cc.addView(head);

                            if (!sc.body.isEmpty()) {
                                TextView bd = new TextView(act);
                                bd.setText(sc.body);
                                bd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                                bd.setTextColor(pal.textPrimary);
                                LinearLayout.LayoutParams bdLp = new LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                                bdLp.topMargin = dp(act, 4);
                                cc.addView(bd, bdLp);
                            }
                            commentsBox.addView(cc);
                        }
                    });
                } catch (Throwable t) {
                    MAIN.post(() -> {
                        commentsBox.removeAllViews();
                        TextView err = new TextView(act);
                        err.setText(act.getString(R.string.msg_store_no_comments));
                        err.setTextColor(pal.textSecondary);
                        commentsBox.addView(err);
                    });
                }
            });
        };

        btnWeb.setOnClickListener(v -> openUrl(act, RoutineStoreHelper.buildWebDiscussionUrl(item.issueNumber)));
        btnPost.setOnClickListener(v -> {
            if (!RoutineStoreHelper.isLoggedIn(act)) {
                showGithubLoginDialog(act, isDark, () -> {
                    if (onAuthChanged != null) onAuthChanged.run();
                });
                return;
            }
            final String commentText = etComment.getText().toString().trim();
            final int score = selectedRating[0];
            btnPost.setEnabled(false);
            EXEC.execute(() -> {
                try {
                    RoutineStoreHelper.postRatingAndComment(act, item, score, commentText);
                    MAIN.post(() -> {
                        btnPost.setEnabled(true);
                        etComment.setText("");
                        Toast.makeText(act, act.getString(R.string.toast_store_review_posted), Toast.LENGTH_SHORT).show();
                        loadCommentsRef[0].run();
                    });
                } catch (Throwable t) {
                    MAIN.post(() -> {
                        btnPost.setEnabled(true);
                        Toast.makeText(act, String.valueOf(t.getMessage()), Toast.LENGTH_LONG).show();
                    });
                }
            });
        });

        dlgRef[0] = createFullscreenDialog(act, pal, root);
        dlgRef[0].show();
        loadCommentsRef[0].run();
    }

    private static String repeatStar(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append("★");
        return sb.toString();
    }

    public static void showGithubLoginDialog(Activity act, boolean isDark, Runnable onAuthChanged) {
        final Palette pal = new Palette(isDark);
        int theme = isDark
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;

        if (RoutineStoreHelper.isLoggedIn(act)) {
            showCentered(new AlertDialog.Builder(act, theme)
                    .setTitle(act.getString(R.string.title_store_github_account))
                    .setMessage(act.getString(R.string.msg_store_logged_in_fmt, RoutineStoreHelper.getGithubUser(act)))
                    .setPositiveButton(act.getString(R.string.btn_store_logout), (d, w) -> {
                        RoutineStoreHelper.logout(act);
                        Toast.makeText(act, act.getString(R.string.toast_store_logged_out), Toast.LENGTH_SHORT).show();
                        if (onAuthChanged != null) onAuthChanged.run();
                    })
                    .setNegativeButton(act.getString(R.string.btn_cancel), null)
                    .create());
            return;
        }

        if (RoutineStoreHelper.isOAuthRedirectConfigured(act)) {
            try {
                RoutineStoreHelper.setOAuthCallbackListener(new RoutineStoreHelper.OAuthCallbackListener() {
                    @Override
                    public void onOAuthSuccess(String username) {
                        RoutineStoreHelper.setOAuthCallbackListener(null);
                        Toast.makeText(act, act.getString(R.string.toast_store_login_ok_fmt, username), Toast.LENGTH_SHORT).show();
                        if (onAuthChanged != null) onAuthChanged.run();
                    }

                    @Override
                    public void onOAuthError(String message) {
                        RoutineStoreHelper.setOAuthCallbackListener(null);
                        Toast.makeText(act, act.getString(R.string.toast_store_login_failed_fmt, message), Toast.LENGTH_LONG).show();
                    }
                });
                String authUrl = RoutineStoreHelper.startOAuthRedirectUrl(act);
                openUrl(act, authUrl);
            } catch (Throwable t) {
                Toast.makeText(act, act.getString(R.string.toast_store_login_failed_fmt, String.valueOf(t.getMessage())), Toast.LENGTH_LONG).show();
            }
            return;
        }

        showCentered(new AlertDialog.Builder(act, theme)
                .setTitle(act.getString(R.string.btn_store_github_login))
                .setMessage(act.getString(R.string.msg_store_oauth_not_ready))
                .setPositiveButton(act.getString(R.string.btn_store_open_github), (d, w) ->
                        openUrl(act, "https://github.com/" + RoutineStoreHelper.STORE_REPO))
                .setNegativeButton(act.getString(R.string.btn_cancel), null)
                .create());
    }

    public static void showSubmitRoutineDialog(Activity act, boolean isDark, AutomationStore.Routine r) {
        if (r == null) return;
        final Palette pal = new Palette(isDark);
        int theme = isDark
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 20), dp(act, 14), dp(act, 20), dp(act, 8));

        TextView tvWarn = new TextView(act);
        tvWarn.setText("⚠ " + act.getString(R.string.msg_store_submit_privacy));
        tvWarn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvWarn.setTextColor(pal.warnText);
        tvWarn.setBackground(roundedBg(pal.warnBg, 0, dp(act, 8), 0));
        tvWarn.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
        box.addView(tvWarn);

        final EditText etDesc = makeInput(act, pal, act.getString(R.string.hint_store_submit_desc), true);
        etDesc.setText(r.description != null ? r.description : "");
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(act, 10);
        box.addView(etDesc, dLp);

        final EditText etTags = makeInput(act, pal, act.getString(R.string.hint_store_submit_tags), false);
        etTags.setText(TextUtils.join(", ", r.tags));
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(act, 8);
        box.addView(etTags, tLp);

        TextView tvCatLabel = new TextView(act);
        tvCatLabel.setText(act.getString(R.string.label_store_category));
        tvCatLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvCatLabel.setTextColor(pal.textSecondary);
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clLp.topMargin = dp(act, 10);
        box.addView(tvCatLabel, clLp);

        final String[] cats = RoutineStoreHelper.STORE_CATEGORIES;
        final String[] catLabels = new String[cats.length];
        for (int i = 0; i < cats.length; i++) catLabels[i] = getCategoryLabel(act, cats[i]);
        final int[] selectedCatIdx = new int[] { 0 }; // default: "none" (미지정)

        final TextView btnPickCat = new TextView(act);
        btnPickCat.setText(catLabels[0] + "  ▾");
        btnPickCat.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnPickCat.setTextColor(pal.textPrimary);
        btnPickCat.setBackground(roundedBg(pal.surface2, pal.outline, dp(act, 10), dp(act, 1)));
        btnPickCat.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        btnPickCat.setOnClickListener(v -> showCentered(new AlertDialog.Builder(act, theme)
                .setTitle(act.getString(R.string.label_store_category))
                .setSingleChoiceItems(catLabels, selectedCatIdx[0], (d, which) -> {
                    selectedCatIdx[0] = which;
                    btnPickCat.setText(catLabels[which] + "  ▾");
                    d.dismiss();
                })
                .setNegativeButton(act.getString(R.string.btn_cancel), null)
                .create()));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.topMargin = dp(act, 4);
        box.addView(btnPickCat, spLp);

        final List<ScheduledTaskStore.Task> linkedTasks = AutomationBackupHelper.findLinkedTasks(act, r.id);
        final List<NotificationTriggerStore.Trigger> linkedTriggers = AutomationBackupHelper.findLinkedTriggers(act, r.id);
        final List<CheckBox> taskChecks = new ArrayList<>();
        final List<CheckBox> triggerChecks = new ArrayList<>();
        if (!linkedTasks.isEmpty() || !linkedTriggers.isEmpty()) {
            TextView tvLinked = new TextView(act);
            tvLinked.setText(act.getString(R.string.label_store_linked_items));
            tvLinked.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvLinked.setTextColor(pal.textSecondary);
            LinearLayout.LayoutParams lkLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lkLp.topMargin = dp(act, 12);
            box.addView(tvLinked, lkLp);

            android.content.res.ColorStateList cbTint = android.content.res.ColorStateList.valueOf(pal.primary);
            for (ScheduledTaskStore.Task t : linkedTasks) {
                CheckBox cb = new CheckBox(act);
                cb.setText("⏰ " + t.name);
                cb.setTextColor(pal.textPrimary);
                cb.setButtonTintList(cbTint);
                cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                cb.setChecked(true);
                taskChecks.add(cb);
                box.addView(cb);
            }
            for (NotificationTriggerStore.Trigger tr : linkedTriggers) {
                CheckBox cb = new CheckBox(act);
                cb.setText("⚡ " + tr.name);
                cb.setTextColor(pal.textPrimary);
                cb.setButtonTintList(cbTint);
                cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                cb.setChecked(true);
                triggerChecks.add(cb);
                box.addView(cb);
            }
        }

        ScrollView dlgScroll = new ScrollView(act);
        dlgScroll.addView(box, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        showCentered(new AlertDialog.Builder(act, theme)
                .setTitle(act.getString(R.string.title_store_submit_fmt, r.name))
                .setView(dlgScroll)
                .setPositiveButton(act.getString(R.string.btn_store_submit), (d, w) -> {
                    String desc = etDesc.getText().toString().trim();
                    List<String> tags = new ArrayList<>();
                    for (String part : etTags.getText().toString().split(",")) {
                        String c = part.trim();
                        if (!c.isEmpty()) tags.add(c);
                    }
                    String selectedCat = cats[Math.max(0, Math.min(cats.length - 1, selectedCatIdx[0]))];
                    List<ScheduledTaskStore.Task> selTasks = new ArrayList<>();
                    for (int i = 0; i < linkedTasks.size(); i++) {
                        if (i < taskChecks.size() && taskChecks.get(i).isChecked()) {
                            selTasks.add(linkedTasks.get(i));
                        }
                    }
                    List<NotificationTriggerStore.Trigger> selTrigs = new ArrayList<>();
                    for (int i = 0; i < linkedTriggers.size(); i++) {
                        if (i < triggerChecks.size() && triggerChecks.get(i).isChecked()) {
                            selTrigs.add(linkedTriggers.get(i));
                        }
                    }
                    if (RoutineStoreHelper.isLoggedIn(act)) {
                        EXEC.execute(() -> {
                            try {
                                RoutineStoreHelper.submitRoutineIssue(act, r, desc, tags, selectedCat, selTasks, selTrigs);
                                MAIN.post(() -> Toast.makeText(act, act.getString(R.string.toast_store_submitted), Toast.LENGTH_LONG).show());
                            } catch (Throwable t) {
                                MAIN.post(() -> Toast.makeText(act, String.valueOf(t.getMessage()), Toast.LENGTH_LONG).show());
                            }
                        });
                    } else {
                        String body = RoutineStoreHelper.buildSubmissionBody(r, "community", desc, tags, selectedCat, selTasks, selTrigs);
                        copyText(act, body);
                        Toast.makeText(act, act.getString(R.string.toast_store_submit_web), Toast.LENGTH_LONG).show();
                        openUrl(act, RoutineStoreHelper.buildWebSubmissionUrl("[Submit] " + r.name, body));
                    }
                })
                .setNegativeButton(act.getString(R.string.btn_cancel), null)
                .create());
    }

    private static void copyText(Context ctx, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("a11ymcp_store", text));
            }
        } catch (Throwable ignored) {
        }
    }

    private static void openUrl(Activity act, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            act.startActivity(i);
        } catch (Throwable ignored) {
        }
    }
}
