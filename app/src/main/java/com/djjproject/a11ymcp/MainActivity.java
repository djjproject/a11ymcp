package com.djjproject.a11ymcp;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {
    private static final String UI_PREFS = "a11y_mcp_ui";
    private static final int[] TAB_TITLES = new int[] {
            R.string.ui_000, R.string.ui_001, R.string.tab_tailscale, R.string.ui_002,
            R.string.ui_003, R.string.ui_004, R.string.ui_005
    };

    private OtpAuthManager auth;
    private SharedPreferences uiPrefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean isDark;
    private int colBg;
    private int colSurface;
    private int colSurfaceAlt;
    private int colPrimary;
    private int colOnPrimary;
    private int colTonalBg;
    private int colOnTonal;
    private int colDangerBg;
    private int colOnDanger;
    private int colOutline;
    private int colTextPrimary;
    private int colTextSecondary;
    private int colRipple;

    private HorizontalScrollView tabBarScroll;
    private final List<TextView> tabButtons = new ArrayList<>();
    private final List<TextView> sidebarItems = new ArrayList<>();
    private View sidebarScrim;
    private LinearLayout sidebarPanel;
    private boolean sidebarOpen = false;
    private SwipePagerView pager;
    private int currentTab = 0;

    private TextView tvHeaderSubtitle;
    private android.widget.ProgressBar pbStartup;
    private android.widget.ImageView btnHeaderUpdate;
    private TextView tvTopStatus;
    private TextView tvStatus;
    private TextView tvTsnet;
    private TextView tvTotp;
    private TextView tvPairing;
    private TextView tvPermSummary;
    private TextView tvSessionsHeader;
    private LinearLayout sessionsListContainer;
    private String lastSessionsSignature = null;
    private TextView tvLogs;
    private TextView tvLogStats;
    private ScrollView svLogs;
    private TextView tvVersionInfo;
    private TextView tvReleaseNotes;
    private String lastRenderedReleaseNotes = null;
    private TextView tvUpdateProgress;
    private Button btnCheckUpdate;
    private Button btnDoUpdate;
    private Style lastUpdateBtnStyle = null;
    private Button btnVdPip;
    private LinearLayout segVdVisibility;
    private LinearLayout segLaunchMode;
    private LinearLayout segFocusIsolate;
    private LinearLayout segScreenOffVd;
    private LinearLayout segEdgeGlow;
    private Button btnToolSettings;
    private Button btnAppAccessSettings;
    private Button btnServerToggle;
    private Style lastServerBtnStyle = null;
    private LinearLayout segLanguage;
    private LinearLayout segAuthAccept;
    private TextView tvAuthAcceptNote;
    private Button btnTsnetToggle;
    private Style lastTsnetBtnStyle = null;
    private LinearLayout segTsnetMode;
    private LinearLayout segSessionTtl;
    private Button btnOpenAuthUrl;
    private EditText etHostname;
    private EditText etAuthKey;

    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refreshUi();
            handler.postDelayed(this, 1000L);
        }
    };

    private interface OnPageChangedListener {
        void onPageChanged(int index);
    }

    private static class SwipePagerView extends HorizontalScrollView {
        private final LinearLayout pagesRow;
        private final int touchSlop;
        private VelocityTracker velocityTracker;
        private float downX, downY;
        private boolean horizontalDrag;
        private int currentPage = 0;
        private int pageWidth = 0;
        private OnPageChangedListener listener;
        private final Runnable snapVerifyRunnable = new Runnable() {
            @Override
            public void run() {
                if (horizontalDrag) return;
                int w = pageWidth > 0 ? pageWidth : getWidth();
                if (w > 0) {
                    int expectedX = currentPage * w;
                    if (getScrollX() != expectedX) {
                        scrollTo(expectedX, 0);
                    }
                }
            }
        };

        SwipePagerView(Context ctx) {
            super(ctx);
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setFillViewport(false);
            touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            pagesRow = new LinearLayout(ctx);
            pagesRow.setOrientation(LinearLayout.HORIZONTAL);
            addView(pagesRow, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        }

        void setOnPageChangedListener(OnPageChangedListener l) {
            this.listener = l;
        }

        void addPage(View page) {
            int w = pageWidth > 0 ? pageWidth : getResources().getDisplayMetrics().widthPixels;
            pagesRow.addView(page, new LinearLayout.LayoutParams(w, LayoutParams.MATCH_PARENT));
        }

        int getPageCount() {
            return pagesRow.getChildCount();
        }

        void goToPage(int index, boolean smooth) {
            int count = getPageCount();
            if (count <= 0) return;
            int clamped = Math.max(0, Math.min(count - 1, index));
            boolean changed = (clamped != currentPage);
            currentPage = clamped;
            int w = pageWidth > 0 ? pageWidth : getWidth();
            if (w > 0) {
                int targetX = clamped * w;
                removeCallbacks(snapVerifyRunnable);
                if (smooth) {
                    smoothScrollTo(targetX, 0);
                    postDelayed(snapVerifyRunnable, 350L);
                } else {
                    scrollTo(targetX, 0);
                }
            }
            if (changed && listener != null) {
                listener.onPageChanged(clamped);
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0 && w != pageWidth) {
                pageWidth = w;
                for (int i = 0; i < pagesRow.getChildCount(); i++) {
                    View child = pagesRow.getChildAt(i);
                    LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
                    if (lp.width != w) {
                        lp.width = w;
                        child.setLayoutParams(lp);
                    }
                }
                post(() -> scrollTo(currentPage * pageWidth, 0));
            }
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (!horizontalDrag && pageWidth > 0) {
                int expectedX = currentPage * pageWidth;
                if (getScrollX() != expectedX) {
                    post(() -> {
                        if (!horizontalDrag && pageWidth > 0 && getScrollX() != currentPage * pageWidth) {
                            smoothScrollTo(currentPage * pageWidth, 0);
                        }
                    });
                }
            }
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    removeCallbacks(snapVerifyRunnable);
                    downX = ev.getX();
                    downY = ev.getY();
                    horizontalDrag = false;
                    if (velocityTracker != null) velocityTracker.recycle();
                    velocityTracker = VelocityTracker.obtain();
                    velocityTracker.addMovement(ev);
                    super.onInterceptTouchEvent(ev);
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (velocityTracker != null) {
                        velocityTracker.addMovement(ev);
                    }
                    float dx = Math.abs(ev.getX() - downX);
                    float dy = Math.abs(ev.getY() - downY);
                    if (dx > touchSlop && dx > dy * 1.15f) {
                        horizontalDrag = true;
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        super.onInterceptTouchEvent(ev);
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    horizontalDrag = false;
                    return false;
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain();
            }
            velocityTracker.addMovement(ev);
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    removeCallbacks(snapVerifyRunnable);
                    downX = ev.getX();
                    downY = ev.getY();
                    super.onTouchEvent(ev);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    velocityTracker.computeCurrentVelocity(1000);
                    float vx = velocityTracker.getXVelocity();
                    velocityTracker.recycle();
                    velocityTracker = null;
                    horizontalDrag = false;
                    super.onTouchEvent(ev);
                    int w = pageWidth > 0 ? pageWidth : getWidth();
                    if (w > 0) {
                        int sx = getScrollX();
                        int target = currentPage;
                        if (Math.abs(vx) > 350f) {
                            target = vx < 0 ? currentPage + 1 : currentPage - 1;
                        } else {
                            float pageOffset = (sx - currentPage * w) / (float) w;
                            if (pageOffset > 0.22f) target = currentPage + 1;
                            else if (pageOffset < -0.22f) target = currentPage - 1;
                        }
                        goToPage(target, true);
                    }
                    return true;
                }
                default:
                    return super.onTouchEvent(ev);
            }
        }

        @Override
        public void fling(int velocityX) {
            // Handled via snap-to-page in ACTION_UP
        }
    }

    private void initPalette() {
        int nightFlags = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        isDark = (nightFlags == Configuration.UI_MODE_NIGHT_YES);
        if (isDark) {
            colBg = 0xFF111318;
            colSurface = 0xFF1D2026;
            colSurfaceAlt = 0xFF252A33;
            colPrimary = 0xFFA8C7FA;
            colOnPrimary = 0xFF062E6F;
            colTonalBg = 0xFF2B3447;
            colOnTonal = 0xFFD3E3FD;
            colDangerBg = 0xFF601410;
            colOnDanger = 0xFFF9DEDC;
            colOutline = 0xFF44474F;
            colTextPrimary = 0xFFE3E2E6;
            colTextSecondary = 0xFFAAB0BC;
            colRipple = 0x33FFFFFF;
        } else {
            colBg = 0xFFF4F6FA;
            colSurface = 0xFFFFFFFF;
            colSurfaceAlt = 0xFFEFF3FA;
            colPrimary = 0xFF1A73E8;
            colOnPrimary = 0xFFFFFFFF;
            colTonalBg = 0xFFD3E3FD;
            colOnTonal = 0xFF041E49;
            colDangerBg = 0xFFF9DEDC;
            colOnDanger = 0xFF8C1D18;
            colOutline = 0xFFC4C7C5;
            colTextPrimary = 0xFF1F1F1F;
            colTextSecondary = 0xFF5E6368;
            colRipple = 0x22000000;
        }
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        initPalette();
        ShizukuBridge.setLiteDisabled(McpToolConfig.isLiteFlavor(this));
        auth = OtpAuthManager.getInstance(this);
        uiPrefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);

        Window win = getWindow();
        if (win != null) {
            win.setStatusBarColor(colBg);
            win.setNavigationBarColor(colBg);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                View decor = win.getDecorView();
                int flags = decor.getSystemUiVisibility();
                if (isDark) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                } else {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        }

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(colBg);

        // Compact Material 3 Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(16), dp(14), dp(16), dp(8));
        shell.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout headerTopRow = new LinearLayout(this);
        headerTopRow.setOrientation(LinearLayout.HORIZONTAL);
        headerTopRow.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(headerTopRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout headerTitleCol = new LinearLayout(this);
        headerTitleCol.setOrientation(LinearLayout.VERTICAL);
        headerTopRow.addView(headerTitleCol, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(this);
        title.setText(McpToolConfig.isLiteFlavor(this) ? "A11yMCP Lite" : "A11yMCP");
        title.setTextSize(22f);
        title.setTextColor(colTextPrimary);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        headerTitleCol.addView(title);

        String verLabel = "";
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi != null && pi.versionName != null && !pi.versionName.isEmpty()) {
                long vCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                        ? pi.getLongVersionCode()
                        : pi.versionCode;
                verLabel = "v" + pi.versionName + " (" + vCode + ")";
            }
        } catch (Throwable ignored) {
        }
        tvHeaderSubtitle = new TextView(this);
        tvHeaderSubtitle.setText(verLabel);
        tvHeaderSubtitle.setTextSize(12f);
        tvHeaderSubtitle.setTextColor(colTextSecondary);
        headerTitleCol.addView(tvHeaderSubtitle);

        pbStartup = new android.widget.ProgressBar(this);
        pbStartup.setIndeterminate(true);
        pbStartup.setIndeterminateTintList(ColorStateList.valueOf(colPrimary));
        LinearLayout.LayoutParams pbHeadLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        pbHeadLp.leftMargin = dp(8);
        pbStartup.setLayoutParams(pbHeadLp);
        pbStartup.setVisibility(View.VISIBLE);
        headerTopRow.addView(pbStartup);

        btnHeaderUpdate = new android.widget.ImageView(this);
        btnHeaderUpdate.setContentDescription(getString(R.string.ui_006));
        btnHeaderUpdate.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        GradientDrawable updBg = new GradientDrawable();
        updBg.setCornerRadius(dp(12));
        updBg.setColor(colTonalBg);
        updBg.setStroke(dp(1), colPrimary);
        btnHeaderUpdate.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), updBg, updBg));
        btnHeaderUpdate.setImageResource(R.drawable.ic_update);
        btnHeaderUpdate.setColorFilter(colPrimary);
        LinearLayout.LayoutParams updLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        updLp.leftMargin = dp(8);
        btnHeaderUpdate.setLayoutParams(updLp);
        btnHeaderUpdate.setVisibility(View.GONE);
        btnHeaderUpdate.setOnClickListener(v -> {
            pager.goToPage(TAB_TITLES.length - 1, true);
            updateTabHighlight(TAB_TITLES.length - 1);
        });
        headerTopRow.addView(btnHeaderUpdate);

        android.widget.ImageView btnGithub = new android.widget.ImageView(this);
        btnGithub.setContentDescription(getString(R.string.ui_007));
        btnGithub.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        GradientDrawable ghBg = new GradientDrawable();
        ghBg.setCornerRadius(dp(12));
        ghBg.setColor(colSurface);
        ghBg.setStroke(dp(1), isDark ? 0xFF2B303A : 0xFFE3E7EE);
        btnGithub.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), ghBg, ghBg));
        btnGithub.setImageResource(R.drawable.ic_github);
        btnGithub.setColorFilter(colTextPrimary);
        LinearLayout.LayoutParams ghLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        ghLp.leftMargin = dp(8);
        btnGithub.setLayoutParams(ghLp);
        btnGithub.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + AppUpdateHelper.REPO)));
            } catch (Exception e) {
                Toast.makeText(this, getString(R.string.ui_008), Toast.LENGTH_SHORT).show();
            }
        });
        headerTopRow.addView(btnGithub);

        android.widget.ImageView btnMenuTile = new android.widget.ImageView(this);
        btnMenuTile.setContentDescription(getString(R.string.ui_009));
        btnMenuTile.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        GradientDrawable tileBg = new GradientDrawable();
        tileBg.setCornerRadius(dp(12));
        tileBg.setColor(colSurface);
        tileBg.setStroke(dp(1), isDark ? 0xFF2B303A : 0xFFE3E7EE);
        btnMenuTile.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), tileBg, tileBg));
        btnMenuTile.setImageDrawable(new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override
            public void draw(android.graphics.Canvas canvas) {
                android.graphics.Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float sz = dp(6);
                float gap = dp(3);
                float r = dp(2);
                p.setColor(colTextPrimary);
                p.setStyle(android.graphics.Paint.Style.FILL);
                canvas.drawRoundRect(cx - gap / 2f - sz, cy - gap / 2f - sz, cx - gap / 2f, cy - gap / 2f, r, r, p);
                canvas.drawRoundRect(cx + gap / 2f, cy - gap / 2f - sz, cx + gap / 2f + sz, cy - gap / 2f, r, r, p);
                canvas.drawRoundRect(cx - gap / 2f - sz, cy + gap / 2f, cx - gap / 2f, cy + gap / 2f + sz, r, r, p);
                canvas.drawRoundRect(cx + gap / 2f, cy + gap / 2f, cx + gap / 2f + sz, cy + gap / 2f + sz, r, r, p);
            }
            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(android.graphics.ColorFilter cf) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        });
        LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        tileLp.leftMargin = dp(8);
        btnMenuTile.setLayoutParams(tileLp);
        btnMenuTile.setOnClickListener(v -> openTabSidebar());
        headerTopRow.addView(btnMenuTile);

        // Always-visible compact status card above the tab bar
        LinearLayout topStatusCard = new LinearLayout(this);
        topStatusCard.setOrientation(LinearLayout.VERTICAL);
        topStatusCard.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable topBg = new GradientDrawable();
        topBg.setColor(colSurface);
        topBg.setCornerRadius(dp(14));
        topBg.setStroke(dp(1), isDark ? 0xFF2B303A : 0xFFE3E7EE);
        topStatusCard.setBackground(topBg);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topLp.topMargin = dp(8);
        topStatusCard.setLayoutParams(topLp);
        header.addView(topStatusCard);

        tvTopStatus = new TextView(this);
        tvTopStatus.setTextSize(12f);
        tvTopStatus.setTextColor(colTextPrimary);
        tvTopStatus.setLineSpacing(dp(2), 1f);
        enableWebLinks(tvTopStatus);
        topStatusCard.addView(tvTopStatus);

        // Material 3 Swipeable Pill Tab Bar
        tabBarScroll = new HorizontalScrollView(this);
        tabBarScroll.setHorizontalScrollBarEnabled(false);
        tabBarScroll.setPadding(dp(12), dp(4), dp(12), dp(8));
        tabBarScroll.setClipToPadding(false);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabBarScroll.addView(tabRow);
        shell.addView(tabBarScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        for (int i = 0; i < TAB_TITLES.length; i++) {
            final int idx = i;
            TextView tb = new TextView(this);
            tb.setText(TAB_TITLES[i]);
            tb.setTextSize(13.5f);
            tb.setGravity(Gravity.CENTER);
            tb.setPadding(dp(14), dp(8), dp(14), dp(8));
            tb.setSingleLine(true);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tlp.rightMargin = dp(8);
            tb.setLayoutParams(tlp);
            tb.setOnClickListener(v -> {
                pager.goToPage(idx, true);
                updateTabHighlight(idx);
            });
            tabRow.addView(tb);
            tabButtons.add(tb);
        }

        // Subtle divider
        View divider = new View(this);
        divider.setBackgroundColor(isDark ? 0xFF2B303A : 0xFFE3E7EE);
        shell.addView(divider, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        // Swipeable 7-Page Pager
        pager = new SwipePagerView(this);
        pager.setOnPageChangedListener(this::updateTabHighlight);
        shell.addView(pager, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        pager.addPage(buildTabStatusAndControl());
        pager.addPage(buildTabAuth());
        pager.addPage(buildTabTailscale());
        pager.addPage(buildTabPermissions());
        pager.addPage(buildTabAuthenticatedList());
        pager.addPage(buildTabLogs());
        pager.addPage(buildTabVersion());

        updateTabHighlight(0);

        // Root FrameLayout with Right-side Navigation Drawer Overlay
        android.widget.FrameLayout rootContainer = new android.widget.FrameLayout(this);
        rootContainer.addView(shell, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        sidebarScrim = new View(this);
        sidebarScrim.setBackgroundColor(0x88000000);
        sidebarScrim.setVisibility(View.GONE);
        sidebarScrim.setOnClickListener(v -> closeTabSidebar());
        rootContainer.addView(sidebarScrim, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        sidebarPanel = new LinearLayout(this);
        sidebarPanel.setOrientation(LinearLayout.VERTICAL);
        sidebarPanel.setBackgroundColor(colSurface);
        sidebarPanel.setPadding(dp(16), dp(24), dp(16), dp(20));
        sidebarPanel.setElevation(dp(12));
        sidebarPanel.setClickable(true);
        sidebarPanel.setVisibility(View.GONE);

        LinearLayout sbHeader = new LinearLayout(this);
        sbHeader.setOrientation(LinearLayout.HORIZONTAL);
        sbHeader.setGravity(Gravity.CENTER_VERTICAL);
        sbHeader.setPadding(dp(4), 0, 0, dp(16));
        TextView sbTitle = new TextView(this);
        sbTitle.setText(getString(R.string.ui_010));
        sbTitle.setTextSize(18f);
        sbTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        sbTitle.setTextColor(colTextPrimary);
        sbHeader.addView(sbTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView sbClose = new TextView(this);
        sbClose.setText("✕");
        sbClose.setTextSize(16f);
        sbClose.setTextColor(colTextSecondary);
        sbClose.setGravity(Gravity.CENTER);
        sbClose.setPadding(dp(10), dp(6), dp(10), dp(6));
        sbClose.setOnClickListener(v -> closeTabSidebar());
        sbHeader.addView(sbClose);
        sidebarPanel.addView(sbHeader);

        ScrollView sbScroll = new ScrollView(this);
        LinearLayout sbList = new LinearLayout(this);
        sbList.setOrientation(LinearLayout.VERTICAL);
        sbScroll.addView(sbList);
        sidebarPanel.addView(sbScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        for (int i = 0; i < TAB_TITLES.length; i++) {
            final int idx = i;
            TextView item = new TextView(this);
            item.setText(TAB_TITLES[i]);
            item.setTextSize(15f);
            item.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            item.setPadding(dp(16), dp(13), dp(16), dp(13));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ilp.bottomMargin = dp(6);
            item.setLayoutParams(ilp);
            item.setOnClickListener(v -> {
                pager.goToPage(idx, true);
                updateTabHighlight(idx);
                closeTabSidebar();
            });
            sbList.addView(item);
            sidebarItems.add(item);
        }

        android.widget.FrameLayout.LayoutParams sbLp = new android.widget.FrameLayout.LayoutParams(
                dp(240), android.widget.FrameLayout.LayoutParams.MATCH_PARENT);
        sbLp.gravity = Gravity.END;
        rootContainer.addView(sidebarPanel, sbLp);

        setContentView(rootContainer);

        // Run native tsnet load + auto-start off the UI thread so main UI is immediately interactive
        TsnetBridge.preloadAsync(() -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            AppUpdateHelper.checkLatestAsync(this, false, this::refreshUi);
            autoStartServerAndFunnel();
            refreshUi();
        }));
    }

    private void autoStartServerAndFunnel() {
        try {
            boolean srvRunning = McpBridgeService.isServerRunning();
            boolean tsRunning = TsnetBridge.getStatus().running;
            if (srvRunning && tsRunning) {
                return;
            }
            Intent svc = new Intent(this, McpBridgeService.class);
            if (!tsRunning) {
                String host = uiPrefs != null ? uiPrefs.getString("hostname", "a11y-mcp") : "a11y-mcp";
                String key = uiPrefs != null ? uiPrefs.getString("auth_key", "") : "";
                boolean useFunnel = uiPrefs == null || uiPrefs.getBoolean("use_funnel", true);
                svc.setAction(McpBridgeService.ACTION_START_TSNET);
                svc.putExtra(McpBridgeService.EXTRA_HOSTNAME, (host != null && !host.trim().isEmpty()) ? host.trim() : "a11y-mcp");
                svc.putExtra(McpBridgeService.EXTRA_AUTH_KEY, key != null ? key.trim() : "");
                svc.putExtra(McpBridgeService.EXTRA_USE_FUNNEL, useFunnel);
            } else {
                svc.setAction(McpBridgeService.ACTION_START);
            }
            startForegroundService(svc);
            handler.postDelayed(this::refreshUi, 300L);
        } catch (Throwable ignored) {
        }
    }

    private ScrollView makeTabScrollPage(LinearLayout[] outRoot) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(28));
        sv.addView(root);
        outRoot[0] = root;
        return sv;
    }

    // Tab 1: 상태 및 제어
    private View buildTabStatusAndControl() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder);
        LinearLayout root = holder[0];

        LinearLayout cardControl = makeCard(root, getString(R.string.ui_011));
        segLanguage = makeSegmentedSection(
                cardControl,
                getString(R.string.language),
                new String[]{getString(R.string.language_system),
                        getString(R.string.language_korean),
                        getString(R.string.language_english)},
                new String[]{AppLanguage.SYSTEM, AppLanguage.KOREAN, AppLanguage.ENGLISH},
                tag -> {
                    if (!tag.equals(AppLanguage.get(this))) {
                        AppLanguage.set(this, tag);
                        recreate();
                    }
                });
        setSelectedSegmentByTag(segLanguage, AppLanguage.get(this));
        tvStatus = makeBodyText(cardControl, 13.5f, false);

        btnServerToggle = makeMaterialButton(cardControl, getString(R.string.ui_012), Style.FILLED);
        btnServerToggle.setOnClickListener(v -> {
            Intent svc = new Intent(this, McpBridgeService.class);
            boolean running = McpBridgeService.isServerRunning();
            svc.setAction(running ? McpBridgeService.ACTION_STOP : McpBridgeService.ACTION_START);
            if (running) {
                startService(svc);
            } else {
                startForegroundService(svc);
            }
            handler.postDelayed(this::refreshUi, 200L);
        });

        btnVdPip = makeMaterialButton(cardControl, getString(R.string.ui_013), Style.TONAL);
        btnVdPip.setOnClickListener(v -> {
            if (!ShizukuBridge.hasPermission()) {
                Toast.makeText(this, getString(R.string.ui_014), Toast.LENGTH_SHORT).show();
                return;
            }
            ShizukuBridge.setVdShowWindow(this, true);
            VirtualDisplayOverlay.open(this, "", ShizukuBridge.isDesktopVirtualDisplay(this));
            refreshUi();
        });

        segVdVisibility = makeSegmentedSection(
                cardControl,
                getString(R.string.ui_015),
                new String[]{getString(R.string.ui_016), getString(R.string.ui_017)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    VirtualDisplayOverlay.setWindowVisible(this, next);
                    Toast.makeText(this,
                            getString(R.string.ui_018) + (next ? getString(R.string.ui_016) : getString(R.string.ui_019)),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        final String phoneResLabel = getPhoneResolutionLabel();
        segLaunchMode = makeSegmentedSection(
                cardControl,
                getString(R.string.ui_020),
                new String[]{
                        getString(R.string.ui_021) + phoneResLabel + ")",
                        getString(R.string.ui_022),
                        getString(R.string.ui_023)
                },
                new String[]{ShizukuBridge.MODE_VIRTUAL, ShizukuBridge.MODE_DESKTOP, ShizukuBridge.MODE_MAIN},
                next -> {
                    ShizukuBridge.setLaunchMode(this, next);
                    if (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0) {
                        VirtualDisplayOverlay.close(this);
                    }
                    String msg = ShizukuBridge.MODE_MAIN.equals(next)
                            ? getString(R.string.ui_024)
                            : (ShizukuBridge.MODE_DESKTOP.equals(next)
                            ? getString(R.string.ui_025)
                            : getString(R.string.ui_026) + phoneResLabel + " PiP)");
                    Toast.makeText(this, getString(R.string.ui_027) + msg, Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segFocusIsolate = makeSegmentedSection(
                cardControl,
                getString(R.string.ui_028),
                new String[]{getString(R.string.ui_029), getString(R.string.ui_030)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    ShizukuBridge.setVdIsolateFocus(this, next);
                    if (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0) {
                        VirtualDisplayOverlay.close(this);
                    }
                    Toast.makeText(this, getString(R.string.ui_031) + (next ? getString(R.string.ui_032) : getString(R.string.ui_033)), Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segScreenOffVd = makeSegmentedSection(
                cardControl,
                getString(R.string.ui_034),
                new String[]{getString(R.string.ui_035), "OFF"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    ShizukuBridge.setVdScreenOffRun(this, next);
                    if (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0) {
                        VirtualDisplayOverlay.close(this);
                    }
                    if (McpBridgeService.isServerRunning()) {
                        Intent svc = new Intent(this, McpBridgeService.class);
                        svc.setAction(McpBridgeService.ACTION_SYNC_WAKELOCK);
                        startService(svc);
                    }
                    Toast.makeText(this,
                            getString(R.string.ui_036) + (next ? "ON (ALWAYS_UNLOCKED · WakeLock)" : "OFF"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });
        if (McpToolConfig.isLiteFlavor(this)) {
            btnVdPip.setVisibility(View.GONE);
            ((View) segVdVisibility.getParent()).setVisibility(View.GONE);
            ((View) segLaunchMode.getParent()).setVisibility(View.GONE);
            ((View) segFocusIsolate.getParent()).setVisibility(View.GONE);
            ((View) segScreenOffVd.getParent()).setVisibility(View.GONE);
        }

        segEdgeGlow = makeSegmentedSection(
                cardControl,
                getString(R.string.ui_037),
                new String[]{getString(R.string.ui_038), "OFF"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    EdgeLightingOverlay.setEnabled(this, next);
                    if (next) {
                        McpAccessibilityService svc = McpAccessibilityService.getInstance();
                        if (svc != null && McpAccessibilityService.getTargetDisplayId() == 0) {
                            EdgeLightingOverlay.pulse(svc, true);
                        }
                    }
                    Toast.makeText(this,
                            getString(R.string.ui_039) + (next ? "ON" : "OFF"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        return page;
    }

    // Tab 2: 인증 (TOTP · 페어링)
    private View buildTabAuth() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder);
        LinearLayout root = holder[0];

        LinearLayout cardAuth = makeCard(root, getString(R.string.ui_040));
        segAuthAccept = makeSegmentedSection(
                cardAuth,
                getString(R.string.ui_041),
                new String[]{getString(R.string.ui_042), getString(R.string.ui_043)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    auth.setAuthAlwaysEnabled(next);
                    Toast.makeText(this,
                            next ? getString(R.string.ui_044) : getString(R.string.ui_045),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });
        tvAuthAcceptNote = makeBodyText(cardAuth, 12.5f, false);
        tvAuthAcceptNote.setVisibility(View.GONE);
        tvTotp = makeBodyText(cardAuth, 13.5f, true);
        LinearLayout.LayoutParams totpLp = (LinearLayout.LayoutParams) tvTotp.getLayoutParams();
        if (totpLp != null) {
            totpLp.topMargin = dp(14);
            tvTotp.setLayoutParams(totpLp);
        }

        Button btnCopyUri = makeMaterialButton(cardAuth, getString(R.string.ui_046), Style.TONAL);
        btnCopyUri.setOnClickListener(v -> copyText("otpauth", auth.getOtpAuthUri()));

        Button btnRotateTotp = makeMaterialButton(cardAuth, getString(R.string.ui_047), Style.OUTLINED);
        btnRotateTotp.setOnClickListener(v -> {
            auth.rotateTotpSecret();
            auth.revokeAllSessions();
            refreshUi();
            Toast.makeText(this, getString(R.string.ui_048), Toast.LENGTH_SHORT).show();
        });

        tvPairing = makeBodyText(cardAuth, 13.5f, true);
        Button btnPairOtp = makeMaterialButton(cardAuth, getString(R.string.ui_049), Style.TONAL);
        btnPairOtp.setOnClickListener(v -> {
            String code = auth.generatePairingOtp();
            copyText("pairing_otp", code);
            refreshUi();
        });

        Button btnCopyMcpPrompt = makeMaterialButton(cardAuth, getString(R.string.ui_050), Style.FILLED);
        btnCopyMcpPrompt.setOnClickListener(v -> {
            TsnetBridge.Status ts = TsnetBridge.getStatus();
            String baseUrl = (ts.funnelUrl != null && !ts.funnelUrl.trim().isEmpty())
                    ? ts.funnelUrl.trim()
                    : "https://<node>.<tailnet>.ts.net";
            while (baseUrl.endsWith("/")) {
                baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
            }
            String otp = auth.generatePairingOtp();
            copyText("mcp_prompt", buildMcpConnectionPrompt(baseUrl, otp));
            refreshUi();
        });

        segSessionTtl = makeSegmentedSection(
                cardAuth,
                getString(R.string.ui_051),
                new String[]{getString(R.string.ui_052), getString(R.string.ui_053)},
                new String[]{"24h", "unlimited"},
                tag -> {
                    boolean next = "unlimited".equals(tag);
                    auth.setSessionUnlimited(next);
                    Toast.makeText(this, getString(R.string.ui_054) + (next ? getString(R.string.ui_053) : getString(R.string.ui_052)), Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        if (!McpToolConfig.isLiteFlavor(this)) {
            LinearLayout cardShizukuAuth = makeCard(root, getString(R.string.ui_055));
            TextView tvShizukuTokenHint = makeBodyText(cardShizukuAuth, 12.5f, false);
            tvShizukuTokenHint.setText(getString(R.string.ui_056));
            EditText etShizukuToken = makeOutlinedInput(cardShizukuAuth, getString(R.string.ui_057), true);
            etShizukuToken.setText(ShizukuBridge.getShizukuAuthToken(this));
            Button btnSaveShizukuToken = makeMaterialButton(cardShizukuAuth, getString(R.string.ui_058), Style.TONAL);
            btnSaveShizukuToken.setOnClickListener(v -> {
                String tok = etShizukuToken.getText() != null ? etShizukuToken.getText().toString().trim() : "";
                ShizukuBridge.setShizukuAuthToken(this, tok);
                Toast.makeText(this,
                        tok.isEmpty() ? getString(R.string.ui_059) : getString(R.string.ui_060),
                        Toast.LENGTH_SHORT).show();
            });
        }

        return page;
    }

    // Tab 2: Tailscale
    private View buildTabTailscale() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder);
        LinearLayout root = holder[0];

        LinearLayout cardTsnet = makeCard(root, getString(R.string.ui_061));
        tvTsnet = makeBodyText(cardTsnet, 13f, true);
        enableWebLinks(tvTsnet);

        etHostname = makeOutlinedInput(cardTsnet, getString(R.string.ui_062), false);
        etHostname.setText(uiPrefs.getString("hostname", "a11y-mcp"));

        etAuthKey = makeOutlinedInput(cardTsnet, getString(R.string.ui_063), true);
        etAuthKey.setText(uiPrefs.getString("auth_key", ""));

        segTsnetMode = makeSegmentedSection(
                cardTsnet,
                getString(R.string.ui_064),
                new String[]{getString(R.string.ui_065), getString(R.string.ui_066)},
                new String[]{"funnel", "tailnet"},
                tag -> {
                    boolean nextFunnel = "funnel".equals(tag);
                    boolean curFunnel = uiPrefs.getBoolean("use_funnel", true);
                    if (nextFunnel == curFunnel) return;
                    uiPrefs.edit().putBoolean("use_funnel", nextFunnel).apply();
                    Toast.makeText(this,
                            nextFunnel ? getString(R.string.ui_067) : getString(R.string.ui_068),
                            Toast.LENGTH_SHORT).show();
                    if (TsnetBridge.getStatus().running) {
                        String host = etHostname.getText().toString().trim();
                        if (host.isEmpty()) host = "a11y-mcp";
                        String key = etAuthKey.getText().toString().trim();
                        uiPrefs.edit().putString("hostname", host).putString("auth_key", key).apply();
                        Intent svc = new Intent(this, McpBridgeService.class);
                        svc.setAction(McpBridgeService.ACTION_START_TSNET);
                        svc.putExtra(McpBridgeService.EXTRA_HOSTNAME, host);
                        svc.putExtra(McpBridgeService.EXTRA_AUTH_KEY, key);
                        svc.putExtra(McpBridgeService.EXTRA_USE_FUNNEL, nextFunnel);
                        startForegroundService(svc);
                    }
                    handler.postDelayed(this::refreshUi, 200L);
                });

        btnTsnetToggle = makeMaterialButton(cardTsnet, getString(R.string.ui_069), Style.FILLED);
        btnTsnetToggle.setOnClickListener(v -> {
            TsnetBridge.Status st = TsnetBridge.getStatus();
            Intent svc = new Intent(this, McpBridgeService.class);
            if (st.running) {
                svc.setAction(McpBridgeService.ACTION_STOP_TSNET);
                startService(svc);
            } else {
                String host = etHostname.getText().toString().trim();
                if (host.isEmpty()) host = "a11y-mcp";
                String key = etAuthKey.getText().toString().trim();
                boolean useFunnel = uiPrefs.getBoolean("use_funnel", true);
                uiPrefs.edit().putString("hostname", host).putString("auth_key", key).apply();
                svc.setAction(McpBridgeService.ACTION_START_TSNET);
                svc.putExtra(McpBridgeService.EXTRA_HOSTNAME, host);
                svc.putExtra(McpBridgeService.EXTRA_AUTH_KEY, key);
                svc.putExtra(McpBridgeService.EXTRA_USE_FUNNEL, useFunnel);
                startForegroundService(svc);
            }
            handler.postDelayed(this::refreshUi, 300L);
        });

        btnOpenAuthUrl = makeMaterialButton(cardTsnet, getString(R.string.ui_070), Style.TONAL);
        btnOpenAuthUrl.setOnClickListener(v -> {
            TsnetBridge.Status st = TsnetBridge.getStatus();
            if (!st.authUrl.isEmpty()) {
                copyText("tailscale_login_url", st.authUrl);
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(st.authUrl)));
            } else if (!st.funnelUrl.isEmpty()) {
                copyText("funnel_url", st.funnelUrl);
            } else {
                Toast.makeText(this, getString(R.string.ui_071), Toast.LENGTH_SHORT).show();
            }
        });

        TextView tvFunnelGuide = makeBodyText(cardTsnet, 11.5f, true);
        tvFunnelGuide.setTextColor(colTextSecondary);
        enableWebLinks(tvFunnelGuide);
        tvFunnelGuide.setText(
                getString(R.string.ui_072)
                        + "1) DNS: https://login.tailscale.com/admin/dns → Enable HTTPS\n"
                        + getString(R.string.ui_073)
                        + getString(R.string.ui_074)
        );
        Button btnCopyAcl = makeMaterialButton(cardTsnet, getString(R.string.ui_075), Style.OUTLINED);
        btnCopyAcl.setOnClickListener(v -> copyText(
                "funnel_acl",
                "// Example/default ACLs for unrestricted connections.\n"
                        + "{\n"
                        + "\t// Define grants that govern access for users, groups, autogroups, tags,\n"
                        + "\t// Tailscale IP addresses, and subnet ranges.\n"
                        + "\t\"grants\": [\n"
                        + "\t\t{\n"
                        + "\t\t\t\"src\": [\"*\"],\n"
                        + "\t\t\t\"dst\": [\"*\"],\n"
                        + "\t\t\t\"ip\":  [\"*\"],\n"
                        + "\t\t},\n"
                        + "\t],\n"
                        + "\n"
                        + "\t// Define users and devices that can use Tailscale SSH.\n"
                        + "\t\"ssh\": [\n"
                        + "\t\t{\n"
                        + "\t\t\t\"action\": \"check\",\n"
                        + "\t\t\t\"src\":    [\"autogroup:member\"],\n"
                        + "\t\t\t\"dst\":    [\"autogroup:self\"],\n"
                        + "\t\t\t\"users\":  [\"autogroup:nonroot\", \"root\"],\n"
                        + "\t\t},\n"
                        + "\t],\n"
                        + "\n"
                        + "\t\"nodeAttrs\": [\n"
                        + "\t\t{\n"
                        + "\t\t\t\"target\": [\"autogroup:member\"],\n"
                        + "\t\t\t\"attr\":   [\"funnel\"],\n"
                        + "\t\t},\n"
                        + "\t],\n"
                        + "}\n"
        ));

        return page;
    }

    // Tab 3: 권한설정
    private View buildTabPermissions() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder);
        LinearLayout root = holder[0];

        LinearLayout cardPerms = makeCard(root, getString(R.string.ui_076));
        tvPermSummary = makeBodyText(cardPerms, 13f, false);

        btnToolSettings = makeMaterialButton(cardPerms, getString(R.string.ui_077), Style.TONAL);
        btnToolSettings.setOnClickListener(v -> showToolSettingsDialog());

        btnAppAccessSettings = makeMaterialButton(cardPerms, getString(R.string.ui_078), Style.TONAL);
        btnAppAccessSettings.setOnClickListener(v -> showAppAccessDialog());

        Button btnA11y = makeMaterialButton(cardPerms, getString(R.string.ui_079), Style.OUTLINED);
        btnA11y.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        Button btnNoti = makeMaterialButton(cardPerms, getString(R.string.ui_080), Style.OUTLINED);
        btnNoti.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        Button btnOverlay = makeMaterialButton(cardPerms, getString(R.string.ui_081), Style.OUTLINED);
        btnOverlay.setOnClickListener(v -> {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
            startActivity(i);
        });

        Button btnShizuku = makeMaterialButton(cardPerms, getString(R.string.ui_082), Style.TONAL);
        if (McpToolConfig.isLiteFlavor(this)) {
            btnShizuku.setVisibility(View.GONE);
        }
        btnShizuku.setOnClickListener(v -> {
            if (!ShizukuBridge.isAvailable()) {
                Toast.makeText(this, getString(R.string.ui_083), Toast.LENGTH_SHORT).show();
                return;
            }
            if (ShizukuBridge.hasPermission()) {
                Toast.makeText(this, getString(R.string.ui_084), Toast.LENGTH_SHORT).show();
            } else {
                ShizukuBridge.requestPermission(101);
            }
            handler.postDelayed(this::refreshUi, 400L);
        });

        Button btnGrantExt = makeMaterialButton(cardPerms, getString(R.string.ui_085), Style.OUTLINED);
        if (McpToolConfig.isLiteFlavor(this)) {
            btnGrantExt.setVisibility(View.GONE);
        }
        btnGrantExt.setOnClickListener(v -> {
            String[] perms = new String[] {
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.READ_CALENDAR,
                    Manifest.permission.WRITE_CALENDAR,
                    Manifest.permission.READ_CONTACTS,
                    Manifest.permission.WRITE_CONTACTS,
                    Manifest.permission.READ_SMS,
                    Manifest.permission.SEND_SMS,
                    Manifest.permission.READ_CALL_LOG,
                    Manifest.permission.CALL_PHONE,
                    Manifest.permission.ANSWER_PHONE_CALLS,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.ACTIVITY_RECOGNITION,
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO
            };
            List<String> missing = new ArrayList<>();
            for (String p : perms) {
                if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                    missing.add(p);
                }
            }
            if (missing.isEmpty()) {
                Toast.makeText(this, getString(R.string.ui_086), Toast.LENGTH_SHORT).show();
                refreshUi();
                return;
            }
            btnGrantExt.setEnabled(false);
            btnGrantExt.setText(getString(R.string.ui_087));
            new Thread(() -> {
                boolean shizukuOk = false;
                if (ShizukuBridge.hasPermission()) {
                    StringBuilder cmd = new StringBuilder();
                    String pkg = getPackageName();
                    for (String p : missing) {
                        if (cmd.length() > 0) cmd.append("; ");
                        cmd.append("pm grant ").append(pkg).append(" ").append(p);
                    }
                    String out = ShizukuBridge.execShell(getApplicationContext(), cmd.toString());
                    try {
                        shizukuOk = new org.json.JSONObject(out).optInt("exit", -1) == 0;
                    } catch (Exception ignored) {
                    }
                }
                int grantedNow = 0;
                List<String> stillMissing = new ArrayList<>();
                for (String p : perms) {
                    if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) {
                        grantedNow++;
                    } else {
                        stillMissing.add(p);
                    }
                }
                final boolean usedShizuku = shizukuOk;
                final int finalGranted = grantedNow;
                runOnUiThread(() -> {
                    btnGrantExt.setEnabled(true);
                    btnGrantExt.setText(getString(R.string.ui_088));
                    refreshUi();
                    if (stillMissing.isEmpty()) {
                        Toast.makeText(this, getString(R.string.ui_089) + finalGranted + "/" + perms.length + ")", Toast.LENGTH_SHORT).show();
                    } else if (usedShizuku) {
                        Toast.makeText(this, getString(R.string.ui_090) + finalGranted + "/" + perms.length + ")", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, getString(R.string.ui_091), Toast.LENGTH_SHORT).show();
                        requestPermissions(stillMissing.toArray(new String[0]), 201);
                    }
                });
            }).start();
        });

        return page;
    }

    // Tab 4: 인증된 리스트
    private View buildTabAuthenticatedList() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder);
        LinearLayout root = holder[0];

        LinearLayout cardSessions = makeCard(root, getString(R.string.ui_092));
        tvSessionsHeader = makeBodyText(cardSessions, 13.5f, false);

        sessionsListContainer = new LinearLayout(this);
        sessionsListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(8);
        sessionsListContainer.setLayoutParams(slp);
        cardSessions.addView(sessionsListContainer);

        Button btnRevoke = makeMaterialButton(cardSessions, getString(R.string.ui_093), Style.DANGER);
        btnRevoke.setOnClickListener(v -> {
            auth.revokeAllSessions();
            lastSessionsSignature = null;
            refreshUi();
            Toast.makeText(this, getString(R.string.ui_094), Toast.LENGTH_SHORT).show();
        });

        return page;
    }

    // Tab 5: 로그
    private View buildTabLogs() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(8), dp(14), dp(14));

        LinearLayout cardLogs = makeCard(page, getString(R.string.ui_095));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        cardLogs.setLayoutParams(cardLp);

        tvLogStats = makeBodyText(cardLogs, 12f, false);
        tvLogStats.setTextColor(colTextSecondary);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(8);
        rowLp.bottomMargin = dp(8);
        btnRow.setLayoutParams(rowLp);

        Button btnCopyLogs = makeCompactPillButton(getString(R.string.ui_306), Style.OUTLINED);
        Button btnExportLogs = makeCompactPillButton(getString(R.string.ui_307), Style.TONAL);
        Button btnClearLogs = makeCompactPillButton(getString(R.string.ui_308), Style.DANGER);

        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        b1Lp.rightMargin = dp(6);
        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f);
        b2Lp.rightMargin = dp(6);
        LinearLayout.LayoutParams b3Lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

        btnCopyLogs.setOnClickListener(v -> copyText("mcp_logs", tvLogs.getText().toString()));
        btnExportLogs.setOnClickListener(v -> exportLogsAsync());
        btnClearLogs.setOnClickListener(v -> {
            McpBridgeService.clearLogs(this);
            refreshUi();
            Toast.makeText(this, getString(R.string.ui_309), Toast.LENGTH_SHORT).show();
        });

        btnRow.addView(btnCopyLogs, b1Lp);
        btnRow.addView(btnExportLogs, b2Lp);
        btnRow.addView(btnClearLogs, b3Lp);
        cardLogs.addView(btnRow);

        svLogs = new ScrollView(this);
        svLogs.setVerticalScrollBarEnabled(true);
        svLogs.setNestedScrollingEnabled(true);
        GradientDrawable logBoxBg = new GradientDrawable();
        logBoxBg.setCornerRadius(dp(10));
        logBoxBg.setColor(colSurfaceAlt);
        logBoxBg.setStroke(dp(1), colOutline);
        svLogs.setBackground(logBoxBg);
        svLogs.setPadding(dp(10), dp(8), dp(10), dp(8));

        tvLogs = new TextView(this);
        tvLogs.setTextSize(11.5f);
        tvLogs.setTypeface(Typeface.MONOSPACE);
        tvLogs.setTextColor(colTextSecondary);
        tvLogs.setTextIsSelectable(true);
        svLogs.addView(tvLogs, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        cardLogs.addView(svLogs, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        return page;
    }

    // Tab 6: 버전 및 업데이트
    private View buildTabVersion() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder);
        LinearLayout root = holder[0];

        LinearLayout cardVer = makeCard(root, getString(R.string.ui_097));
        tvVersionInfo = makeBodyText(cardVer, 13.5f, true);
        tvReleaseNotes = makeBodyText(cardVer, 12.5f, true);
        LinearLayout.LayoutParams rnLp = (LinearLayout.LayoutParams) tvReleaseNotes.getLayoutParams();
        if (rnLp != null) {
            rnLp.topMargin = dp(10);
            tvReleaseNotes.setLayoutParams(rnLp);
        }
        tvReleaseNotes.setVisibility(View.GONE);

        btnCheckUpdate = makeMaterialButton(cardVer, getString(R.string.ui_098), Style.OUTLINED);
        btnCheckUpdate.setOnClickListener(v -> {
            tvUpdateProgress.setVisibility(View.GONE);
            Toast.makeText(this, getString(R.string.ui_099), Toast.LENGTH_SHORT).show();
            AppUpdateHelper.checkLatestAsync(this, true, () -> {
                refreshUi();
                AppUpdateHelper.UpdateInfo info = AppUpdateHelper.getCachedInfo(this);
                if (info.checking) return;
                if (info.error != null && !info.error.isEmpty()) {
                    Toast.makeText(this, getString(R.string.ui_100) + info.error, Toast.LENGTH_SHORT).show();
                } else if (info.updateAvailable && info.latestTag != null && !info.latestTag.isEmpty()) {
                    Toast.makeText(this, getString(R.string.ui_101) + info.latestTag, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, getString(R.string.ui_102) + info.currentVersion + ")", Toast.LENGTH_SHORT).show();
                }
            });
        });

        btnDoUpdate = makeMaterialButton(cardVer, getString(R.string.ui_103), Style.FILLED);
        btnDoUpdate.setOnClickListener(v -> {
            AppUpdateHelper.UpdateInfo info = AppUpdateHelper.getCachedInfo(this);
            boolean isLite = McpToolConfig.isLiteFlavor(this);
            String assetName = isLite ? "a11ymcp-lite.apk" : "a11ymcp-full.apk";
            String dlUrl = (info.downloadUrl != null && !info.downloadUrl.isEmpty())
                    ? info.downloadUrl
                    : ("https://github.com/" + AppUpdateHelper.REPO + "/releases/latest/download/" + assetName);
            btnDoUpdate.setEnabled(false);
            btnDoUpdate.setText(getString(R.string.ui_104));
            tvUpdateProgress.setVisibility(View.VISIBLE);
            tvUpdateProgress.setText(getString(R.string.ui_104));
            AppUpdateHelper.InstallCallback installCb = new AppUpdateHelper.InstallCallback() {
                @Override
                public void onProgress(String message) {
                    btnDoUpdate.setText(message);
                    tvUpdateProgress.setVisibility(View.VISIBLE);
                    tvUpdateProgress.setText(message);
                }

                @Override
                public void onComplete(boolean ok, String message) {
                    btnDoUpdate.setEnabled(true);
                    tvUpdateProgress.setVisibility(View.VISIBLE);
                    tvUpdateProgress.setText(message);
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                    refreshUi();
                }
            };
            if (!isLite && ShizukuBridge.hasPermission()) {
                AppUpdateHelper.installViaShizukuAsync(this, dlUrl, installCb);
            } else {
                AppUpdateHelper.downloadAndInstallPromptAsync(this, dlUrl, installCb);
            }
        });

        tvUpdateProgress = makeBodyText(cardVer, 12.5f, false);
        tvUpdateProgress.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams upLp = (LinearLayout.LayoutParams) tvUpdateProgress.getLayoutParams();
        if (upLp != null) {
            upLp.topMargin = dp(6);
            tvUpdateProgress.setLayoutParams(upLp);
        }
        tvUpdateProgress.setVisibility(View.GONE);

        Button btnOpenReleases = makeMaterialButton(cardVer, getString(R.string.ui_105), Style.TONAL);
        btnOpenReleases.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdateHelper.RELEASE_PAGE_URL)));
            } catch (Exception e) {
                Toast.makeText(this, getString(R.string.ui_008), Toast.LENGTH_SHORT).show();
            }
        });

        LinearLayout cardHistory = makeCard(root, getString(R.string.ui_106));
        TextView tvHistoryHint = makeBodyText(cardHistory, 12.5f, false);
        tvHistoryHint.setTextColor(colTextSecondary);
        tvHistoryHint.setText(getString(R.string.ui_107));

        LinearLayout releasesListContainer = new LinearLayout(this);
        releasesListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rlcLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlcLp.topMargin = dp(8);
        releasesListContainer.setLayoutParams(rlcLp);

        final List<AppUpdateHelper.ReleaseEntry> loadedReleases = new ArrayList<>();
        final int[] shownReleaseCount = new int[]{0};
        final Runnable[] appendNextBatchRef = new Runnable[1];

        appendNextBatchRef[0] = () -> {
            int start = shownReleaseCount[0];
            if (start >= loadedReleases.size()) return;
            // Remove existing "more" footer if present
            int childCnt = releasesListContainer.getChildCount();
            if (childCnt > 0) {
                View last = releasesListContainer.getChildAt(childCnt - 1);
                if ("more_footer".equals(last.getTag())) {
                    releasesListContainer.removeViewAt(childCnt - 1);
                }
            }
            int end = Math.min(loadedReleases.size(), start + 5);
            String curVer = AppUpdateHelper.normalizeVersion(AppUpdateHelper.getCurrentVersionName(this));
            for (int i = start; i < end; i++) {
                AppUpdateHelper.ReleaseEntry entry = loadedReleases.get(i);
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setPadding(dp(12), dp(10), dp(12), dp(10));
                GradientDrawable itemBg = new GradientDrawable();
                itemBg.setColor(colSurfaceAlt);
                itemBg.setCornerRadius(dp(12));
                itemBg.setStroke(dp(1), isDark ? 0xFF2B303A : 0xFFE3E7EE);
                item.setBackground(itemBg);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                ilp.bottomMargin = dp(8);
                item.setLayoutParams(ilp);

                String normTag = AppUpdateHelper.normalizeVersion(entry.tagName);
                StringBuilder badge = new StringBuilder();
                if (i == 0) badge.append(getString(R.string.ui_108));
                if (!curVer.isEmpty() && curVer.equals(normTag)) badge.append(getString(R.string.ui_109));

                TextView tvTitle = new TextView(this);
                tvTitle.setText(entry.tagName + badge
                        + (entry.publishedAt.isEmpty() ? "" : "  ·  " + entry.publishedAt));
                tvTitle.setTextSize(13.5f);
                tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tvTitle.setTextColor(i == 0 ? colPrimary : colTextPrimary);
                item.addView(tvTitle);

                LinearLayout detailBox = new LinearLayout(this);
                detailBox.setOrientation(LinearLayout.VERTICAL);
                detailBox.setVisibility(View.GONE);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                dlp.topMargin = dp(8);
                detailBox.setLayoutParams(dlp);

                TextView tvBody = new TextView(this);
                tvBody.setTextSize(12f);
                tvBody.setTextColor(colTextPrimary);
                tvBody.setLineSpacing(dp(2), 1f);
                tvBody.setText(entry.body != null && !entry.body.isEmpty()
                        ? AppUpdateHelper.renderMarkdown(entry.body, isDark)
                        : getString(R.string.ui_110));
                detailBox.addView(tvBody);

                LinearLayout btnRow = new LinearLayout(this);
                btnRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                brLp.topMargin = dp(8);
                btnRow.setLayoutParams(brLp);

                Button btnWeb = makeCompactPillButton(getString(R.string.ui_111), Style.OUTLINED);
                btnWeb.setOnClickListener(bv -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(entry.htmlUrl)));
                    } catch (Exception ignored) {
                        Toast.makeText(this, getString(R.string.ui_008), Toast.LENGTH_SHORT).show();
                    }
                });
                btnRow.addView(btnWeb);
                detailBox.addView(btnRow);

                item.addView(detailBox);
                item.setOnClickListener(iv -> {
                    boolean show = detailBox.getVisibility() != View.VISIBLE;
                    detailBox.setVisibility(show ? View.VISIBLE : View.GONE);
                });
                releasesListContainer.addView(item);
            }
            shownReleaseCount[0] = end;
            int remaining = loadedReleases.size() - end;
            if (remaining > 0) {
                Button btnMore = makeCompactPillButton(getString(R.string.ui_112) + remaining + getString(R.string.ui_113), Style.OUTLINED);
                btnMore.setTag("more_footer");
                btnMore.setOnClickListener(mv -> appendNextBatchRef[0].run());
                releasesListContainer.addView(btnMore);
            }
        };

        Button btnLoadReleases = makeMaterialButton(cardHistory, getString(R.string.ui_114), Style.OUTLINED);
        btnLoadReleases.setOnClickListener(v -> {
            btnLoadReleases.setEnabled(false);
            btnLoadReleases.setText(getString(R.string.ui_115));
            AppUpdateHelper.fetchRecentReleasesAsync(this, (ok, releases, err) -> {
                btnLoadReleases.setEnabled(true);
                btnLoadReleases.setText(getString(R.string.ui_116));
                releasesListContainer.removeAllViews();
                loadedReleases.clear();
                shownReleaseCount[0] = 0;
                if (!ok) {
                    TextView tvErr = makeBodyText(releasesListContainer, 12.5f, false);
                    tvErr.setTextColor(colTextSecondary);
                    tvErr.setText(getString(R.string.ui_117) + err);
                    return;
                }
                if (releases.isEmpty()) {
                    TextView tvEmpty = makeBodyText(releasesListContainer, 12.5f, false);
                    tvEmpty.setTextColor(colTextSecondary);
                    tvEmpty.setText(getString(R.string.ui_118));
                    return;
                }
                loadedReleases.addAll(releases);
                appendNextBatchRef[0].run();
            });
        });
        cardHistory.addView(releasesListContainer);

        return page;
    }

    private void updateTabHighlight(int index) {
        currentTab = index;
        for (int i = 0; i < tabButtons.size(); i++) {
            TextView tb = tabButtons.get(i);
            boolean active = (i == index);
            GradientDrawable pill = new GradientDrawable();
            pill.setCornerRadius(dp(18));
            if (active) {
                pill.setColor(colTonalBg);
                tb.setTextColor(colOnTonal);
                tb.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            } else {
                pill.setColor(Color.TRANSPARENT);
                pill.setStroke(dp(1), isDark ? 0xFF2B303A : 0xFFE3E7EE);
                tb.setTextColor(colTextSecondary);
                tb.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            }
            tb.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), pill, pill));
        }
        if (index >= 0 && index < tabButtons.size()) {
            View activeTab = tabButtons.get(index);
            tabBarScroll.post(() -> {
                int scrollX = activeTab.getLeft() - (tabBarScroll.getWidth() - activeTab.getWidth()) / 2;
                tabBarScroll.smoothScrollTo(Math.max(0, scrollX), 0);
            });
        }
    }

    private void openTabSidebar() {
        if (sidebarPanel == null || sidebarScrim == null) return;
        for (int i = 0; i < sidebarItems.size(); i++) {
            TextView item = sidebarItems.get(i);
            boolean active = (i == currentTab);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            if (active) {
                bg.setColor(colTonalBg);
                item.setTextColor(colOnTonal);
                item.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            } else {
                bg.setColor(Color.TRANSPARENT);
                item.setTextColor(colTextPrimary);
                item.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            }
            item.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), bg, bg));
        }
        sidebarOpen = true;
        sidebarScrim.setVisibility(View.VISIBLE);
        sidebarScrim.setAlpha(0f);
        sidebarScrim.animate().alpha(1f).setDuration(200).start();

        sidebarPanel.setVisibility(View.VISIBLE);
        sidebarPanel.setTranslationX(dp(240));
        sidebarPanel.animate()
                .translationX(0f)
                .setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    private void closeTabSidebar() {
        if (!sidebarOpen || sidebarPanel == null || sidebarScrim == null) return;
        sidebarOpen = false;
        sidebarScrim.animate().alpha(0f).setDuration(180)
                .withEndAction(() -> {
                    if (!sidebarOpen) sidebarScrim.setVisibility(View.GONE);
                }).start();
        sidebarPanel.animate().translationX(dp(240)).setDuration(180)
                .withEndAction(() -> {
                    if (!sidebarOpen) sidebarPanel.setVisibility(View.GONE);
                }).start();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (sidebarOpen) {
            closeTabSidebar();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 201) {
            refreshUi();
            Toast.makeText(this, getString(R.string.ui_119), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresher);
        AppUpdateHelper.checkLatestAsync(this, false, this::refreshUi);
        if (!McpAccessibilityService.isRunning() && ShizukuBridge.hasPermission()) {
            new Thread(() -> {
                if (ShizukuBridge.ensureAccessibilityEnabled(getApplicationContext())) {
                    runOnUiThread(this::refreshUi);
                }
            }, "a11y-resume-restore").start();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresher);
    }

    private void refreshUi() {
        boolean a11yOk = McpAccessibilityService.isRunning();
        boolean notiOk = McpNotificationListenerService.isRunning();
        boolean shizukuAvail = ShizukuBridge.isAvailable();
        boolean shizukuPerm = shizukuAvail && ShizukuBridge.hasPermission();
        boolean overlayOk = Settings.canDrawOverlays(this);
        int vdId = ShizukuBridge.getVirtualDisplayId();
        boolean srvOk = McpBridgeService.isServerRunning();
        String launchMode = ShizukuBridge.getLaunchMode(this);
        String modeLabel;
        String btnLabel;
        if (ShizukuBridge.MODE_MAIN.equals(launchMode)) {
            modeLabel = getString(R.string.ui_024);
            btnLabel = getString(R.string.ui_120);
        } else if (ShizukuBridge.MODE_DESKTOP.equals(launchMode)) {
            modeLabel = getString(R.string.ui_025);
            btnLabel = getString(R.string.ui_121);
        } else {
            String phoneRes = getPhoneResolutionLabel();
            modeLabel = getString(R.string.ui_026) + phoneRes + " PiP)";
        }
        TsnetBridge.Status ts = TsnetBridge.getStatus();
        if (pbStartup != null) {
            boolean tsStarting = !TsnetBridge.isLoadAttempted()
                    || (ts.running && !"Running".equalsIgnoreCase(ts.state)
                    && !"NeedsLogin".equalsIgnoreCase(ts.state)
                    && (ts.error == null || ts.error.isEmpty()));
            int wantVis = tsStarting ? View.VISIBLE : View.GONE;
            if (pbStartup.getVisibility() != wantVis) {
                pbStartup.setVisibility(wantVis);
            }
        }
        String tsLine = ts.running
                ? (!ts.funnelUrl.isEmpty() ? ts.state + " (" + ts.funnelUrl + ")" : ts.state)
                : (!TsnetBridge.isLoadAttempted() ? getString(R.string.ui_122) : getString(R.string.ui_123));
        String srvErr = McpBridgeService.getLastServerError();
        String srvLine = srvOk
                ? getString(R.string.ui_124) + McpHttpServer.DEFAULT_PORT + ")"
                : (!srvErr.isEmpty() ? getString(R.string.ui_125) + srvErr : getString(R.string.ui_123));
        boolean authAlways = auth.isAuthAlwaysEnabled();
        boolean authWindow = auth.isAuthWindowActive();
        int authWinRem = auth.getPairingSecondsRemaining();
        String authGateLine = authAlways
                ? getString(R.string.ui_126)
                : (authWindow ? getString(R.string.ui_127) + authWinRem + getString(R.string.ui_128) : getString(R.string.ui_129));
        boolean vdShow = ShizukuBridge.isVdShowWindow(this);
        if (tvHeaderSubtitle != null) {
            AppUpdateHelper.UpdateInfo hInfo = AppUpdateHelper.getCachedInfo(this);
            String badge = "";
            if (hInfo.checked && (hInfo.error == null || hInfo.error.isEmpty())) {
                badge = hInfo.updateAvailable ? getString(R.string.ui_130) : getString(R.string.ui_131);
            }
            if (btnHeaderUpdate != null) {
                int wantUpdVis = hInfo.updateAvailable ? View.VISIBLE : View.GONE;
                if (btnHeaderUpdate.getVisibility() != wantUpdVis) {
                    btnHeaderUpdate.setVisibility(wantUpdVis);
                }
            }
            int verTabIdx = TAB_TITLES.length - 1;
            if (verTabIdx >= 0 && verTabIdx < tabButtons.size()) {
                setTextIfChanged(tabButtons.get(verTabIdx),
                        hInfo.updateAvailable ? getString(R.string.ui_132) : getString(TAB_TITLES[verTabIdx]));
            }
            if (verTabIdx >= 0 && verTabIdx < sidebarItems.size()) {
                setTextIfChanged(sidebarItems.get(verTabIdx),
                        hInfo.updateAvailable ? getString(R.string.ui_133) : getString(TAB_TITLES[verTabIdx]));
            }
            String baseVer = (hInfo.currentVersion != null && !hInfo.currentVersion.isEmpty())
                    ? ("v" + hInfo.currentVersion + " (" + hInfo.currentCode + ")" + badge)
                    : "";
            setTextIfChanged(tvHeaderSubtitle, baseVer);
        }
        boolean useFunnel = uiPrefs == null || uiPrefs.getBoolean("use_funnel", true);
        String tsLabel = useFunnel ? "Tailscale Funnel" : "Tailscale (Tailnet)";
        String statusText;
        if (McpToolConfig.isLiteFlavor(this)) {
            statusText = getString(R.string.ui_134) + (a11yOk ? getString(R.string.ui_135) : getString(R.string.ui_136))
                    + getString(R.string.ui_137) + (notiOk ? getString(R.string.ui_135) : getString(R.string.ui_136))
                    + getString(R.string.ui_138)
                    + getString(R.string.ui_139) + srvLine
                    + getString(R.string.ui_140) + authGateLine
                    + "\n• " + tsLabel + ": " + tsLine;
        } else {
            String effectiveDispLine;
            if (!shizukuPerm && !ShizukuBridge.MODE_MAIN.equals(launchMode)) {
                effectiveDispLine = getString(R.string.ui_141);
            } else {
                effectiveDispLine = modeLabel + (ShizukuBridge.MODE_MAIN.equals(launchMode) ? "" : (vdShow ? getString(R.string.ui_142) : getString(R.string.ui_143)));
            }
            statusText = getString(R.string.ui_134) + (a11yOk ? getString(R.string.ui_135) : getString(R.string.ui_136))
                    + getString(R.string.ui_137) + (notiOk ? getString(R.string.ui_135) : getString(R.string.ui_136))
                    + "\n• Shizuku: " + (!shizukuAvail ? getString(R.string.ui_144) : (shizukuPerm ? getString(R.string.ui_145) : getString(R.string.ui_146)))
                    + (vdId > 0 ? " / VD=" + vdId : "")
                    + getString(R.string.ui_147) + effectiveDispLine
                    + getString(R.string.ui_139) + srvLine
                    + getString(R.string.ui_140) + authGateLine
                    + "\n• " + tsLabel + ": " + tsLine;
        }
        setTextIfChanged(tvTopStatus, statusText);
        setTextIfChanged(tvStatus, statusText);
        setSelectedSegmentByTag(segVdVisibility, vdShow ? "on" : "off");
        setSelectedSegmentByTag(segLaunchMode, launchMode);
        boolean iso = ShizukuBridge.isVdIsolateFocus(this);
        setSelectedSegmentByTag(segFocusIsolate, iso ? "on" : "off");
        boolean screenOffRun = ShizukuBridge.isVdScreenOffRun(this);
        setSelectedSegmentByTag(segScreenOffVd, screenOffRun ? "on" : "off");
        if (segEdgeGlow != null) {
            boolean edgeOn = EdgeLightingOverlay.isEnabled(this);
            setSelectedSegmentByTag(segEdgeGlow, edgeOn ? "on" : "off");
        }
        setTextIfChanged(btnToolSettings, getString(R.string.ui_148)
                + McpToolConfig.getEnabledCount(this) + "/" + McpToolConfig.getTotalCount(this) + getString(R.string.ui_149));
        if (btnAppAccessSettings != null) {
            setTextIfChanged(btnAppAccessSettings, getString(R.string.ui_150) + AppAccessConfig.getSummaryLabel(this) + ")");
        }
        setTextIfChanged(btnServerToggle, srvOk ? getString(R.string.ui_151) : getString(R.string.ui_012));
        Style desiredSrvStyle = srvOk ? Style.DANGER : Style.FILLED;
        if (lastServerBtnStyle != desiredSrvStyle) {
            lastServerBtnStyle = desiredSrvStyle;
            applyButtonStyle(btnServerToggle, desiredSrvStyle);
        }

        // Auth (Tab 1)
        setSelectedSegmentByTag(segAuthAccept, authAlways ? "on" : "off");
        if (tvAuthAcceptNote != null) {
            if (!authAlways && authWindow) {
                tvAuthAcceptNote.setVisibility(View.VISIBLE);
                setTextIfChanged(tvAuthAcceptNote, getString(R.string.ui_152) + authWinRem + getString(R.string.ui_128));
            } else {
                tvAuthAcceptNote.setVisibility(View.GONE);
            }
        }
        setTextIfChanged(tvTotp,
                getString(R.string.ui_153) + auth.getCurrentTotpCode() + " (" + auth.getTotpSecondsRemaining() + getString(R.string.ui_154)
                        + "• Secret: " + auth.getTotpSecretBase32()
        );
        String pair = auth.getActivePairingOtp();
        setTextIfChanged(tvPairing,
                getString(R.string.ui_155)
                        + (pair != null
                        ? pair + " (" + auth.getPairingSecondsRemaining() + getString(R.string.ui_128)
                        : getString(R.string.ui_156))
        );
        boolean unlimited = auth.isSessionUnlimited();
        setSelectedSegmentByTag(segSessionTtl, unlimited ? "unlimited" : "24h");

        // Tailscale (Tab 2)
        if (segTsnetMode != null) {
            setSelectedSegmentByTag(segTsnetMode, useFunnel ? "funnel" : "tailnet");
        }
        StringBuilder tsb = new StringBuilder(getString(R.string.ui_157)).append(ts.state)
                .append(" (").append(useFunnel ? "Funnel" : getString(R.string.ui_158)).append(")");
        if (!ts.funnelUrl.isEmpty()) tsb.append(useFunnel ? "\n• Funnel URL: " : "\n• Tailnet URL: ").append(ts.funnelUrl);
        if (!ts.authUrl.isEmpty()) tsb.append(getString(R.string.ui_159)).append(ts.authUrl);
        if (!ts.error.isEmpty()) tsb.append(getString(R.string.ui_160)).append(ts.error);
        setTextIfChanged(tvTsnet, tsb.toString());
        setTextIfChanged(btnTsnetToggle, ts.running
                ? (useFunnel ? getString(R.string.ui_161) : getString(R.string.ui_162))
                : (useFunnel ? getString(R.string.ui_069) : getString(R.string.ui_163)));
        Style desiredTsStyle = ts.running ? Style.DANGER : Style.FILLED;
        if (lastTsnetBtnStyle != desiredTsStyle) {
            lastTsnetBtnStyle = desiredTsStyle;
            applyButtonStyle(btnTsnetToggle, desiredTsStyle);
        }
        setTextIfChanged(btnOpenAuthUrl, !ts.authUrl.isEmpty()
                ? getString(R.string.ui_164)
                : (useFunnel ? getString(R.string.ui_070) : getString(R.string.ui_165)));

        // Permissions summary (Tab 3)
        boolean locOk = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean calOk = checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
        boolean smsOk = checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
        boolean callOk = checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED;
        String permText = getString(R.string.ui_134) + (a11yOk ? getString(R.string.ui_166) : getString(R.string.ui_167))
                + getString(R.string.ui_168) + (notiOk ? getString(R.string.ui_166) : getString(R.string.ui_167))
                + getString(R.string.ui_169) + (overlayOk ? getString(R.string.ui_166) : getString(R.string.ui_167));
        if (!McpToolConfig.isLiteFlavor(this)) {
            permText += "\n• Shizuku: " + (shizukuPerm ? getString(R.string.ui_166) : (shizukuAvail ? getString(R.string.ui_170) : getString(R.string.ui_171)))
                    + getString(R.string.ui_172)
                    + (locOk ? "O" : "X") + " / " + (calOk ? "O" : "X") + " / "
                    + (smsOk ? "O" : "X") + " / " + (callOk ? "O" : "X");
        }
        setTextIfChanged(tvPermSummary, permText);

        // Authenticated Sessions List (Tab 4)
        List<OtpAuthManager.SessionInfo> activeSessions = auth.getActiveSessions();
        setTextIfChanged(tvSessionsHeader, getString(R.string.ui_173) + activeSessions.size() + getString(R.string.ui_174));
        StringBuilder sig = new StringBuilder("n=").append(activeSessions.size()).append('|');
        for (OtpAuthManager.SessionInfo s : activeSessions) {
            sig.append(s.token).append(':').append(s.requestCount.get()).append(':').append(s.lastUsedAt / 10_000L).append(';');
        }
        String sigStr = sig.toString();
        if (!sigStr.equals(lastSessionsSignature)) {
            lastSessionsSignature = sigStr;
            renderSessionsList(activeSessions);
        }

        // Logs (Tab 5)
        if (tvLogStats != null) {
            long bytes = McpHttpServer.getTotalLogSizeBytes(this);
            String sizeStr = bytes < 1024L * 1024L
                    ? String.format(Locale.US, "%.1f KB", bytes / 1024.0)
                    : String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
            setTextIfChanged(tvLogStats, getString(R.string.ui_310) + sizeStr + getString(R.string.ui_311));
        }
        List<String> logs = McpBridgeService.getRecentLogs(this);
        StringBuilder sb = new StringBuilder();
        if (logs.isEmpty()) {
            sb.append(getString(R.string.ui_175));
        } else {
            for (String l : logs) {
                sb.append(l).append('\n');
            }
        }
        String newLogText = sb.toString().trim();
        if (tvLogs != null && !newLogText.equals(tvLogs.getText().toString())) {
            boolean wasEmpty = tvLogs.getText().length() == 0 || getString(R.string.ui_312).equals(tvLogs.getText().toString());
            boolean atBottom = wasEmpty;
            if (!atBottom && svLogs != null && svLogs.getChildCount() > 0) {
                View child = svLogs.getChildAt(0);
                int diff = child.getBottom() - (svLogs.getHeight() + svLogs.getScrollY());
                atBottom = diff <= dp(32);
            }
            tvLogs.setText(newLogText);
            if (atBottom && svLogs != null) {
                svLogs.post(() -> svLogs.fullScroll(View.FOCUS_DOWN));
            }
        }

        // Version & Update (Tab 6)
        if (tvVersionInfo != null) {
            AppUpdateHelper.UpdateInfo uinfo = AppUpdateHelper.getCachedInfo(this);
            boolean isLite = McpToolConfig.isLiteFlavor(this);
            StringBuilder vb = new StringBuilder();
            vb.append(getString(R.string.ui_176)).append(isLite ? "A11yMCP Lite" : "A11yMCP Full").append('\n');
            vb.append(getString(R.string.ui_177)).append(uinfo.currentVersion)
                    .append(" (code ").append(uinfo.currentCode).append(")\n");
            if (uinfo.checking) {
                vb.append(getString(R.string.ui_178));
                vb.append(getString(R.string.ui_179));
            } else if (!uinfo.error.isEmpty()) {
                vb.append(getString(R.string.ui_180)).append(uinfo.error).append(")\n");
                vb.append(getString(R.string.ui_181));
            } else if (uinfo.checked) {
                vb.append(getString(R.string.ui_182)).append(!uinfo.latestTag.isEmpty() ? uinfo.latestTag : getString(R.string.ui_183)).append('\n');
                vb.append(getString(R.string.ui_157)).append(uinfo.updateAvailable ? getString(R.string.ui_184) : getString(R.string.ui_185));
            } else {
                vb.append(getString(R.string.ui_186));
            }
            setTextIfChanged(tvVersionInfo, vb.toString());

            if (tvReleaseNotes != null) {
                if (uinfo.checked && uinfo.error.isEmpty() && uinfo.releaseNotes != null && !uinfo.releaseNotes.isEmpty()) {
                    String notesKey = uinfo.latestTag + "|" + uinfo.releaseNotes;
                    if (!notesKey.equals(lastRenderedReleaseNotes)) {
                        lastRenderedReleaseNotes = notesKey;
                        tvReleaseNotes.setText(AppUpdateHelper.renderMarkdown(uinfo.releaseNotes, isDark));
                    }
                    tvReleaseNotes.setVisibility(View.VISIBLE);
                } else {
                    tvReleaseNotes.setVisibility(View.GONE);
                }
            }

            boolean canShizukuUpdate = !isLite && shizukuPerm;
            if (btnDoUpdate != null) {
                if (AppUpdateHelper.isInstallRunning()) {
                    if (btnDoUpdate.isEnabled()) {
                        btnDoUpdate.setEnabled(false);
                    }
                } else {
                    if (!btnDoUpdate.isEnabled()) {
                        btnDoUpdate.setEnabled(true);
                    }
                    String targetText;
                    if (canShizukuUpdate) {
                        targetText = uinfo.updateAvailable
                                ? (getString(R.string.ui_187) + uinfo.latestTag + ")")
                                : getString(R.string.ui_188);
                    } else {
                        targetText = uinfo.updateAvailable
                                ? (getString(R.string.ui_189) + uinfo.latestTag + ")")
                                : getString(R.string.ui_190);
                    }
                    setTextIfChanged(btnDoUpdate, targetText);
                    Style desiredStyle = uinfo.updateAvailable ? Style.FILLED : Style.TONAL;
                    if (lastUpdateBtnStyle != desiredStyle) {
                        lastUpdateBtnStyle = desiredStyle;
                        applyButtonStyle(btnDoUpdate, desiredStyle);
                    }
                }
            }
        }
    }

    private void renderSessionsList(List<OtpAuthManager.SessionInfo> list) {
        sessionsListContainer.removeAllViews();
        if (list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(getString(R.string.ui_191));
            empty.setTextSize(13f);
            empty.setTextColor(colTextSecondary);
            empty.setPadding(dp(4), dp(8), dp(4), dp(8));
            sessionsListContainer.addView(empty);
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);
        long now = System.currentTimeMillis();
        for (OtpAuthManager.SessionInfo s : list) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(12), dp(10), dp(12), dp(10));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(colSurfaceAlt);
            bg.setCornerRadius(dp(14));
            bg.setStroke(dp(1), isDark ? 0xFF2B303A : 0xFFE3E7EE);
            item.setBackground(bg);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ilp.bottomMargin = dp(8);
            item.setLayoutParams(ilp);

            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvClient = new TextView(this);
            tvClient.setText(s.clientLabel);
            tvClient.setTextSize(13.5f);
            tvClient.setTextColor(colTextPrimary);
            tvClient.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            infoCol.addView(tvClient);

            String remText;
            if (s.isUnlimited()) {
                remText = getString(R.string.ui_053);
            } else {
                long remMin = Math.max(0L, (s.expiresAt - now) / 60_000L);
                remText = (remMin / 60L) + getString(R.string.ui_192) + (remMin % 60L) + getString(R.string.ui_193);
            }
            TextView tvMeta = new TextView(this);
            tvMeta.setText(getString(R.string.ui_194) + s.getMaskedToken()
                    + getString(R.string.ui_195) + fmt.format(new Date(s.createdAt))
                    + getString(R.string.ui_196) + s.requestCount.get() + getString(R.string.ui_197)
                    + getString(R.string.ui_198) + remText);
            tvMeta.setTextSize(11.5f);
            tvMeta.setTypeface(Typeface.MONOSPACE);
            tvMeta.setTextColor(colTextSecondary);
            infoCol.addView(tvMeta);

            Button btnRevokeOne = makeCompactPillButton(getString(R.string.ui_199), Style.DANGER);
            btnRevokeOne.setOnClickListener(v -> {
                auth.revokeSession(s.token);
                lastSessionsSignature = null;
                refreshUi();
                Toast.makeText(this, getString(R.string.ui_200), Toast.LENGTH_SHORT).show();
            });

            item.addView(infoCol);
            item.addView(btnRevokeOne);
            sessionsListContainer.addView(item);
        }
    }

    private void showAppAccessDialog() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colSurface);
        root.setPadding(dp(16), dp(14), dp(16), dp(12));

        TextView tvHint = new TextView(this);
        tvHint.setText(getString(R.string.ui_201));
        tvHint.setTextSize(12f);
        tvHint.setTextColor(colTextSecondary);
        tvHint.setPadding(0, 0, 0, dp(10));
        root.addView(tvHint);

        final String[] modeRef = new String[]{AppAccessConfig.getMode(this)};
        final boolean[] onlySelectedRef = new boolean[]{false};
        final List<String[]> allApps = new ArrayList<>(); // [label, pkg]

        final Runnable[] renderListRef = new Runnable[1];
        LinearLayout segMode = makeSegmentedSection(
                root,
                getString(R.string.ui_202),
                new String[]{
                        getString(R.string.ui_203),
                        getString(R.string.ui_204)
                },
                new String[]{AppAccessConfig.MODE_BLOCKLIST, AppAccessConfig.MODE_ALLOWLIST},
                newMode -> {
                    modeRef[0] = newMode;
                    AppAccessConfig.setMode(this, newMode);
                    if (renderListRef[0] != null) renderListRef[0].run();
                    refreshUi();
                });
        ((LinearLayout.LayoutParams) ((View) segMode.getParent()).getLayoutParams()).topMargin = 0;
        ((LinearLayout.LayoutParams) ((View) segMode.getParent()).getLayoutParams()).bottomMargin = dp(8);
        setSelectedSegmentByTag(segMode, modeRef[0]);

        EditText etSearch = new EditText(this);
        etSearch.setHint(getString(R.string.ui_205));
        etSearch.setSingleLine(true);
        etSearch.setTextSize(13.5f);
        etSearch.setTextColor(colTextPrimary);
        etSearch.setHintTextColor(colTextSecondary);
        etSearch.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setCornerRadius(dp(12));
        searchBg.setColor(colSurfaceAlt);
        searchBg.setStroke(dp(1), colOutline);
        etSearch.setBackground(searchBg);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        searchLp.bottomMargin = dp(8);
        root.addView(etSearch, searchLp);

        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams frLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        frLp.bottomMargin = dp(8);
        root.addView(filterRow, frLp);

        Button btnOnlyChecked = makeCompactPillButton(getString(R.string.ui_206), Style.OUTLINED);
        LinearLayout.LayoutParams ocLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ocLp.rightMargin = dp(6);
        filterRow.addView(btnOnlyChecked, ocLp);

        Button btnClearAll = makeCompactPillButton(getString(R.string.ui_207), Style.DANGER);
        filterRow.addView(btnClearAll);

        TextView tvCount = new TextView(this);
        tvCount.setTextSize(12f);
        tvCount.setTextColor(colTextSecondary);
        tvCount.setPadding(dp(2), 0, dp(2), dp(6));
        root.addView(tvCount);

        ScrollView sv = new ScrollView(this);
        LinearLayout listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listContainer);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(340)));

        TextView tvLoading = new TextView(this);
        tvLoading.setText(getString(R.string.ui_208));
        tvLoading.setTextSize(13f);
        tvLoading.setTextColor(colTextSecondary);
        tvLoading.setPadding(dp(4), dp(12), dp(4), dp(12));
        listContainer.addView(tvLoading);

        renderListRef[0] = () -> {
            String curMode = modeRef[0];
            boolean allowMode = AppAccessConfig.MODE_ALLOWLIST.equals(curMode);
            java.util.Set<String> selected = AppAccessConfig.getSelectedPackages(this, curMode);
            String q = etSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
            tvCount.setText((allowMode ? getString(R.string.ui_209) : getString(R.string.ui_210)) + selected.size() + getString(R.string.ui_211) + allApps.size() + getString(R.string.ui_212));

            listContainer.removeAllViews();
            List<String[]> filtered = new ArrayList<>();
            for (String[] item : allApps) {
                boolean isSel = selected.contains(item[1]);
                if (onlySelectedRef[0] && !isSel) continue;
                if (!q.isEmpty()
                        && !item[0].toLowerCase(Locale.ROOT).contains(q)
                        && !item[1].toLowerCase(Locale.ROOT).contains(q)) {
                    continue;
                }
                filtered.add(item);
            }
            // Checked items first, then alphabetical
            filtered.sort((a, b) -> {
                boolean sa = selected.contains(a[1]);
                boolean sb = selected.contains(b[1]);
                if (sa != sb) return sa ? -1 : 1;
                return a[0].compareToIgnoreCase(b[0]);
            });

            if (filtered.isEmpty()) {
                TextView empty = new TextView(this);
                empty.setText(getString(R.string.ui_213));
                empty.setTextSize(13f);
                empty.setTextColor(colTextSecondary);
                empty.setPadding(dp(4), dp(12), dp(4), dp(12));
                listContainer.addView(empty);
                return;
            }

            for (String[] item : filtered) {
                final String label = item[0];
                final String pkg = item[1];
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(4), dp(8), dp(4), dp(8));

                LinearLayout txtCol = new LinearLayout(this);
                txtCol.setOrientation(LinearLayout.VERTICAL);
                txtCol.setPadding(0, 0, dp(8), 0);
                TextView tvName = new TextView(this);
                tvName.setText(label);
                tvName.setTextSize(13.5f);
                tvName.setTextColor(colTextPrimary);
                TextView tvPkg = new TextView(this);
                tvPkg.setText(pkg);
                tvPkg.setTextSize(11f);
                tvPkg.setTypeface(Typeface.MONOSPACE);
                tvPkg.setTextColor(colTextSecondary);
                txtCol.addView(tvName);
                txtCol.addView(tvPkg);

                Switch sw = new Switch(this);
                styleMaterialSwitch(sw);
                boolean isSel = selected.contains(pkg);
                sw.setChecked(isSel);
                tvName.setTypeface(Typeface.create("sans-serif-medium", isSel ? Typeface.BOLD : Typeface.NORMAL));
                sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    AppAccessConfig.setPackageSelected(this, modeRef[0], pkg, isChecked);
                    tvName.setTypeface(Typeface.create("sans-serif-medium", isChecked ? Typeface.BOLD : Typeface.NORMAL));
                    int cnt = AppAccessConfig.getSelectedPackages(this, modeRef[0]).size();
                    tvCount.setText((AppAccessConfig.MODE_ALLOWLIST.equals(modeRef[0]) ? getString(R.string.ui_209) : getString(R.string.ui_210))
                            + cnt + getString(R.string.ui_211) + allApps.size() + getString(R.string.ui_212));
                    refreshUi();
                });

                row.addView(txtCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(sw);
                row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
                listContainer.addView(row);
            }
        };

        btnOnlyChecked.setOnClickListener(v -> {
            onlySelectedRef[0] = !onlySelectedRef[0];
            btnOnlyChecked.setText(onlySelectedRef[0] ? getString(R.string.ui_214) : getString(R.string.ui_206));
            renderListRef[0].run();
        });

        btnClearAll.setOnClickListener(v -> {
            AppAccessConfig.clearSelectedPackages(this, modeRef[0]);
            renderListRef[0].run();
            refreshUi();
        });

        etSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                renderListRef[0].run();
            }
        });

        new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.ui_078))
                .setView(root)
                .setPositiveButton(getString(R.string.ui_215), (d, w) -> refreshUi())
                .show();

        new Thread(() -> {
            List<String[]> loaded = new ArrayList<>();
            try {
                PackageManager pm = getPackageManager();
                Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
                mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
                List<android.content.pm.ResolveInfo> infos = pm.queryIntentActivities(mainIntent, 0);
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (android.content.pm.ResolveInfo ri : infos) {
                    if (ri.activityInfo == null || ri.activityInfo.packageName == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (!seen.add(pkg)) continue;
                    CharSequence cs = ri.loadLabel(pm);
                    String label = (cs != null && cs.length() > 0) ? cs.toString() : pkg;
                    loaded.add(new String[]{label, pkg});
                }
            } catch (Throwable ignored) {
            }
            runOnUiThread(() -> {
                allApps.clear();
                allApps.addAll(loaded);
                renderListRef[0].run();
            });
        }, "a11ymcp-load-apps").start();
    }

    private void showToolSettingsDialog() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(colSurface);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(14), dp(16), dp(16));
        sv.addView(container);

        TextView tvHint = new TextView(this);
        tvHint.setText(getString(R.string.ui_216));
        tvHint.setTextSize(12.5f);
        tvHint.setTextColor(colTextSecondary);
        container.addView(tvHint);

        LinearLayout bulkRow = new LinearLayout(this);
        bulkRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bulkLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bulkLp.topMargin = dp(10);
        bulkLp.bottomMargin = dp(6);
        bulkRow.setLayoutParams(bulkLp);
        container.addView(bulkRow);

        final List<Switch> allSwitches = new ArrayList<>();

        Button btnAllOn = makeCompactPillButton(getString(R.string.ui_217), Style.TONAL);
        LinearLayout.LayoutParams halfLp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        halfLp1.rightMargin = dp(6);
        btnAllOn.setLayoutParams(halfLp1);
        bulkRow.addView(btnAllOn);

        Button btnAllOff = makeCompactPillButton(getString(R.string.ui_218), Style.OUTLINED);
        LinearLayout.LayoutParams halfLp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        halfLp2.leftMargin = dp(6);
        btnAllOff.setLayoutParams(halfLp2);
        bulkRow.addView(btnAllOff);

        Map<Integer, List<McpToolConfig.ToolInfo>> byCat = McpToolConfig.getToolsByCategory(this);
        for (Map.Entry<Integer, List<McpToolConfig.ToolInfo>> entry : byCat.entrySet()) {
            int cat = entry.getKey();
            List<McpToolConfig.ToolInfo> tools = entry.getValue();

            LinearLayout catHeader = new LinearLayout(this);
            catHeader.setOrientation(LinearLayout.HORIZONTAL);
            catHeader.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            chLp.topMargin = dp(14);
            chLp.bottomMargin = dp(4);
            catHeader.setLayoutParams(chLp);
            container.addView(catHeader);

            TextView tvCat = new TextView(this);
            tvCat.setText(cat);
            tvCat.setTextSize(14f);
            tvCat.setTextColor(colPrimary);
            tvCat.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvCat.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            catHeader.addView(tvCat);

            final List<Switch> catSwitches = new ArrayList<>();
            Button btnCatToggle = makeCompactPillButton(getString(R.string.ui_219), Style.OUTLINED);
            btnCatToggle.setOnClickListener(v -> {
                boolean anyOff = false;
                for (McpToolConfig.ToolInfo t : tools) {
                    if (!McpToolConfig.isToolEnabled(this, t.name)) {
                        anyOff = true;
                        break;
                    }
                }
                boolean target = anyOff;
                McpToolConfig.setCategoryEnabled(this, cat, target);
                for (Switch sw : catSwitches) {
                    sw.setChecked(target);
                }
                refreshUi();
            });
            catHeader.addView(btnCatToggle);

            for (McpToolConfig.ToolInfo t : tools) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(4), dp(8), dp(4), dp(8));

                LinearLayout labelCol = new LinearLayout(this);
                labelCol.setOrientation(LinearLayout.VERTICAL);
                labelCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView tvLabel = new TextView(this);
                tvLabel.setText(t.labelRes);
                tvLabel.setTextSize(14f);
                tvLabel.setTextColor(colTextPrimary);
                labelCol.addView(tvLabel);

                TextView tvName = new TextView(this);
                tvName.setText(t.name);
                tvName.setTextSize(11.5f);
                tvName.setTypeface(Typeface.MONOSPACE);
                tvName.setTextColor(colTextSecondary);
                labelCol.addView(tvName);

                Switch sw = new Switch(this);
                styleMaterialSwitch(sw);
                boolean enabled = McpToolConfig.isToolEnabled(this, t.name);
                sw.setChecked(enabled);
                tvLabel.setTextColor(enabled ? colTextPrimary : colTextSecondary);
                sw.setOnCheckedChangeListener((btn, isChecked) -> {
                    McpToolConfig.setToolEnabled(this, t.name, isChecked);
                    tvLabel.setTextColor(isChecked ? colTextPrimary : colTextSecondary);
                    refreshUi();
                });

                row.addView(labelCol);
                row.addView(sw);
                row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
                container.addView(row);

                catSwitches.add(sw);
                allSwitches.add(sw);
            }
        }

        btnAllOn.setOnClickListener(v -> {
            McpToolConfig.setAllEnabled(this, true);
            for (Switch sw : allSwitches) sw.setChecked(true);
            refreshUi();
        });
        btnAllOff.setOnClickListener(v -> {
            McpToolConfig.setAllEnabled(this, false);
            for (Switch sw : allSwitches) sw.setChecked(false);
            refreshUi();
        });

        AlertDialog dialog = new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.ui_077))
                .setView(sv)
                .setPositiveButton(getString(R.string.ui_215), (d, w) -> refreshUi())
                .create();
        dialog.show();
    }

    private void styleMaterialSwitch(Switch sw) {
        int[][] states = new int[][] {
                new int[] { android.R.attr.state_checked },
                new int[] {}
        };
        int[] thumbColors = isDark
                ? new int[] { 0xFFFFFFFF, 0xFF9AA0A6 }
                : new int[] { 0xFFFFFFFF, 0xFFF1F3F4 };
        int[] trackColors = isDark
                ? new int[] { 0xFF3B82F6, 0xFF3A3F4B }
                : new int[] { 0xFF1A73E8, 0xFFBDC1C6 };
        sw.setThumbTintList(new ColorStateList(states, thumbColors));
        sw.setTrackTintList(new ColorStateList(states, trackColors));
    }

    private Button makeCompactPillButton(String label, Style style) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(12.5f);
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        b.setMinHeight(dp(34));
        b.setMinimumHeight(dp(34));
        b.setStateListAnimator(null);
        applyButtonStyle(b, style);
        return b;
    }

    private enum Style { FILLED, TONAL, OUTLINED, DANGER }

    private LinearLayout makeCard(LinearLayout parent, String sectionTitle) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(colSurface);
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), isDark ? 0xFF2B303A : 0xFFE3E7EE);
        card.setBackground(bg);
        card.setElevation(dp(2));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        card.setLayoutParams(lp);
        parent.addView(card);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(sectionTitle);
        tvTitle.setTextSize(15.5f);
        tvTitle.setTextColor(colTextPrimary);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(8);
        tvTitle.setLayoutParams(tlp);
        card.addView(tvTitle);
        return card;
    }

    private TextView makeBodyText(LinearLayout parent, float sp, boolean mono) {
        TextView tv = new TextView(this);
        tv.setTextSize(sp);
        tv.setTextColor(colTextPrimary);
        tv.setLineSpacing(dp(3), 1f);
        tv.setTextIsSelectable(true);
        if (mono) {
            tv.setTypeface(Typeface.MONOSPACE);
        }
        parent.addView(tv);
        return tv;
    }

    private EditText makeOutlinedInput(LinearLayout parent, String hint, boolean password) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(colTextSecondary);
        et.setTextColor(colTextPrimary);
        et.setTextSize(14f);
        et.setPadding(dp(14), dp(12), dp(14), dp(12));
        if (password) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        } else {
            et.setSingleLine(true);
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(colSurfaceAlt);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), colOutline);
        et.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        et.setLayoutParams(lp);
        parent.addView(et);
        return et;
    }

    private Button makeMaterialButton(LinearLayout parent, String label, Style style) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        b.setMinHeight(dp(46));
        b.setMinimumHeight(dp(46));
        b.setStateListAnimator(null);
        applyButtonStyle(b, style);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        parent.addView(b);
        return b;
    }

    private void applyButtonStyle(Button b, Style style) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(24));
        int textColor;
        switch (style) {
            case FILLED:
                shape.setColor(colPrimary);
                textColor = colOnPrimary;
                break;
            case TONAL:
                shape.setColor(colTonalBg);
                textColor = colOnTonal;
                break;
            case DANGER:
                shape.setColor(colDangerBg);
                textColor = colOnDanger;
                break;
            case OUTLINED:
            default:
                shape.setColor(Color.TRANSPARENT);
                shape.setStroke(dp(1), colOutline);
                textColor = colTextPrimary;
                break;
        }
        b.setTextColor(textColor);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), shape, shape));
    }

    private void enableWebLinks(TextView tv) {
        tv.setAutoLinkMask(android.text.util.Linkify.WEB_URLS);
        tv.setLinksClickable(true);
        tv.setLinkTextColor(colPrimary);
        tv.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
    }

    private static void setTextIfChanged(TextView tv, String text) {
        if (!text.equals(tv.getText().toString())) {
            tv.setText(text);
        }
    }

    private void copyText(String label, String value) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, value));
            Toast.makeText(this, getString(R.string.ui_220) + label, Toast.LENGTH_SHORT).show();
        }
    }

    private String buildMcpConnectionPrompt(String baseUrl, String otp) {
        return "https://github.com/djjproject/a11ymcp/blob/master/README.md\n"
                + getString(R.string.ui_221)
                + getString(R.string.ui_222) + baseUrl + "\n"
                + getString(R.string.ui_223) + otp;
    }

    private interface SegmentSelectListener {
        void onSelected(String tag);
    }

    private LinearLayout makeSegmentedSection(
            LinearLayout parent,
            String title,
            String[] labels,
            String[] tags,
            SegmentSelectListener onSelect) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = dp(10);
        parent.addView(box, boxLp);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(12.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvTitle.setTextColor(colTextSecondary);
        tvTitle.setPadding(dp(2), 0, dp(2), dp(5));
        box.addView(tvTitle);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable barBg = new GradientDrawable();
        barBg.setCornerRadius(dp(12));
        barBg.setColor(colSurfaceAlt);
        barBg.setStroke(dp(1), colOutline);
        bar.setBackground(barBg);

        for (int i = 0; i < labels.length; i++) {
            final String tag = tags[i];
            TextView seg = new TextView(this);
            seg.setTag(tag);
            seg.setText(labels[i]);
            seg.setGravity(Gravity.CENTER);
            seg.setTextSize(12f);
            seg.setTextColor(colTextPrimary);
            seg.setPadding(dp(6), dp(9), dp(6), dp(9));
            seg.setMaxLines(2);
            seg.setClickable(true);
            seg.setFocusable(true);
            seg.setOnClickListener(v -> {
                setSelectedSegmentByTag(bar, tag);
                if (onSelect != null) {
                    onSelect.onSelected(tag);
                }
            });
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) {
                sLp.leftMargin = dp(2);
            }
            bar.addView(seg, sLp);
        }
        box.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    private void setSelectedSegmentByTag(LinearLayout bar, String tag) {
        if (bar == null || tag == null) return;
        if (tag.equals(bar.getTag())) return;
        bar.setTag(tag);
        boolean dark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int selectedTextColor = dark ? 0xFF062E6F : 0xFFFFFFFF;
        for (int i = 0; i < bar.getChildCount(); i++) {
            View child = bar.getChildAt(i);
            if (!(child instanceof TextView)) continue;
            TextView tv = (TextView) child;
            boolean sel = tag.equals(tv.getTag());
            if (sel) {
                GradientDrawable selBg = new GradientDrawable();
                selBg.setCornerRadius(dp(9));
                selBg.setColor(colPrimary);
                tv.setBackground(selBg);
                tv.setTextColor(selectedTextColor);
                tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            } else {
                tv.setBackground(null);
                tv.setTextColor(colTextPrimary);
                tv.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            }
        }
    }

    private void exportLogsAsync() {
        new Thread(() -> {
            java.io.File cacheFile = ApkFileProvider.getExportedLogsFile(this);
            long bytes = McpHttpServer.exportMergedLogsToFile(this, cacheFile);
            if (bytes <= 0L) {
                runOnUiThread(() -> Toast.makeText(this, getString(R.string.ui_313), Toast.LENGTH_SHORT).show());
                return;
            }
            String fileName = "a11ymcp_logs_"
                    + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".txt";
            boolean savedDownload = false;
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fileName);
                    cv.put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/plain");
                    cv.put(android.provider.MediaStore.Downloads.IS_PENDING, 1);
                    android.net.Uri dlUri = getContentResolver().insert(
                            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (dlUri != null) {
                        try (java.io.OutputStream out = getContentResolver().openOutputStream(dlUri);
                             java.io.FileInputStream in = new java.io.FileInputStream(cacheFile)) {
                            byte[] buf = new byte[16384];
                            int n;
                            while (out != null && (n = in.read(buf)) > 0) {
                                out.write(buf, 0, n);
                            }
                        }
                        cv.clear();
                        cv.put(android.provider.MediaStore.Downloads.IS_PENDING, 0);
                        getContentResolver().update(dlUri, cv, null, null);
                        savedDownload = true;
                    }
                }
            } catch (Throwable ignored) {
            }
            final boolean dlOk = savedDownload;
            runOnUiThread(() -> {
                String msg = dlOk
                        ? "Download/" + fileName + getString(R.string.ui_314)
                        : getString(R.string.ui_315);
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                try {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("text/plain");
                    share.putExtra(Intent.EXTRA_STREAM, ApkFileProvider.getLogExportUri(this));
                    share.putExtra(Intent.EXTRA_SUBJECT, fileName);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(share, getString(R.string.ui_316)));
                } catch (Throwable ignored) {
                }
            });
        }, "export-logs").start();
    }

    private String getPhoneResolutionLabel() {
        try {
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            int w = Math.min(dm.widthPixels, dm.heightPixels);
            int h = Math.max(dm.widthPixels, dm.heightPixels);
            if (w > 0 && h > 0) {
                return w + "×" + h;
            }
        } catch (Throwable ignored) {
        }
        return "1440×3120";
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
