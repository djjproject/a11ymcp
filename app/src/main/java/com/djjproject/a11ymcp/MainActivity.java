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
    private static final String PREF_SECURE_SCREEN = "secure_screen_enabled";
    private static final android.util.LruCache<String, android.graphics.drawable.Drawable> APP_ICON_CACHE =
            new android.util.LruCache<>(120);
    private static final String[] NAV_TITLES = new String[] {
            "제어/상태", "연결", "자동화", "로그", "설정"
    };
    private static final int[] NAV_ICONS = new int[] {
            R.drawable.ic_nav_control,
            R.drawable.ic_nav_connect,
            R.drawable.ic_nav_automation,
            R.drawable.ic_nav_logs,
            R.drawable.ic_nav_settings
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

    private LinearLayout mainShell;
    private LinearLayout floatingBottomNav;
    private final List<LinearLayout> navItems = new ArrayList<>();
    private final List<android.widget.ImageView> navIcons = new ArrayList<>();
    private final List<TextView> navLabels = new ArrayList<>();
    private final List<LinearLayout> tabScrollRoots = new ArrayList<>();
    private final List<Integer> tabScrollTopPads = new ArrayList<>();
    private static final int[] PAGE_TO_NAV_TAB = new int[] { 0, 1, 1, 1, 2, 2, 3, 4, 4 };
    private static final int[] PAGE_TO_SUB_TAB = new int[] { 0, 0, 1, 2, 0, 1, 0, 0, 1 };
    private int currentPage = 0;
    private android.widget.FrameLayout topSubTabBar;
    private final java.util.Map<Integer, Runnable> topSubTabHighlighters = new java.util.HashMap<>();
    private final java.util.Map<Integer, HorizontalScrollView> topSubTabBars = new java.util.HashMap<>();
    private LinearLayout logsPageRoot;
    private int navBarBottomInset = 0;
    private int activeAutomationSubTab = 0;
    private int activeConnectSubTab = 0;
    private int activeSettingsSubTab = 0;
    private SwipePagerView pager;
    private int currentTab = 0;

    private TextView tvHeaderSubtitle;
    private android.widget.ProgressBar pbStartup;
    private android.widget.ImageView btnHeaderUpdate;
    private TextView tvTopStatus;
    private TextView tvTsnet;
    private TextView tvPairing;
    private TextView tvOAuthInfo;
    private LinearLayout segOAuthTtl;
    private TextView tvPermSummary;
    private TextView tvSessionsHeader;
    private LinearLayout sessionsListContainer;
    private String lastSessionsSignature = null;
    private TextView tvLogs;
    private TextView tvLogStats;
    private ScrollView svLogs;
    private TextView tvVersionInfo;
    private TextView tvReleaseNotes;
    private View versionNotesDivider;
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
    private LinearLayout segVdBackend;
    private LinearLayout segDriftRecovery;
    private LinearLayout segAutoMute;
    private LinearLayout segEdgeGlow;
    private LinearLayout segBlackOverlay;
    private LinearLayout segCompletionCue;
    private Button btnPauseToggle;
    private LinearLayout segVolumeKillswitch;
    private LinearLayout segRiskGuard;
    private LinearLayout segSecureScreen;
    private LinearLayout segDisconnectAlert;
    private TextView tvWebhookStatus;
    private TextView tvAutomationsSummary;
    private EditText etAutomationSearch;
    private Button btnAutomationsStop;
    private LinearLayout automationsContainer;
    private String lastAutomationsSignature = null;
    private TextView tvScheduledTasksSummary;
    private LinearLayout scheduledTasksContainer;
    private String lastScheduledTasksSignature = null;
    private TextView tvWadbStatus;
    private Button btnToolSettings;
    private Button btnAppAccessSettings;
    private Button btnServerToggle;
    private Style lastServerBtnStyle = null;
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

        int getCurrentPage() {
            return currentPage;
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
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        initPalette();
        boolean isLiteFlavor = McpToolConfig.isLiteFlavor(this);
        ShizukuBridge.setLiteDisabled(isLiteFlavor);
        ShellBackendRegistry.setLiteMode(isLiteFlavor);
        auth = OtpAuthManager.getInstance(this);
        uiPrefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);
        AppUpdateHelper.cleanupStaleUpdateApk(this);
        BackgroundMuteManager.getInstance().restoreAllIfVdClosed(this);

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
        applySecureScreenFlag(isSecureScreenEnabled());
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 202);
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
        btnHeaderUpdate.setContentDescription("새 업데이트 있음 — 버전 탭으로 이동");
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
            pager.goToPage(8, true);
            updatePageSelection(8);
        });
        headerTopRow.addView(btnHeaderUpdate);

        android.widget.ImageView btnGithub = new android.widget.ImageView(this);
        btnGithub.setContentDescription("GitHub 저장소 열기");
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
                Toast.makeText(this, "브라우저를 열 수 없습니다", Toast.LENGTH_SHORT).show();
            }
        });
        headerTopRow.addView(btnGithub);

        // Subtle divider
        View divider = new View(this);
        divider.setBackgroundColor(isDark ? 0xFF2B303A : 0xFFE3E7EE);
        shell.addView(divider, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        // Top Sub-Tab Bar (Icon Chips, shown only for composite tab groups)
        topSubTabBar = buildTopSubTabBar();
        LinearLayout.LayoutParams topBarLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topBarLp.topMargin = dp(10);
        topBarLp.bottomMargin = dp(10);
        topSubTabBar.setVisibility(View.GONE);
        shell.addView(topSubTabBar, topBarLp);

        // Swipeable 9-Page Pager (unified continuous swipe across all tabs and sub-tabs)
        pager = new SwipePagerView(this);
        pager.setOnPageChangedListener(this::updatePageSelection);
        shell.addView(pager, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        pager.addPage(buildTabStatusAndControl());       // 0: 제어/상태
        pager.addPage(buildTabAuth());                   // 1: 연결 · 인증
        pager.addPage(buildTabTailscale());              // 2: 연결 · Tailscale
        pager.addPage(buildTabAuthenticatedList());      // 3: 연결 · 세션목록
        pager.addPage(buildTabAutomations());            // 4: 자동화 · 루틴
        pager.addPage(buildTabScheduledTasks());         // 5: 자동화 · 예약작업
        pager.addPage(buildTabLogs());                   // 6: 로그
        pager.addPage(buildTabPermissions());            // 7: 설정 · 권한·정책
        pager.addPage(buildTabVersion());                // 8: 설정 · 버전

        // Root FrameLayout with iOS-style Floating Pill Bottom Navigation Bar
        mainShell = shell;
        android.widget.FrameLayout rootContainer = new android.widget.FrameLayout(this);
        rootContainer.addView(shell, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        floatingBottomNav = buildFloatingBottomNav();
        android.widget.FrameLayout.LayoutParams navLp = new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, dp(62));
        navLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        navLp.leftMargin = dp(14);
        navLp.rightMargin = dp(14);
        navLp.bottomMargin = dp(12);
        rootContainer.addView(floatingBottomNav, navLp);

        rootContainer.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                bottom = insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom;
            } else {
                bottom = insets.getSystemWindowInsetBottom();
            }
            if (bottom != navBarBottomInset) {
                navBarBottomInset = bottom;
                applyBottomInsetPadding();
            }
            return insets;
        });

        updatePageSelection(0);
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
        return makeTabScrollPage(outRoot, false);
    }

    private ScrollView makeTabScrollPage(LinearLayout[] outRoot, boolean isCompositeSubPage) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(false);
        sv.setClipToPadding(false);
        int topPad = isCompositeSubPage ? dp(2) : dp(12);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), topPad, dp(16), dp(96) + navBarBottomInset);
        tabScrollRoots.add(root);
        tabScrollTopPads.add(topPad);
        sv.addView(root, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        outRoot[0] = root;
        return sv;
    }

    private LinearLayout buildFloatingBottomNav() {
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        LinearLayout bar = new LinearLayout(this) {
            private float downX, downY;
            private boolean swiping;

            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getX();
                        downY = ev.getY();
                        swiping = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getX() - downX;
                        float dy = ev.getY() - downY;
                        if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                            swiping = true;
                            return true;
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        swiping = false;
                        break;
                }
                return super.onInterceptTouchEvent(ev);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                if (ev.getActionMasked() == MotionEvent.ACTION_UP && swiping) {
                    float dx = ev.getX() - downX;
                    swiping = false;
                    int nextNav = currentTab + (dx < 0 ? 1 : -1);
                    if (nextNav >= 0 && nextNav < NAV_TITLES.length) {
                        int target = getTargetPageForNavTab(nextNav);
                        pager.goToPage(target, true);
                        updatePageSelection(target);
                    }
                    return true;
                }
                if (ev.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    swiping = false;
                }
                return super.onTouchEvent(ev) || swiping;
            }
        };
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(5), dp(6), dp(5));
        GradientDrawable barBg = new GradientDrawable();
        barBg.setCornerRadius(dp(31));
        barBg.setColor(isDark ? 0xEB161B26 : 0xF2FFFFFF);
        barBg.setStroke(dp(1), isDark ? 0x2EFFFFFF : 0x1A0F172A);
        bar.setBackground(barBg);
        bar.setElevation(dp(10));
        bar.setClipToOutline(true);
        bar.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);

        navItems.clear();
        navIcons.clear();
        navLabels.clear();
        for (int i = 0; i < NAV_TITLES.length; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(4), dp(4), dp(4), dp(4));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            item.setLayoutParams(ilp);

            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageResource(NAV_ICONS[i]);
            iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(20), dp(20));
            item.addView(iv, ivLp);

            TextView tv = new TextView(this);
            tv.setText(NAV_TITLES[i]);
            tv.setTextSize(10.5f);
            tv.setSingleLine(true);
            tv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tvLp.topMargin = dp(2);
            item.addView(tv, tvLp);

            item.setOnClickListener(v -> {
                iv.animate().scaleX(0.92f).scaleY(0.92f).setDuration(70L).withEndAction(() ->
                        iv.animate().scaleX(1f).scaleY(1f).setDuration(70L).start()).start();
                int target = getTargetPageForNavTab(idx);
                pager.goToPage(target, true);
                updatePageSelection(target);
            });

            bar.addView(item);
            navItems.add(item);
            navIcons.add(iv);
            navLabels.add(tv);
        }
        return bar;
    }

    private android.widget.FrameLayout buildTopSubTabBar() {
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        android.widget.FrameLayout barWrap = new android.widget.FrameLayout(this) {
            private float downX, downY;
            private boolean swiping;

            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getX();
                        downY = ev.getY();
                        swiping = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getX() - downX;
                        float dy = ev.getY() - downY;
                        if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                            int navTab = PAGE_TO_NAV_TAB[currentPage];
                            HorizontalScrollView activeHsv = topSubTabBars.get(navTab);
                            if (activeHsv == null || !activeHsv.canScrollHorizontally(dx < 0 ? 1 : -1)) {
                                swiping = true;
                                return true;
                            }
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        swiping = false;
                        break;
                }
                return super.onInterceptTouchEvent(ev);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                if (ev.getActionMasked() == MotionEvent.ACTION_UP && swiping) {
                    float dx = ev.getX() - downX;
                    swiping = false;
                    int nextPage = currentPage + (dx < 0 ? 1 : -1);
                    if (nextPage >= 0 && nextPage < PAGE_TO_NAV_TAB.length) {
                        pager.goToPage(nextPage, true);
                        updatePageSelection(nextPage);
                    }
                    return true;
                }
                if (ev.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    swiping = false;
                }
                return super.onTouchEvent(ev) || swiping;
            }
        };

        registerSubTabGroup(barWrap, 1, 1,
                new String[]{"인증", "Tailscale", "세션목록"},
                new int[]{R.drawable.ic_sub_auth, R.drawable.ic_sub_tailscale, R.drawable.ic_sub_sessions});
        registerSubTabGroup(barWrap, 2, 4,
                new String[]{"루틴", "예약작업"},
                new int[]{R.drawable.ic_sub_routine, R.drawable.ic_sub_schedule});
        registerSubTabGroup(barWrap, 4, 7,
                new String[]{"권한·정책", "버전"},
                new int[]{R.drawable.ic_sub_policy, R.drawable.ic_sub_version});
        return barWrap;
    }

    private void registerSubTabGroup(
            android.widget.FrameLayout host,
            int navTabIdx,
            int startPageIdx,
            String[] subTitles,
            int[] subIcons) {
        List<LinearLayout> chips = new ArrayList<>();
        List<android.widget.ImageView> chipIcons = new ArrayList<>();
        List<TextView> chipLabels = new ArrayList<>();

        HorizontalScrollView hsv = makeSubTabChipBar(
                subTitles, subIcons, chips, chipIcons, chipLabels,
                sIdx -> {
                    int target = startPageIdx + sIdx;
                    pager.goToPage(target, true);
                    updatePageSelection(target);
                    refreshUi();
                });
        hsv.setVisibility(View.GONE);
        host.addView(hsv, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        topSubTabBars.put(navTabIdx, hsv);

        final int activeBgColor = isDark ? 0x2438BDF8 : 0x142563EB;
        final int activeStrokeColor = isDark ? 0xFF38BDF8 : 0xFF2563EB;
        final int inactiveBgColor = isDark ? 0x10FFFFFF : 0x080F172A;
        final int inactiveStrokeColor = isDark ? 0x1FFFFFFF : 0x1A0F172A;

        topSubTabHighlighters.put(navTabIdx, () -> {
            int activeSub = 0;
            if (navTabIdx == 1) activeSub = activeConnectSubTab;
            else if (navTabIdx == 2) activeSub = activeAutomationSubTab;
            else if (navTabIdx == 4) activeSub = activeSettingsSubTab;

            for (int j = 0; j < chips.size(); j++) {
                boolean act = (j == activeSub);
                LinearLayout chip = chips.get(j);
                android.widget.ImageView iv = chipIcons.get(j);
                TextView tv = chipLabels.get(j);

                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(18));
                bg.setColor(act ? activeBgColor : inactiveBgColor);
                bg.setStroke(dp(1), act ? activeStrokeColor : inactiveStrokeColor);
                chip.setBackground(bg);

                int fgColor = act ? activeStrokeColor : colTextSecondary;
                iv.setColorFilter(fgColor);
                tv.setTextColor(fgColor);
                tv.setTypeface(Typeface.create(act ? "sans-serif-medium" : "sans-serif",
                        act ? Typeface.BOLD : Typeface.NORMAL));
            }
        });
    }

    private int getTargetPageForNavTab(int navIdx) {
        if (navIdx == 1) return 1 + Math.max(0, Math.min(2, activeConnectSubTab));
        if (navIdx == 2) return 4 + Math.max(0, Math.min(1, activeAutomationSubTab));
        if (navIdx == 3) return 6;
        if (navIdx == 4) return 7 + Math.max(0, Math.min(1, activeSettingsSubTab));
        return 0;
    }

    private void updatePageSelection(int pageIdx) {
        int clamped = Math.max(0, Math.min(PAGE_TO_NAV_TAB.length - 1, pageIdx));
        currentPage = clamped;
        int navTab = PAGE_TO_NAV_TAB[clamped];
        int subTab = PAGE_TO_SUB_TAB[clamped];
        if (navTab == 1) activeConnectSubTab = subTab;
        else if (navTab == 2) activeAutomationSubTab = subTab;
        else if (navTab == 4) activeSettingsSubTab = subTab;

        updateTabHighlight(navTab);

        if (topSubTabBar != null) {
            boolean showTop = (navTab == 1 || navTab == 2 || navTab == 4);
            topSubTabBar.setVisibility(showTop ? View.VISIBLE : View.GONE);
            for (java.util.Map.Entry<Integer, HorizontalScrollView> e : topSubTabBars.entrySet()) {
                e.getValue().setVisibility(showTop && e.getKey() == navTab ? View.VISIBLE : View.GONE);
            }
            if (showTop) {
                Runnable hl = topSubTabHighlighters.get(navTab);
                if (hl != null) hl.run();
            }
        }
        if (clamped == 6 && svLogs != null) {
            scrollLogsToBottom();
        }
    }

    private interface SubTabSelectListener {
        void onSelect(int index);
    }

    private HorizontalScrollView makeSubTabChipBar(
            String[] subTitles,
            int[] subIcons,
            List<LinearLayout> outChips,
            List<android.widget.ImageView> outIcons,
            List<TextView> outLabels,
            SubTabSelectListener listener) {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setClipToPadding(false);
        hsv.setPadding(dp(14), 0, dp(14), 0);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        for (int i = 0; i < subTitles.length; i++) {
            final int idx = i;
            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(12), 0, dp(12), 0);
            chip.setClickable(true);
            chip.setFocusable(true);

            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageResource(subIcons[i]);
            iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(16), dp(16));
            ivLp.rightMargin = dp(6);
            chip.addView(iv, ivLp);

            TextView tv = new TextView(this);
            tv.setText(subTitles[i]);
            tv.setTextSize(12.5f);
            tv.setSingleLine(true);
            chip.addView(tv);

            chip.setOnClickListener(v -> listener.onSelect(idx));

            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(36));
            if (i < subTitles.length - 1) {
                cLp.rightMargin = dp(8);
            }
            row.addView(chip, cLp);
            outChips.add(chip);
            outIcons.add(iv);
            outLabels.add(tv);
        }
        hsv.addView(row, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT));
        return hsv;
    }

    private void applyBottomInsetPadding() {
        int padBottom = dp(96) + navBarBottomInset;
        for (int i = 0; i < tabScrollRoots.size(); i++) {
            LinearLayout root = tabScrollRoots.get(i);
            if (root != null) {
                int topPad = i < tabScrollTopPads.size() ? tabScrollTopPads.get(i) : dp(12);
                root.setPadding(dp(16), topPad, dp(16), padBottom);
            }
        }
        if (logsPageRoot != null) {
            logsPageRoot.setPadding(dp(14), dp(12), dp(14), dp(96) + navBarBottomInset);
        }
        if (floatingBottomNav != null && floatingBottomNav.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams) {
            android.widget.FrameLayout.LayoutParams lp =
                    (android.widget.FrameLayout.LayoutParams) floatingBottomNav.getLayoutParams();
            lp.bottomMargin = dp(12) + navBarBottomInset;
            floatingBottomNav.setLayoutParams(lp);
        }
    }

    // Tab 1: 상태 및 제어
    private View buildTabStatusAndControl() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder);
        LinearLayout root = holder[0];

        LinearLayout topStatusCard = new LinearLayout(this);
        topStatusCard.setOrientation(LinearLayout.VERTICAL);
        topStatusCard.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable topBg = new GradientDrawable();
        topBg.setColor(colSurface);
        topBg.setCornerRadius(dp(16));
        topBg.setStroke(dp(1), isDark ? 0xFF2B303A : 0xFFE3E7EE);
        topStatusCard.setBackground(topBg);
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topLp.bottomMargin = dp(12);
        topStatusCard.setLayoutParams(topLp);
        root.addView(topStatusCard);

        tvTopStatus = new TextView(this);
        tvTopStatus.setTextSize(12.5f);
        tvTopStatus.setTextColor(colTextPrimary);
        tvTopStatus.setLineSpacing(dp(2), 1f);
        enableWebLinks(tvTopStatus);
        topStatusCard.addView(tvTopStatus);

        LinearLayout cardControl = makeCard(root, "서버 제어");

        btnServerToggle = makeMaterialButton(cardControl, "MCP 서버 시작 (127.0.0.1:8765)", Style.FILLED);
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

        btnPauseToggle = makeMaterialButton(cardControl, "원격 제어 일시정지", Style.TONAL);
        btnPauseToggle.setOnClickListener(v -> {
            boolean nextPaused = !McpBridgeService.isPaused(this);
            McpBridgeService.setPaused(this, nextPaused);
            Toast.makeText(this,
                    nextPaused ? "원격 제어가 일시정지되었습니다" : "원격 제어가 재개되었습니다",
                    Toast.LENGTH_SHORT).show();
            refreshUi();
        });

        segVolumeKillswitch = makeSegmentedSection(
                cardControl,
                "볼륨 다운 3회 긴급 정지 (1.2초 내 3연타 시 일시정지)",
                new String[]{"ON (킬스위치)", "OFF"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    VolumePause.setKillswitchEnabled(this, next);
                    McpAccessibilityService.syncHardwarePause();
                    Toast.makeText(this,
                            "볼륨 다운 킬스위치: " + (next ? "ON" : "OFF"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        LinearLayout cardVd = makeCard(root, "디스플레이");
        final String phoneResLabel = getPhoneResolutionLabel();
        segLaunchMode = makeSegmentedSection(
                cardVd,
                "앱 실행 디스플레이",
                new String[]{
                        "가상\n(" + phoneResLabel + ")",
                        "데스크탑\n(1920×1080)",
                        "자체\n(Display 0)"
                },
                new String[]{ShizukuBridge.MODE_VIRTUAL, ShizukuBridge.MODE_DESKTOP, ShizukuBridge.MODE_MAIN},
                next -> {
                    ShizukuBridge.setLaunchMode(this, next);
                    if (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0) {
                        VirtualDisplayOverlay.close(this);
                    }
                    String msg = ShizukuBridge.MODE_MAIN.equals(next)
                            ? "자체 디스플레이 (Display 0)"
                            : (ShizukuBridge.MODE_DESKTOP.equals(next)
                            ? "데스크탑 디스플레이 (1920x1080 PiP)"
                            : "가상 디스플레이 (" + phoneResLabel + " PiP)");
                    Toast.makeText(this, "앱 실행 디스플레이: " + msg, Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        btnVdPip = makeMaterialButton(cardVd, "가상 디스플레이 (PiP) 열기", Style.TONAL);
        btnVdPip.setOnClickListener(v -> {
            if (!ShizukuBridge.hasPermission()) {
                Toast.makeText(this, "먼저 Shizuku 권한을 승인해주세요", Toast.LENGTH_SHORT).show();
                return;
            }
            ShizukuBridge.setVdShowWindow(this, true);
            VirtualDisplayOverlay.open(this, "", ShizukuBridge.isDesktopVirtualDisplay(this));
            refreshUi();
        });

        segVdVisibility = makeSegmentedSection(
                cardVd,
                "가상 디스플레이 창 표시",
                new String[]{"ON (PiP 팝업)", "OFF (버블만)"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    VirtualDisplayOverlay.setWindowVisible(this, next);
                    Toast.makeText(this,
                            "가상 디스플레이 창: " + (next ? "ON (PiP 팝업)" : "OFF (버블만 표시)"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segVdBackend = makeSegmentedSection(
                cardVd,
                "가상 디스플레이 백엔드",
                new String[]{"자동", "Legacy", "VDM\n(Android 14+)"},
                new String[]{ShizukuBridge.VD_BACKEND_AUTO, ShizukuBridge.VD_BACKEND_LEGACY, ShizukuBridge.VD_BACKEND_VDM},
                tag -> {
                    if (ShizukuBridge.VD_BACKEND_VDM.equals(tag) && Build.VERSION.SDK_INT < 34) {
                        Toast.makeText(this, "VDM 백엔드는 Android 14 이상에서 지원됩니다.", Toast.LENGTH_SHORT).show();
                        refreshUi();
                        return;
                    }
                    ShizukuBridge.setVdBackendMode(this, tag);
                    if (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0) {
                        VirtualDisplayOverlay.close(this);
                    }
                    Toast.makeText(this, "가상 디스플레이 백엔드: " + tag, Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segFocusIsolate = makeSegmentedSection(
                cardVd,
                "가상 포커스 격리",
                new String[]{"ON (포커스 보호)", "OFF (딥링크 호환)"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    ShizukuBridge.setVdIsolateFocus(this, next);
                    if (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0) {
                        VirtualDisplayOverlay.close(this);
                    }
                    Toast.makeText(this, "가상 포커스 격리: " + (next ? "ON (메인 포커스·키보드 보호)" : "OFF (딥링크 호환 · 키보드 간섭 가능)"), Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segDriftRecovery = makeSegmentedSection(
                cardVd,
                "메인 화면 이탈 자동 복구",
                new String[]{"ON (3초 감시)", "OFF"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    ShizukuBridge.setVdDriftRecoveryEnabled(this, next);
                    if (!next) {
                        VdDriftWatchdog.getInstance().stop();
                    } else {
                        int curVd = ShizukuBridge.getVirtualDisplayId();
                        String curPkg = ShizukuBridge.getActiveVdPackage();
                        if (VirtualDisplayOverlay.isOpen() && curVd > 0 && curPkg != null && !curPkg.isEmpty()) {
                            VdDriftWatchdog.getInstance().start(this, curVd, curPkg);
                        }
                    }
                    Toast.makeText(this,
                            "메인 화면 이탈 자동 복구: " + (next ? "ON (3초 감시)" : "OFF"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segScreenOffVd = makeSegmentedSection(
                cardVd,
                "화면 꺼짐/잠금 시 가상 실행",
                new String[]{"ON (가상 깨우기)", "OFF"},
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
                            "화면 꺼짐/잠금 시 가상 실행: " + (next ? "ON (ALWAYS_UNLOCKED · WakeLock)" : "OFF"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segAutoMute = makeSegmentedSection(
                cardVd,
                "가상 제어 중 자동 음소거",
                new String[]{"OFF", "ON (VD 앱만 음소거)"},
                new String[]{"off", "on"},
                tag -> {
                    boolean next = "on".equals(tag);
                    BackgroundMuteManager.setEnabled(this, next);
                    if (!next) {
                        BackgroundMuteManager.getInstance().restoreAll(this);
                        Toast.makeText(this,
                                "가상 제어 중 자동 음소거: OFF (원래 오디오 상태 복구)",
                                Toast.LENGTH_SHORT).show();
                    } else {
                        String curPkg = ShizukuBridge.getActiveVdPackage();
                        if (VirtualDisplayOverlay.isOpen() && curPkg != null && !curPkg.isEmpty()) {
                            BackgroundMuteManager.getInstance().onActiveVdPackageChanged(this, curPkg);
                        }
                        Toast.makeText(this,
                                "가상 제어 중 자동 음소거: ON (VD 실행 앱만 음소거 · 전환/종료 시 원복)",
                                Toast.LENGTH_SHORT).show();
                    }
                    refreshUi();
                });
        if (McpToolConfig.isLiteFlavor(this)) {
            cardVd.setVisibility(View.GONE);
        }

        LinearLayout cardOverlay = makeCard(root, "화면 오버레이");
        segEdgeGlow = makeSegmentedSection(
                cardOverlay,
                "제어 중 엣지라이팅 (풀화면)",
                new String[]{"ON (테두리 표시)", "OFF"},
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
                            "제어 중 엣지라이팅 (풀화면): " + (next ? "ON" : "OFF"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segBlackOverlay = makeSegmentedSection(
                cardOverlay,
                "AMOLED 올블랙 오버레이 (메인 화면 제어 중 번인·프라이버시 보호)",
                new String[]{"ON (올블랙)", "OFF"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    EdgeLightingOverlay.setBlackModeEnabled(this, next);
                    if (next) {
                        McpAccessibilityService svc = McpAccessibilityService.getInstance();
                        if (svc != null && McpAccessibilityService.getTargetDisplayId() == 0) {
                            EdgeLightingOverlay.pulse(svc, true);
                        }
                    }
                    Toast.makeText(this,
                            "AMOLED 올블랙 오버레이: " + (next ? "ON" : "OFF"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segCompletionCue = makeSegmentedSection(
                cardOverlay,
                "작업 완료 알림음 · 햅틱",
                new String[]{"ON (기본)", "OFF"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    CompletionCueHelper.setEnabled(this, next);
                    if (next) {
                        CompletionCueHelper.play(this);
                    }
                    Toast.makeText(this,
                            "작업 완료 알림음 · 햅틱: " + (next ? "ON" : "OFF"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        LinearLayout cardSafety = makeCard(root, "안전 가드 · 보안 · 알림");
        segRiskGuard = makeSegmentedSection(
                cardSafety,
                "위험 액션 가드 (송금·이체·출금 자동 차단)",
                new String[]{"ON (보호)", "OFF"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    RiskGuard.setEnabled(this, next);
                    Toast.makeText(this,
                            "위험 액션 가드: " + (next ? "ON" : "OFF"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segSecureScreen = makeSegmentedSection(
                cardSafety,
                "앱 화면 캡처 방지 (OTP·토큰 보호)",
                new String[]{"ON (차단)", "OFF (허용)"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    uiPrefs.edit().putBoolean(PREF_SECURE_SCREEN, next).apply();
                    applySecureScreenFlag(next);
                    Toast.makeText(this,
                            "앱 화면 캡처 방지: " + (next ? "ON (차단)" : "OFF (허용)"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segDisconnectAlert = makeSegmentedSection(
                cardSafety,
                "연결 끊김 로컬 알림 (30초 이상 오프라인 시)",
                new String[]{"ON", "OFF"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    McpBridgeService.setDisconnectAlertEnabled(this, next);
                    Toast.makeText(this,
                            "연결 끊김 알림: " + (next ? "ON" : "OFF"),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        return page;
    }

    // Tab 2: 인증 (OTP / OAuth 2.0 카드 탭)
    private View buildTabAuth() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardAuthGate = makeCard(root, "공통 인증 게이트");
        segAuthAccept = makeSegmentedSection(
                cardAuthGate,
                "신규 인증 요청 (OTP · OAuth 공통)",
                new String[]{"ON (상시 허용)", "OFF (차단 중)"},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    auth.setAuthAlwaysEnabled(next);
                    Toast.makeText(this,
                            next ? "신규 인증 요청: ON (상시 허용)" : "신규 인증 요청: OFF (차단됨)",
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });
        tvAuthAcceptNote = makeBodyText(cardAuthGate, 12.5f, false);
        tvAuthAcceptNote.setVisibility(View.GONE);

        LinearLayout otpGroup = new LinearLayout(this);
        otpGroup.setOrientation(LinearLayout.VERTICAL);
        LinearLayout oauthGroup = new LinearLayout(this);
        oauthGroup.setOrientation(LinearLayout.VERTICAL);
        oauthGroup.setVisibility(View.GONE);

        LinearLayout segAuthMode = makeSegmentedSection(
                root,
                "인증 방식",
                new String[]{"OTP 페어링", "OAuth 2.0"},
                new String[]{"otp", "oauth"},
                tag -> {
                    boolean isOAuth = "oauth".equals(tag);
                    otpGroup.setVisibility(isOAuth ? View.GONE : View.VISIBLE);
                    oauthGroup.setVisibility(isOAuth ? View.VISIBLE : View.GONE);
                });
        setSelectedSegmentByTag(segAuthMode, "otp");

        LinearLayout.LayoutParams grpLp1 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        grpLp1.topMargin = dp(12);
        root.addView(otpGroup, grpLp1);

        LinearLayout.LayoutParams grpLp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        grpLp2.topMargin = dp(12);
        root.addView(oauthGroup, grpLp2);

        LinearLayout cardAuth = makeCard(otpGroup, "인증 (OTP · 페어링)");

        tvPairing = makeBodyText(cardAuth, 13.5f, true);
        Button btnPairOtp = makeMaterialButton(cardAuth, "1회용 페어링 OTP 생성 (5분 유효)", Style.TONAL);
        btnPairOtp.setOnClickListener(v -> {
            String code = auth.generatePairingOtp();
            copyText("pairing_otp", code);
            refreshUi();
        });

        Button btnCopyMcpPrompt = makeMaterialButton(cardAuth, "AI용 MCP 연결 프롬프트 복사", Style.FILLED);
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
                "토큰 만료시간",
                new String[]{"24시간", "무제한"},
                new String[]{"24h", "unlimited"},
                tag -> {
                    boolean next = "unlimited".equals(tag);
                    auth.setSessionUnlimited(next);
                    Toast.makeText(this, "새 토큰 만료시간: " + (next ? "무제한" : "24시간"), Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        buildOAuthCards(oauthGroup);

        return page;
    }

    // Tab 2: Tailscale
    private View buildTabTailscale() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardTsnet = makeCard(root, "내장 Tailscale Funnel (tsnet)");
        tvTsnet = makeBodyText(cardTsnet, 13f, true);
        enableWebLinks(tvTsnet);

        etHostname = makeOutlinedInput(cardTsnet, "Tailscale 노드 이름 (예: a11y-mcp)", false);
        etHostname.setText(uiPrefs.getString("hostname", "a11y-mcp"));

        etAuthKey = makeOutlinedInput(cardTsnet, "Tailscale Auth Key (비우면 로그인 URL 생성)", true);
        etAuthKey.setText(uiPrefs.getString("auth_key", ""));

        segTsnetMode = makeSegmentedSection(
                cardTsnet,
                "연결 모드",
                new String[]{"Funnel (외부 공개)", "Tailnet (내부망)"},
                new String[]{"funnel", "tailnet"},
                tag -> {
                    boolean nextFunnel = "funnel".equals(tag);
                    boolean curFunnel = uiPrefs.getBoolean("use_funnel", true);
                    if (nextFunnel == curFunnel) return;
                    uiPrefs.edit().putBoolean("use_funnel", nextFunnel).apply();
                    Toast.makeText(this,
                            nextFunnel ? "연결 모드: Funnel (외부 공개)" : "연결 모드: Tailnet 전용 (내부망만)",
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

        btnTsnetToggle = makeMaterialButton(cardTsnet, "내장 Tailscale Funnel 시작", Style.FILLED);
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

        btnOpenAuthUrl = makeMaterialButton(cardTsnet, "Funnel URL 복사", Style.TONAL);
        btnOpenAuthUrl.setOnClickListener(v -> {
            TsnetBridge.Status st = TsnetBridge.getStatus();
            if (!st.authUrl.isEmpty()) {
                copyText("tailscale_login_url", st.authUrl);
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(st.authUrl)));
            } else if (!st.funnelUrl.isEmpty()) {
                copyText("funnel_url", st.funnelUrl);
            } else {
                Toast.makeText(this, "생성된 Tailscale URL이 아직 없습니다", Toast.LENGTH_SHORT).show();
            }
        });

        Button btnResetTsnetNode = makeMaterialButton(cardTsnet, "Tailscale 노드 초기화", Style.OUTLINED);
        btnResetTsnetNode.setOnClickListener(v -> new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("Tailscale 노드 초기화")
                .setMessage("로컬 Tailscale 로그인 정보, 저장된 인증키, TLS 인증서 캐시만 삭제합니다. 접근성 권한, OTP/OAuth 클라이언트, 앱별 설정은 그대로 유지됩니다.\n\n(Tailscale 관리 콘솔에서 기존 기기를 미리 삭제해두면 '-1' 접미사 생성을 피할 수 있습니다.)")
                .setPositiveButton("초기화", (d, w) -> {
                    Intent stopSvc = new Intent(this, McpBridgeService.class);
                    stopSvc.setAction(McpBridgeService.ACTION_STOP_TSNET);
                    startService(stopSvc);
                    TsnetBridge.resetNodeState(this);
                    if (etAuthKey != null) etAuthKey.setText("");
                    Toast.makeText(this, "Tailscale 노드가 초기화되었습니다. 다시 시작해 로그인하세요.", Toast.LENGTH_LONG).show();
                    refreshUi();
                })
                .setNegativeButton("취소", null)
                .show());

        TextView tvFunnelGuide = makeBodyText(cardTsnet, 11.5f, true);
        tvFunnelGuide.setTextColor(colTextSecondary);
        enableWebLinks(tvFunnelGuide);
        tvFunnelGuide.setText(
                "\n[Funnel 오류 시 관리자 콘솔 1회 설정]\n"
                        + "1) DNS: https://login.tailscale.com/admin/dns → Enable HTTPS\n"
                        + "2) ACL: https://login.tailscale.com/admin/acls/file → nodeAttrs에 funnel 추가\n"
                        + "3) 저장 후 Funnel 중지 → 다시 시작"
        );
        Button btnCopyAcl = makeMaterialButton(cardTsnet, "Funnel ACL 전체 예제 복사", Style.OUTLINED);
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

    private String resolveCurrentMcpUrl() {
        TsnetBridge.Status ts = TsnetBridge.getStatus();
        String baseUrl = (ts.funnelUrl != null && !ts.funnelUrl.trim().isEmpty())
                ? ts.funnelUrl.trim()
                : "http://127.0.0.1:" + McpHttpServer.DEFAULT_PORT;
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl + "/mcp";
    }

    private void showQrCodeDialog(String title, String content) {
        try {
            boolean[][] modules = PureQrEncoder.encode(content);
            int modCount = modules.length;
            int quiet = 4;
            int totalMods = modCount + quiet * 2;
            int scale = Math.max(4, dp(240) / totalMods);
            int px = totalMods * scale;
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    px, px, android.graphics.Bitmap.Config.ARGB_8888);
            bmp.eraseColor(Color.WHITE);
            int[] row = new int[px];
            for (int r = 0; r < modCount; r++) {
                java.util.Arrays.fill(row, Color.WHITE);
                for (int c = 0; c < modCount; c++) {
                    if (modules[r][c]) {
                        int x0 = (c + quiet) * scale;
                        for (int dx = 0; dx < scale; dx++) {
                            row[x0 + dx] = Color.BLACK;
                        }
                    }
                }
                int y0 = (r + quiet) * scale;
                for (int dy = 0; dy < scale; dy++) {
                    bmp.setPixels(row, 0, px, 0, y0 + dy, px, 1);
                }
            }

            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setPadding(dp(20), dp(16), dp(20), dp(12));

            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageBitmap(bmp);
            iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(240), dp(240));
            box.addView(iv, ivLp);

            TextView tvUrl = new TextView(this);
            tvUrl.setText(content);
            tvUrl.setTextSize(12f);
            tvUrl.setTypeface(Typeface.MONOSPACE);
            tvUrl.setTextColor(colTextSecondary);
            tvUrl.setGravity(Gravity.CENTER);
            tvUrl.setTextIsSelectable(true);
            LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            uLp.topMargin = dp(12);
            box.addView(tvUrl, uLp);

            new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setView(box)
                    .setPositiveButton("복사", (d, w) -> copyText("oauth_mcp_url", content))
                    .setNegativeButton("닫기", null)
                    .show();
        } catch (Exception e) {
            Toast.makeText(this, "QR 코드 생성 실패: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void buildOAuthCards(LinearLayout root) {
        LinearLayout cardOAuth = makeCard(root, "OAuth 2.0 연결 · 페어링");
        tvOAuthInfo = makeBodyText(cardOAuth, 12.5f, false);

        LinearLayout mcpUrlRow = new LinearLayout(this);
        mcpUrlRow.setOrientation(LinearLayout.HORIZONTAL);
        mcpUrlRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mRowLp.topMargin = dp(10);
        cardOAuth.addView(mcpUrlRow, mRowLp);

        Button btnCopyOAuthMcp = makeMaterialButton(mcpUrlRow, "OAuth MCP URL 복사 (/mcp)", Style.FILLED);
        btnCopyOAuthMcp.setOnClickListener(v -> copyText("oauth_mcp_url", resolveCurrentMcpUrl()));
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        copyLp.topMargin = 0;
        copyLp.rightMargin = dp(8);
        btnCopyOAuthMcp.setLayoutParams(copyLp);

        android.widget.ImageView btnQrOAuthMcp = new android.widget.ImageView(this);
        btnQrOAuthMcp.setContentDescription("MCP URL QR 코드 보기");
        btnQrOAuthMcp.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        btnQrOAuthMcp.setImageResource(R.drawable.ic_qr_code);
        btnQrOAuthMcp.setColorFilter(colOnTonal);
        GradientDrawable qrBg = new GradientDrawable();
        qrBg.setCornerRadius(dp(14));
        qrBg.setColor(colTonalBg);
        btnQrOAuthMcp.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), qrBg, qrBg));
        btnQrOAuthMcp.setOnClickListener(v -> showQrCodeDialog("MCP URL QR 코드", resolveCurrentMcpUrl()));
        mcpUrlRow.addView(btnQrOAuthMcp, new LinearLayout.LayoutParams(dp(48), dp(48)));

        Button btnOpenVerify = makeMaterialButton(cardOAuth, "Device 인증 페이지 열기 (/verify)", Style.TONAL);
        btnOpenVerify.setOnClickListener(v -> {
            TsnetBridge.Status ts = TsnetBridge.getStatus();
            String baseUrl = (ts.funnelUrl != null && !ts.funnelUrl.trim().isEmpty())
                    ? ts.funnelUrl.trim()
                    : "http://127.0.0.1:" + McpHttpServer.DEFAULT_PORT;
            while (baseUrl.endsWith("/")) {
                baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
            }
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(baseUrl + "/verify")));
            } catch (Throwable t) {
                copyText("oauth_verify_url", baseUrl + "/verify");
            }
        });

        Button btnOAuthGenOtp = makeMaterialButton(cardOAuth, "페어링용 8자리 OTP 생성 (5분 유효)", Style.OUTLINED);
        btnOAuthGenOtp.setOnClickListener(v -> {
            String code = auth.generatePairingOtp();
            copyText("pairing_otp", code);
            refreshUi();
        });

        Button btnCopyOAuthPrompt = makeMaterialButton(cardOAuth, "AI용 OAuth 페어링 프롬프트 복사", Style.FILLED);
        btnCopyOAuthPrompt.setOnClickListener(v -> {
            TsnetBridge.Status ts = TsnetBridge.getStatus();
            String baseUrl = (ts.funnelUrl != null && !ts.funnelUrl.trim().isEmpty())
                    ? ts.funnelUrl.trim()
                    : "https://<node>.<tailnet>.ts.net";
            while (baseUrl.endsWith("/")) {
                baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
            }
            String otp = auth.generatePairingOtp();
            copyText("oauth_prompt", buildOAuthConnectionPrompt(baseUrl, otp));
            refreshUi();
        });

        LinearLayout cardOAuthPolicy = makeCard(root, "토큰 만료 정책 · 관리");
        segOAuthTtl = makeSegmentedSection(
                cardOAuthPolicy,
                "Access / Refresh 만료 시간 (기본: 1시간 / 30일)",
                new String[]{"1시간 / 30일", "24시간 / 30일", "15분 / 7일"},
                new String[]{
                        OAuthManager.PRESET_STANDARD,
                        OAuthManager.PRESET_BALANCED,
                        OAuthManager.PRESET_STRICT
                },
                tag -> {
                    OAuthManager.setTtlPreset(this, tag);
                    Toast.makeText(this, "OAuth 토큰 만료 정책 변경됨 (신규/갱신 발급부터 적용)", Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        Button btnClearOAuthClients = makeMaterialButton(cardOAuthPolicy, "등록 클라이언트 전체 정리", Style.TONAL);
        btnClearOAuthClients.setOnClickListener(v -> {
            int removed = OAuthManager.getInstance(this).clearAllClients();
            refreshUi();
            Toast.makeText(this, "등록된 OAuth 클라이언트 " + removed + "개를 정리했습니다", Toast.LENGTH_SHORT).show();
        });

        Button btnRevokeOAuth = makeMaterialButton(cardOAuthPolicy, "OAuth 토큰 모두 폐기", Style.DANGER);
        btnRevokeOAuth.setOnClickListener(v -> {
            OAuthManager.getInstance(this).revokeAllTokens();
            ScreenLeaseManager.getInstance().clearAll();
            lastSessionsSignature = null;
            refreshUi();
            Toast.makeText(this, "모든 OAuth 토큰이 폐기되었습니다", Toast.LENGTH_SHORT).show();
        });
    }

    // Tab 3: 권한설정
    private View buildTabPermissions() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardPerms = makeCard(root, "권한 설정");
        LinearLayout permBox = new LinearLayout(this);
        permBox.setOrientation(LinearLayout.VERTICAL);
        permBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable permBoxBg = new GradientDrawable();
        permBoxBg.setCornerRadius(dp(14));
        permBoxBg.setColor(colSurfaceAlt);
        permBoxBg.setStroke(dp(1), colOutline);
        permBox.setBackground(permBoxBg);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pbLp.topMargin = dp(4);
        cardPerms.addView(permBox, pbLp);
        tvPermSummary = makeBodyText(permBox, 12.5f, false);
        tvPermSummary.setPadding(0, 0, 0, 0);

        LinearLayout permRow1 = new LinearLayout(this);
        permRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pr1Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pr1Lp.topMargin = dp(10);
        cardPerms.addView(permRow1, pr1Lp);

        Button btnA11y = makeGridButton(permRow1, "접근성 설정", Style.OUTLINED, false);
        btnA11y.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        Button btnNoti = makeGridButton(permRow1, "알림 접근", Style.OUTLINED, true);
        btnNoti.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        LinearLayout permRow2 = new LinearLayout(this);
        permRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pr2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pr2Lp.topMargin = dp(8);
        cardPerms.addView(permRow2, pr2Lp);

        Button btnOverlay = makeGridButton(permRow2, "화면 위 표시 (PiP)", Style.OUTLINED, false);
        btnOverlay.setOnClickListener(v -> {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
            startActivity(i);
        });

        Button btnShizuku = makeGridButton(permRow2, "Shizuku 권한", Style.TONAL, true);
        if (McpToolConfig.isLiteFlavor(this)) {
            btnShizuku.setVisibility(View.GONE);
        }
        btnShizuku.setOnClickListener(v -> {
            if (!ShizukuBridge.isAvailable()) {
                Toast.makeText(this, "Shizuku 서비스가 실행 중이 아닙니다", Toast.LENGTH_SHORT).show();
                return;
            }
            if (ShizukuBridge.hasPermission()) {
                Toast.makeText(this, "Shizuku 권한 이미 승인됨", Toast.LENGTH_SHORT).show();
            } else {
                ShizukuBridge.requestPermission(101);
            }
            handler.postDelayed(this::refreshUi, 400L);
        });

        Button btnGrantExt = makeMaterialButton(cardPerms, "확장 권한 일괄 승인", Style.TONAL);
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
                Toast.makeText(this, "이미 모든 확장 권한이 승인되어 있습니다", Toast.LENGTH_SHORT).show();
                refreshUi();
                return;
            }
            btnGrantExt.setEnabled(false);
            btnGrantExt.setText("확장 권한 승인 중...");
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
                    btnGrantExt.setText("확장 권한 일괄 승인");
                    refreshUi();
                    if (stillMissing.isEmpty()) {
                        Toast.makeText(this, "확장 권한 일괄 승인 완료 (" + finalGranted + "/" + perms.length + ")", Toast.LENGTH_SHORT).show();
                    } else if (usedShizuku) {
                        Toast.makeText(this, "일부 승인됨 (" + finalGranted + "/" + perms.length + ")", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "Shizuku 미연결 — 시스템 권한 팝업을 엽니다", Toast.LENGTH_SHORT).show();
                        requestPermissions(stillMissing.toArray(new String[0]), 201);
                    }
                });
            }).start();
        });

        LinearLayout cardPolicies = makeCard(root, "기능 · 앱 제어 정책");
        btnToolSettings = makeMaterialButton(cardPolicies, "MCP 기능 ON/OFF 설정", Style.TONAL);
        btnToolSettings.setOnClickListener(v -> showToolSettingsDialog());

        btnAppAccessSettings = makeMaterialButton(cardPolicies, "앱별 제어 설정", Style.TONAL);
        btnAppAccessSettings.setOnClickListener(v -> showAppAccessDialog());

        if (!McpToolConfig.isLiteFlavor(this)) {
            LinearLayout cardShizukuAuth = makeCard(root, "Shizuku 자동화 Auth Token (시작/중지용)");
            TextView tvShizukuTokenHint = makeBodyText(cardShizukuAuth, 12.5f, false);
            tvShizukuTokenHint.setText("Shizuku 앱 설정의 자동화 Auth Token을 입력해 두면 a11y_shizuku_control(start/stop)이 자동으로 인증 토큰을 실어 보냅니다.");
            EditText etShizukuToken = makeOutlinedInput(cardShizukuAuth, "Shizuku Auth Token 입력", true);
            etShizukuToken.setText(ShizukuBridge.getShizukuAuthToken(this));
            Button btnSaveShizukuToken = makeMaterialButton(cardShizukuAuth, "Shizuku Auth Token 저장", Style.TONAL);
            btnSaveShizukuToken.setOnClickListener(v -> {
                String tok = etShizukuToken.getText() != null ? etShizukuToken.getText().toString().trim() : "";
                ShizukuBridge.setShizukuAuthToken(this, tok);
                Toast.makeText(this,
                        tok.isEmpty() ? "Shizuku Auth Token 삭제됨" : "Shizuku Auth Token 저장됨",
                        Toast.LENGTH_SHORT).show();
            });
        }

        LinearLayout cardWadb = makeCard(root, "내장 무선 디버깅 (WADB) 셀프 페어링");
        tvWadbStatus = makeBodyText(cardWadb, 12.5f, false);
        Button btnStartWadbPair = makeMaterialButton(cardWadb, "WADB 페어링 시작 (개발자 옵션 열기)", Style.TONAL);
        btnStartWadbPair.setOnClickListener(v -> {
            WadbWatchdog.getInstance().startPairingFlow(this);
            Toast.makeText(this,
                    "개발자 옵션 → 무선 디버깅 → '페어링 코드로 기기 페어링'을 누르면 상단 알림에 입력창이 뜹니다.",
                    Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            } catch (Throwable ignored) {
            }
        });

        LinearLayout cardWebhook = makeCard(root, "알림 Webhook (실시간 Push)");
        tvWebhookStatus = makeBodyText(cardWebhook, 12.5f, false);
        EditText etWebhookUrl = makeOutlinedInput(cardWebhook, "https://... 또는 http://pc.tailnet.ts.net:8080/hook", false);
        etWebhookUrl.setText(WebhookDispatcher.getUrl(this));
        EditText etWebhookSecret = makeOutlinedInput(cardWebhook, "Signing Secret (선택, X-A11yMCP-Signature)", true);
        etWebhookSecret.setText(WebhookDispatcher.getSecret(this));
        EditText etWebhookPkgs = makeOutlinedInput(cardWebhook, "허용 앱 패키지 (예: com.kakao.talk, com.nhn.* — 비우면 전체)", false);
        etWebhookPkgs.setText(WebhookDispatcher.getAllowedPackages(this));

        Button btnSaveWebhook = makeMaterialButton(cardWebhook, "Webhook 설정 저장", Style.TONAL);
        btnSaveWebhook.setOnClickListener(v -> {
            String u = etWebhookUrl.getText().toString().trim();
            if (!u.isEmpty() && !WebhookDispatcher.isSafeWebhookUrl(u)) {
                Toast.makeText(this, "허용되지 않는 URL입니다 (http/https만 가능, 루프백 차단)", Toast.LENGTH_LONG).show();
                return;
            }
            WebhookDispatcher.saveConfig(this, u,
                    etWebhookSecret.getText().toString(),
                    etWebhookPkgs.getText().toString());
            Toast.makeText(this, "Webhook 설정 저장됨", Toast.LENGTH_SHORT).show();
            refreshUi();
        });

        Button btnTestWebhook = makeMaterialButton(cardWebhook, "테스트 전송", Style.OUTLINED);
        btnTestWebhook.setOnClickListener(v -> {
            String u = etWebhookUrl.getText().toString().trim();
            if (u.isEmpty()) {
                Toast.makeText(this, "Webhook URL을 먼저 입력하세요", Toast.LENGTH_SHORT).show();
                return;
            }
            WebhookDispatcher.saveConfig(this, u,
                    etWebhookSecret.getText().toString(),
                    etWebhookPkgs.getText().toString());
            WebhookDispatcher.sendTest(this, () -> handler.post(() -> {
                refreshUi();
                Toast.makeText(this, "Webhook 테스트: " + WebhookDispatcher.getLastStatusSummary(),
                        Toast.LENGTH_SHORT).show();
            }));
        });

        return page;
    }

    // Tab 4: 자동화 루틴
    private View buildTabAutomations() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardAuto = makeCard(root, "자동화 루틴 (AI 없이 단독 실행)");
        tvAutomationsSummary = makeBodyText(cardAuto, 12.5f, false);
        etAutomationSearch = makeOutlinedInput(cardAuto, "루틴 이름 · 설명 · 태그 검색", false);
        etAutomationSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                lastAutomationsSignature = null;
                refreshAutomationsCard();
            }
        });
        btnAutomationsStop = makeMaterialButton(cardAuto, "실행 중인 루틴 중지", Style.DANGER);
        btnAutomationsStop.setVisibility(View.GONE);
        btnAutomationsStop.setOnClickListener(v -> {
            ScriptRunner.stopCurrent("stopped_by_user");
            Toast.makeText(this, "실행 중인 스크립트/루틴 중지를 요청했습니다", Toast.LENGTH_SHORT).show();
            lastAutomationsSignature = null;
            refreshUi();
        });

        automationsContainer = new LinearLayout(this);
        automationsContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(8);
        cardAuto.addView(automationsContainer, aLp);

        return page;
    }

    // Tab 5: 예약작업
    private View buildTabScheduledTasks() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardScheduled = makeCard(root, "예약 자동화 작업");
        tvScheduledTasksSummary = makeBodyText(cardScheduled, 12.5f, false);
        scheduledTasksContainer = new LinearLayout(this);
        scheduledTasksContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams schedLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        schedLp.topMargin = dp(8);
        cardScheduled.addView(scheduledTasksContainer, schedLp);

        return page;
    }

    // Tab 4: 인증된 리스트
    private View buildTabAuthenticatedList() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardSessions = makeCard(root, "인증된 세션 리스트");
        tvSessionsHeader = makeBodyText(cardSessions, 13.5f, false);

        sessionsListContainer = new LinearLayout(this);
        sessionsListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(8);
        sessionsListContainer.setLayoutParams(slp);
        cardSessions.addView(sessionsListContainer);

        Button btnRevoke = makeMaterialButton(cardSessions, "활성 세션 모두 만료", Style.DANGER);
        btnRevoke.setOnClickListener(v -> {
            auth.revokeAllSessions();
            OAuthManager.getInstance(this).revokeAllTokens();
            ScreenLeaseManager.getInstance().clearAll();
            lastSessionsSignature = null;
            refreshUi();
            Toast.makeText(this, "모든 Bearer / OAuth 세션이 만료되었습니다", Toast.LENGTH_SHORT).show();
        });

        return page;
    }

    // Tab 3: 로그
    private View buildTabLogs() {
        logsPageRoot = new LinearLayout(this);
        LinearLayout page = logsPageRoot;
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(8), dp(14), dp(86) + navBarBottomInset);

        LinearLayout cardLogs = makeCard(page, "최근 요청 로그");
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

        Button btnCopyLogs = makeCompactPillButton("복사", Style.OUTLINED);
        Button btnExportLogs = makeCompactPillButton("추출(공유)", Style.TONAL);
        Button btnClearLogs = makeCompactPillButton("초기화", Style.DANGER);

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
            Toast.makeText(this, "저장된 로그가 초기화되었습니다", Toast.LENGTH_SHORT).show();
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
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardVer = makeCard(root, "버전 및 업데이트");
        tvVersionInfo = makeBodyText(cardVer, 13.5f, true);

        LinearLayout verBtnRow = new LinearLayout(this);
        verBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        verBtnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams verRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        verRowLp.topMargin = dp(10);
        cardVer.addView(verBtnRow, verRowLp);

        btnCheckUpdate = makeMaterialButton(verBtnRow, "최신버전 확인", Style.OUTLINED);
        btnCheckUpdate.setSingleLine(true);
        btnCheckUpdate.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btnCheckUpdate.setTextSize(11.5f);
        applyTopButtonIcon(btnCheckUpdate, R.drawable.ic_ver_check, Style.OUTLINED);
        LinearLayout.LayoutParams chkLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        chkLp.rightMargin = dp(6);
        btnCheckUpdate.setLayoutParams(chkLp);
        btnCheckUpdate.setOnClickListener(v -> {
            tvUpdateProgress.setVisibility(View.GONE);
            Toast.makeText(this, "최신 버전 확인 중…", Toast.LENGTH_SHORT).show();
            AppUpdateHelper.checkLatestAsync(this, true, () -> {
                refreshUi();
                AppUpdateHelper.UpdateInfo info = AppUpdateHelper.getCachedInfo(this);
                if (info.checking) return;
                if (info.error != null && !info.error.isEmpty()) {
                    Toast.makeText(this, "최신 버전 확인 실패: " + info.error, Toast.LENGTH_SHORT).show();
                } else if (info.updateAvailable && info.latestTag != null && !info.latestTag.isEmpty()) {
                    Toast.makeText(this, "새 버전이 있습니다: " + info.latestTag, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "이미 최신 버전입니다 (v" + info.currentVersion + ")", Toast.LENGTH_SHORT).show();
                }
            });
        });

        btnDoUpdate = makeMaterialButton(verBtnRow, "업데이트", Style.FILLED);
        btnDoUpdate.setSingleLine(true);
        btnDoUpdate.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btnDoUpdate.setTextSize(11.5f);
        applyTopButtonIcon(btnDoUpdate, R.drawable.ic_ver_update, Style.FILLED);
        LinearLayout.LayoutParams updLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        updLp.rightMargin = dp(6);
        btnDoUpdate.setLayoutParams(updLp);
        btnDoUpdate.setOnClickListener(v -> {
            AppUpdateHelper.UpdateInfo info = AppUpdateHelper.getCachedInfo(this);
            boolean isLite = McpToolConfig.isLiteFlavor(this);
            String assetName = isLite ? "a11ymcp-lite.apk" : "a11ymcp-full.apk";
            String dlUrl = (info.downloadUrl != null && !info.downloadUrl.isEmpty())
                    ? info.downloadUrl
                    : ("https://github.com/" + AppUpdateHelper.REPO + "/releases/latest/download/" + assetName);
            btnDoUpdate.setEnabled(false);
            btnDoUpdate.setText("준비 중…");
            tvUpdateProgress.setVisibility(View.VISIBLE);
            tvUpdateProgress.setText((!isLite && ShizukuBridge.hasPermission()
                    ? "[Shizuku 자동 설치] " : "[APK 다운로드] ") + "업데이트 준비 중…");
            AppUpdateHelper.InstallCallback installCb = new AppUpdateHelper.InstallCallback() {
                @Override
                public void onProgress(String message) {
                    btnDoUpdate.setText("진행 중…");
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

        Button btnOpenReleases = makeMaterialButton(verBtnRow, "릴리즈", Style.TONAL);
        btnOpenReleases.setSingleLine(true);
        btnOpenReleases.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btnOpenReleases.setTextSize(11.5f);
        applyTopButtonIcon(btnOpenReleases, R.drawable.ic_ver_release, Style.TONAL);
        btnOpenReleases.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btnOpenReleases.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdateHelper.RELEASE_PAGE_URL)));
            } catch (Exception e) {
                Toast.makeText(this, "브라우저를 열 수 없습니다", Toast.LENGTH_SHORT).show();
            }
        });

        tvUpdateProgress = makeBodyText(cardVer, 12.5f, false);
        tvUpdateProgress.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams upLp = (LinearLayout.LayoutParams) tvUpdateProgress.getLayoutParams();
        if (upLp != null) {
            upLp.topMargin = dp(8);
            tvUpdateProgress.setLayoutParams(upLp);
        }
        tvUpdateProgress.setVisibility(View.GONE);

        versionNotesDivider = new View(this);
        versionNotesDivider.setBackgroundColor(colOutline);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        divLp.topMargin = dp(12);
        cardVer.addView(versionNotesDivider, divLp);
        versionNotesDivider.setVisibility(View.GONE);

        tvReleaseNotes = makeBodyText(cardVer, 12.5f, true);
        LinearLayout.LayoutParams rnLp = (LinearLayout.LayoutParams) tvReleaseNotes.getLayoutParams();
        if (rnLp != null) {
            rnLp.topMargin = dp(10);
            tvReleaseNotes.setLayoutParams(rnLp);
        }
        tvReleaseNotes.setVisibility(View.GONE);

        LinearLayout cardHistory = makeCard(root, "이전 릴리즈 이력");
        TextView tvHistoryHint = makeBodyText(cardHistory, 12.5f, false);
        tvHistoryHint.setTextColor(colTextSecondary);
        tvHistoryHint.setText("최근 릴리즈 목록과 변경사항을 확인할 수 있습니다. 항목을 탭하면 상세 노트가 펼쳐집니다.");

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
                if (i == 0) badge.append(" [최신]");
                if (!curVer.isEmpty() && curVer.equals(normTag)) badge.append(" [현재]");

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
                        : "(릴리즈 노트 없음)");
                detailBox.addView(tvBody);

                LinearLayout btnRow = new LinearLayout(this);
                btnRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                brLp.topMargin = dp(8);
                btnRow.setLayoutParams(brLp);

                Button btnWeb = makeCompactPillButton("GitHub에서 보기", Style.OUTLINED);
                btnWeb.setOnClickListener(bv -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(entry.htmlUrl)));
                    } catch (Exception ignored) {
                        Toast.makeText(this, "브라우저를 열 수 없습니다", Toast.LENGTH_SHORT).show();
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
                Button btnMore = makeCompactPillButton("5개 더 보기 (" + remaining + "개 남음)", Style.OUTLINED);
                btnMore.setTag("more_footer");
                btnMore.setOnClickListener(mv -> appendNextBatchRef[0].run());
                releasesListContainer.addView(btnMore);
            }
        };

        Button btnLoadReleases = makeMaterialButton(cardHistory, "이전 릴리즈 목록 불러오기", Style.OUTLINED);
        btnLoadReleases.setOnClickListener(v -> {
            btnLoadReleases.setEnabled(false);
            btnLoadReleases.setText("불러오는 중…");
            AppUpdateHelper.fetchRecentReleasesAsync(this, (ok, releases, err) -> {
                btnLoadReleases.setEnabled(true);
                btnLoadReleases.setText("이전 릴리즈 목록 새로고침");
                releasesListContainer.removeAllViews();
                loadedReleases.clear();
                shownReleaseCount[0] = 0;
                if (!ok) {
                    TextView tvErr = makeBodyText(releasesListContainer, 12.5f, false);
                    tvErr.setTextColor(colTextSecondary);
                    tvErr.setText("릴리즈 목록 조회 실패: " + err);
                    return;
                }
                if (releases.isEmpty()) {
                    TextView tvEmpty = makeBodyText(releasesListContainer, 12.5f, false);
                    tvEmpty.setTextColor(colTextSecondary);
                    tvEmpty.setText("표시할 릴리즈가 없습니다.");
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
        if (index == 3 && svLogs != null) {
            scrollLogsToBottom();
        }
        currentTab = index;
        int accentCol = isDark ? 0xFF38BDF8 : 0xFF2563EB;
        int activePillCol = isDark ? 0x2B38BDF8 : 0x1A2563EB;
        for (int i = 0; i < navItems.size(); i++) {
            LinearLayout item = navItems.get(i);
            android.widget.ImageView iv = navIcons.get(i);
            TextView tv = navLabels.get(i);
            boolean active = (i == index);
            GradientDrawable pill = new GradientDrawable();
            pill.setCornerRadius(dp(24));
            if (active) {
                pill.setColor(activePillCol);
                iv.setColorFilter(accentCol);
                iv.setAlpha(1.0f);
                tv.setTextColor(accentCol);
                tv.setAlpha(1.0f);
                tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            } else {
                pill.setColor(Color.TRANSPARENT);
                iv.setColorFilter(colTextSecondary);
                iv.setAlpha(0.75f);
                tv.setTextColor(colTextSecondary);
                tv.setAlpha(0.75f);
                tv.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            }
            item.setBackground(pill);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 201) {
            refreshUi();
            Toast.makeText(this, "권한 설정이 업데이트되었습니다", Toast.LENGTH_SHORT).show();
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
            modeLabel = "자체 디스플레이 (Display 0)";
            btnLabel = "자체 디스플레이 (Display 0)\n(탭하여 가상 디스플레이로 변경)";
        } else if (ShizukuBridge.MODE_DESKTOP.equals(launchMode)) {
            modeLabel = "데스크탑 디스플레이 (1920x1080 PiP)";
            btnLabel = "데스크탑 디스플레이 (1920x1080 PiP)\n(탭하여 자체 디스플레이로 변경)";
        } else {
            String phoneRes = getPhoneResolutionLabel();
            modeLabel = "가상 디스플레이 (" + phoneRes + " PiP)";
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
                : (!TsnetBridge.isLoadAttempted() ? "초기화 중…" : "중지됨");
        String srvErr = McpBridgeService.getLastServerError();
        String srvLine = srvOk
                ? "실행 중 (127.0.0.1:" + McpHttpServer.DEFAULT_PORT + ")"
                : (!srvErr.isEmpty() ? "오류 — " + srvErr : "중지됨");
        boolean authAlways = auth.isAuthAlwaysEnabled();
        boolean authWindow = auth.isAuthWindowActive();
        int authWinRem = auth.getPairingSecondsRemaining();
        String authGateLine = authAlways
                ? "허용 (상시 ON)"
                : (authWindow ? "1회용 허용 중 (" + authWinRem + "초 남음)" : "차단됨 (OFF)");
        boolean vdShow = ShizukuBridge.isVdShowWindow(this);
        if (tvHeaderSubtitle != null) {
            AppUpdateHelper.UpdateInfo hInfo = AppUpdateHelper.getCachedInfo(this);
            String badge = "";
            if (hInfo.checked && (hInfo.error == null || hInfo.error.isEmpty())) {
                badge = hInfo.updateAvailable ? " (업데이트 있음)" : " (최신버전)";
            }
            if (btnHeaderUpdate != null) {
                int wantUpdVis = hInfo.updateAvailable ? View.VISIBLE : View.GONE;
                if (btnHeaderUpdate.getVisibility() != wantUpdVis) {
                    btnHeaderUpdate.setVisibility(wantUpdVis);
                }
            }
            if (4 < navLabels.size()) {
                setTextIfChanged(navLabels.get(4), hInfo.updateAvailable ? "설정 ●" : NAV_TITLES[4]);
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
            statusText = "• 접근성 서비스: " + (a11yOk ? "연결됨 (ON)" : "비활성")
                    + "\n• 알림 읽기: " + (notiOk ? "연결됨 (ON)" : "비활성")
                    + "\n• 실행 디스플레이: 자체 디스플레이 (Display 0)"
                    + "\n• MCP HTTP 서버: " + srvLine
                    + "\n• 신규 인증 요청: " + authGateLine
                    + "\n• " + tsLabel + ": " + tsLine;
        } else {
            String effectiveDispLine;
            if (!shizukuPerm && !ShizukuBridge.MODE_MAIN.equals(launchMode)) {
                effectiveDispLine = "자체 디스플레이 (Shizuku 미연결 → Lite 자동 폴백)";
            } else {
                effectiveDispLine = modeLabel + (ShizukuBridge.MODE_MAIN.equals(launchMode) ? "" : (vdShow ? " [팝업]" : " [버블]"));
            }
            statusText = "• 접근성 서비스: " + (a11yOk ? "연결됨 (ON)" : "비활성")
                    + "\n• 알림 읽기: " + (notiOk ? "연결됨 (ON)" : "비활성")
                    + "\n• Shizuku: " + (!shizukuAvail ? "미실행 (Lite 폴백)" : (shizukuPerm ? "연결됨 (OK)" : "권한 필요 (Lite 폴백)"))
                    + (vdId > 0 ? " / VD=" + vdId : "")
                    + "\n• 실행 디스플레이: " + effectiveDispLine
                    + "\n• MCP HTTP 서버: " + srvLine
                    + "\n• 신규 인증 요청: " + authGateLine
                    + "\n• " + tsLabel + ": " + tsLine;
        }
        setTextIfChanged(tvTopStatus, statusText);
        setSelectedSegmentByTag(segVdVisibility, vdShow ? "on" : "off");
        setSelectedSegmentByTag(segLaunchMode, launchMode);
        boolean iso = ShizukuBridge.isVdIsolateFocus(this);
        setSelectedSegmentByTag(segFocusIsolate, iso ? "on" : "off");
        boolean screenOffRun = ShizukuBridge.isVdScreenOffRun(this);
        setSelectedSegmentByTag(segScreenOffVd, screenOffRun ? "on" : "off");
        if (segVdBackend != null) {
            setSelectedSegmentByTag(segVdBackend, ShizukuBridge.getVdBackendMode(this));
        }
        if (segDriftRecovery != null) {
            setSelectedSegmentByTag(segDriftRecovery,
                    ShizukuBridge.isVdDriftRecoveryEnabled(this) ? "on" : "off");
        }
        if (segAutoMute != null) {
            setSelectedSegmentByTag(segAutoMute,
                    BackgroundMuteManager.isEnabled(this) ? "on" : "off");
        }
        boolean vdEnabled = !ShizukuBridge.MODE_MAIN.equals(launchMode);
        if (btnVdPip != null) {
            btnVdPip.setEnabled(vdEnabled);
            btnVdPip.setAlpha(vdEnabled ? 1.0f : 0.42f);
        }
        setSegmentEnabled(segVdVisibility, vdEnabled);
        setSegmentEnabled(segVdBackend, vdEnabled);
        setSegmentEnabled(segFocusIsolate, vdEnabled);
        setSegmentEnabled(segDriftRecovery, vdEnabled);
        setSegmentEnabled(segScreenOffVd, vdEnabled);
        setSegmentEnabled(segAutoMute, vdEnabled);
        boolean mainOverlayEnabled = ShizukuBridge.MODE_MAIN.equals(launchMode);
        if (segEdgeGlow != null) {
            boolean edgeOn = EdgeLightingOverlay.isEnabled(this);
            setSelectedSegmentByTag(segEdgeGlow, edgeOn ? "on" : "off");
            setSegmentEnabled(segEdgeGlow, mainOverlayEnabled);
        }
        if (segBlackOverlay != null) {
            boolean blackOn = EdgeLightingOverlay.isBlackModeEnabled(this);
            setSelectedSegmentByTag(segBlackOverlay, blackOn ? "on" : "off");
            setSegmentEnabled(segBlackOverlay, mainOverlayEnabled);
        }
        if (segCompletionCue != null) {
            setSelectedSegmentByTag(segCompletionCue,
                    CompletionCueHelper.isEnabled(this) ? "on" : "off");
        }
        if (btnPauseToggle != null) {
            boolean paused = McpBridgeService.isPaused(this);
            setTextIfChanged(btnPauseToggle, paused ? "원격 제어 재개 (현재 일시정지됨)" : "원격 제어 일시정지");
            applyButtonStyle(btnPauseToggle, paused ? Style.DANGER : Style.TONAL);
        }
        if (segVolumeKillswitch != null) {
            setSelectedSegmentByTag(segVolumeKillswitch,
                    VolumePause.isKillswitchEnabled(this) ? "on" : "off");
        }
        if (segRiskGuard != null) {
            setSelectedSegmentByTag(segRiskGuard,
                    RiskGuard.isEnabled(this) ? "on" : "off");
        }
        if (segSecureScreen != null) {
            setSelectedSegmentByTag(segSecureScreen,
                    isSecureScreenEnabled() ? "on" : "off");
        }
        if (segDisconnectAlert != null) {
            setSelectedSegmentByTag(segDisconnectAlert,
                    McpBridgeService.isDisconnectAlertEnabled(this) ? "on" : "off");
        }
        setTextIfChanged(btnToolSettings, "MCP 기능 ON/OFF 설정 ("
                + McpToolConfig.getEnabledCount(this) + "/" + McpToolConfig.getTotalCount(this) + " 활성)");
        if (btnAppAccessSettings != null) {
            setTextIfChanged(btnAppAccessSettings, "앱별 제어 설정 (" + AppAccessConfig.getSummaryLabel(this) + ")");
        }
        setTextIfChanged(btnServerToggle, srvOk ? "MCP 서버 중지" : "MCP 서버 시작 (127.0.0.1:8765)");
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
                setTextIfChanged(tvAuthAcceptNote, "• 1회용 인증 허용 중 (" + authWinRem + "초 남음)");
            } else {
                tvAuthAcceptNote.setVisibility(View.GONE);
            }
        }
        String pair = auth.getActivePairingOtp();
        setTextIfChanged(tvPairing,
                "\n• 1회용 페어링 OTP: "
                        + (pair != null
                        ? pair + " (" + auth.getPairingSecondsRemaining() + "초 남음)"
                        : "없음 (버튼을 눌러 생성)")
        );
        boolean unlimited = auth.isSessionUnlimited();
        setSelectedSegmentByTag(segSessionTtl, unlimited ? "unlimited" : "24h");

        if (segOAuthTtl != null) {
            setSelectedSegmentByTag(segOAuthTtl, OAuthManager.getTtlPreset(this));
        }
        if (tvOAuthInfo != null) {
            OAuthManager oauthMgr = OAuthManager.getInstance(this);
            String base = (ts.funnelUrl != null && !ts.funnelUrl.trim().isEmpty())
                    ? ts.funnelUrl.trim()
                    : "http://127.0.0.1:" + McpHttpServer.DEFAULT_PORT;
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            String authReady = auth.isAuthAcceptingRequests()
                    ? ("승인 가능 ✓" + (pair != null ? " (현재 OTP: " + pair + ")" : ""))
                    : "비활성 ('인증(OTP)'에서 상시 허용 또는 아래 버튼으로 OTP 생성)";
            setTextIfChanged(tvOAuthInfo,
                    "• MCP URL: " + base + "/mcp\n"
                            + "• 스코프: phone:read / phone:control (PKCE S256 & Device Flow)\n"
                            + "• 페어링 상태: " + authReady + "\n"
                            + "• 등록 클라이언트: " + oauthMgr.getClientCount() + "개 · 활성 토큰: "
                            + oauthMgr.getActiveTokens().size() + "개");
        }

        // Tailscale (Tab 2)
        if (segTsnetMode != null) {
            setSelectedSegmentByTag(segTsnetMode, useFunnel ? "funnel" : "tailnet");
        }
        StringBuilder tsb = new StringBuilder("• 상태: ").append(ts.state)
                .append(" (").append(useFunnel ? "Funnel" : "Tailnet 전용").append(")");
        if (!ts.funnelUrl.isEmpty()) tsb.append(useFunnel ? "\n• Funnel URL: " : "\n• Tailnet URL: ").append(ts.funnelUrl);
        if (!ts.authUrl.isEmpty()) tsb.append("\n• 로그인 URL: ").append(ts.authUrl);
        if (!ts.error.isEmpty()) tsb.append("\n• 오류: ").append(ts.error);
        setTextIfChanged(tvTsnet, tsb.toString());
        setTextIfChanged(btnTsnetToggle, ts.running
                ? (useFunnel ? "내장 Tailscale Funnel 중지" : "내장 Tailscale (Tailnet) 중지")
                : (useFunnel ? "내장 Tailscale Funnel 시작" : "내장 Tailscale (Tailnet) 시작"));
        Style desiredTsStyle = ts.running ? Style.DANGER : Style.FILLED;
        if (lastTsnetBtnStyle != desiredTsStyle) {
            lastTsnetBtnStyle = desiredTsStyle;
            applyButtonStyle(btnTsnetToggle, desiredTsStyle);
        }
        setTextIfChanged(btnOpenAuthUrl, !ts.authUrl.isEmpty()
                ? "Tailscale 로그인 URL 열기 / 복사"
                : (useFunnel ? "Funnel URL 복사" : "Tailnet URL 복사"));

        // Permissions summary (Tab 3)
        boolean locOk = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean calOk = checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
        boolean smsOk = checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
        boolean callOk = checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED;
        McpNotificationListenerService.ListenerState notiState = McpNotificationListenerService.getListenerState(this);
        String notiLabel = notiState == McpNotificationListenerService.ListenerState.CONNECTED
                ? "허용됨"
                : (notiState == McpNotificationListenerService.ListenerState.GRANTED_UNBOUND
                        ? "권한 켜짐 · 미연결 (알림 접근에서 껐다 다시 켜기 필요)"
                        : "권한 필요");
        String permText = "• 접근성 서비스: " + (a11yOk ? "허용됨" : "미허용")
                + "\n• 알림 접근: " + notiLabel
                + "\n• 오버레이: " + (overlayOk ? "허용됨" : "미허용");
        if (tvWebhookStatus != null) {
            String wUrl = WebhookDispatcher.getUrl(this);
            setTextIfChanged(tvWebhookStatus, "• 상태: " + (wUrl.isEmpty() ? "비활성 (URL 미설정)" : "활성")
                    + " · 최근 전송: " + WebhookDispatcher.getLastStatusSummary());
        }
        refreshAutomationsCard();
        refreshScheduledTasksCard();
        if (tvWadbStatus != null) {
            boolean wPaired = WadbClient.isPaired(this);
            int wPort = WadbClient.getConnectPort(this);
            String backendName = ShellBackendRegistry.get().getName();
            if ("wadb".equals(backendName) && (!wPaired || wPort <= 0)) {
                backendName = "wadb (미연결)";
            }
            setTextIfChanged(tvWadbStatus, "• 상태: " + (wPaired ? "페어링됨 ✓" : "미페어링")
                    + (wPort > 0 ? (" · 포트 :" + wPort) : "")
                    + "\n• 활성 백엔드: " + backendName);
        }
        if (!McpToolConfig.isLiteFlavor(this)) {
            permText += "\n• Shizuku: " + (shizukuPerm ? "허용됨" : (shizukuAvail ? "승인 필요" : "미실행"))
                    + "\n• 위치 / 캘린더 / SMS / 통화: "
                    + (locOk ? "O" : "X") + " / " + (calOk ? "O" : "X") + " / "
                    + (smsOk ? "O" : "X") + " / " + (callOk ? "O" : "X");
        }
        setTextIfChanged(tvPermSummary, permText);

        // Authenticated Sessions List (Tab 4)
        List<OtpAuthManager.SessionInfo> activeSessions = auth.getActiveSessions();
        List<OAuthManager.TokenRecord> oauthTokens = OAuthManager.getInstance(this).getActiveTokens();
        int totalAuthCount = activeSessions.size() + oauthTokens.size();
        setTextIfChanged(tvSessionsHeader, "• 활성 Bearer / OAuth 세션: " + totalAuthCount + "개");
        StringBuilder sig = new StringBuilder("n=").append(totalAuthCount).append('|');
        for (OtpAuthManager.SessionInfo s : activeSessions) {
            sig.append(s.token).append(':').append(s.requestCount.get()).append(':').append(s.lastUsedAt / 10_000L).append(';');
        }
        for (OAuthManager.TokenRecord t : oauthTokens) {
            sig.append(t.tokenId).append(':').append(t.requestCount.get()).append(':').append(t.lastUsedAt / 10_000L).append(';');
        }
        String sigStr = sig.toString();
        if (!sigStr.equals(lastSessionsSignature)) {
            lastSessionsSignature = sigStr;
            renderSessionsList(activeSessions, oauthTokens);
        }

        // Logs (Tab 5)
        if (tvLogStats != null) {
            long bytes = McpHttpServer.getTotalLogSizeBytes(this);
            String sizeStr = bytes < 1024L * 1024L
                    ? String.format(Locale.US, "%.1f KB", bytes / 1024.0)
                    : String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
            setTextIfChanged(tvLogStats, "저장된 로그: " + sizeStr + " / 최대 10 MB (최근 200줄 표시)");
        }
        List<String> logs = McpBridgeService.getRecentLogs(this);
        StringBuilder sb = new StringBuilder();
        if (logs.isEmpty()) {
            sb.append("(로그 없음)");
        } else {
            for (String l : logs) {
                sb.append(l).append('\n');
            }
        }
        String newLogText = sb.toString().trim();
        if (tvLogs != null && !newLogText.equals(tvLogs.getText().toString())) {
            boolean wasEmpty = tvLogs.getText().length() == 0 || "(로그 없음)".equals(tvLogs.getText().toString());
            boolean atBottom = wasEmpty || svLogs == null || svLogs.getHeight() == 0;
            if (!atBottom && svLogs.getChildCount() > 0) {
                View child = svLogs.getChildAt(0);
                int diff = child.getBottom() - (svLogs.getHeight() + svLogs.getScrollY());
                atBottom = diff <= dp(48);
            }
            tvLogs.setText(newLogText);
            if (atBottom && svLogs != null) {
                scrollLogsToBottom();
            }
        }

        // Version & Update (Tab 6)
        if (tvVersionInfo != null) {
            AppUpdateHelper.UpdateInfo uinfo = AppUpdateHelper.getCachedInfo(this);
            boolean isLite = McpToolConfig.isLiteFlavor(this);
            StringBuilder vb = new StringBuilder();
            vb.append("• 에디션: ").append(isLite ? "A11yMCP Lite" : "A11yMCP Full").append('\n');
            vb.append("• 현재 버전: v").append(uinfo.currentVersion)
                    .append(" (code ").append(uinfo.currentCode).append(")\n");
            if (uinfo.checking) {
                vb.append("• 최신 릴리즈: 확인 중…\n");
                vb.append("• 상태: 최신 버전 확인 중…");
            } else if (!uinfo.error.isEmpty()) {
                vb.append("• 최신 릴리즈: 확인 실패 (").append(uinfo.error).append(")\n");
                vb.append("• 상태: 네트워크 확인 후 다시 시도하세요");
            } else if (uinfo.checked) {
                vb.append("• 최신 릴리즈: ").append(!uinfo.latestTag.isEmpty() ? uinfo.latestTag : "알 수 없음").append('\n');
                vb.append("• 상태: ").append(uinfo.updateAvailable ? "새 업데이트가 있습니다!" : "최신 버전입니다 ✓");
            } else {
                vb.append("• 최신 릴리즈: 미확인");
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
                    if (versionNotesDivider != null) versionNotesDivider.setVisibility(View.VISIBLE);
                } else {
                    tvReleaseNotes.setVisibility(View.GONE);
                    if (versionNotesDivider != null) versionNotesDivider.setVisibility(View.GONE);
                }
            }

            if (btnDoUpdate != null) {
                if (AppUpdateHelper.isInstallRunning()) {
                    if (btnDoUpdate.isEnabled()) {
                        btnDoUpdate.setEnabled(false);
                    }
                } else {
                    if (!btnDoUpdate.isEnabled()) {
                        btnDoUpdate.setEnabled(true);
                    }
                    String targetText = uinfo.updateAvailable ? "업데이트" : "재설치";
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

    private void renderSessionsList(List<OtpAuthManager.SessionInfo> list, List<OAuthManager.TokenRecord> oauthList) {
        sessionsListContainer.removeAllViews();
        if (list.isEmpty() && (oauthList == null || oauthList.isEmpty())) {
            TextView empty = new TextView(this);
            empty.setText("현재 인증된 세션이 없습니다.\n/auth/pair 또는 OAuth 2.0 인증 시 이곳에 표시됩니다.");
            empty.setTextSize(13f);
            empty.setTextColor(colTextSecondary);
            empty.setPadding(dp(4), dp(8), dp(4), dp(8));
            sessionsListContainer.addView(empty);
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);
        long now = System.currentTimeMillis();
        if (oauthList != null) {
            for (OAuthManager.TokenRecord t : oauthList) {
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
                tvClient.setText("[OAuth] " + OtpAuthManager.formatFriendlyClientName(t.clientName));
                tvClient.setTextSize(13.5f);
                tvClient.setTextColor(colTextPrimary);
                tvClient.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                infoCol.addView(tvClient);

                long remMs = Math.max(0L, t.accessExpiresAt - now);
                String remStr;
                if (remMs >= 24L * 60 * 60_000L) {
                    remStr = (remMs / (24L * 60 * 60_000L)) + "일";
                } else if (remMs >= 60 * 60_000L) {
                    long hrs = remMs / (60 * 60_000L);
                    long mins = (remMs % (60 * 60_000L)) / 60_000L;
                    remStr = hrs + "시간 " + mins + "분";
                } else {
                    remStr = Math.max(1L, remMs / 60_000L) + "분";
                }
                TextView tvMeta = new TextView(this);
                tvMeta.setText("ID: " + t.getMaskedId()
                        + " · 스코프: " + McpScopeConfig.formatScopes(t.scopes)
                        + "\n발급: " + fmt.format(new Date(t.createdAt))
                        + " · 요청 " + t.requestCount.get() + "회"
                        + "\n남은 시간: " + remStr);
                tvMeta.setTextSize(11.5f);
                tvMeta.setTypeface(Typeface.MONOSPACE);
                tvMeta.setTextColor(colTextSecondary);
                infoCol.addView(tvMeta);

                LinearLayout btnCol = new LinearLayout(this);
                btnCol.setOrientation(LinearLayout.VERTICAL);
                btnCol.setGravity(Gravity.END);

                Button btnRenameOne = makeCompactPillButton("이름", Style.TONAL);
                btnRenameOne.setOnClickListener(v -> showSessionRenameDialog(
                        "OAuth 클라이언트 이름 변경",
                        OtpAuthManager.formatFriendlyClientName(t.clientName),
                        newName -> {
                            OAuthManager.getInstance(this).updateTokenClientName(t.tokenId, newName, false);
                            lastSessionsSignature = null;
                            refreshUi();
                        }));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(6);
                btnCol.addView(btnRenameOne, rlp);

                Button btnRevokeOne = makeCompactPillButton("만료", Style.DANGER);
                btnRevokeOne.setOnClickListener(v -> {
                    OAuthManager.getInstance(this).revokeToken(t.tokenId);
                    ScreenLeaseManager.getInstance().clearAll();
                    lastSessionsSignature = null;
                    refreshUi();
                    Toast.makeText(this, "OAuth 토큰이 만료되었습니다", Toast.LENGTH_SHORT).show();
                });
                btnCol.addView(btnRevokeOne);

                item.addView(infoCol);
                item.addView(btnCol);
                sessionsListContainer.addView(item);
            }
        }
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
            tvClient.setText(OtpAuthManager.formatFriendlyClientName(s.clientLabel));
            tvClient.setTextSize(13.5f);
            tvClient.setTextColor(colTextPrimary);
            tvClient.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            infoCol.addView(tvClient);

            String remText;
            if (s.isUnlimited()) {
                remText = "무제한";
            } else {
                long remMin = Math.max(0L, (s.expiresAt - now) / 60_000L);
                remText = (remMin / 60L) + "시간 " + (remMin % 60L) + "분";
            }
            TextView tvMeta = new TextView(this);
            tvMeta.setText("토큰: " + s.getMaskedToken()
                    + "\n발급: " + fmt.format(new Date(s.createdAt))
                    + " · 요청 " + s.requestCount.get() + "회"
                    + "\n남은 시간: " + remText);
            tvMeta.setTextSize(11.5f);
            tvMeta.setTypeface(Typeface.MONOSPACE);
            tvMeta.setTextColor(colTextSecondary);
            infoCol.addView(tvMeta);

            LinearLayout btnCol = new LinearLayout(this);
            btnCol.setOrientation(LinearLayout.VERTICAL);
            btnCol.setGravity(Gravity.END);

            Button btnRenameOne = makeCompactPillButton("이름", Style.TONAL);
            btnRenameOne.setOnClickListener(v -> showSessionRenameDialog(
                    "세션 클라이언트 이름 변경",
                    OtpAuthManager.formatFriendlyClientName(s.clientLabel),
                    newName -> {
                        auth.updateClientLabel(s.token, newName, false);
                        lastSessionsSignature = null;
                        refreshUi();
                    }));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            btnCol.addView(btnRenameOne, rlp);

            Button btnRevokeOne = makeCompactPillButton("만료", Style.DANGER);
            btnRevokeOne.setOnClickListener(v -> {
                auth.revokeSession(s.token);
                lastSessionsSignature = null;
                refreshUi();
                Toast.makeText(this, "세션이 만료되었습니다", Toast.LENGTH_SHORT).show();
            });
            btnCol.addView(btnRevokeOne);

            item.addView(infoCol);
            item.addView(btnCol);
            sessionsListContainer.addView(item);
        }
    }

    private void showSessionRenameDialog(String title, String currentName,
                                         java.util.function.Consumer<String> onSave) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(currentName != null ? currentName : "");
        if (input.getText() != null) {
            input.setSelection(input.getText().length());
        }
        int pad = dp(16);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(pad, dp(8), pad, 0);
        box.addView(input);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("저장", (d, w) -> {
                    String val = input.getText() != null ? input.getText().toString().trim() : "";
                    if (!val.isEmpty()) {
                        onSave.accept(val);
                    }
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void showAppAccessDialog() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colSurface);
        root.setPadding(dp(16), dp(14), dp(16), dp(12));

        TextView tvHint = new TextView(this);
        tvHint.setText("차단된 앱은 다른 런처·알림·딥링크로 실행되어도 UI 읽기·터치·스크린샷이 모두 차단됩니다.");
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
                "제어 모드",
                new String[]{
                        "차단 목록 (기본 허용)",
                        "허용 목록 (기본 차단)"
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
        etSearch.setHint("앱 이름 또는 패키지명 검색…");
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

        Button btnOnlyChecked = makeCompactPillButton("선택된 앱만 보기: OFF", Style.OUTLINED);
        LinearLayout.LayoutParams ocLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ocLp.rightMargin = dp(6);
        filterRow.addView(btnOnlyChecked, ocLp);

        Button btnClearAll = makeCompactPillButton("전체 해제", Style.DANGER);
        filterRow.addView(btnClearAll);

        Button btnKrPreset = makeCompactPillButton("한국 금융·인증 앱 일괄 차단", Style.TONAL);
        LinearLayout.LayoutParams krLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        krLp.bottomMargin = dp(8);
        root.addView(btnKrPreset, krLp);
        btnKrPreset.setOnClickListener(v -> {
            if (AppAccessConfig.MODE_ALLOWLIST.equals(modeRef[0])) {
                Toast.makeText(this, "차단 목록(블랙리스트) 모드에서 사용할 수 있습니다.", Toast.LENGTH_SHORT).show();
                return;
            }
            int added = AppAccessConfig.addKoreaSensitivePreset(this);
            if (added <= 0) {
                Toast.makeText(this, "설치된 프리셋 대상 앱이 없습니다.", Toast.LENGTH_SHORT).show();
            } else {
                renderListRef[0].run();
                refreshUi();
                Toast.makeText(this, "한국 금융·인증 앱 " + added + "개 추가됨 (개별 해제 가능)", Toast.LENGTH_SHORT).show();
            }
        });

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
        tvLoading.setText("설치된 앱 목록 불러오는 중…");
        tvLoading.setTextSize(13f);
        tvLoading.setTextColor(colTextSecondary);
        tvLoading.setPadding(dp(4), dp(12), dp(4), dp(12));
        listContainer.addView(tvLoading);

        final java.util.concurrent.ExecutorService iconExec =
                java.util.concurrent.Executors.newFixedThreadPool(2);

        renderListRef[0] = () -> {
            String curMode = modeRef[0];
            boolean allowMode = AppAccessConfig.MODE_ALLOWLIST.equals(curMode);
            java.util.Set<String> selected = AppAccessConfig.getSelectedPackages(this, curMode);
            String q = etSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
            tvCount.setText((allowMode ? "허용된 앱: " : "차단된 앱: ") + selected.size() + "개 (전체 " + allApps.size() + "개)");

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
                empty.setText("표시할 앱이 없습니다.");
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

                android.widget.ImageView ivIcon = new android.widget.ImageView(this);
                ivIcon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(28), dp(28));
                iconLp.rightMargin = dp(10);
                ivIcon.setTag(pkg);
                android.graphics.drawable.Drawable cachedIcon = APP_ICON_CACHE.get(pkg);
                if (cachedIcon != null) {
                    ivIcon.setImageDrawable(cachedIcon);
                } else {
                    ivIcon.setImageResource(android.R.drawable.sym_def_app_icon);
                    if (!iconExec.isShutdown()) {
                        iconExec.execute(() -> {
                            try {
                                android.graphics.drawable.Drawable loaded = getPackageManager().getApplicationIcon(pkg);
                                if (loaded != null) {
                                    APP_ICON_CACHE.put(pkg, loaded);
                                    runOnUiThread(() -> {
                                        if (pkg.equals(ivIcon.getTag())) {
                                            ivIcon.setImageDrawable(loaded);
                                        }
                                    });
                                }
                            } catch (Throwable ignored) {
                            }
                        });
                    }
                }
                row.addView(ivIcon, iconLp);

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
                    tvCount.setText((AppAccessConfig.MODE_ALLOWLIST.equals(modeRef[0]) ? "허용된 앱: " : "차단된 앱: ")
                            + cnt + "개 (전체 " + allApps.size() + "개)");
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
            btnOnlyChecked.setText(onlySelectedRef[0] ? "선택된 앱만 보기: ON" : "선택된 앱만 보기: OFF");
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

        AlertDialog appAccessDlg = new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("앱별 A11y 제어 설정")
                .setView(root)
                .setPositiveButton("닫기", (d, w) -> refreshUi())
                .create();
        appAccessDlg.setOnDismissListener(d -> iconExec.shutdownNow());
        appAccessDlg.show();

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
        tvHint.setText("끈 기능은 MCP tools/list에서 숨겨지며 호출도 즉시 차단됩니다.");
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

        Button btnAllOn = makeCompactPillButton("전체 켜기", Style.TONAL);
        LinearLayout.LayoutParams halfLp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        halfLp1.rightMargin = dp(6);
        btnAllOn.setLayoutParams(halfLp1);
        bulkRow.addView(btnAllOn);

        Button btnAllOff = makeCompactPillButton("전체 끄기", Style.OUTLINED);
        LinearLayout.LayoutParams halfLp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        halfLp2.leftMargin = dp(6);
        btnAllOff.setLayoutParams(halfLp2);
        bulkRow.addView(btnAllOff);

        Map<String, List<McpToolConfig.ToolInfo>> byCat = McpToolConfig.getToolsByCategory(this);
        for (Map.Entry<String, List<McpToolConfig.ToolInfo>> entry : byCat.entrySet()) {
            String cat = entry.getKey();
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
            Button btnCatToggle = makeCompactPillButton("그룹 토글", Style.OUTLINED);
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
                labelCol.setPadding(0, 0, dp(10), 0);
                labelCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView tvLabel = new TextView(this);
                tvLabel.setText(t.label);
                tvLabel.setTextSize(14f);
                tvLabel.setTextColor(colTextPrimary);
                labelCol.addView(tvLabel);

                TextView tvName = new TextView(this);
                tvName.setText(t.name);
                tvName.setTextSize(11.5f);
                tvName.setTypeface(Typeface.MONOSPACE);
                tvName.setTextColor(colTextSecondary);
                labelCol.addView(tvName);

                TextView tvDesc = null;
                if (t.description != null && !t.description.isEmpty()) {
                    tvDesc = new TextView(this);
                    tvDesc.setText(t.description);
                    tvDesc.setTextSize(11.5f);
                    tvDesc.setTextColor(colTextSecondary);
                    tvDesc.setMaxLines(2);
                    tvDesc.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    dlp.topMargin = dp(2);
                    labelCol.addView(tvDesc, dlp);
                }

                Switch sw = new Switch(this);
                styleMaterialSwitch(sw);
                boolean enabled = McpToolConfig.isToolEnabled(this, t.name);
                sw.setChecked(enabled);
                tvLabel.setTextColor(enabled ? colTextPrimary : colTextSecondary);
                tvLabel.setAlpha(enabled ? 1.0f : 0.6f);
                if (tvDesc != null) tvDesc.setAlpha(enabled ? 1.0f : 0.6f);
                final TextView descRef = tvDesc;
                sw.setOnCheckedChangeListener((btn, isChecked) -> {
                    McpToolConfig.setToolEnabled(this, t.name, isChecked);
                    tvLabel.setTextColor(isChecked ? colTextPrimary : colTextSecondary);
                    tvLabel.setAlpha(isChecked ? 1.0f : 0.6f);
                    if (descRef != null) descRef.setAlpha(isChecked ? 1.0f : 0.6f);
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
                .setTitle("MCP 기능 ON/OFF 설정")
                .setView(sv)
                .setPositiveButton("닫기", (d, w) -> refreshUi())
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

    private Button makeGridButton(LinearLayout row, String label, Style style, boolean addLeftMargin) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        b.setMinHeight(dp(44));
        b.setMinimumHeight(dp(44));
        b.setStateListAnimator(null);
        applyButtonStyle(b, style);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (addLeftMargin) {
            lp.leftMargin = dp(8);
        }
        b.setLayoutParams(lp);
        row.addView(b);
        return b;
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
        for (android.graphics.drawable.Drawable d : b.getCompoundDrawables()) {
            if (d != null) {
                d.mutate().setTint(textColor);
            }
        }
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), shape, shape));
    }

    private void applyTopButtonIcon(Button b, int iconRes, Style style) {
        android.graphics.drawable.Drawable d = getDrawable(iconRes);
        if (d != null) {
            d = d.mutate();
            int sz = dp(18);
            d.setBounds(0, 0, sz, sz);
            b.setCompoundDrawables(null, d, null, null);
            b.setCompoundDrawablePadding(dp(4));
        }
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(6), dp(8), dp(6), dp(8));
        b.setMinHeight(dp(56));
        b.setMinimumHeight(dp(56));
        applyButtonStyle(b, style);
    }

    private void enableWebLinks(TextView tv) {
        tv.setAutoLinkMask(android.text.util.Linkify.WEB_URLS);
        tv.setLinksClickable(true);
        tv.setLinkTextColor(colPrimary);
        tv.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
    }

    private static void setTextIfChanged(TextView tv, String text) {
        if (tv == null) return;
        String safe = text != null ? text : "";
        if (!safe.equals(tv.getText().toString())) {
            tv.setText(safe);
        }
    }

    private boolean isSecureScreenEnabled() {
        return uiPrefs != null && uiPrefs.getBoolean(PREF_SECURE_SCREEN, false);
    }

    private void applySecureScreenFlag(boolean secure) {
        Window win = getWindow();
        if (win != null) {
            if (secure) {
                win.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            } else {
                win.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            setRecentsScreenshotEnabled(!secure);
        }
    }

    private void refreshScheduledTasksCard() {
        if (tvScheduledTasksSummary == null || scheduledTasksContainer == null) return;
        List<ScheduledTaskStore.Task> tasks = ScheduledTaskStore.list(this);
        int enabledCnt = 0;
        StringBuilder sig = new StringBuilder("n=").append(tasks.size()).append('|');
        for (ScheduledTaskStore.Task t : tasks) {
            if (t.enabled) enabledCnt++;
            sig.append(t.id).append(':').append(t.enabled ? 1 : 0).append(':')
                    .append(t.mode).append(':')
                    .append(t.nextRunMs).append(':').append(t.lastRunMs).append(':')
                    .append(t.lastStatus).append(';');
        }
        setTextIfChanged(tvScheduledTasksSummary,
                "활성 작업 " + enabledCnt + "개 / 전체 " + tasks.size() + "개 (등록·수정은 AI MCP 도구로 수행)");
        String curSig = sig.toString();
        if (curSig.equals(lastScheduledTasksSignature)) return;
        lastScheduledTasksSignature = curSig;

        scheduledTasksContainer.removeAllViews();
        if (tasks.isEmpty()) {
            TextView empty = makeBodyText(scheduledTasksContainer, 12.5f, false);
            empty.setText("등록된 예약 작업이 없습니다. AI에게 예약 자동화를 요청해 추가할 수 있습니다.");
            empty.setTextColor(colTextSecondary);
            return;
        }
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM/dd HH:mm", Locale.getDefault());
        for (ScheduledTaskStore.Task t : tasks) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(10));
            bg.setColor(colBg);
            row.setBackground(bg);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(6);
            row.setLayoutParams(rLp);

            LinearLayout topRow = new LinearLayout(this);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            String badge = "webhook".equals(t.mode)
                    ? "[Webhook]"
                    : ("automation".equals(t.mode) ? "[루틴]"
                    : ("script".equals(t.mode) ? "[스크립트]"
                    : ("[배치 · " + (t.batchSteps != null ? t.batchSteps.length() : 0) + "스텝]")));
            TextView tvTitle = new TextView(this);
            tvTitle.setText(t.name + "  " + badge);
            tvTitle.setTextSize(13f);
            tvTitle.setTextColor(colTextPrimary);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            topRow.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Switch sw = new Switch(this);
            styleMaterialSwitch(sw);
            sw.setChecked(t.enabled);
            sw.setOnCheckedChangeListener((bv, isChecked) -> {
                t.enabled = isChecked;
                t.nextRunMs = ScheduledTaskStore.computeNextRunMs(t, System.currentTimeMillis());
                ScheduledTaskStore.update(this, t);
                ScheduledTaskScheduler.schedule(this, t);
                lastScheduledTasksSignature = null;
                refreshUi();
            });
            topRow.addView(sw);
            row.addView(topRow);

            String schedDesc;
            if ("once".equals(t.scheduleType)) {
                schedDesc = "1회 " + (t.runAtMs > 0 ? sdf.format(new java.util.Date(t.runAtMs)) : "-");
            } else if ("interval_min".equals(t.scheduleType)) {
                schedDesc = "매 " + Math.max(15, t.intervalMinutes) + "분";
            } else if ("weekly".equals(t.scheduleType)) {
                schedDesc = String.format(Locale.US, "매주 %s %02d:%02d", t.daysOfWeek.toString(), t.hour, t.minute);
            } else {
                schedDesc = String.format(Locale.US, "매일 %02d:%02d", t.hour, t.minute);
            }
            String nextStr = t.nextRunMs > 0 ? (" · 다음 실행 " + sdf.format(new java.util.Date(t.nextRunMs))) : " · 비활성";
            TextView tvMeta = new TextView(this);
            tvMeta.setText(schedDesc + nextStr + "\n최근: " + t.lastStatus);
            tvMeta.setTextSize(11.5f);
            tvMeta.setTextColor(colTextSecondary);
            tvMeta.setPadding(0, dp(2), 0, dp(6));
            row.addView(tvMeta);

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            Button btnRunNow = makeMaterialButton(btnRow, "실행", Style.TONAL);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            bLp.rightMargin = dp(6);
            btnRunNow.setLayoutParams(bLp);
            btnRunNow.setOnClickListener(v -> {
                btnRunNow.setEnabled(false);
                Toast.makeText(this, "예약 작업 실행 중: " + t.name, Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    org.json.JSONObject out = ScheduledTaskExecutor.runTaskById(this, t.id, true);
                    runOnUiThread(() -> {
                        btnRunNow.setEnabled(true);
                        lastScheduledTasksSignature = null;
                        refreshUi();
                        Toast.makeText(this,
                                t.name + ": " + out.optString("status", out.optBoolean("ok", false) ? "완료" : "실패"),
                                Toast.LENGTH_SHORT).show();
                    });
                }, "sched-run-now").start();
            });

            if ("script".equals(t.mode) || "automation".equals(t.mode)) {
                Button btnScript = makeMaterialButton(btnRow, "스크립트", Style.OUTLINED);
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                sLp.rightMargin = dp(6);
                btnScript.setLayoutParams(sLp);
                btnScript.setOnClickListener(v -> showScheduledTaskScriptDialog(t));
            }

            Button btnDel = makeMaterialButton(btnRow, "삭제", Style.OUTLINED);
            btnDel.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            btnDel.setOnClickListener(v -> new AlertDialog.Builder(this,
                    isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                            : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle("예약 작업 삭제")
                    .setMessage("'" + t.name + "' 작업을 삭제할까요?")
                    .setPositiveButton("삭제", (d, w) -> {
                        ScheduledTaskScheduler.cancel(this, t.id);
                        ScheduledTaskStore.delete(this, t.id);
                        lastScheduledTasksSignature = null;
                        refreshUi();
                    })
                    .setNegativeButton("취소", null)
                    .show());
            row.addView(btnRow);
            scheduledTasksContainer.addView(row);
        }
    }

    private void refreshAutomationsCard() {
        if (tvAutomationsSummary == null || automationsContainer == null) return;
        List<AutomationStore.Routine> list = AutomationStore.list(this);
        boolean running = ScriptRunner.isRunning();
        String activeId = ScriptRunner.getActiveRunId() != null ? ScriptRunner.getActiveRunId() : "";
        if (btnAutomationsStop != null) {
            btnAutomationsStop.setVisibility(running ? View.VISIBLE : View.GONE);
        }

        String q = etAutomationSearch != null && etAutomationSearch.getText() != null
                ? etAutomationSearch.getText().toString().trim().toLowerCase(Locale.getDefault())
                : "";
        List<AutomationStore.Routine> filtered = new ArrayList<>();
        for (AutomationStore.Routine r : list) {
            if (q.isEmpty()) {
                filtered.add(r);
            } else {
                boolean match = (r.name != null && r.name.toLowerCase(Locale.getDefault()).contains(q))
                        || (r.description != null && r.description.toLowerCase(Locale.getDefault()).contains(q));
                if (!match && r.tags != null) {
                    for (String tag : r.tags) {
                        if (tag != null && tag.toLowerCase(Locale.getDefault()).contains(q)) {
                            match = true;
                            break;
                        }
                    }
                }
                if (match) filtered.add(r);
            }
        }

        StringBuilder sig = new StringBuilder("n=").append(list.size())
                .append("|q=").append(q)
                .append("|run=").append(running ? activeId : "0").append('|');
        for (AutomationStore.Routine r : filtered) {
            sig.append(r.id).append(':').append(r.updatedMs).append(':')
                    .append(r.lastRunMs).append(':').append(r.lastStatus).append(';');
        }
        setTextIfChanged(tvAutomationsSummary,
                "저장된 루틴 " + list.size() + "개" + (q.isEmpty() ? "" : (" (검색 " + filtered.size() + "개)"))
                        + " · 현재 실행 상태: " + (running ? "실행 중" : "대기 중"));
        String curSig = sig.toString();
        if (curSig.equals(lastAutomationsSignature)) return;
        lastAutomationsSignature = curSig;

        automationsContainer.removeAllViews();
        if (filtered.isEmpty()) {
            TextView empty = makeBodyText(automationsContainer, 12.5f, false);
            empty.setText(list.isEmpty()
                    ? "저장된 자동화 루틴이 없습니다. AI에게 반복 작업을 루틴으로 저장해달라고 요청해보세요."
                    : "검색어와 일치하는 루틴이 없습니다.");
            empty.setTextColor(colTextSecondary);
            return;
        }
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM/dd HH:mm", Locale.getDefault());
        for (AutomationStore.Routine r : filtered) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(10));
            bg.setColor(colBg);
            row.setBackground(bg);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(6);
            row.setLayoutParams(rLp);

            TextView tvTitle = new TextView(this);
            tvTitle.setText(r.name);
            tvTitle.setTextSize(14f);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvTitle.setTextColor(colTextPrimary);
            row.addView(tvTitle);

            if (r.description != null && !r.description.isEmpty()) {
                TextView tvDesc = new TextView(this);
                tvDesc.setText(r.description);
                tvDesc.setTextSize(12f);
                tvDesc.setTextColor(colTextSecondary);
                row.addView(tvDesc);
            }

            StringBuilder meta = new StringBuilder();
            if (!r.tags.isEmpty()) {
                meta.append("#").append(String.join(" #", r.tags)).append(" · ");
            }
            meta.append(r.lastStatus != null ? r.lastStatus : "대기 중");
            if (r.lastRunMs > 0) {
                meta.append(" · ").append(r.lastDurationMs).append("ms · ").append(sdf.format(new Date(r.lastRunMs)));
            }
            TextView tvMeta = new TextView(this);
            tvMeta.setText(meta.toString());
            tvMeta.setTextSize(11.5f);
            tvMeta.setTextColor(colTextSecondary);
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mLp.topMargin = dp(2);
            row.addView(tvMeta, mLp);

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams bRowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bRowLp.topMargin = dp(6);

            Button btnRun = makeCompactPillButton(running ? "중지" : "실행", running ? Style.DANGER : Style.FILLED);
            btnRun.setOnClickListener(v -> {
                if (ScriptRunner.isRunning()) {
                    ScriptRunner.stopCurrent("stopped_by_user");
                    Toast.makeText(this, "중지 요청됨", Toast.LENGTH_SHORT).show();
                } else {
                    Intent svc = new Intent(this, McpBridgeService.class);
                    svc.setAction(McpBridgeService.ACTION_RUN_AUTOMATION);
                    svc.putExtra(McpBridgeService.EXTRA_AUTOMATION_ID, r.id);
                    startForegroundService(svc);
                    Toast.makeText(this, "자동화 실행 시작: " + r.name, Toast.LENGTH_SHORT).show();
                }
                lastAutomationsSignature = null;
                handler.postDelayed(this::refreshUi, 400L);
            });

            Button btnLog = makeCompactPillButton("로그", Style.TONAL);
            btnLog.setOnClickListener(v -> showAutomationDetailDialog(r, 0));

            Button btnScript = makeCompactPillButton("스크립트", Style.OUTLINED);
            btnScript.setOnClickListener(v -> showAutomationDetailDialog(r, 1));

            Button btnPin = makeCompactPillButton("바로가기", Style.OUTLINED);
            btnPin.setOnClickListener(v -> pinAutomationShortcut(r));

            Button btnDel = makeCompactPillButton("삭제", Style.DANGER);
            btnDel.setOnClickListener(v -> new AlertDialog.Builder(this,
                    isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                            : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle("루틴 삭제")
                    .setMessage("'" + r.name + "' 자동화 루틴을 삭제할까요?")
                    .setPositiveButton("삭제", (d, w) -> {
                        AutomationStore.delete(this, r.id);
                        lastAutomationsSignature = null;
                        refreshUi();
                        Toast.makeText(this, "삭제되었습니다", Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton("취소", null)
                    .show());

            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            blp.rightMargin = dp(4);
            btnRow.addView(btnRun, blp);
            btnRow.addView(btnScript, blp);
            btnRow.addView(btnLog, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(btnRow, bRowLp);

            LinearLayout btnRow2 = new LinearLayout(this);
            btnRow2.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams bRow2Lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bRow2Lp.topMargin = dp(4);
            btnRow2.addView(btnPin, blp);
            btnRow2.addView(btnDel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(btnRow2, bRow2Lp);

            automationsContainer.addView(row);
        }
    }

    private void showAutomationDetailDialog(AutomationStore.Routine r, int initialTab) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(10), dp(16), dp(8));

        final int[] currentTab = new int[]{initialTab == 1 ? 1 : 0};

        // Top log pane
        StringBuilder logSb = new StringBuilder();
        logSb.append("[상태] ").append(r.lastStatus != null ? r.lastStatus : "대기 중")
                .append(" (").append(r.lastDurationMs).append("ms)\n\n");
        logSb.append("[최근 로그]\n");
        if (r.lastLogs == null || r.lastLogs.isEmpty()) {
            logSb.append("(없음)");
        } else {
            for (String line : r.lastLogs) {
                logSb.append("• ").append(line).append('\n');
            }
        }
        String logText = logSb.toString();
        View logPane = buildCodeScrollBox(logText, null);

        // Script pane with timeout + last updated metadata
        LinearLayout scriptPane = new LinearLayout(this);
        scriptPane.setOrientation(LinearLayout.VERTICAL);
        SimpleDateFormat sdfFull = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        String updatedStr = r.updatedMs > 0 ? sdfFull.format(new Date(r.updatedMs)) : "-";
        String metaStr = "타임아웃: " + r.timeoutSec + "초 · 최근 수정: " + updatedStr;
        String rawCode = r.code != null ? r.code : "";
        LinearLayout scriptHeader = buildScriptMetaHeader(metaStr);
        scriptPane.addView(scriptHeader);
        View codeBox = buildCodeScrollBox(rawCode, scriptHeader);
        scriptPane.addView(codeBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout segWrap = new LinearLayout(this);
        segWrap.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        segLp.bottomMargin = dp(8);
        Runnable[] syncTabs = new Runnable[1];
        Button tabLog = makeCompactPillButton("로그", Style.TONAL);
        Button tabScript = makeCompactPillButton("스크립트", Style.OUTLINED);
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tabLp.rightMargin = dp(6);
        segWrap.addView(tabLog, tabLp);
        segWrap.addView(tabScript, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        container.addView(segWrap, segLp);

        container.addView(logPane, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        container.addView(scriptPane, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        syncTabs[0] = () -> {
            boolean isScript = currentTab[0] == 1;
            logPane.setVisibility(isScript ? View.GONE : View.VISIBLE);
            scriptPane.setVisibility(isScript ? View.VISIBLE : View.GONE);
            applyButtonStyle(tabLog, isScript ? Style.OUTLINED : Style.FILLED);
            applyButtonStyle(tabScript, isScript ? Style.FILLED : Style.OUTLINED);
        };
        tabLog.setOnClickListener(v -> {
            currentTab[0] = 0;
            syncTabs[0].run();
        });
        tabScript.setOnClickListener(v -> {
            currentTab[0] = 1;
            syncTabs[0].run();
        });
        syncTabs[0].run();

        new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(r.name)
                .setView(container)
                .setNeutralButton("복사", (d, w) -> {
                    if (currentTab[0] == 1) {
                        copyText(r.name + " 스크립트", rawCode);
                    } else {
                        copyText(r.name + " 로그", logText);
                    }
                })
                .setPositiveButton("닫기", null)
                .show();
    }

    private void showScheduledTaskScriptDialog(ScheduledTaskStore.Task t) {
        String title = t.name != null ? t.name : "예약 작업";
        if ("automation".equals(t.mode)) {
            AutomationStore.Routine linked = AutomationStore.getById(this, t.automationId);
            if (linked == null) {
                new AlertDialog.Builder(this,
                        isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setTitle(title + " · 스크립트")
                        .setMessage("연결된 자동화 루틴이 삭제되었습니다 (ID: "
                                + (t.automationId != null && !t.automationId.isEmpty() ? t.automationId : "-") + ")")
                        .setPositiveButton("닫기", null)
                        .show();
                return;
            }
            SimpleDateFormat sdfFull = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
            String updatedStr = linked.updatedMs > 0 ? sdfFull.format(new Date(linked.updatedMs)) : "-";
            String meta = "연결 루틴: " + linked.name + "\n타임아웃: " + linked.timeoutSec + "초 · 최근 수정: " + updatedStr;
            showScriptPreviewDialog(title + " · " + linked.name, meta, linked.code != null ? linked.code : "");
            return;
        }
        String meta = "모드: 인라인 스크립트 (script)";
        showScriptPreviewDialog(title + " · 스크립트", meta, t.scriptCode != null ? t.scriptCode : "");
    }

    private void showScriptPreviewDialog(String title, String metaText, String rawCode) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(10), dp(16), dp(8));

        LinearLayout header = buildScriptMetaHeader(metaText);
        container.addView(header);
        View codeBox = buildCodeScrollBox(rawCode != null ? rawCode : "", header);
        container.addView(codeBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(title)
                .setView(container)
                .setNeutralButton("복사", (d, w) -> copyText(title, rawCode != null ? rawCode : ""))
                .setPositiveButton("닫기", null)
                .show();
    }

    private LinearLayout buildScriptMetaHeader(String metaText) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hLp.bottomMargin = dp(8);
        header.setLayoutParams(hLp);

        TextView tvMeta = new TextView(this);
        tvMeta.setText(metaText);
        tvMeta.setTextSize(11.5f);
        tvMeta.setTextColor(colTextSecondary);
        header.addView(tvMeta, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return header;
    }

    private View buildCodeScrollBox(String rawCode, LinearLayout headerWithLineNumberToggle) {
        String safeCode = rawCode != null ? rawCode : "";
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(colBg);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), colOutline);
        box.setBackground(bg);

        ScrollView vScroll = new ScrollView(this);
        vScroll.setFillViewport(true);
        HorizontalScrollView hScroll = new HorizontalScrollView(this);
        hScroll.setFillViewport(true);

        TextView tv = new TextView(this);
        tv.setText(safeCode.isEmpty() ? "(코드 없음)" : safeCode);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(colTextPrimary);
        tv.setTextIsSelectable(true);
        tv.setHorizontallyScrolling(true);
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));

        hScroll.addView(tv, new HorizontalScrollView.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        vScroll.addView(hScroll, new ScrollView.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        box.addView(vScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(320)));

        if (headerWithLineNumberToggle != null && !safeCode.isEmpty()) {
            android.widget.CheckBox cbLine = new android.widget.CheckBox(this);
            cbLine.setText("줄번호");
            cbLine.setTextSize(11.5f);
            cbLine.setTextColor(colTextSecondary);
            cbLine.setButtonTintList(ColorStateList.valueOf(colPrimary));
            cbLine.setChecked(false);
            cbLine.setOnCheckedChangeListener((b, checked) -> {
                if (!checked) {
                    tv.setText(safeCode);
                } else {
                    tv.setText(formatWithLineNumbers(safeCode));
                }
            });
            headerWithLineNumberToggle.addView(cbLine);
        }
        return box;
    }

    private static String formatWithLineNumbers(String code) {
        String[] lines = code.split("\n", -1);
        int width = Math.max(2, String.valueOf(lines.length).length());
        StringBuilder sb = new StringBuilder(code.length() + lines.length * (width + 4));
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) sb.append('\n');
            String num = String.valueOf(i + 1);
            for (int p = num.length(); p < width; p++) sb.append(' ');
            sb.append(num).append(" | ").append(lines[i]);
        }
        return sb.toString();
    }

    private void pinAutomationShortcut(AutomationStore.Routine r) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, "Android 8.0 이상에서 홈 바로가기를 지원합니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            Toast.makeText(this, "현재 런처가 홈 화면 바로가기 고정을 지원하지 않습니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent launch = new Intent(this, AutomationShortcutActivity.class);
        launch.setAction(Intent.ACTION_VIEW);
        launch.putExtra(McpBridgeService.EXTRA_AUTOMATION_ID, r.id);
        android.content.pm.ShortcutInfo info = new android.content.pm.ShortcutInfo.Builder(this, "a11ymcp_auto_" + r.id)
                .setShortLabel(r.name)
                .setLongLabel(r.name)
                .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher))
                .setIntent(launch)
                .build();
        sm.requestPinShortcut(info, null);
        Toast.makeText(this, "홈 화면에 '" + r.name + "' 바로가기 추가를 요청했습니다.", Toast.LENGTH_SHORT).show();
    }

    private void copyText(String label, String value) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, value));
            Toast.makeText(this, "클립보드에 복사됨: " + label, Toast.LENGTH_SHORT).show();
        }
    }

    private static String buildOAuthConnectionPrompt(String baseUrl, String otp) {
        return "https://github.com/djjproject/a11ymcp/blob/master/README.md\n"
                + "이거 읽어보고 내 폰이랑 OAuth 2.0으로 페어링하자\n\n"
                + "• MCP Endpoint: " + baseUrl + "/mcp\n"
                + "• 페어링 OTP (8자리 숫자, 5분 유효): " + otp;
    }

    private String buildMcpConnectionPrompt(String baseUrl, String otp) {
        return "https://github.com/djjproject/a11ymcp/blob/master/README.md\n"
                + "이거 읽어보고 내 폰이랑 페어링하자\n\n"
                + "- 서버 Base URL: " + baseUrl + "\n"
                + "- 페어링 OTP (8자리 숫자): " + otp;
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
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));
        bar.setMinimumHeight(dp(46));
        GradientDrawable barBg = new GradientDrawable();
        barBg.setCornerRadius(dp(24));
        barBg.setColor(colSurfaceAlt);
        barBg.setStroke(dp(1), colOutline);
        bar.setBackground(barBg);

        for (int i = 0; i < labels.length; i++) {
            final String tag = tags[i];
            TextView seg = new TextView(this);
            seg.setTag(tag);
            seg.setText(labels[i]);
            seg.setGravity(Gravity.CENTER);
            seg.setTextSize(13f);
            seg.setTextColor(colTextPrimary);
            seg.setMinHeight(dp(38));
            seg.setPadding(dp(8), dp(8), dp(8), dp(8));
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

    private void setSegmentEnabled(LinearLayout bar, boolean enabled) {
        if (bar == null) return;
        bar.setEnabled(enabled);
        if (bar.getParent() instanceof View) {
            ((View) bar.getParent()).setAlpha(enabled ? 1.0f : 0.42f);
        } else {
            bar.setAlpha(enabled ? 1.0f : 0.42f);
        }
        for (int i = 0; i < bar.getChildCount(); i++) {
            View child = bar.getChildAt(i);
            child.setEnabled(enabled);
            child.setClickable(enabled);
        }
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
                selBg.setCornerRadius(dp(20));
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

    private void scrollLogsToBottom() {
        if (svLogs == null) return;
        Runnable action = () -> {
            if (svLogs != null && svLogs.getChildCount() > 0) {
                int targetY = Math.max(0,
                        svLogs.getChildAt(0).getBottom() + svLogs.getPaddingBottom() + dp(16) - svLogs.getHeight());
                svLogs.scrollTo(0, targetY);
            }
        };
        svLogs.post(action);
        svLogs.postDelayed(action, 80L);
    }

    private void exportLogsAsync() {
        new Thread(() -> {
            java.io.File cacheFile = ApkFileProvider.getExportedLogsFile(this);
            long bytes = McpHttpServer.exportMergedLogsToFile(this, cacheFile);
            if (bytes <= 0L) {
                runOnUiThread(() -> Toast.makeText(this, "추출할 로그가 없습니다", Toast.LENGTH_SHORT).show());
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
                        ? "Download/" + fileName + " 저장됨"
                        : "로그 파일 준비 완료";
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                try {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("text/plain");
                    share.putExtra(Intent.EXTRA_STREAM, ApkFileProvider.getLogExportUri(this));
                    share.putExtra(Intent.EXTRA_SUBJECT, fileName);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(share, "로그 파일 공유"));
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
