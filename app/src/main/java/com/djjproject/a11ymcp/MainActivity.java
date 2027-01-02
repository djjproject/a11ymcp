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
    public static final String EXTRA_RETURN_TAB = "a11ymcp_return_tab";
    private static final String UI_PREFS = "a11y_mcp_ui";
    private static final String PREF_SECURE_SCREEN = "secure_screen_enabled";
    private static volatile java.lang.ref.WeakReference<MainActivity> activeMainRef = null;
    private static volatile boolean routineSecureBypass = false;

    public static void setRoutineSecureScreenBypass(boolean bypass) {
        routineSecureBypass = bypass;
        java.lang.ref.WeakReference<MainActivity> ref = activeMainRef;
        MainActivity act = ref != null ? ref.get() : null;
        if (act != null && !act.isFinishing() && !act.isDestroyed()) {
            act.runOnUiThread(() -> {
                if (!act.isFinishing() && !act.isDestroyed()) {
                    act.applySecureScreenFlag(act.isSecureScreenEnabled());
                }
            });
        }
    }
    private static final String PREF_MASK_TAILSCALE_URL = "mask_tailscale_url";
    private static final String PREF_MASK_SIMPLIFY_LOGS = "mask_simplify_logs";
    private static final java.util.regex.Pattern PAT_TS_URL =
            java.util.regex.Pattern.compile("(https?://)[a-zA-Z0-9._-]+\\.ts\\.net");
    private static final java.util.regex.Pattern PAT_TS_HOST =
            java.util.regex.Pattern.compile("\\b[a-zA-Z0-9-]+(?:\\.[a-zA-Z0-9-]+)+\\.ts\\.net\\b");
    private static final java.util.regex.Pattern PAT_TS_LOGIN =
            java.util.regex.Pattern.compile("https?://login\\.tailscale\\.com/[a-zA-Z0-9/_-]+");
    private static final java.util.regex.Pattern PAT_TSKEY =
            java.util.regex.Pattern.compile("tskey-[a-zA-Z0-9_-]+");
    private static final java.util.regex.Pattern PAT_BEARER =
            java.util.regex.Pattern.compile("(?i)(bearer\\s+)[a-zA-Z0-9._~+/=-]{8,}");
    private static final java.util.regex.Pattern PAT_SECRET_KV =
            java.util.regex.Pattern.compile("(?i)((?:token|secret|key|code|otp|auth|password|pin)\\s*[=:]\\s*)[^\\s,&\"'}\\]]+");
    private static final java.util.regex.Pattern PAT_EMAIL =
            java.util.regex.Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");
    private static final java.util.regex.Pattern PAT_IPV4 =
            java.util.regex.Pattern.compile("\\b(?!127\\.0\\.0\\.1\\b)(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?\\b");
    private static final java.util.regex.Pattern PAT_LONG_HEX =
            java.util.regex.Pattern.compile("\\b[0-9a-fA-F]{24,}\\b");
    private static final java.util.regex.Pattern PAT_QUOTED_SENSITIVE =
            java.util.regex.Pattern.compile("(?i)((?:text|value|url|input|query|body|clipboard|content|msg|message)\\s*[=:]\\s*\")([^\"]{4,})(\")");
    private static final android.util.LruCache<String, android.graphics.drawable.Drawable> APP_ICON_CACHE =
            new android.util.LruCache<>(120);
    private static final int[] NAV_TITLE_RES = new int[] {
            R.string.nav_control, R.string.nav_connect, R.string.nav_automation, R.string.nav_logs, R.string.nav_settings
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLanguage.wrap(newBase));
    }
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

    private android.view.ViewGroup mainShell;
    private LinearLayout topChromeOverlay;
    private int topHeaderHeight = 0;
    private int topSubTabHeight = 0;
    private final java.util.List<Boolean> tabScrollIsComposite = new java.util.ArrayList<>();
    private LinearLayout floatingBottomNav;
    private final List<LinearLayout> navItems = new ArrayList<>();
    private final List<android.widget.ImageView> navIcons = new ArrayList<>();
    private final List<TextView> navLabels = new ArrayList<>();
    private final List<LinearLayout> tabScrollRoots = new ArrayList<>();
    private final List<Integer> tabScrollTopPads = new ArrayList<>();
    private static final int[] PAGE_TO_NAV_TAB = new int[] { 0, 0, 0, 0, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 4, 4, 4, 4 };
    private static final int[] PAGE_TO_SUB_TAB = new int[] { 0, 1, 2, 3, 0, 1, 2, 0, 1, 2, 3, 4, 5, 6, 7, 8, 0, 0, 1, 2, 3 };
    private static final String[] PAGE_KEYS = new String[] {
            "control", "display", "tools", "safety",
            "auth", "tailscale", "sessions",
            "favorites", "routine_store", "routines", "schedules", "triggers", "vars", "backup", "ai_traces", "routine_settings",
            "logs",
            "permissions", "local_llm", "version", "licenses"
    };
    private Runnable routineStoreTabLoader;
    private boolean routineStoreTabLoaded = false;
    private LinearLayout aiTracesListContainer;
    private TextView tvAiTracesSummary;
    private int activeControlSubTab = 0;
    private int lastHeaderShizukuState = -1;
    private static final int REQ_CREATE_BACKUP_ZIP = 9101;
    private static final int REQ_CREATE_SINGLE_EXPORT = 9102;
    private static final int REQ_OPEN_IMPORT_FILE = 9103;
    private static final int REQ_PICK_LLM_GGUF = 9104;
    private static final int REQ_CREATE_LLM_DATASET = 9105;
    private TextView tvLocalLlmDatasetSummary;
    private TextView tvLocalLlmStatus;
    private View vLocalLlmStatusDot;
    private TextView tvLocalLlmStateBadge;
    private TextView tvLocalLlmStateSub;
    private TextView tvLocalLlmModelName;
    private TextView tvLocalLlmHexagonState;
    private TextView tvLocalLlmHexagonSub;
    private TextView tvLocalLlmOpenClState;
    private TextView tvLocalLlmOpenClSub;
    private TextView tvLocalLlmVulkanState;
    private TextView tvLocalLlmVulkanSub;
    private TextView tvLocalLlmStatAppRam;
    private TextView tvLocalLlmStatModelRam;
    private TextView tvLocalLlmStatFreeRam;
    private TextView tvLocalLlmNotice;
    private TextView tvLocalLlmDownloadStatus;
    private android.widget.ProgressBar pbLocalLlmDownload;
    private Button btnLocalLlmCancelDownload;
    private LinearLayout localLlmPresetContainer;
    private LinearLayout localLlmCustomListContainer;
    private TextView tvLocalLlmTestOutput;
    private VoiceCommandManager.VoiceListener localLlmVoiceListener;
    private VoiceCommandManager.VoiceListener localLlmVisionVoiceListener;
    private LinearLayout segLocalLlmSubTab;
    private LinearLayout localLlmSecAgent;
    private LinearLayout localLlmSecVision;
    private LinearLayout localLlmSecModels;
    private TextView tvVisionStatusBanner;
    private TextView tvAgentModeBadge;
    private LinearLayout visionQuickActionsBox;
    private String localLlmSubTabSelection = "agent";
    private TextView tvInlineDlStatus;
    private android.widget.ProgressBar pbInlineDl;
    private String inlineDlFile = "";
    private String inlineDlText = "";
    private int inlineDlPercent = 0;
    private ScrollView svAutomations;
    private final java.util.Map<String, View> routineRowViews = new java.util.HashMap<>();
    private String highlightedRoutineId = null;
    private TextView tvBackupSummary;
    private boolean backupIncludeVars = true;
    private String restoreModeTag = "merge";
    private boolean pendingImportAllowReplace = false;
    private String pendingSingleExportJson = null;
    private String pendingSingleExportFileName = null;
    private static final String PREF_LAST_PAGE = "ui_last_page";
    private static final String PREF_LAST_PAGE_KEY = "ui_last_page_key";
    private static final String PREF_LAST_SUB_0 = "ui_last_sub_0";
    private static final String PREF_LAST_SUB_1 = "ui_last_sub_1";
    private static final String PREF_LAST_SUB_2 = "ui_last_sub_2";
    private static final String PREF_LAST_SUB_4 = "ui_last_sub_4";
    private static final int TAG_DRAG_ITEM_ID = 0x7f0b4a11;
    private int currentPage = 0;
    private int pendingBackReturnPage = -1;
    private CardDragReorderController favDragController;
    private CardDragReorderController routineDragController;
    private CardDragReorderController schedDragController;
    private CardDragReorderController trigDragController;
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
    private android.widget.ImageView btnHeaderShizuku;
    private TextView tvTopStatus;
    private LinearLayout topStatusContainer;
    private String lastTopStatusSignature = "";
    private TextView tvTsnet;
    private TextView tvTsStatusBadge;
    private TextView tvTsUrlChip;
    private TextView tvTsErrorBanner;
    private TextView tvOAuthStatusBadge;
    private TextView tvOAuthCountBadge;
    private TextView tvOAuthUrlChip;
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
    private int logFilterMode = 0; // 0=all, 1=server, 2=sched, 3=trigger
    private final java.util.List<TextView> logFilterChips = new java.util.ArrayList<>();
    private TextView tvVersionInfo;
    private TextView tvReleaseNotes;
    private View versionNotesDivider;
    private String lastRenderedReleaseNotes = null;
    private TextView tvUpdateProgress;
    private Button btnCheckUpdate;
    private Button btnDoUpdate;
    private Style lastUpdateBtnStyle = null;
    private Button btnVdPip;
    private TextView tvExtraVdStatus;
    private android.widget.HorizontalScrollView extraVdPreviewScroll;
    private LinearLayout extraVdPreviewContainer;
    private final java.util.Map<Integer, android.view.Surface> extraVdLiveSurfaces = new java.util.HashMap<>();
    private String lastExtraVdLayoutSig = "";
    private Button btnCloseExtraVds;
    private LinearLayout segMaxExtraVds;
    private LinearLayout segExtraVdIdleTimeout;
    private final java.util.concurrent.atomic.AtomicBoolean extraVdRefreshing = new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile long lastExtraVdRefreshMs = 0L;
    private LinearLayout segVdVisibility;
    private LinearLayout segLaunchMode;
    private LinearLayout segPhoneUseFastMode;
    private TextView tvPhoneUseFastHint;
    private LinearLayout segFocusIsolate;
    private LinearLayout segScreenOffVd;
    private LinearLayout segVdBackend;
    private TextView tvVdBackendHint;
    private LinearLayout segDriftRecovery;
    private LinearLayout segAutoMute;
    private LinearLayout segScreenLease;
    private LinearLayout segEdgeGlow;
    private LinearLayout segBlackOverlay;
    private LinearLayout segCompletionCue;
    private Button btnPauseToggle;
    private LinearLayout segVolumeKillswitch;
    private LinearLayout segRiskGuard;
    private LinearLayout segSensitiveConfirm;
    private Button btnBatteryOpt;
    private LinearLayout segSecureScreen;
    private LinearLayout segRoutineSecurityGuards;
    private TextView tvRoutineSecurityGuardsHint;
    private TextView tvVaultCount;
    private LinearLayout segDisconnectAlert;
    private TextView tvWebhookStatus;
    private TextView tvAutomationsSummary;
    private EditText etAutomationSearch;
    private EditText etFavoriteSearch;
    private EditText etScheduledSearch;
    private EditText etTriggerSearch;
    private LinearLayout segGatewayMode;
    private LinearLayout favoritesContainer;
    private TextView tvFavoritesSummary;
    private String lastFavoritesSignature = null;
    private Button btnFilterAllRoutines;
    private Button btnFilterRunningRoutines;
    private boolean filterRunningRoutinesOnly = false;
    private Button btnAutomationsStop;
    private LinearLayout automationsContainer;
    private String lastAutomationsSignature = null;
    private final java.util.Set<String> expandedRoutineDescs = new java.util.HashSet<>();
    private TextView tvScheduledTasksSummary;
    private LinearLayout scheduledTasksContainer;
    private String lastScheduledTasksSignature = null;
    private final java.util.Set<String> expandedScheduledTaskIds = new java.util.HashSet<>();
    private TextView tvNotificationTriggersSummary;
    private LinearLayout notificationTriggersContainer;
    private String lastNotificationTriggersSignature = null;
    private final java.util.Set<String> expandedTriggerIds = new java.util.HashSet<>();
    private TextView tvScriptVarsSummary;
    private EditText etScriptVarSearch;
    private LinearLayout scriptVarsContainer;
    private String lastScriptVarsSignature = null;
    private final java.util.Set<String> expandedScriptVarKeys = new java.util.HashSet<>();
    private final java.util.Set<String> expandedTraceIds = new java.util.HashSet<>();
    private TextView tvWadbStatus;
    private Button btnToolSettings;
    private Button btnAppAccessSettings;
    private Button btnServerToggle;
    private Button btnMcpPort;
    private Style lastServerBtnStyle = null;
    private LinearLayout segAuthAccept;
    private Switch swAuthAccept;
    private boolean updatingAuthSwitch = false;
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
        private boolean smoothScrolling;
        private int currentPage = 0;
        private int pageWidth = 0;
        private OnPageChangedListener listener;
        private final Runnable snapVerifyRunnable = new Runnable() {
            @Override
            public void run() {
                smoothScrolling = false;
                if (horizontalDrag) return;
                snapImmediately();
            }
        };

        void snapImmediately() {
            smoothScrolling = false;
            int w = pageWidth > 0 ? pageWidth : getWidth();
            if (w > 0) {
                int expectedX = currentPage * w;
                if (getScrollX() != expectedX) {
                    scrollTo(expectedX, 0);
                }
            }
        }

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
                    smoothScrolling = true;
                    smoothScrollTo(targetX, 0);
                    postDelayed(snapVerifyRunnable, 350L);
                } else {
                    smoothScrolling = false;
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
            if (!horizontalDrag && !smoothScrolling && pageWidth > 0) {
                int expectedX = currentPage * pageWidth;
                if (getScrollX() != expectedX) {
                    scrollTo(expectedX, 0);
                }
            }
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    smoothScrolling = false;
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
        activeMainRef = new java.lang.ref.WeakReference<>(this);
        applySecureScreenFlag(isSecureScreenEnabled());
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 202);
            }
        }

        // Translucent Floating Top Chrome (Header + Divider + Optional Sub-Tab Bar)
        topChromeOverlay = new LinearLayout(this);
        topChromeOverlay.setOrientation(LinearLayout.VERTICAL);
        int[] topFadeColors = isDark
                ? new int[]{0xFF111318, 0xF2111318, 0xCC111318, 0x55111318, 0x00111318}
                : new int[]{0xFFF5F7FA, 0xF2F5F7FA, 0xCCF5F7FA, 0x55F5F7FA, 0x00F5F7FA};
        GradientDrawable topGlassBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, topFadeColors);
        topChromeOverlay.setBackground(topGlassBg);
        topChromeOverlay.setPadding(0, 0, 0, dp(16));
        topChromeOverlay.setElevation(0f);

        // Compact Material 3 Header
        final LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(16), dp(14), dp(16), dp(8));
        topChromeOverlay.addView(header, new LinearLayout.LayoutParams(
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
                verLabel = getString(R.string.header_ver_build_fmt, pi.versionName, vCode);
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
        btnHeaderUpdate.setContentDescription(getString(R.string.header_update_desc));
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
            pager.goToPage(19, true);
            updatePageSelection(19);
        });
        headerTopRow.addView(btnHeaderUpdate);

        if (!McpToolConfig.isLiteFlavor(this)) {
            btnHeaderShizuku = new android.widget.ImageView(this);
            btnHeaderShizuku.setContentDescription(getString(R.string.header_shizuku_desc));
            btnHeaderShizuku.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            GradientDrawable shBg = new GradientDrawable();
            shBg.setCornerRadius(dp(12));
            shBg.setColor(colSurface);
            shBg.setStroke(dp(1), isDark ? 0xFF2B303A : 0xFFE3E7EE);
            btnHeaderShizuku.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), shBg, shBg));
            btnHeaderShizuku.setImageResource(R.drawable.ic_shizuku);
            btnHeaderShizuku.setColorFilter(colTextSecondary);
            LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(dp(38), dp(38));
            shLp.leftMargin = dp(8);
            btnHeaderShizuku.setLayoutParams(shLp);
            btnHeaderShizuku.setOnClickListener(v -> toggleShizukuFromHeader());
            headerTopRow.addView(btnHeaderShizuku);
        }

        android.widget.ImageView btnGithub = new android.widget.ImageView(this);
        btnGithub.setContentDescription(getString(R.string.header_github_desc));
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
                Toast.makeText(this, getString(R.string.toast_browser_error), Toast.LENGTH_SHORT).show();
            }
        });
        headerTopRow.addView(btnGithub);

        // No divider line between top header and sub-tab bar for seamless float

        // Top Sub-Tab Bar (Icon Chips, shown only for composite tab groups)
        topSubTabBar = buildTopSubTabBar();
        LinearLayout.LayoutParams topBarLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        topBarLp.topMargin = dp(8);
        topBarLp.bottomMargin = dp(4);
        topSubTabBar.setVisibility(View.GONE);
        topChromeOverlay.addView(topSubTabBar, topBarLp);

        // Swipeable 11-Page Pager (full-bleed behind translucent top chrome and floating bottom pill)
        pager = new SwipePagerView(this);
        pager.setOnPageChangedListener(this::updatePageSelection);

        pager.addPage(buildTabStatusAndControl());       // 0: 제어/상태 · 제어
        pager.addPage(buildTabDisplayAndOverlay());      // 1: 제어/상태 · 디스플레이
        pager.addPage(buildTabTools());                  // 2: 제어/상태 · 도구
        pager.addPage(buildTabSafety());                 // 3: 제어/상태 · 안전
        pager.addPage(buildTabAuth());                   // 4: 연결 · 인증
        pager.addPage(buildTabTailscale());              // 5: 연결 · Tailscale
        pager.addPage(buildTabAuthenticatedList());      // 6: 연결 · 세션목록
        pager.addPage(buildTabFavoriteRoutines());       // 7: 자동화 · 즐겨찾기
        pager.addPage(buildTabRoutineStore());           // 8: 자동화 · 스토어
        pager.addPage(buildTabAutomations());            // 9: 자동화 · 루틴
        pager.addPage(buildTabScheduledTasks());         // 10: 자동화 · 예약작업
        pager.addPage(buildTabNotificationTriggers());   // 11: 자동화 · 트리거
        pager.addPage(buildTabScriptVars());             // 12: 자동화 · 변수
        pager.addPage(buildTabAutomationBackup());       // 13: 자동화 · 백업·복구
        pager.addPage(buildTabAiTraces());               // 14: 자동화 · AI 기록
        pager.addPage(buildTabRoutineSettings());        // 15: 자동화 · 루틴 설정
        pager.addPage(buildTabLogs());                   // 16: 로그
        pager.addPage(buildTabPermissions());            // 17: 설정 · 일반·권한
        pager.addPage(buildTabLocalLlm());               // 18: 설정 · 로컬 LLM
        pager.addPage(buildTabVersion());                // 19: 설정 · 버전
        pager.addPage(buildTabLicenses());               // 20: 설정 · 오픈소스 라이선스

        // Root FrameLayout: full-bleed pager underneath translucent top chrome + floating bottom pill
        android.widget.FrameLayout rootContainer = new android.widget.FrameLayout(this);
        rootContainer.setBackgroundColor(colBg);
        mainShell = rootContainer;
        rootContainer.addView(pager, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        android.widget.FrameLayout.LayoutParams topChromeLp = new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
        topChromeLp.gravity = Gravity.TOP;
        rootContainer.addView(topChromeOverlay, topChromeLp);

        topChromeOverlay.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) -> {
            int hdrH = header.getHeight() + dp(1);
            int subH = (topSubTabBar != null && topSubTabBar.getVisibility() == View.VISIBLE && topSubTabBar.getHeight() > 0)
                    ? (topSubTabBar.getHeight() + dp(14))
                    : topSubTabHeight;
            if (hdrH != topHeaderHeight || subH != topSubTabHeight) {
                topHeaderHeight = hdrH;
                topSubTabHeight = subH;
                applyBottomInsetPadding();
            }
        });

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

        int initialPage = 0;
        if (uiPrefs != null) {
            activeControlSubTab = Math.max(0, Math.min(3, uiPrefs.getInt(PREF_LAST_SUB_0, 0)));
            activeConnectSubTab = Math.max(0, Math.min(2, uiPrefs.getInt(PREF_LAST_SUB_1, 0)));
            activeAutomationSubTab = Math.max(0, Math.min(8, uiPrefs.getInt(PREF_LAST_SUB_2, 0)));
            activeSettingsSubTab = Math.max(0, Math.min(3, uiPrefs.getInt(PREF_LAST_SUB_4, 0)));
            String savedKey = uiPrefs.getString(PREF_LAST_PAGE_KEY, null);
            int keyIdx = -1;
            if (savedKey != null) {
                for (int i = 0; i < PAGE_KEYS.length; i++) {
                    if (PAGE_KEYS[i].equals(savedKey)) {
                        keyIdx = i;
                        break;
                    }
                }
            }
            initialPage = (keyIdx >= 0)
                    ? keyIdx
                    : Math.max(0, Math.min(PAGE_TO_NAV_TAB.length - 1, uiPrefs.getInt(PREF_LAST_PAGE, 0)));
        }
        if (pager != null) {
            pager.goToPage(initialPage, false);
        }
        updatePageSelection(initialPage);
        applyReturnTabExtra(getIntent());
        setContentView(rootContainer);
        handleOpenStoreRoutineIntent(getIntent());
        handleIncomingViewIntent(getIntent());
        handleProvisionIntent(getIntent());

        // Run native tsnet load + auto-start off the UI thread so main UI is immediately interactive
        TsnetBridge.preloadAsync(() -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            AppUpdateHelper.checkLatestAsync(this, false, this::refreshUi);
            if (!provisionInFlight) {
                autoStartServerAndFunnel();
            }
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
        int topPad = isCompositeSubPage ? dp(4) : dp(12);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), topPad, dp(16), dp(76) + navBarBottomInset);
        tabScrollRoots.add(root);
        tabScrollTopPads.add(topPad);
        tabScrollIsComposite.add(isCompositeSubPage);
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
                    if (nextNav >= 0 && nextNav < NAV_TITLE_RES.length) {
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
        for (int i = 0; i < NAV_TITLE_RES.length; i++) {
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
            tv.setText(getString(NAV_TITLE_RES[i]));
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

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyReturnTabExtra(intent);
        handleOpenStoreRoutineIntent(intent);
        handleIncomingViewIntent(intent);
        handleProvisionIntent(intent);
    }

    private void handleOpenStoreRoutineIntent(Intent intent) {
        if (intent == null || pager == null) return;
        String rid = intent.getStringExtra(RoutineStoreOAuthActivity.EXTRA_OPEN_STORE_ROUTINE_ID);
        if (rid == null || rid.trim().isEmpty()) return;
        intent.removeExtra(RoutineStoreOAuthActivity.EXTRA_OPEN_STORE_ROUTINE_ID);
        pager.goToPage(8, false);
        updatePageSelection(8);
        RoutineStoreUiHelper.openRoutineById(this, isDark, rid.trim(), () -> {
            lastAutomationsSignature = null;
            refreshAutomationsCard();
        });
    }

    private void applyReturnTabExtra(Intent intent) {
        if (intent == null || pager == null) return;
        String tab = intent.getStringExtra(EXTRA_RETURN_TAB);
        if (tab == null) return;
        intent.removeExtra(EXTRA_RETURN_TAB);
        String t = tab.trim().toLowerCase(Locale.US);
        if (t.isEmpty() || "current".equals(t)) return;
        int page = -1;
        switch (t) {
            case "home":
            case "control":
            case "status":
                page = 0;
                break;
            case "display":
                page = 1;
                break;
            case "safety":
                page = 2;
                break;
            case "connect":
            case "auth":
                page = 3;
                break;
            case "tailscale":
                page = 4;
                break;
            case "sessions":
                page = 5;
                break;
            case "favorites":
                page = 6;
                break;
            case "store":
            case "routine_store":
                page = 7;
                break;
            case "automation":
            case "routines":
                page = 8;
                break;
            case "schedules":
                page = 9;
                break;
            case "triggers":
                page = 10;
                break;
            case "vars":
            case "variables":
                page = 11;
                break;
            case "backup":
                page = 12;
                break;
            case "traces":
            case "ai_traces":
                page = 13;
                break;
            case "routine_settings":
                page = 14;
                break;
            case "logs":
                page = 15;
                break;
            case "settings":
            case "permissions":
                page = 16;
                break;
            case "local_llm":
                page = 17;
                break;
            case "version":
                page = 18;
                break;
            case "licenses":
                page = 19;
                break;
        }
        if (page >= 0) {
            pager.goToPage(page, false);
            updatePageSelection(page);
        }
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

        registerSubTabGroup(barWrap, 0, 0,
                new String[]{getString(R.string.sub_control), getString(R.string.sub_display), getString(R.string.sub_tools), getString(R.string.sub_safety)},
                new int[]{R.drawable.ic_nav_control, R.drawable.ic_sub_display, R.drawable.ic_sub_tools, R.drawable.ic_sub_safety});
        registerSubTabGroup(barWrap, 1, 4,
                new String[]{getString(R.string.sub_auth), getString(R.string.sub_tailscale), getString(R.string.sub_sessions)},
                new int[]{R.drawable.ic_sub_auth, R.drawable.ic_sub_tailscale, R.drawable.ic_sub_sessions});
        registerSubTabGroup(barWrap, 2, 7,
                new String[]{getString(R.string.sub_favorites), getString(R.string.sub_routine_store), getString(R.string.sub_routine), getString(R.string.sub_schedule), getString(R.string.sub_trigger), getString(R.string.sub_vars), getString(R.string.sub_backup), getString(R.string.sub_ai_traces), getString(R.string.sub_routine_settings)},
                new int[]{R.drawable.ic_star_filled, R.drawable.ic_sub_backup, R.drawable.ic_sub_routine, R.drawable.ic_sub_schedule, R.drawable.ic_sub_trigger, R.drawable.ic_sub_vars, R.drawable.ic_sub_backup, R.drawable.ic_nav_logs, R.drawable.ic_nav_settings});
        registerSubTabGroup(barWrap, 4, 17,
                new String[]{getString(R.string.sub_policy), getString(R.string.sub_local_llm), getString(R.string.sub_version), getString(R.string.sub_licenses)},
                new int[]{R.drawable.ic_sub_policy, R.drawable.ic_sub_routine, R.drawable.ic_sub_version, R.drawable.ic_sub_licenses});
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
            if (navTabIdx == 0) activeSub = activeControlSubTab;
            else if (navTabIdx == 1) activeSub = activeConnectSubTab;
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
                if (act) {
                    hsv.post(() -> {
                        int targetX = chip.getLeft() - Math.max(0, (hsv.getWidth() - chip.getWidth()) / 2);
                        hsv.smoothScrollTo(Math.max(0, targetX), 0);
                    });
                }
            }
        });
    }

    private int getTargetPageForNavTab(int navIdx) {
        if (navIdx == 0) return Math.max(0, Math.min(3, activeControlSubTab));
        if (navIdx == 1) return 4 + Math.max(0, Math.min(2, activeConnectSubTab));
        if (navIdx == 2) return 7 + Math.max(0, Math.min(8, activeAutomationSubTab));
        if (navIdx == 3) return 16;
        if (navIdx == 4) return 17 + Math.max(0, Math.min(3, activeSettingsSubTab));
        return 0;
    }

    private void updatePageSelection(int pageIdx) {
        int clamped = Math.max(0, Math.min(PAGE_TO_NAV_TAB.length - 1, pageIdx));
        currentPage = clamped;
        int navTab = PAGE_TO_NAV_TAB[clamped];
        int subTab = PAGE_TO_SUB_TAB[clamped];
        if (navTab == 0) activeControlSubTab = subTab;
        else if (navTab == 1) activeConnectSubTab = subTab;
        else if (navTab == 2) activeAutomationSubTab = subTab;
        else if (navTab == 4) activeSettingsSubTab = subTab;
        if (clamped != 0 && !extraVdLiveSurfaces.isEmpty()) {
            detachAllExtraVdLiveSurfaces();
            lastExtraVdLayoutSig = "";
        } else if (clamped == 0) {
            lastExtraVdRefreshMs = 0L;
        }
        if (pendingBackReturnPage >= 0 && clamped != 9) {
            pendingBackReturnPage = -1;
        }
        if (uiPrefs != null) {
            uiPrefs.edit()
                    .putInt(PREF_LAST_PAGE, clamped)
                    .putString(PREF_LAST_PAGE_KEY, PAGE_KEYS[clamped])
                    .putInt(PREF_LAST_SUB_0, activeControlSubTab)
                    .putInt(PREF_LAST_SUB_1, activeConnectSubTab)
                    .putInt(PREF_LAST_SUB_2, activeAutomationSubTab)
                    .putInt(PREF_LAST_SUB_4, activeSettingsSubTab)
                    .apply();
        }

        updateTabHighlight(navTab);

        if (topSubTabBar != null) {
            boolean showTop = (navTab == 0 || navTab == 1 || navTab == 2 || navTab == 4);
            topSubTabBar.setVisibility(showTop ? View.VISIBLE : View.GONE);
            for (java.util.Map.Entry<Integer, HorizontalScrollView> e : topSubTabBars.entrySet()) {
                e.getValue().setVisibility(showTop && e.getKey() == navTab ? View.VISIBLE : View.GONE);
            }
            if (showTop) {
                Runnable hl = topSubTabHighlighters.get(navTab);
                if (hl != null) hl.run();
            }
        }
        if (clamped == 8 && !routineStoreTabLoaded && routineStoreTabLoader != null) {
            routineStoreTabLoaded = true;
            routineStoreTabLoader.run();
        }
        if (clamped == 12) {
            refreshScriptVarsCard();
        }
        if (clamped == 14) {
            refreshAiTracesUi();
        }
        if (clamped == 16 && svLogs != null) {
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
        int padBottom = dp(76) + navBarBottomInset;
        int hdrPad = topHeaderHeight > 0 ? topHeaderHeight : dp(70);
        int subPad = topSubTabHeight > 0 ? topSubTabHeight : dp(56);
        for (int i = 0; i < tabScrollRoots.size(); i++) {
            LinearLayout root = tabScrollRoots.get(i);
            if (root != null) {
                int baseTop = i < tabScrollTopPads.size() ? tabScrollTopPads.get(i) : dp(12);
                boolean isComp = i < tabScrollIsComposite.size() && Boolean.TRUE.equals(tabScrollIsComposite.get(i));
                int topPad = hdrPad + (isComp ? subPad : 0) + baseTop;
                root.setPadding(dp(16), topPad, dp(16), padBottom);
            }
        }
        if (logsPageRoot != null) {
            logsPageRoot.setPadding(dp(16), hdrPad + dp(12), dp(16), dp(82) + navBarBottomInset);
        }
        if (floatingBottomNav != null && floatingBottomNav.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams) {
            android.widget.FrameLayout.LayoutParams lp =
                    (android.widget.FrameLayout.LayoutParams) floatingBottomNav.getLayoutParams();
            lp.bottomMargin = dp(12) + navBarBottomInset;
            floatingBottomNav.setLayoutParams(lp);
        }
    }

    private void renderTopStatusDashboard(
            boolean a11yOk, boolean notiOk, boolean isLite,
            String shizukuVal, int shizukuState,
            String dispLine, boolean srvRunning, String srvLine,
            boolean authOpen, String authGateLine,
            String tsLabel, String tsLine, String tsUrlLine) {
        if (topStatusContainer == null) return;
        topStatusContainer.removeAllViews();

        int colGreen = isDark ? 0xFF81C995 : 0xFF137333;
        int colGreenBg = isDark ? 0x2681C995 : 0x1A137333;
        int colAmber = isDark ? 0xFFFDD663 : 0xFFB06000;
        int colAmberBg = isDark ? 0x26FDD663 : 0x1AB06000;
        int colRed = isDark ? 0xFFF28B82 : 0xFFC5221F;
        int colRedBg = isDark ? 0x26F28B82 : 0x1AC5221F;
        int colMuted = colTextSecondary;

        // 1) Top compact service status pills row
        LinearLayout pillRow = new LinearLayout(this);
        pillRow.setOrientation(LinearLayout.HORIZONTAL);
        topStatusContainer.addView(pillRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        java.util.List<Object[]> pills = new ArrayList<>();
        pills.add(new Object[]{getString(R.string.dash_pill_a11y), a11yOk ? "ON" : "OFF", a11yOk ? colGreen : colRed, a11yOk ? colGreenBg : colRedBg});
        pills.add(new Object[]{getString(R.string.dash_pill_noti), notiOk ? "ON" : "OFF", notiOk ? colGreen : colRed, notiOk ? colGreenBg : colRedBg});
        if (!isLite) {
            int sCol = shizukuState == 2 ? colGreen : (shizukuState == 1 ? colAmber : colRed);
            int sBg = shizukuState == 2 ? colGreenBg : (shizukuState == 1 ? colAmberBg : colRedBg);
            pills.add(new Object[]{"Shizuku", shizukuVal, sCol, sBg});
        }
        for (int i = 0; i < pills.size(); i++) {
            Object[] p = pills.get(i);
            String pLabel = (String) p[0];
            String pVal = (String) p[1];
            int fg = (Integer) p[2];
            int bgCol = (Integer) p[3];

            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER_HORIZONTAL);
            tile.setPadding(dp(8), dp(7), dp(8), dp(7));
            GradientDrawable tBg = new GradientDrawable();
            tBg.setCornerRadius(dp(11));
            tBg.setColor(bgCol);
            tile.setBackground(tBg);

            TextView tvL = new TextView(this);
            tvL.setText(pLabel);
            tvL.setTextSize(10.5f);
            tvL.setTextColor(colMuted);
            tvL.setSingleLine(true);
            tvL.setGravity(Gravity.CENTER_HORIZONTAL);
            tvL.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tile.addView(tvL, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView tvV = new TextView(this);
            tvV.setText("● " + pVal);
            tvV.setTextSize(12f);
            tvV.setTypeface(Typeface.DEFAULT_BOLD);
            tvV.setTextColor(fg);
            tvV.setSingleLine(true);
            tvV.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            vLp.topMargin = dp(2);
            tile.addView(tvV, vLp);

            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < pills.size() - 1) tLp.rightMargin = dp(6);
            pillRow.addView(tile, tLp);
        }

        // Subtle divider
        View div = new View(this);
        div.setBackgroundColor(isDark ? 0x552B303A : 0x66D0D7E2);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        divLp.topMargin = dp(10);
        divLp.bottomMargin = dp(8);
        topStatusContainer.addView(div, divLp);

        // 2) Structured key-value info rows
        java.util.function.BiConsumer<String, CharSequence[]> addRow = (key, valAndAccent) -> {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(2), dp(3), dp(2), dp(3));

            TextView tvK = new TextView(this);
            tvK.setText(key);
            tvK.setTextSize(12f);
            tvK.setTextColor(colMuted);
            r.addView(tvK, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView tvVal = new TextView(this);
            tvVal.setText(valAndAccent[0]);
            tvVal.setTextSize(12f);
            tvVal.setGravity(Gravity.END);
            tvVal.setSingleLine(true);
            tvVal.setEllipsize(android.text.TextUtils.TruncateAt.END);
            String accent = valAndAccent.length > 1 && valAndAccent[1] != null ? valAndAccent[1].toString() : "";
            if ("green".equals(accent)) {
                tvVal.setTextColor(colGreen);
                tvVal.setTypeface(Typeface.DEFAULT_BOLD);
            } else if ("amber".equals(accent)) {
                tvVal.setTextColor(colAmber);
                tvVal.setTypeface(Typeface.DEFAULT_BOLD);
            } else if ("red".equals(accent)) {
                tvVal.setTextColor(colRed);
                tvVal.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                tvVal.setTextColor(colTextPrimary);
                tvVal.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            }
            LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            valLp.leftMargin = dp(10);
            r.addView(tvVal, valLp);
            topStatusContainer.addView(r);
        };

        if (!isLite && dispLine != null && !dispLine.isEmpty()) {
            addRow.accept(getString(R.string.dash_row_display), new CharSequence[]{dispLine, ""});
        }
        addRow.accept(getString(R.string.dash_row_mcp_server), new CharSequence[]{(srvRunning ? "● " : "○ ") + srvLine, srvRunning ? "green" : "red"});
        addRow.accept(getString(R.string.dash_row_new_auth), new CharSequence[]{authGateLine, authOpen ? "amber" : ""});

        boolean tsOk = tsLine != null && (tsLine.toLowerCase(Locale.ROOT).contains("running")
                || tsLine.contains("실행") || tsLine.contains("연결"));
        addRow.accept(tsLabel, new CharSequence[]{(tsOk ? "● " : "○ ") + tsLine, tsOk ? "green" : ""});

        if (tsUrlLine != null && !tsUrlLine.trim().isEmpty()) {
            final String cleanUrl = tsUrlLine.trim();
            TextView tvUrlChip = new TextView(this);
            tvUrlChip.setText(isMaskTailscaleUrlEnabled() ? maskTailscaleText(cleanUrl) : cleanUrl);
            tvUrlChip.setTextSize(11.5f);
            tvUrlChip.setTypeface(Typeface.MONOSPACE);
            tvUrlChip.setTextColor(colPrimary);
            tvUrlChip.setSingleLine(true);
            tvUrlChip.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            tvUrlChip.setPadding(dp(10), dp(6), dp(10), dp(6));
            GradientDrawable uBg = new GradientDrawable();
            uBg.setCornerRadius(dp(9));
            uBg.setColor(colSurfaceAlt);
            uBg.setStroke(dp(1), colOutline);
            tvUrlChip.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), uBg, uBg));
            tvUrlChip.setOnClickListener(v -> copyText("tailscale_url", cleanUrl));
            LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            uLp.topMargin = dp(6);
            topStatusContainer.addView(tvUrlChip, uLp);
        }
    }

    // Tab 0-0: 제어/상태 · 제어 (상태 대시보드 + 서버 제어 + 빠른 디스플레이)
    private View buildTabStatusAndControl() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout topStatusCard = new LinearLayout(this);
        topStatusCard.setOrientation(LinearLayout.VERTICAL);
        topStatusCard.setPadding(dp(14), dp(12), dp(14), dp(12));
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

        topStatusContainer = topStatusCard;
        tvTopStatus = new TextView(this);
        tvTopStatus.setVisibility(View.GONE);
        topStatusCard.addView(tvTopStatus);

        LinearLayout cardControl = makeCard(root, getString(R.string.card_server_control));

        int port = McpBridgeService.getServerPort(this);
        LinearLayout srvBtnRow = new LinearLayout(this);
        srvBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams srvRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        srvRowLp.topMargin = dp(6);
        cardControl.addView(srvBtnRow, srvRowLp);

        btnServerToggle = makeMaterialButton(srvBtnRow, getString(R.string.btn_mcp_start), Style.FILLED);
        btnServerToggle.setSingleLine(false);
        btnServerToggle.setMaxLines(2);
        btnServerToggle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btnServerToggle.setTextSize(11f);
        btnServerToggle.setPadding(dp(4), dp(8), dp(4), dp(8));
        applyTopButtonIcon(btnServerToggle, R.drawable.ic_srv_power, Style.FILLED);
        LinearLayout.LayoutParams srvLp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        srvLp1.rightMargin = dp(6);
        btnServerToggle.setLayoutParams(srvLp1);
        btnServerToggle.setOnClickListener(v -> {
            if (McpBridgeService.isServerRunning()) {
                Intent svc = new Intent(this, McpBridgeService.class);
                svc.setAction(McpBridgeService.ACTION_STOP);
                startService(svc);
                handler.postDelayed(this::refreshUi, 200L);
            } else {
                autoStartServerAndFunnel();
            }
        });

        btnMcpPort = makeMaterialButton(srvBtnRow, getString(R.string.btn_mcp_port), Style.TONAL);
        btnMcpPort.setSingleLine(false);
        btnMcpPort.setMaxLines(2);
        btnMcpPort.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btnMcpPort.setTextSize(11f);
        btnMcpPort.setPadding(dp(4), dp(8), dp(4), dp(8));
        applyTopButtonIcon(btnMcpPort, R.drawable.ic_srv_port, Style.TONAL);
        LinearLayout.LayoutParams srvLp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        srvLp2.rightMargin = dp(6);
        btnMcpPort.setLayoutParams(srvLp2);
        btnMcpPort.setOnClickListener(v -> showMcpPortDialog());

        btnPauseToggle = makeMaterialButton(srvBtnRow, getString(R.string.btn_pause_remote), Style.TONAL);
        btnPauseToggle.setSingleLine(false);
        btnPauseToggle.setMaxLines(2);
        btnPauseToggle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btnPauseToggle.setTextSize(11f);
        btnPauseToggle.setPadding(dp(4), dp(8), dp(4), dp(8));
        applyTopButtonIcon(btnPauseToggle, R.drawable.ic_srv_pause, Style.TONAL);
        btnPauseToggle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        btnPauseToggle.setOnClickListener(v -> {
            boolean nextPaused = !McpBridgeService.isPaused(this);
            McpBridgeService.setPaused(this, nextPaused);
            Toast.makeText(this,
                    getString(nextPaused ? R.string.toast_remote_paused : R.string.toast_remote_resumed),
                    Toast.LENGTH_SHORT).show();
            refreshUi();
        });

        LinearLayout cardVd = makeCard(root, getString(R.string.card_display));
        final String phoneResLabel = getPhoneResolutionLabel();
        segLaunchMode = makeSegmentedSection(
                cardVd,
                null,
                new String[]{
                        getString(R.string.opt_disp_virtual, phoneResLabel),
                        getString(R.string.opt_disp_desktop),
                        getString(R.string.opt_disp_main)
                },
                new String[]{ShizukuBridge.MODE_VIRTUAL, ShizukuBridge.MODE_DESKTOP, ShizukuBridge.MODE_MAIN},
                next -> {
                    ShizukuBridge.setLaunchMode(this, next);
                    if (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0) {
                        VirtualDisplayOverlay.close(this);
                    }
                    String msg = ShizukuBridge.MODE_MAIN.equals(next)
                            ? getString(R.string.disp_main_label)
                            : (ShizukuBridge.MODE_DESKTOP.equals(next)
                            ? getString(R.string.disp_desktop_label)
                            : getString(R.string.disp_virtual_label, phoneResLabel));
                    Toast.makeText(this, getString(R.string.toast_launch_display, msg), Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        btnVdPip = makeMaterialButton(cardVd, getString(R.string.btn_open_vd_pip), Style.TONAL);
        btnVdPip.setOnClickListener(v -> {
            if (!ShizukuBridge.hasPermission()) {
                Toast.makeText(this, getString(R.string.toast_grant_shizuku_first), Toast.LENGTH_SHORT).show();
                return;
            }
            VirtualDisplayOverlay.open(this, "", ShizukuBridge.isDesktopVirtualDisplay(this), Boolean.TRUE);
            refreshUi();
        });

        tvExtraVdStatus = new TextView(this);
        tvExtraVdStatus.setTextSize(12);
        tvExtraVdStatus.setTextColor(colTextSecondary);
        tvExtraVdStatus.setPadding(dp(2), dp(10), dp(2), dp(6));
        tvExtraVdStatus.setVisibility(View.GONE);
        cardVd.addView(tvExtraVdStatus);

        extraVdPreviewScroll = new android.widget.HorizontalScrollView(this) {
            @Override
            public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
                if (ev != null && (canScrollHorizontally(1) || canScrollHorizontally(-1))) {
                    android.view.ViewParent p = getParent();
                    if (p != null) {
                        int action = ev.getActionMasked();
                        if (action == android.view.MotionEvent.ACTION_DOWN || action == android.view.MotionEvent.ACTION_MOVE) {
                            p.requestDisallowInterceptTouchEvent(true);
                        } else if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                            p.requestDisallowInterceptTouchEvent(false);
                        }
                    }
                }
                return super.dispatchTouchEvent(ev);
            }
        };
        extraVdPreviewScroll.setHorizontalScrollBarEnabled(true);
        extraVdPreviewScroll.setScrollbarFadingEnabled(false);
        extraVdPreviewScroll.setVisibility(View.GONE);
        extraVdPreviewContainer = new LinearLayout(this);
        extraVdPreviewContainer.setOrientation(LinearLayout.HORIZONTAL);
        extraVdPreviewContainer.setPadding(0, dp(2), 0, dp(8));
        extraVdPreviewScroll.addView(extraVdPreviewContainer);
        cardVd.addView(extraVdPreviewScroll);

        btnCloseExtraVds = makeMaterialButton(cardVd, getString(R.string.btn_close_extra_vds), Style.OUTLINED);
        btnCloseExtraVds.setVisibility(View.GONE);
        btnCloseExtraVds.setOnClickListener(v -> {
            btnCloseExtraVds.setEnabled(false);
            new Thread(() -> {
                int closed = ShizukuBridge.destroyAllExtraVirtualDisplays(getApplicationContext());
                VirtualDisplayOverlay.dismissReturnExtraVdPillIfMatches(-1);
                runOnUiThread(() -> {
                    btnCloseExtraVds.setEnabled(true);
                    if (closed > 0) {
                        Toast.makeText(this, getString(R.string.toast_extra_vds_closed, closed), Toast.LENGTH_SHORT).show();
                    }
                    refreshUi();
                });
            }, "close-extra-vds").start();
        });
        if (McpToolConfig.isLiteFlavor(this)) {
            cardVd.setVisibility(View.GONE);
        }

        return page;
    }

    // Tab 0-1: 제어/상태 · 디스플레이 (가상 디스플레이 세부 + 화면 오버레이)
    private View buildTabDisplayAndOverlay() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardVd = makeCard(root, getString(R.string.card_display));
        segVdVisibility = makeSegmentedSection(
                cardVd,
                getString(R.string.label_vd_window),
                new String[]{
                        getString(R.string.opt_vd_pip),
                        getString(R.string.opt_vd_pill),
                        getString(R.string.opt_vd_bubble),
                        getString(R.string.opt_vd_off)
                },
                new String[]{
                        ShizukuBridge.VD_WIN_ON,
                        ShizukuBridge.VD_WIN_PILL,
                        ShizukuBridge.VD_WIN_BUBBLE,
                        ShizukuBridge.VD_WIN_OFF
                },
                tag -> {
                    VirtualDisplayOverlay.setWindowMode(this, tag);
                    int toastRes = ShizukuBridge.VD_WIN_ON.equals(tag)
                            ? R.string.toast_vd_window_on
                            : (ShizukuBridge.VD_WIN_PILL.equals(tag)
                                    ? R.string.toast_vd_window_pill
                                    : (ShizukuBridge.VD_WIN_BUBBLE.equals(tag)
                                            ? R.string.toast_vd_window_bubble
                                            : R.string.toast_vd_window_off));
                    Toast.makeText(this, getString(toastRes), Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segVdBackend = makeSegmentedSection(
                cardVd,
                getString(R.string.label_vd_backend),
                new String[]{getString(R.string.opt_vd_auto), getString(R.string.opt_vd_legacy), getString(R.string.opt_vd_vdm)},
                new String[]{ShizukuBridge.VD_BACKEND_AUTO, ShizukuBridge.VD_BACKEND_LEGACY, ShizukuBridge.VD_BACKEND_VDM},
                tag -> {
                    if (ShizukuBridge.VD_BACKEND_VDM.equals(tag) && Build.VERSION.SDK_INT < 34) {
                        Toast.makeText(this, getString(R.string.toast_vdm_android14), Toast.LENGTH_SHORT).show();
                        refreshUi();
                        return;
                    }
                    ShizukuBridge.setVdBackendMode(this, tag);
                    if (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0) {
                        VirtualDisplayOverlay.close(this);
                    }
                    Toast.makeText(this, getString(R.string.toast_vd_backend, tag), Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        tvVdBackendHint = new TextView(this);
        tvVdBackendHint.setTextSize(11.5f);
        tvVdBackendHint.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams vbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vbLp.topMargin = dp(4);
        cardVd.addView(tvVdBackendHint, vbLp);

        segFocusIsolate = makeSegmentedSection(
                cardVd,
                getString(R.string.label_vd_focus),
                new String[]{getString(R.string.opt_focus_on), getString(R.string.opt_focus_off)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    ShizukuBridge.setVdIsolateFocus(this, next);
                    if (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0) {
                        VirtualDisplayOverlay.close(this);
                    }
                    Toast.makeText(this, getString(next ? R.string.toast_focus_on : R.string.toast_focus_off), Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segDriftRecovery = makeSegmentedSection(
                cardVd,
                getString(R.string.label_drift_recovery),
                new String[]{getString(R.string.opt_drift_on), getString(R.string.opt_off)},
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
                            getString(R.string.toast_drift_recovery, getString(next ? R.string.opt_drift_on : R.string.opt_off)),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segScreenOffVd = makeSegmentedSection(
                cardVd,
                getString(R.string.label_screen_off_vd),
                new String[]{getString(R.string.opt_screen_off_on), getString(R.string.opt_off)},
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
                            getString(next ? R.string.toast_screen_off_on : R.string.toast_screen_off_off),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segAutoMute = makeSegmentedSection(
                cardVd,
                getString(R.string.label_auto_mute),
                new String[]{getString(R.string.opt_auto_mute_on), getString(R.string.opt_off)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    BackgroundMuteManager.setEnabled(this, next);
                    if (!next) {
                        BackgroundMuteManager.getInstance().restoreAll(this);
                        Toast.makeText(this,
                                getString(R.string.toast_auto_mute_off),
                                Toast.LENGTH_SHORT).show();
                    } else {
                        String curPkg = ShizukuBridge.getActiveVdPackage();
                        if (VirtualDisplayOverlay.isOpen() && curPkg != null && !curPkg.isEmpty()) {
                            BackgroundMuteManager.getInstance().onActiveVdPackageChanged(this, curPkg);
                        }
                        Toast.makeText(this,
                                getString(R.string.toast_auto_mute_on),
                                Toast.LENGTH_SHORT).show();
                    }
                    refreshUi();
                });

        segScreenLease = makeSegmentedSection(
                cardVd,
                getString(R.string.label_screen_lease),
                new String[]{getString(R.string.opt_lease_lock), getString(R.string.opt_lease_allow)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    ScreenLeaseManager.setEnabled(this, next);
                    Toast.makeText(this,
                            getString(next ? R.string.toast_screen_lease_on : R.string.toast_screen_lease_off),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segMaxExtraVds = makeSegmentedSection(
                cardVd,
                getString(R.string.label_max_extra_vds),
                new String[]{
                        getString(R.string.opt_max_extra_vds_2),
                        getString(R.string.opt_max_extra_vds_3),
                        getString(R.string.opt_max_extra_vds_5),
                        getString(R.string.opt_max_extra_vds_8)
                },
                new String[]{"2", "3", "5", "8"},
                tag -> {
                    int nextCount = 3;
                    try { nextCount = Integer.parseInt(tag); } catch (NumberFormatException ignored) {}
                    ShizukuBridge.setMaxExtraVirtualDisplays(this, nextCount);
                    Toast.makeText(this, getString(R.string.toast_max_extra_vds, nextCount), Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segExtraVdIdleTimeout = makeSegmentedSection(
                cardVd,
                getString(R.string.label_extra_vd_idle_timeout),
                new String[]{
                        getString(R.string.opt_extra_vd_idle_10m),
                        getString(R.string.opt_extra_vd_idle_30m),
                        getString(R.string.opt_extra_vd_idle_60m),
                        getString(R.string.opt_off)
                },
                new String[]{"10", "30", "60", "0"},
                tag -> {
                    int nextMin = 30;
                    try { nextMin = Integer.parseInt(tag); } catch (NumberFormatException ignored) {}
                    ShizukuBridge.setExtraVdIdleTimeoutMin(this, nextMin);
                    Toast.makeText(this,
                            nextMin > 0
                                    ? getString(R.string.toast_extra_vd_idle_on, nextMin)
                                    : getString(R.string.toast_extra_vd_idle_off),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });
        if (McpToolConfig.isLiteFlavor(this)) {
            cardVd.setVisibility(View.GONE);
        }

        LinearLayout cardOverlay = makeCard(root, getString(R.string.card_overlay));
        segEdgeGlow = makeSegmentedSection(
                cardOverlay,
                getString(R.string.label_edge_glow),
                new String[]{getString(R.string.opt_edge_glow_on), getString(R.string.opt_off)},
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
                            getString(R.string.toast_edge_glow, getString(next ? R.string.opt_on : R.string.opt_off)),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segBlackOverlay = makeSegmentedSection(
                cardOverlay,
                getString(R.string.label_black_overlay),
                new String[]{getString(R.string.opt_black_on), getString(R.string.opt_off)},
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
                            getString(R.string.toast_black_overlay, getString(next ? R.string.opt_on : R.string.opt_off)),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segCompletionCue = makeSegmentedSection(
                cardOverlay,
                getString(R.string.label_completion_cue),
                new String[]{
                        getString(R.string.opt_cue_glass),
                        getString(R.string.opt_cue_velvet),
                        getString(R.string.opt_cue_pulse),
                        getString(R.string.opt_off)
                },
                new String[]{
                        CompletionCueHelper.STYLE_GLASS,
                        CompletionCueHelper.STYLE_VELVET,
                        CompletionCueHelper.STYLE_PULSE,
                        CompletionCueHelper.STYLE_OFF
                },
                tag -> {
                    String norm = CompletionCueHelper.normalizeStyle(tag);
                    CompletionCueHelper.setSoundStyle(this, norm);
                    if (!CompletionCueHelper.STYLE_OFF.equals(norm)) {
                        CompletionCueHelper.playPreview(this, norm);
                    }
                    String label = CompletionCueHelper.STYLE_GLASS.equals(norm) ? getString(R.string.opt_cue_glass)
                            : (CompletionCueHelper.STYLE_VELVET.equals(norm) ? getString(R.string.opt_cue_velvet)
                            : (CompletionCueHelper.STYLE_PULSE.equals(norm) ? getString(R.string.opt_cue_pulse)
                            : getString(R.string.opt_off)));
                    Toast.makeText(this,
                            getString(R.string.toast_completion_cue, label),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        return page;
    }

    // Tab 0-2: 제어/상태 · 도구 (기능·앱 제어 정책 + 3-도구 게이트웨이 + 고속 실행)
    private View buildTabTools() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardPolicies = makeCard(root, getString(R.string.card_policies));
        btnToolSettings = makeMaterialButton(cardPolicies, getString(R.string.btn_tool_settings), Style.TONAL);
        btnToolSettings.setOnClickListener(v -> showToolSettingsDialog());

        btnAppAccessSettings = makeMaterialButton(cardPolicies, getString(R.string.btn_app_access_settings), Style.TONAL);
        btnAppAccessSettings.setOnClickListener(v -> showAppAccessDialog());

        LinearLayout cardGateway = makeCard(root, getString(R.string.card_gateway_mode));
        segGatewayMode = makeSegmentedSection(
                cardGateway,
                getString(R.string.label_gateway_mode_toggle),
                new String[]{getString(R.string.opt_on), getString(R.string.opt_off)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    McpToolConfig.setGatewayModeEnabled(this, next);
                    Toast.makeText(this,
                            getString(next ? R.string.toast_gateway_mode_on : R.string.toast_gateway_mode_off),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        TextView tvGwDesc = makeBodyText(cardGateway, 12f, false);
        tvGwDesc.setText(getString(R.string.desc_gateway_mode));
        tvGwDesc.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams gwDescLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gwDescLp.topMargin = dp(6);
        tvGwDesc.setLayoutParams(gwDescLp);

        LinearLayout cardFastMode = makeCard(root, getString(R.string.card_fast_phone_use));
        segPhoneUseFastMode = makeSegmentedSection(
                cardFastMode,
                null,
                new String[]{
                        getString(R.string.opt_tools_all),
                        getString(R.string.opt_tools_phone_use_fast)
                },
                new String[]{"all", "fast"},
                tag -> {
                    boolean nextFast = "fast".equals(tag);
                    McpToolConfig.setPhoneUseFastModeEnabled(this, nextFast);
                    Toast.makeText(this,
                            getString(nextFast ? R.string.toast_fast_phone_use_on : R.string.toast_fast_phone_use_off,
                                    McpToolConfig.getPhoneUseFastToolCount(this)),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });
        tvPhoneUseFastHint = new TextView(this);
        tvPhoneUseFastHint.setTextSize(11.5f);
        tvPhoneUseFastHint.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams fhLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fhLp.topMargin = dp(6);
        cardFastMode.addView(tvPhoneUseFastHint, fhLp);

        return page;
    }

    // Tab 0-3: 제어/상태 · 안전 (볼륨 킬스위치 + 안전 가드)
    private View buildTabSafety() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardSafety = makeCard(root, getString(R.string.card_safety));
        segVolumeKillswitch = makeSegmentedSection(
                cardSafety,
                getString(R.string.label_vol_killswitch),
                new String[]{getString(R.string.opt_killswitch_on), getString(R.string.opt_off)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    VolumePause.setKillswitchEnabled(this, next);
                    McpAccessibilityService.syncHardwarePause();
                    Toast.makeText(this,
                            getString(R.string.toast_vol_killswitch, getString(next ? R.string.opt_on : R.string.opt_off)),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        LinearLayout guardGroupBox = new LinearLayout(this);
        guardGroupBox.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable guardBoxBg = new GradientDrawable();
        guardBoxBg.setColor(colSurfaceAlt);
        guardBoxBg.setCornerRadius(dp(12));
        guardBoxBg.setStroke(dp(1), colOutline);
        guardGroupBox.setBackground(guardBoxBg);
        guardGroupBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams guardBoxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        guardBoxLp.topMargin = dp(16);
        guardBoxLp.bottomMargin = dp(6);
        cardSafety.addView(guardGroupBox, guardBoxLp);

        TextView tvGuardGroupTitle = new TextView(this);
        tvGuardGroupTitle.setText(getString(R.string.label_mcp_guard_group));
        tvGuardGroupTitle.setTextSize(11.5f);
        tvGuardGroupTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvGuardGroupTitle.setTextColor(colPrimary);
        LinearLayout.LayoutParams gTitleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gTitleLp.bottomMargin = dp(4);
        guardGroupBox.addView(tvGuardGroupTitle, gTitleLp);

        segRiskGuard = makeSegmentedSection(
                guardGroupBox,
                getString(R.string.label_risk_guard),
                new String[]{getString(R.string.opt_guard_on), getString(R.string.opt_off)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    RiskGuard.setEnabled(this, next);
                    Toast.makeText(this,
                            getString(R.string.toast_risk_guard, getString(next ? R.string.opt_on : R.string.opt_off)),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segSensitiveConfirm = makeSegmentedSection(
                guardGroupBox,
                getString(R.string.label_sensitive_confirm),
                new String[]{getString(R.string.opt_on), getString(R.string.opt_off)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    SensitiveActionGuard.setEnabled(this, next);
                    Toast.makeText(this,
                            getString(next ? R.string.toast_sensitive_confirm_on : R.string.toast_sensitive_confirm_off),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        segSecureScreen = makeSegmentedSection(
                guardGroupBox,
                getString(R.string.label_secure_screen),
                new String[]{getString(R.string.opt_secure_on), getString(R.string.opt_secure_off)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    uiPrefs.edit().putBoolean(PREF_SECURE_SCREEN, next).apply();
                    applySecureScreenFlag(next);
                    Toast.makeText(this,
                            getString(R.string.toast_secure_screen, getString(next ? R.string.opt_secure_on : R.string.opt_secure_off)),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        View guardDivider = new View(this);
        guardDivider.setBackgroundColor(colOutline);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        divLp.topMargin = dp(16);
        divLp.bottomMargin = dp(6);
        guardGroupBox.addView(guardDivider, divLp);

        segRoutineSecurityGuards = makeSegmentedSection(
                guardGroupBox,
                getString(R.string.label_routine_follow_guards),
                new String[]{getString(R.string.opt_routine_guards_bypass), getString(R.string.opt_routine_guards_follow)},
                new String[]{"off", "on"},
                tag -> {
                    boolean next = "on".equals(tag);
                    RiskGuard.setApplyGuardsToRoutines(this, next);
                    if (ScriptRunner.isRunning()) {
                        setRoutineSecureScreenBypass(!next);
                    }
                    Toast.makeText(this,
                            getString(next ? R.string.toast_routine_guards_follow : R.string.toast_routine_guards_bypass),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        tvRoutineSecurityGuardsHint = new TextView(this);
        tvRoutineSecurityGuardsHint.setTextSize(11.5f);
        tvRoutineSecurityGuardsHint.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams rHintLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rHintLp.topMargin = dp(2);
        guardGroupBox.addView(tvRoutineSecurityGuardsHint, rHintLp);

        segDisconnectAlert = makeSegmentedSection(
                cardSafety,
                getString(R.string.label_disconnect_alert),
                new String[]{getString(R.string.opt_on), getString(R.string.opt_off)},
                new String[]{"on", "off"},
                tag -> {
                    boolean next = "on".equals(tag);
                    McpBridgeService.setDisconnectAlertEnabled(this, next);
                    Toast.makeText(this,
                            getString(R.string.toast_disconnect_alert, getString(next ? R.string.opt_on : R.string.opt_off)),
                            Toast.LENGTH_SHORT).show();
                    refreshUi();
                });


        LinearLayout cardPrivacy = makeCard(root, getString(R.string.card_privacy_mask));
        TextView tvPrivacyDesc = new TextView(this);
        tvPrivacyDesc.setText(getString(R.string.desc_privacy_mask));
        tvPrivacyDesc.setTextSize(12f);
        tvPrivacyDesc.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams privDescLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        privDescLp.bottomMargin = dp(8);
        cardPrivacy.addView(tvPrivacyDesc, privDescLp);

        addPrivacyToggleRow(
                cardPrivacy,
                getString(R.string.label_mask_tailscale_url),
                getString(R.string.desc_mask_tailscale_url),
                isMaskTailscaleUrlEnabled(),
                checked -> {
                    if (uiPrefs != null) {
                        uiPrefs.edit().putBoolean(PREF_MASK_TAILSCALE_URL, checked).apply();
                    }
                    lastTopStatusSignature = "";
                    refreshUi();
                });

        addPrivacyToggleRow(
                cardPrivacy,
                getString(R.string.label_mask_simplify_logs),
                getString(R.string.desc_mask_simplify_logs),
                isMaskSimplifyLogsEnabled(),
                checked -> {
                    if (uiPrefs != null) {
                        uiPrefs.edit().putBoolean(PREF_MASK_SIMPLIFY_LOGS, checked).apply();
                    }
                    refreshUi();
                });

        LinearLayout cardVault = makeCard(root, getString(R.string.card_secret_vault));
        TextView tvVaultDesc = new TextView(this);
        tvVaultDesc.setText(getString(R.string.desc_secret_vault));
        tvVaultDesc.setTextSize(12f);
        tvVaultDesc.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams vDescLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vDescLp.bottomMargin = dp(8);
        cardVault.addView(tvVaultDesc, vDescLp);

        addPrivacyToggleRow(
                cardVault,
                getString(R.string.label_vault_mcp_enabled),
                getString(R.string.desc_vault_mcp_enabled),
                SecretVaultStore.isMcpEnabled(this),
                checked -> {
                    SecretVaultStore.setMcpEnabled(this, checked);
                    refreshUi();
                });

        tvVaultCount = new TextView(this);
        tvVaultCount.setTextSize(12.5f);
        tvVaultCount.setTextColor(colTextPrimary);
        tvVaultCount.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams vCntLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vCntLp.topMargin = dp(8);
        vCntLp.bottomMargin = dp(10);
        cardVault.addView(tvVaultCount, vCntLp);

        Button btnOpenVault = makeMaterialButton(cardVault, getString(R.string.vault_open_btn), Style.TONAL);
        btnOpenVault.setOnClickListener(v -> showVaultManagerDialog());
        refreshVaultSummary();

        return page;
    }

    private void refreshVaultSummary() {
        if (tvVaultCount == null) return;
        final Context appCtx = getApplicationContext();
        SecretVaultStore.IO_EXEC.execute(() -> {
            int count = SecretVaultStore.getCount(appCtx);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || tvVaultCount == null) return;
                tvVaultCount.setText(getString(R.string.vault_count_fmt, count));
            });
        });
    }

    private void openVaultEditor(SecretVaultStore.SecretMeta meta) {
        Intent i = new Intent(this, VaultInputActivity.class);
        i.putExtra(VaultInputActivity.EXTRA_EDIT_MODE, true);
        if (meta != null) {
            i.putExtra(VaultInputActivity.EXTRA_KEY, meta.key);
            i.putExtra(VaultInputActivity.EXTRA_LABEL, meta.label);
            i.putExtra(VaultInputActivity.EXTRA_ALLOWED_PKGS, meta.allowedPackagesCsv());
            i.putExtra(VaultInputActivity.EXTRA_REQUIRE_CONFIRM, meta.requireConfirm);
            i.putExtra(VaultInputActivity.EXTRA_PASSWORD_ONLY, meta.passwordOnly);
        }
        startActivity(i);
    }

    private void showVaultManagerDialog() {
        final Context appCtx = getApplicationContext();
        SecretVaultStore.IO_EXEC.execute(() -> {
            final java.util.List<SecretVaultStore.SecretMeta> entries;
            try {
                entries = SecretVaultStore.listMetadataStrict(appCtx);
            } catch (SecretVaultStore.VaultDbException e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, getString(R.string.vault_load_failed), Toast.LENGTH_SHORT).show();
                });
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                renderVaultManagerDialog(entries);
            });
        });
    }

    private void renderVaultManagerDialog(final java.util.List<SecretVaultStore.SecretMeta> entries) {
        final AlertDialog[] dlgRef = new AlertDialog[1];

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(18), dp(14), dp(18), dp(8));

        ScrollView scroll = new ScrollView(this);
        LinearLayout listLayout = new LinearLayout(this);
        listLayout.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listLayout);

        if (entries.isEmpty()) {
            TextView tvEmpty = new TextView(this);
            tvEmpty.setText(getString(R.string.vault_empty_list));
            tvEmpty.setTextColor(colTextSecondary);
            tvEmpty.setTextSize(12.5f);
            tvEmpty.setGravity(Gravity.CENTER);
            tvEmpty.setPadding(dp(8), dp(20), dp(8), dp(20));
            listLayout.addView(tvEmpty);
        } else {
            for (final SecretVaultStore.SecretMeta m : entries) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(12), dp(10), dp(12), dp(10));
                GradientDrawable rBg = new GradientDrawable();
                rBg.setColor(colSurfaceAlt);
                rBg.setCornerRadius(dp(12));
                rBg.setStroke(dp(1), colOutline);
                row.setBackground(rBg);

                TextView tvKey = new TextView(this);
                tvKey.setText(m.label.isEmpty() ? m.key : (m.label + " (" + m.key + ")"));
                tvKey.setTextColor(colTextPrimary);
                tvKey.setTextSize(13.5f);
                tvKey.setTypeface(null, Typeface.BOLD);
                row.addView(tvKey);

                StringBuilder sub = new StringBuilder();
                if (!m.allowedPackages.isEmpty()) {
                    sub.append(getString(R.string.vault_allowed_pkgs_badge, m.allowedPackagesCsv()));
                }
                if (m.requireConfirm) {
                    if (sub.length() > 0) sub.append(" · ");
                    sub.append(getString(R.string.vault_confirm_badge));
                }
                if (sub.length() > 0) sub.append(" · ");
                sub.append(getString(m.passwordOnly
                        ? R.string.vault_password_only_badge
                        : R.string.vault_any_field_badge));

                TextView tvMeta = new TextView(this);
                tvMeta.setText(sub.toString());
                tvMeta.setTextColor(colTextSecondary);
                tvMeta.setTextSize(11.5f);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                mlp.topMargin = dp(2);
                row.addView(tvMeta, mlp);

                LinearLayout acts = new LinearLayout(this);
                acts.setOrientation(LinearLayout.HORIZONTAL);
                acts.setGravity(Gravity.END);
                LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                alp.topMargin = dp(8);

                Button btnEdit = makeCompactPillButton(getString(R.string.vault_btn_edit), Style.OUTLINED);
                btnEdit.setOnClickListener(v -> {
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    openVaultEditor(m);
                });
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
                elp.rightMargin = dp(8);
                acts.addView(btnEdit, elp);

                Button btnDel = makeCompactPillButton(getString(R.string.vault_btn_delete), Style.DANGER);
                int dlgTheme = isDark
                        ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
                btnDel.setOnClickListener(v -> showCentered(new AlertDialog.Builder(this, dlgTheme)
                        .setTitle(R.string.vault_btn_delete)
                        .setMessage(getString(R.string.vault_delete_confirm_msg, m.key))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.vault_btn_delete, (d, w) -> {
                            final Context appCtx = getApplicationContext();
                            SecretVaultStore.IO_EXEC.execute(() -> {
                                boolean deleted = false;
                                try {
                                    deleted = SecretVaultStore.deleteStrict(appCtx, m.key);
                                } catch (SecretVaultStore.VaultDbException ignored) {
                                    deleted = false;
                                }
                                final boolean okDel = deleted;
                                runOnUiThread(() -> {
                                    if (isFinishing() || isDestroyed()) return;
                                    refreshVaultSummary();
                                    Toast.makeText(this,
                                            getString(okDel ? R.string.vault_deleted_toast : R.string.vault_delete_failed),
                                            Toast.LENGTH_SHORT).show();
                                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                                    showVaultManagerDialog();
                                });
                            });
                        })
                        .create()));
                acts.addView(btnDel, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));

                row.addView(acts, alp);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                listLayout.addView(row, rlp);
            }
        }

        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(260));
        if (entries.size() < 2) {
            slp.height = LinearLayout.LayoutParams.WRAP_CONTENT;
        }
        wrap.addView(scroll, slp);

        Button btnAdd = makeMaterialButton(wrap, getString(R.string.vault_btn_add), Style.FILLED);
        LinearLayout.LayoutParams addLp = (LinearLayout.LayoutParams) btnAdd.getLayoutParams();
        if (addLp != null) addLp.topMargin = dp(8);
        btnAdd.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            openVaultEditor(null);
        });

        int vaultDlgTheme = isDark
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
        AlertDialog.Builder builder = new AlertDialog.Builder(this, vaultDlgTheme)
                .setTitle(R.string.card_secret_vault)
                .setView(wrap)
                .setPositiveButton(R.string.vault_btn_close, null);
        if (!entries.isEmpty()) {
            builder.setNeutralButton(R.string.vault_btn_clear_all, (d, w) ->
                    showCentered(new AlertDialog.Builder(this, vaultDlgTheme)
                            .setTitle(R.string.vault_btn_clear_all)
                            .setMessage(getString(R.string.vault_clear_confirm_msg, entries.size()))
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.vault_btn_clear_all, (d2, w2) -> {
                                final Context appCtx = getApplicationContext();
                                SecretVaultStore.IO_EXEC.execute(() -> {
                                    boolean okClear = false;
                                    try {
                                        SecretVaultStore.clearAllStrict(appCtx);
                                        okClear = true;
                                    } catch (SecretVaultStore.VaultDbException ignored) {
                                        okClear = false;
                                    }
                                    final boolean cleared = okClear;
                                    runOnUiThread(() -> {
                                        if (isFinishing() || isDestroyed()) return;
                                        refreshVaultSummary();
                                        if (!cleared) {
                                            Toast.makeText(this, getString(R.string.vault_delete_failed), Toast.LENGTH_SHORT).show();
                                        }
                                    });
                                });
                            })
                            .create()));
        }
        dlgRef[0] = builder.create();
        showCentered(dlgRef[0]);
    }

    // Tab 2: 인증 (OTP / OAuth 2.0 카드 탭)
    private View buildTabAuth() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardAuthGate = makeCard(root, null);
        LinearLayout gateRow = new LinearLayout(this);
        gateRow.setOrientation(LinearLayout.HORIZONTAL);
        gateRow.setGravity(Gravity.CENTER_VERTICAL);
        cardAuthGate.addView(gateRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout gateTxtCol = new LinearLayout(this);
        gateTxtCol.setOrientation(LinearLayout.VERTICAL);
        gateRow.addView(gateTxtCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvGateTitle = new TextView(this);
        tvGateTitle.setText(getString(R.string.card_auth_gate));
        tvGateTitle.setTextSize(15f);
        tvGateTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvGateTitle.setTextColor(colTextPrimary);
        gateTxtCol.addView(tvGateTitle);

        TextView tvGateSub = new TextView(this);
        tvGateSub.setText(getString(R.string.auth_gate_sub));
        tvGateSub.setTextSize(11.5f);
        tvGateSub.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams gsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gsLp.topMargin = dp(2);
        gateTxtCol.addView(tvGateSub, gsLp);

        swAuthAccept = new Switch(this);
        styleMaterialSwitch(swAuthAccept);
        swAuthAccept.setOnCheckedChangeListener((btn, isChecked) -> {
            if (updatingAuthSwitch) return;
            auth.setAuthAlwaysEnabled(isChecked);
            Toast.makeText(this,
                    getString(isChecked ? R.string.toast_auth_gate_on : R.string.toast_auth_gate_off),
                    Toast.LENGTH_SHORT).show();
            refreshUi();
        });
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        swLp.leftMargin = dp(10);
        gateRow.addView(swAuthAccept, swLp);
        gateRow.setOnClickListener(v -> swAuthAccept.setChecked(!swAuthAccept.isChecked()));

        tvAuthAcceptNote = new TextView(this);
        tvAuthAcceptNote.setTextSize(11.5f);
        tvAuthAcceptNote.setTypeface(Typeface.DEFAULT_BOLD);
        tvAuthAcceptNote.setTextColor(isDark ? 0xFFFDD663 : 0xFFB06000);
        tvAuthAcceptNote.setPadding(dp(10), dp(5), dp(10), dp(5));
        GradientDrawable noteBg = new GradientDrawable();
        noteBg.setCornerRadius(dp(999));
        noteBg.setColor(isDark ? 0x26FDD663 : 0x1AB06000);
        tvAuthAcceptNote.setBackground(noteBg);
        tvAuthAcceptNote.setVisibility(View.GONE);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(8);
        cardAuthGate.addView(tvAuthAcceptNote, noteLp);

        LinearLayout otpGroup = new LinearLayout(this);
        otpGroup.setOrientation(LinearLayout.VERTICAL);
        otpGroup.setVisibility(View.GONE);
        LinearLayout oauthGroup = new LinearLayout(this);
        oauthGroup.setOrientation(LinearLayout.VERTICAL);

        LinearLayout segAuthMode = makeSegmentedSection(
                root,
                null,
                new String[]{getString(R.string.opt_auth_oauth), getString(R.string.opt_auth_otp)},
                new String[]{"oauth", "otp"},
                tag -> {
                    boolean isOAuth = "oauth".equals(tag);
                    otpGroup.setVisibility(isOAuth ? View.GONE : View.VISIBLE);
                    oauthGroup.setVisibility(isOAuth ? View.VISIBLE : View.GONE);
                });
        setSelectedSegmentByTag(segAuthMode, "oauth");

        LinearLayout.LayoutParams grpLp1 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        grpLp1.topMargin = dp(12);
        root.addView(otpGroup, grpLp1);

        LinearLayout.LayoutParams grpLp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        grpLp2.topMargin = dp(12);
        root.addView(oauthGroup, grpLp2);

        LinearLayout cardAuth = makeCard(otpGroup, getString(R.string.card_otp_auth));

        tvPairing = makeBodyText(cardAuth, 13.5f, true);
        Button btnPairOtp = makeMaterialButton(cardAuth, getString(R.string.btn_gen_pair_otp), Style.TONAL);
        btnPairOtp.setOnClickListener(v -> {
            String code = auth.generatePairingOtp();
            copyText("pairing_otp", code);
            refreshUi();
        });

        Button btnCopyMcpPrompt = makeMaterialButton(cardAuth, getString(R.string.btn_copy_mcp_prompt), Style.FILLED);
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
                getString(R.string.label_token_expiry),
                new String[]{getString(R.string.opt_24h), getString(R.string.opt_unlimited)},
                new String[]{"24h", "unlimited"},
                tag -> {
                    boolean next = "unlimited".equals(tag);
                    auth.setSessionUnlimited(next);
                    Toast.makeText(this, getString(R.string.toast_token_expiry, getString(next ? R.string.opt_unlimited : R.string.opt_24h)), Toast.LENGTH_SHORT).show();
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

        LinearLayout cardTsnet = makeCard(root, null);

        // Header row: Title + live status pill
        LinearLayout tsHdr = new LinearLayout(this);
        tsHdr.setOrientation(LinearLayout.HORIZONTAL);
        tsHdr.setGravity(Gravity.CENTER_VERTICAL);
        cardTsnet.addView(tsHdr, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvTsTitle = new TextView(this);
        tvTsTitle.setText(getString(R.string.card_tsnet));
        tvTsTitle.setTextSize(15.5f);
        tvTsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTsTitle.setTextColor(colTextPrimary);
        tsHdr.addView(tvTsTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        tvTsStatusBadge = new TextView(this);
        tvTsStatusBadge.setTextSize(11f);
        tvTsStatusBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvTsStatusBadge.setSingleLine(true);
        tvTsStatusBadge.setPadding(dp(9), dp(4), dp(9), dp(4));
        tsHdr.addView(tvTsStatusBadge);

        // Hidden legacy ref
        tvTsnet = new TextView(this);
        tvTsnet.setVisibility(View.GONE);
        cardTsnet.addView(tvTsnet);

        // Tappable single-line URL copy chip
        tvTsUrlChip = new TextView(this);
        tvTsUrlChip.setTextSize(12f);
        tvTsUrlChip.setTypeface(Typeface.MONOSPACE);
        tvTsUrlChip.setTextColor(colPrimary);
        tvTsUrlChip.setSingleLine(true);
        tvTsUrlChip.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        tvTsUrlChip.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable tsUrlBg = new GradientDrawable();
        tsUrlBg.setCornerRadius(dp(10));
        tsUrlBg.setColor(colSurfaceAlt);
        tsUrlBg.setStroke(dp(1), colOutline);
        tvTsUrlChip.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), tsUrlBg, tsUrlBg));
        tvTsUrlChip.setVisibility(View.GONE);
        tvTsUrlChip.setOnClickListener(v -> {
            TsnetBridge.Status st = TsnetBridge.getStatus();
            if (!st.authUrl.isEmpty()) {
                copyText("tailscale_login_url", st.authUrl);
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(st.authUrl)));
            } else if (!st.funnelUrl.isEmpty()) {
                copyText("funnel_url", st.funnelUrl);
            }
        });
        LinearLayout.LayoutParams tsUrlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tsUrlLp.topMargin = dp(8);
        cardTsnet.addView(tvTsUrlChip, tsUrlLp);

        // Error banner (shown only when ts.error is non-empty)
        tvTsErrorBanner = new TextView(this);
        tvTsErrorBanner.setTextSize(11.5f);
        tvTsErrorBanner.setTextColor(isDark ? 0xFFF28B82 : 0xFFC5221F);
        tvTsErrorBanner.setPadding(dp(10), dp(7), dp(10), dp(7));
        GradientDrawable errBg = new GradientDrawable();
        errBg.setCornerRadius(dp(10));
        errBg.setColor(isDark ? 0x26F28B82 : 0x1AC5221F);
        tvTsErrorBanner.setBackground(errBg);
        tvTsErrorBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams errLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        errLp.topMargin = dp(6);
        cardTsnet.addView(tvTsErrorBanner, errLp);

        etHostname = makeOutlinedInput(cardTsnet, getString(R.string.hint_ts_node), false);
        etHostname.setText(uiPrefs.getString("hostname", "a11y-mcp"));

        etAuthKey = makeOutlinedInput(cardTsnet, getString(R.string.hint_ts_authkey), true);
        etAuthKey.setText(uiPrefs.getString("auth_key", ""));

        segTsnetMode = makeSegmentedSection(
                cardTsnet,
                getString(R.string.label_ts_mode),
                new String[]{getString(R.string.opt_ts_funnel), getString(R.string.opt_ts_tailnet)},
                new String[]{"funnel", "tailnet"},
                tag -> {
                    boolean nextFunnel = "funnel".equals(tag);
                    boolean curFunnel = uiPrefs.getBoolean("use_funnel", true);
                    if (nextFunnel == curFunnel) return;
                    uiPrefs.edit().putBoolean("use_funnel", nextFunnel).apply();
                    Toast.makeText(this,
                            getString(nextFunnel ? R.string.toast_ts_funnel : R.string.toast_ts_tailnet),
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

        btnTsnetToggle = makeBalancedPillButton(getString(R.string.btn_ts_start_funnel), Style.FILLED, true);
        LinearLayout.LayoutParams tsToggleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tsToggleLp.topMargin = dp(10);
        cardTsnet.addView(btnTsnetToggle, tsToggleLp);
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

        // Balanced 2-column secondary actions: Copy URL / Login | Reset Node
        LinearLayout tsSecRow = new LinearLayout(this);
        tsSecRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tsSecLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tsSecLp.topMargin = dp(8);
        cardTsnet.addView(tsSecRow, tsSecLp);

        btnOpenAuthUrl = makeBalancedPillButton(getString(R.string.btn_ts_copy_funnel), Style.TONAL, false);
        btnOpenAuthUrl.setOnClickListener(v -> {
            TsnetBridge.Status st = TsnetBridge.getStatus();
            if (!st.authUrl.isEmpty()) {
                copyText("tailscale_login_url", st.authUrl);
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(st.authUrl)));
            } else if (!st.funnelUrl.isEmpty()) {
                copyText("funnel_url", st.funnelUrl);
            } else {
                Toast.makeText(this, getString(R.string.toast_ts_no_url), Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams t1Lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        t1Lp.rightMargin = dp(6);
        tsSecRow.addView(btnOpenAuthUrl, t1Lp);

        Button btnResetTsnetNode = makeBalancedPillButton(getString(R.string.btn_ts_reset), Style.OUTLINED, false);
        btnResetTsnetNode.setOnClickListener(v -> showCentered(new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.dlg_ts_reset_title))
                .setMessage(getString(R.string.dlg_ts_reset_msg))
                .setPositiveButton(getString(R.string.btn_reset), (d, w) -> {
                    Intent stopSvc = new Intent(this, McpBridgeService.class);
                    stopSvc.setAction(McpBridgeService.ACTION_STOP_TSNET);
                    startService(stopSvc);
                    TsnetBridge.resetNodeState(this);
                    if (etAuthKey != null) etAuthKey.setText("");
                    Toast.makeText(this, getString(R.string.toast_ts_reset_done), Toast.LENGTH_LONG).show();
                    refreshUi();
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create()));
        tsSecRow.addView(btnResetTsnetNode, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // Collapsible Funnel ACL setup guide (keeps card super clean by default)
        LinearLayout guideBox = new LinearLayout(this);
        guideBox.setOrientation(LinearLayout.VERTICAL);
        guideBox.setVisibility(View.GONE);

        TextView tvGuideToggle = new TextView(this);
        tvGuideToggle.setText(getString(R.string.funnel_guide_toggle_closed));
        tvGuideToggle.setTextSize(12f);
        tvGuideToggle.setTextColor(colTextSecondary);
        tvGuideToggle.setPadding(dp(4), dp(12), dp(4), dp(4));
        tvGuideToggle.setOnClickListener(v -> {
            boolean show = guideBox.getVisibility() != View.VISIBLE;
            guideBox.setVisibility(show ? View.VISIBLE : View.GONE);
            tvGuideToggle.setText(show
                    ? getString(R.string.funnel_guide_toggle_open)
                    : getString(R.string.funnel_guide_toggle_closed));
        });
        cardTsnet.addView(tvGuideToggle);
        cardTsnet.addView(guideBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvFunnelGuide = makeBodyText(guideBox, 11.5f, false);
        tvFunnelGuide.setTextColor(colTextSecondary);
        enableWebLinks(tvFunnelGuide);
        tvFunnelGuide.setText(getString(R.string.ts_acl_hint));
        Button btnCopyAcl = makeBalancedPillButton(getString(R.string.btn_ts_copy_acl), Style.OUTLINED, false);
        LinearLayout.LayoutParams aclLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        aclLp.topMargin = dp(8);
        guideBox.addView(btnCopyAcl, aclLp);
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

    private void showMcpPortDialog() {
        if (McpBridgeService.isServerRunning()) {
            Toast.makeText(this, R.string.mcp_port_stop_first, Toast.LENGTH_LONG).show();
            return;
        }
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setText(Integer.toString(McpBridgeService.getServerPort(this)));
        input.selectAll();
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.title_mcp_port)
                .setMessage(getString(R.string.mcp_port_hint, McpHttpServer.DEFAULT_PORT))
                .setView(box)
                .setPositiveButton(R.string.btn_mcp_port_apply, null)
                .setNegativeButton(R.string.btn_cancel, null)
                .create();
        showCentered(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int port;
            try {
                port = Integer.parseInt(input.getText().toString().trim());
            } catch (NumberFormatException e) {
                port = -1;
            }
            int errorRes = McpBridgeService.portErrorRes(port);
            if (errorRes != 0) {
                input.setError(getString(errorRes, port));
                input.requestFocus();
                return;
            }
            startForegroundService(new Intent(this, McpBridgeService.class)
                    .setAction(McpBridgeService.ACTION_START)
                    .putExtra(McpBridgeService.EXTRA_MCP_PORT, port));
            dialog.dismiss();
            handler.postDelayed(this::refreshUi, 200L);
        });
    }

    private String resolveCurrentMcpUrl() {
        return resolveBaseUrl(TsnetBridge.getStatus()) + "/mcp";
    }

    private String resolveBaseUrl(TsnetBridge.Status ts) {
        String baseUrl = (ts.funnelUrl != null && !ts.funnelUrl.trim().isEmpty())
                ? ts.funnelUrl.trim()
                : McpBridgeService.localBaseUrl(this);
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl;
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
            tvUrl.setText(isMaskTailscaleUrlEnabled() ? maskTailscaleText(content) : content);
            tvUrl.setTextSize(12f);
            tvUrl.setTypeface(Typeface.MONOSPACE);
            tvUrl.setTextColor(colTextSecondary);
            tvUrl.setGravity(Gravity.CENTER);
            tvUrl.setTextIsSelectable(true);
            LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            uLp.topMargin = dp(12);
            box.addView(tvUrl, uLp);

            showCentered(new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setView(box)
                    .setPositiveButton(getString(R.string.btn_copy), (d, w) -> copyText("oauth_mcp_url", content))
                    .setNegativeButton(getString(R.string.btn_close), null)
                    .create());
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.toast_qr_fail, e.getMessage()), Toast.LENGTH_SHORT).show();
        }
    }

    private void buildOAuthCards(LinearLayout root) {
        LinearLayout cardOAuth = makeCard(root, null);

        // Clean header row: Title + live pairing status pill
        LinearLayout oaHdr = new LinearLayout(this);
        oaHdr.setOrientation(LinearLayout.HORIZONTAL);
        oaHdr.setGravity(Gravity.CENTER_VERTICAL);
        cardOAuth.addView(oaHdr, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvOaTitle = new TextView(this);
        tvOaTitle.setText(getString(R.string.card_oauth));
        tvOaTitle.setTextSize(15.5f);
        tvOaTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvOaTitle.setTextColor(colTextPrimary);
        oaHdr.addView(tvOaTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        tvOAuthStatusBadge = new TextView(this);
        tvOAuthStatusBadge.setTextSize(11f);
        tvOAuthStatusBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvOAuthStatusBadge.setSingleLine(true);
        tvOAuthStatusBadge.setPadding(dp(9), dp(4), dp(9), dp(4));
        oaHdr.addView(tvOAuthStatusBadge);

        // Compact metadata subtitle (clients & tokens + PKCE)
        tvOAuthCountBadge = new TextView(this);
        tvOAuthCountBadge.setTextSize(12f);
        tvOAuthCountBadge.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams cntLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cntLp.topMargin = dp(4);
        cardOAuth.addView(tvOAuthCountBadge, cntLp);

        // Hidden legacy field ref
        tvOAuthInfo = new TextView(this);
        tvOAuthInfo.setVisibility(View.GONE);
        cardOAuth.addView(tvOAuthInfo);

        // Tappable MCP URL copy chip + compact QR icon button
        LinearLayout mcpUrlRow = new LinearLayout(this);
        mcpUrlRow.setOrientation(LinearLayout.HORIZONTAL);
        mcpUrlRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mRowLp.topMargin = dp(10);
        cardOAuth.addView(mcpUrlRow, mRowLp);

        tvOAuthUrlChip = new TextView(this);
        tvOAuthUrlChip.setTextSize(12f);
        tvOAuthUrlChip.setTypeface(Typeface.MONOSPACE);
        tvOAuthUrlChip.setTextColor(colPrimary);
        tvOAuthUrlChip.setSingleLine(true);
        tvOAuthUrlChip.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        tvOAuthUrlChip.setGravity(Gravity.CENTER_VERTICAL);
        tvOAuthUrlChip.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable urlBg = new GradientDrawable();
        urlBg.setCornerRadius(dp(12));
        urlBg.setColor(colSurfaceAlt);
        urlBg.setStroke(dp(1), colOutline);
        tvOAuthUrlChip.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), urlBg, urlBg));
        tvOAuthUrlChip.setOnClickListener(v -> copyText("oauth_mcp_url", resolveCurrentMcpUrl()));
        LinearLayout.LayoutParams uChipLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        uChipLp.rightMargin = dp(8);
        mcpUrlRow.addView(tvOAuthUrlChip, uChipLp);

        android.widget.ImageView btnQrOAuthMcp = new android.widget.ImageView(this);
        btnQrOAuthMcp.setContentDescription(getString(R.string.desc_mcp_url_qr));
        btnQrOAuthMcp.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        btnQrOAuthMcp.setImageResource(R.drawable.ic_qr_code);
        btnQrOAuthMcp.setColorFilter(colOnTonal);
        GradientDrawable qrBg = new GradientDrawable();
        qrBg.setCornerRadius(dp(12));
        qrBg.setColor(colTonalBg);
        btnQrOAuthMcp.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), qrBg, qrBg));
        btnQrOAuthMcp.setOnClickListener(v -> showQrCodeDialog(getString(R.string.title_mcp_url_qr), resolveCurrentMcpUrl()));
        mcpUrlRow.addView(btnQrOAuthMcp, new LinearLayout.LayoutParams(dp(42), dp(42)));

        // Primary CTA: Copy AI OAuth pairing prompt (compact height matching secondary row)
        Button btnCopyOAuthPrompt = makeBalancedPillButton(getString(R.string.btn_copy_oauth_prompt), Style.FILLED, true);
        LinearLayout.LayoutParams oaPromptLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        oaPromptLp.topMargin = dp(10);
        cardOAuth.addView(btnCopyOAuthPrompt, oaPromptLp);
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

        // Secondary 2-column compact action row: Generate OTP | Open /verify
        LinearLayout secRow = new LinearLayout(this);
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams secLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        secLp.topMargin = dp(8);
        cardOAuth.addView(secRow, secLp);

        Button btnOAuthGenOtp = makeBalancedPillButton(getString(R.string.btn_oauth_gen_otp), Style.TONAL, false);
        btnOAuthGenOtp.setOnClickListener(v -> {
            String code = auth.generatePairingOtp();
            copyText("pairing_otp", code);
            refreshUi();
        });
        LinearLayout.LayoutParams o1Lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        o1Lp.rightMargin = dp(6);
        secRow.addView(btnOAuthGenOtp, o1Lp);

        Button btnOpenVerify = makeBalancedPillButton(getString(R.string.btn_oauth_open_verify), Style.OUTLINED, false);
        btnOpenVerify.setOnClickListener(v -> {
            String baseUrl = resolveBaseUrl(TsnetBridge.getStatus());
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(baseUrl + "/verify")));
            } catch (Throwable t) {
                copyText("oauth_verify_url", baseUrl + "/verify");
            }
        });
        secRow.addView(btnOpenVerify, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // Policy card with balanced 2-column bottom row
        LinearLayout cardOAuthPolicy = makeCard(root, getString(R.string.card_oauth_policy));
        segOAuthTtl = makeSegmentedSection(
                cardOAuthPolicy,
                getString(R.string.label_oauth_ttl),
                new String[]{getString(R.string.opt_ttl_1h_30d), getString(R.string.opt_ttl_24h_90d), getString(R.string.opt_ttl_15m_7d)},
                new String[]{
                        OAuthManager.PRESET_STANDARD,
                        OAuthManager.PRESET_BALANCED,
                        OAuthManager.PRESET_STRICT
                },
                tag -> {
                    OAuthManager.setTtlPreset(this, tag);
                    Toast.makeText(this, getString(R.string.toast_oauth_ttl_changed), Toast.LENGTH_SHORT).show();
                    refreshUi();
                });

        LinearLayout polRow = new LinearLayout(this);
        polRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams polLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        polLp.topMargin = dp(10);
        cardOAuthPolicy.addView(polRow, polLp);

        Button btnClearOAuthClients = makeBalancedPillButton(getString(R.string.btn_clear_oauth_clients), Style.TONAL, false);
        btnClearOAuthClients.setOnClickListener(v -> {
            int removed = OAuthManager.getInstance(this).clearAllClients();
            refreshUi();
            Toast.makeText(this, getString(R.string.toast_cleared_oauth_clients, removed), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams p1Lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        p1Lp.rightMargin = dp(6);
        polRow.addView(btnClearOAuthClients, p1Lp);

        Button btnRevokeOAuth = makeBalancedPillButton(getString(R.string.btn_revoke_oauth), Style.DANGER, false);
        btnRevokeOAuth.setOnClickListener(v -> {
            OAuthManager.getInstance(this).revokeAllTokens();
            ScreenLeaseManager.getInstance().clearAll();
            lastSessionsSignature = null;
            refreshUi();
            Toast.makeText(this, getString(R.string.toast_revoked_oauth), Toast.LENGTH_SHORT).show();
        });
        polRow.addView(btnRevokeOAuth, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    }

    // Tab 3: 권한설정
    private View buildTabPermissions() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardLang = makeCard(root, getString(R.string.lang_section_title));
        String curLang = AppLanguage.get(this);
        LinearLayout segLang = makeSegmentedSection(
                cardLang,
                "",
                new String[]{getString(R.string.lang_system), getString(R.string.lang_ko), getString(R.string.lang_en)},
                new String[]{AppLanguage.SYSTEM, AppLanguage.KOREAN, AppLanguage.ENGLISH},
                tag -> {
                    if (!tag.equals(AppLanguage.get(this))) {
                        AppLanguage.set(this, tag);
                        recreate();
                    }
                });
        setSelectedSegmentByTag(segLang, curLang);

        LinearLayout cardPerms = makeCard(root, getString(R.string.card_perms));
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

        Button btnA11y = makeGridButton(permRow1, getString(R.string.btn_a11y_settings), Style.OUTLINED, false);
        btnA11y.setOnClickListener(v -> PermissionGuideActivity.launch(this, PermissionGuideActivity.KIND_ACCESSIBILITY));

        Button btnNoti = makeGridButton(permRow1, getString(R.string.btn_noti_access), Style.OUTLINED, true);
        btnNoti.setOnClickListener(v -> PermissionGuideActivity.launch(this, PermissionGuideActivity.KIND_NOTIFICATION));

        LinearLayout permRow2 = new LinearLayout(this);
        permRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pr2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pr2Lp.topMargin = dp(8);
        cardPerms.addView(permRow2, pr2Lp);

        Button btnOverlay = makeGridButton(permRow2, getString(R.string.btn_overlay_pip), Style.OUTLINED, false);
        btnOverlay.setOnClickListener(v -> PermissionGuideActivity.launch(this, PermissionGuideActivity.KIND_OVERLAY));

        Button btnShizuku = makeGridButton(permRow2, getString(R.string.btn_shizuku_perm), Style.TONAL, true);
        if (McpToolConfig.isLiteFlavor(this)) {
            btnShizuku.setVisibility(View.GONE);
        }
        btnShizuku.setOnClickListener(v -> {
            if (!ShizukuBridge.isAvailable()) {
                Toast.makeText(this, getString(R.string.toast_shizuku_not_running), Toast.LENGTH_SHORT).show();
                return;
            }
            if (ShizukuBridge.hasPermission()) {
                Toast.makeText(this, getString(R.string.toast_shizuku_already_granted), Toast.LENGTH_SHORT).show();
            } else {
                ShizukuBridge.requestPermission(101);
            }
            handler.postDelayed(this::refreshUi, 400L);
        });

        btnBatteryOpt = makeMaterialButton(cardPerms, getString(R.string.btn_battery_opt_check), Style.OUTLINED);
        btnBatteryOpt.setOnClickListener(v -> requestBatteryOptimizationExemption());

        Button btnRestricted = makeMaterialButton(cardPerms, getString(R.string.btn_restricted_settings_guide), Style.OUTLINED);
        btnRestricted.setOnClickListener(v -> {
            Toast.makeText(this, R.string.toast_restricted_settings_hint, Toast.LENGTH_LONG).show();
            try {
                Intent appInfo = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(appInfo);
            } catch (Throwable ignored) {
            }
        });

        Button btnGrantExt = makeMaterialButton(cardPerms, getString(R.string.btn_grant_ext_perms), Style.TONAL);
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
                Toast.makeText(this, getString(R.string.toast_ext_already_granted), Toast.LENGTH_SHORT).show();
                refreshUi();
                return;
            }
            btnGrantExt.setEnabled(false);
            btnGrantExt.setText(getString(R.string.btn_granting_ext_perms));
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
                    btnGrantExt.setText(getString(R.string.btn_grant_ext_perms));
                    refreshUi();
                    if (stillMissing.isEmpty()) {
                        Toast.makeText(this, getString(R.string.toast_ext_done_fmt, finalGranted, perms.length), Toast.LENGTH_SHORT).show();
                    } else if (usedShizuku) {
                        Toast.makeText(this, getString(R.string.toast_ext_partial_fmt, finalGranted, perms.length), Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, getString(R.string.toast_shizuku_popup), Toast.LENGTH_SHORT).show();
                        requestPermissions(stillMissing.toArray(new String[0]), 201);
                    }
                });
            }).start();
        });

        if (!McpToolConfig.isLiteFlavor(this)) {
            LinearLayout cardShizukuAuth = makeCard(root, getString(R.string.card_shizuku_auth));
            TextView tvShizukuTokenHint = makeBodyText(cardShizukuAuth, 12.5f, false);
            tvShizukuTokenHint.setText(getString(R.string.hint_shizuku_auth_desc));
            EditText etShizukuToken = makeOutlinedInput(cardShizukuAuth, getString(R.string.hint_shizuku_auth_input), true);
            etShizukuToken.setText(ShizukuBridge.getShizukuAuthToken(this));
            Button btnSaveShizukuToken = makeMaterialButton(cardShizukuAuth, getString(R.string.btn_save_shizuku_token), Style.TONAL);
            btnSaveShizukuToken.setOnClickListener(v -> {
                String tok = etShizukuToken.getText() != null ? etShizukuToken.getText().toString().trim() : "";
                ShizukuBridge.setShizukuAuthToken(this, tok);
                Toast.makeText(this,
                        getString(tok.isEmpty() ? R.string.toast_shizuku_token_deleted : R.string.toast_shizuku_token_saved),
                        Toast.LENGTH_SHORT).show();
            });
        }

        LinearLayout cardWadb = makeCard(root, getString(R.string.card_wadb));
        tvWadbStatus = makeBodyText(cardWadb, 12.5f, false);
        Button btnStartWadbPair = makeMaterialButton(cardWadb, getString(R.string.btn_wadb_pair), Style.TONAL);
        btnStartWadbPair.setOnClickListener(v -> {
            WadbWatchdog.getInstance().startPairingFlow(this);
            Toast.makeText(this,
                    getString(R.string.wadb_hint),
                    Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
            } catch (Throwable ignored) {
            }
        });

        LinearLayout cardWebhook = makeCard(root, getString(R.string.card_webhook));
        tvWebhookStatus = makeBodyText(cardWebhook, 12.5f, false);
        EditText etWebhookUrl = makeOutlinedInput(cardWebhook, getString(R.string.hint_webhook_url), false);
        etWebhookUrl.setText(WebhookDispatcher.getUrl(this));
        EditText etWebhookSecret = makeOutlinedInput(cardWebhook, getString(R.string.hint_webhook_secret), true);
        etWebhookSecret.setText(WebhookDispatcher.getSecret(this));

        final String[] webhookPkgsRef = new String[]{WebhookDispatcher.getAllowedPackages(this)};
        Button btnPickWebhookApps = makeMaterialButton(cardWebhook, "", Style.OUTLINED);
        Runnable updateWebhookPickLabel = () -> {
            java.util.List<String> cur = parseCsvPackages(webhookPkgsRef[0]);
            if (cur.isEmpty()) {
                btnPickWebhookApps.setText(getString(R.string.btn_webhook_pick_apps_all));
            } else {
                btnPickWebhookApps.setText(getString(R.string.btn_webhook_pick_apps_count, cur.size()));
            }
        };
        updateWebhookPickLabel.run();
        btnPickWebhookApps.setOnClickListener(v -> showWebhookAppPickerDialog(webhookPkgsRef, updateWebhookPickLabel));

        LinearLayout whActionRow = new LinearLayout(this);
        whActionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams whRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        whRowLp.topMargin = dp(8);
        whActionRow.setLayoutParams(whRowLp);

        Button btnSaveWebhook = makeBalancedPillButton(getString(R.string.btn_save_webhook), Style.TONAL, false);
        LinearLayout.LayoutParams w1Lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        w1Lp.rightMargin = dp(4);
        btnSaveWebhook.setOnClickListener(v -> {
            String u = etWebhookUrl.getText().toString().trim();
            if (!u.isEmpty() && !WebhookDispatcher.isSafeWebhookUrl(u)) {
                Toast.makeText(this, getString(R.string.toast_webhook_invalid_url), Toast.LENGTH_LONG).show();
                return;
            }
            WebhookDispatcher.saveConfig(this, u,
                    etWebhookSecret.getText().toString(),
                    webhookPkgsRef[0]);
            Toast.makeText(this, getString(R.string.toast_webhook_saved), Toast.LENGTH_SHORT).show();
            refreshUi();
        });

        Button btnTestWebhook = makeBalancedPillButton(getString(R.string.btn_test_webhook), Style.OUTLINED, false);
        LinearLayout.LayoutParams w2Lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        w2Lp.leftMargin = dp(4);
        btnTestWebhook.setOnClickListener(v -> {
            String u = etWebhookUrl.getText().toString().trim();
            if (u.isEmpty()) {
                Toast.makeText(this, getString(R.string.toast_webhook_enter_url), Toast.LENGTH_SHORT).show();
                return;
            }
            WebhookDispatcher.saveConfig(this, u,
                    etWebhookSecret.getText().toString(),
                    webhookPkgsRef[0]);
            WebhookDispatcher.sendTest(this, () -> handler.post(() -> {
                refreshUi();
                Toast.makeText(this, getString(R.string.toast_webhook_test_fmt, WebhookDispatcher.getLastStatusSummary()),
                        Toast.LENGTH_SHORT).show();
            }));
        });

        whActionRow.addView(btnSaveWebhook, w1Lp);
        whActionRow.addView(btnTestWebhook, w2Lp);
        cardWebhook.addView(whActionRow);

        return page;
    }

    private boolean isMaskTailscaleUrlEnabled() {
        return uiPrefs != null && uiPrefs.getBoolean(PREF_MASK_TAILSCALE_URL, false);
    }

    private boolean isMaskSimplifyLogsEnabled() {
        return uiPrefs != null && uiPrefs.getBoolean(PREF_MASK_SIMPLIFY_LOGS, false);
    }

    private void addPrivacyToggleRow(LinearLayout parent, String title, String desc,
                                     boolean initialChecked, java.util.function.Consumer<Boolean> onChanged) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(colSurfaceAlt);
        bg.setStroke(dp(1), colOutline);
        row.setBackground(bg);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(6);
        row.setLayoutParams(rowLp);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(13.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(colTextPrimary);
        textCol.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(desc);
        tvDesc.setTextSize(11.5f);
        tvDesc.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(2);
        textCol.addView(tvDesc, dLp);

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textLp.rightMargin = dp(10);
        row.addView(textCol, textLp);

        Switch sw = new Switch(this);
        styleMaterialSwitch(sw);
        sw.setChecked(initialChecked);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (onChanged != null) onChanged.accept(isChecked);
        });
        row.addView(sw);
        row.setOnClickListener(v -> sw.toggle());
        parent.addView(row);
    }

    private static String maskTailscaleText(String text) {
        if (text == null || text.isEmpty()) return "";
        String out = PAT_TS_LOGIN.matcher(text).replaceAll("https://login.tailscale.com/••••");
        out = PAT_TS_URL.matcher(out).replaceAll("$1••••••••.ts.net");
        out = PAT_TS_HOST.matcher(out).replaceAll("••••••••.ts.net");
        return out;
    }

    private static String formatLogLineForDisplay(String raw, boolean maskTailscale, boolean simplifyLogs) {
        if (raw == null || raw.isEmpty()) return "";
        if (!maskTailscale && !simplifyLogs) return raw;
        String out = raw;
        if (simplifyLogs) {
            int pipeIdx = out.indexOf(" | ");
            if (pipeIdx > 0) {
                String tail = out.substring(pipeIdx + 3);
                if (tail.contains("url=") || tail.contains("from=") || tail.contains("ts=") || tail.contains("ua=")) {
                    out = out.substring(0, pipeIdx);
                }
            }
            out = maskTailscaleText(out);
            out = PAT_TSKEY.matcher(out).replaceAll("tskey-••••");
            out = PAT_BEARER.matcher(out).replaceAll("$1••••");
            out = PAT_SECRET_KV.matcher(out).replaceAll("$1••••");
            out = PAT_EMAIL.matcher(out).replaceAll("•••@•••");
            out = PAT_IPV4.matcher(out).replaceAll("•••.•••.•••.•••");
            out = PAT_LONG_HEX.matcher(out).replaceAll("••••");
            out = PAT_QUOTED_SENSITIVE.matcher(out).replaceAll("$1•••$3");
            if (out.length() > 110) {
                out = out.substring(0, 107) + "...";
            }
        } else if (maskTailscale) {
            out = maskTailscaleText(out);
        }
        return out;
    }

    // Tab 4-0: 즐겨찾기 루틴
    private View buildTabFavoriteRoutines() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardFav = makeCard(root, getString(R.string.card_favorites));
        tvFavoritesSummary = makeBodyText(cardFav, 12.5f, false);
        tvFavoritesSummary.setTextIsSelectable(false);
        tvFavoritesSummary.setFocusable(false);
        tvFavoritesSummary.setTextColor(colTextSecondary);
        tvFavoritesSummary.setSingleLine(true);

        etFavoriteSearch = makeOutlinedInput(cardFav, getString(R.string.hint_routine_search), false);
        etFavoriteSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                lastFavoritesSignature = null;
                refreshFavoriteRoutinesCard();
            }
        });

        favoritesContainer = new LinearLayout(this);
        favoritesContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(8);
        cardFav.addView(favoritesContainer, fLp);

        return page;
    }

    // Tab 4-Store: 루틴 스토어 (즐겨찾기 다음 탭)
    private View buildTabRoutineStore() {
        RoutineStoreUiHelper.PullRefreshScrollView page = new RoutineStoreUiHelper.PullRefreshScrollView(this);
        page.setFillViewport(false);
        page.setClipToPadding(false);
        int topPad = dp(4);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), topPad, dp(16), dp(76) + navBarBottomInset);
        tabScrollRoots.add(root);
        tabScrollTopPads.add(topPad);
        tabScrollIsComposite.add(true);
        page.addView(root, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        routineStoreTabLoader = RoutineStoreUiHelper.populateStoreTab(this, isDark, page, root, () -> {
            lastAutomationsSignature = null;
            refreshAutomationsCard();
            refreshUi();
        });
        return page;
    }

    // Tab 4: 자동화 루틴
    private View buildTabAutomations() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        svAutomations = page;
        LinearLayout root = holder[0];

        LinearLayout cardAuto = makeCard(root, getString(R.string.card_routines));
        LinearLayout autoSummaryRow = new LinearLayout(this);
        autoSummaryRow.setOrientation(LinearLayout.HORIZONTAL);
        autoSummaryRow.setGravity(Gravity.CENTER_VERTICAL);
        tvAutomationsSummary = new TextView(this);
        tvAutomationsSummary.setTextSize(12.5f);
        tvAutomationsSummary.setTextColor(colTextSecondary);
        autoSummaryRow.addView(tvAutomationsSummary, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button btnImportRoutine = makeCompactPillButton(getString(R.string.btn_import_short), Style.OUTLINED);
        btnImportRoutine.setOnClickListener(v -> showImportSourceDialog(false));
        LinearLayout.LayoutParams impLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        impLp.leftMargin = dp(8);
        autoSummaryRow.addView(btnImportRoutine, impLp);
        cardAuto.addView(autoSummaryRow);
        etAutomationSearch = makeOutlinedInput(cardAuto, getString(R.string.hint_routine_search), false);
        etAutomationSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                lastAutomationsSignature = null;
                refreshAutomationsCard();
            }
        });
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(6);
        btnFilterAllRoutines = makeCompactPillButton(getString(R.string.btn_filter_all), Style.FILLED);
        btnFilterRunningRoutines = makeCompactPillButton(getString(R.string.btn_filter_running_only), Style.OUTLINED);
        btnAutomationsStop = makeCompactPillButton(getString(R.string.btn_stop), Style.OUTLINED);
        for (Button fb : new Button[]{btnFilterAllRoutines, btnFilterRunningRoutines, btnAutomationsStop}) {
            fb.setSingleLine(true);
            fb.setEllipsize(android.text.TextUtils.TruncateAt.END);
            fb.setPadding(dp(6), dp(6), dp(6), dp(6));
        }
        btnAutomationsStop.setEnabled(false);
        btnAutomationsStop.setAlpha(0.42f);

        LinearLayout.LayoutParams fp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        fp1.rightMargin = dp(6);
        LinearLayout.LayoutParams fp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        fp2.rightMargin = dp(6);
        filterRow.addView(btnFilterAllRoutines, fp1);
        filterRow.addView(btnFilterRunningRoutines, fp2);
        filterRow.addView(btnAutomationsStop, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnFilterAllRoutines.setOnClickListener(v -> {
            if (!filterRunningRoutinesOnly) return;
            filterRunningRoutinesOnly = false;
            lastAutomationsSignature = null;
            refreshAutomationsCard();
        });
        btnFilterRunningRoutines.setOnClickListener(v -> {
            if (filterRunningRoutinesOnly) return;
            filterRunningRoutinesOnly = true;
            lastAutomationsSignature = null;
            refreshAutomationsCard();
        });
        btnAutomationsStop.setOnClickListener(v -> {
            if (!ScriptRunner.isRunning()) return;
            String rid = ScriptRunner.getActiveRoutineId();
            AutomationStore.Routine activeR = !rid.isEmpty() ? AutomationStore.getById(this, rid) : null;
            confirmStopRunningRoutine(activeR != null ? activeR.name : "");
        });
        cardAuto.addView(filterRow, fLp);

        automationsContainer = new LinearLayout(this);
        automationsContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(8);
        cardAuto.addView(automationsContainer, aLp);

        return page;
    }

    // Tab 4-2: 자동화 · 루틴 설정
    private View buildTabRoutineSettings() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout card = makeCard(root, getString(R.string.card_routine_tool_guard));

        TextView tvIntro = new TextView(this);
        tvIntro.setText(getString(R.string.routine_tool_guard_desc));
        tvIntro.setTextSize(12.5f);
        tvIntro.setTextColor(colTextSecondary);
        tvIntro.setLineSpacing(dp(2), 1.0f);
        card.addView(tvIntro);

        // Status summary + Reset defaults row
        LinearLayout summaryRow = new LinearLayout(this);
        summaryRow.setOrientation(LinearLayout.HORIZONTAL);
        summaryRow.setGravity(Gravity.CENTER_VERTICAL);
        summaryRow.setPadding(dp(12), dp(8), dp(10), dp(8));
        GradientDrawable sumBg = new GradientDrawable();
        sumBg.setCornerRadius(dp(12));
        sumBg.setColor(colSurfaceAlt);
        sumBg.setStroke(dp(1), colOutline);
        summaryRow.setBackground(sumBg);
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(10);
        sumLp.bottomMargin = dp(6);
        card.addView(summaryRow, sumLp);

        TextView tvSummary = new TextView(this);
        tvSummary.setTextSize(12.5f);
        tvSummary.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvSummary.setTextColor(colTextPrimary);
        summaryRow.addView(tvSummary, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnReset = new TextView(this);
        btnReset.setText(getString(R.string.routine_tool_guard_reset));
        btnReset.setTextSize(11.5f);
        btnReset.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        btnReset.setTextColor(colPrimary);
        btnReset.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable rstBg = new GradientDrawable();
        rstBg.setCornerRadius(dp(10));
        rstBg.setColor(isDark ? 0x1A38BDF8 : 0x122563EB);
        rstBg.setStroke(dp(1), isDark ? 0x4438BDF8 : 0x332563EB);
        btnReset.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), rstBg, rstBg));
        summaryRow.addView(btnReset);

        // Index McpToolConfig metadata for localized labels & descriptions
        java.util.Map<String, McpToolConfig.ToolInfo> toolMeta = new java.util.HashMap<>();
        for (McpToolConfig.ToolInfo info : McpToolConfig.getAllTools()) {
            toolMeta.put(info.name, info);
        }

        final java.util.Map<String, Switch> switchMap = new java.util.LinkedHashMap<>();
        final boolean[] bulkUpdating = new boolean[]{false};

        Runnable updateSummary = () -> {
            int allowed = ScriptToolGuardConfig.getAllowedCount(this);
            int total = ScriptToolGuardConfig.getTotalManagedCount();
            tvSummary.setText(getString(R.string.routine_tool_guard_summary, allowed, total, total - allowed));
        };
        updateSummary.run();

        String[] categories = new String[]{
                ScriptToolGuardConfig.CAT_SCHEDULE,
                ScriptToolGuardConfig.CAT_ROUTINE,
                ScriptToolGuardConfig.CAT_VAULT
        };
        int[] categoryLabels = new int[]{
                R.string.routine_tool_guard_cat_schedule,
                R.string.routine_tool_guard_cat_routine,
                R.string.routine_tool_guard_cat_vault
        };

        for (int cIdx = 0; cIdx < categories.length; cIdx++) {
            String cat = categories[cIdx];
            TextView tvCat = new TextView(this);
            tvCat.setText(getString(categoryLabels[cIdx]));
            tvCat.setTextSize(12f);
            tvCat.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvCat.setTextColor(colPrimary);
            LinearLayout.LayoutParams catLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            catLp.topMargin = dp(cIdx == 0 ? 8 : 14);
            catLp.bottomMargin = dp(2);
            card.addView(tvCat, catLp);

            for (ScriptToolGuardConfig.GuardedTool gt : ScriptToolGuardConfig.getManagedTools()) {
                if (!cat.equals(gt.category)) continue;

                McpToolConfig.ToolInfo meta = toolMeta.get(gt.name);
                final String labelText = (meta != null) ? getString(meta.labelRes) : gt.name;
                String descText = (meta != null) ? getString(meta.descriptionRes) : "";
                if ("a11y_automation_run".equals(gt.name)) {
                    descText = descText.isEmpty()
                            ? getString(R.string.routine_tool_guard_hint_run_routine)
                            : descText + "\n" + getString(R.string.routine_tool_guard_hint_run_routine);
                }

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(10), dp(10));
                GradientDrawable rowBg = new GradientDrawable();
                rowBg.setCornerRadius(dp(12));
                rowBg.setColor(colSurfaceAlt);
                rowBg.setStroke(dp(1), colOutline);
                row.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), rowBg, rowBg));
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rowLp.topMargin = dp(6);
                row.setLayoutParams(rowLp);

                LinearLayout textCol = new LinearLayout(this);
                textCol.setOrientation(LinearLayout.VERTICAL);

                LinearLayout titleLine = new LinearLayout(this);
                titleLine.setOrientation(LinearLayout.HORIZONTAL);
                titleLine.setGravity(Gravity.CENTER_VERTICAL);

                TextView tvTitle = new TextView(this);
                tvTitle.setText(labelText);
                tvTitle.setTextSize(13.5f);
                tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tvTitle.setTextColor(colTextPrimary);
                titleLine.addView(tvTitle);

                TextView badge = new TextView(this);
                badge.setText(getString(gt.defaultAllowed
                        ? R.string.routine_tool_guard_badge_default_on
                        : R.string.routine_tool_guard_badge_default_off));
                badge.setTextSize(10f);
                badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                badge.setTextColor(gt.defaultAllowed ? colPrimary : colTextSecondary);
                badge.setPadding(dp(6), dp(2), dp(6), dp(2));
                GradientDrawable bBg = new GradientDrawable();
                bBg.setCornerRadius(dp(8));
                bBg.setColor(gt.defaultAllowed
                        ? (isDark ? 0x2238BDF8 : 0x162563EB)
                        : (isDark ? 0x16FFFFFF : 0x100F172A));
                badge.setBackground(bBg);
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                bLp.leftMargin = dp(6);
                titleLine.addView(badge, bLp);

                textCol.addView(titleLine);

                TextView tvToolId = new TextView(this);
                tvToolId.setText(gt.name);
                tvToolId.setTextSize(11f);
                tvToolId.setTypeface(Typeface.MONOSPACE);
                tvToolId.setTextColor(colTextSecondary);
                LinearLayout.LayoutParams idLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                idLp.topMargin = dp(2);
                textCol.addView(tvToolId, idLp);

                if (!descText.isEmpty()) {
                    TextView tvDesc = new TextView(this);
                    tvDesc.setText(descText);
                    tvDesc.setTextSize(11.5f);
                    tvDesc.setTextColor(colTextSecondary);
                    tvDesc.setLineSpacing(dp(1), 1.0f);
                    LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    dLp.topMargin = dp(3);
                    textCol.addView(tvDesc, dLp);
                }

                LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                textLp.rightMargin = dp(10);
                row.addView(textCol, textLp);

                Switch sw = new Switch(this);
                styleMaterialSwitch(sw);
                sw.setChecked(ScriptToolGuardConfig.isToolAllowedInScript(this, gt.name));
                sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    if (bulkUpdating[0]) return;
                    ScriptToolGuardConfig.setToolAllowedInScript(this, gt.name, isChecked);
                    updateSummary.run();
                    Toast.makeText(this,
                            getString(R.string.toast_routine_guard_updated,
                                    labelText,
                                    getString(isChecked ? R.string.routine_tool_guard_state_allow : R.string.routine_tool_guard_state_block)),
                            Toast.LENGTH_SHORT).show();
                });
                row.addView(sw);
                row.setOnClickListener(v -> sw.toggle());
                switchMap.put(gt.name, sw);
                card.addView(row);
            }
        }

        btnReset.setOnClickListener(v -> {
            ScriptToolGuardConfig.resetToDefaults(this);
            bulkUpdating[0] = true;
            try {
                for (java.util.Map.Entry<String, Switch> entry : switchMap.entrySet()) {
                    entry.getValue().setChecked(ScriptToolGuardConfig.isToolAllowedInScript(this, entry.getKey()));
                }
            } finally {
                bulkUpdating[0] = false;
            }
            updateSummary.run();
            Toast.makeText(this, getString(R.string.toast_routine_guard_reset), Toast.LENGTH_SHORT).show();
        });

        return page;
    }

    // Tab 5: 예약작업
    private View buildTabScheduledTasks() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardScheduled = makeCard(root, getString(R.string.card_scheduled));
        tvScheduledTasksSummary = makeBodyText(cardScheduled, 12.5f, false);
        tvScheduledTasksSummary.setTextIsSelectable(false);
        tvScheduledTasksSummary.setFocusable(false);
        tvScheduledTasksSummary.setTextColor(colTextSecondary);
        tvScheduledTasksSummary.setSingleLine(true);

        LinearLayout schedBtnRow = new LinearLayout(this);
        schedBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        schedBtnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams sbrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sbrLp.topMargin = dp(8);
        schedBtnRow.setLayoutParams(sbrLp);

        Button btnAddSched = makeCompactPillButton(getString(R.string.btn_add_sched), Style.FILLED);
        btnAddSched.setOnClickListener(v -> showEditScheduledTaskDialog(null));
        LinearLayout.LayoutParams addSchedLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        addSchedLp.rightMargin = dp(6);
        schedBtnRow.addView(btnAddSched, addSchedLp);

        Button btnSchedLogs = makeCompactPillButton(getString(R.string.btn_view_logs), Style.TONAL);
        btnSchedLogs.setOnClickListener(v -> openLogsTabWithFilter(2));
        LinearLayout.LayoutParams logSchedLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        logSchedLp.rightMargin = dp(6);
        schedBtnRow.addView(btnSchedLogs, logSchedLp);

        Button btnImportSched = makeCompactPillButton(getString(R.string.btn_import_short), Style.OUTLINED);
        btnImportSched.setOnClickListener(v -> showImportSourceDialog(false));
        LinearLayout.LayoutParams impSchedLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        schedBtnRow.addView(btnImportSched, impSchedLp);
        cardScheduled.addView(schedBtnRow);
        etScheduledSearch = makeOutlinedInput(cardScheduled, getString(R.string.hint_sched_search), false);
        etScheduledSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                lastScheduledTasksSignature = null;
                refreshScheduledTasksCard();
            }
        });
        scheduledTasksContainer = new LinearLayout(this);
        scheduledTasksContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams schedLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        schedLp.topMargin = dp(8);
        cardScheduled.addView(scheduledTasksContainer, schedLp);

        return page;
    }

    // Tab 6: 자동화 · 트리거
    private View buildTabNotificationTriggers() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardTriggers = makeCard(root, getString(R.string.card_triggers));
        tvNotificationTriggersSummary = makeBodyText(cardTriggers, 12.5f, false);
        tvNotificationTriggersSummary.setTextIsSelectable(false);
        tvNotificationTriggersSummary.setFocusable(false);
        tvNotificationTriggersSummary.setTextColor(colTextSecondary);
        tvNotificationTriggersSummary.setSingleLine(true);

        LinearLayout trigBtnRow = new LinearLayout(this);
        trigBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        trigBtnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tbrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tbrLp.topMargin = dp(8);
        trigBtnRow.setLayoutParams(tbrLp);

        Button btnAddTrigger = makeCompactPillButton(getString(R.string.btn_add_trigger), Style.FILLED);
        btnAddTrigger.setOnClickListener(v -> showEditTriggerDialog(null));
        LinearLayout.LayoutParams addTrigLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        addTrigLp.rightMargin = dp(6);
        trigBtnRow.addView(btnAddTrigger, addTrigLp);

        Button btnTrigLogs = makeCompactPillButton(getString(R.string.btn_view_logs), Style.TONAL);
        btnTrigLogs.setOnClickListener(v -> openLogsTabWithFilter(3));
        LinearLayout.LayoutParams logTrigLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        logTrigLp.rightMargin = dp(6);
        trigBtnRow.addView(btnTrigLogs, logTrigLp);

        Button btnImportTrigger = makeCompactPillButton(getString(R.string.btn_import_short), Style.OUTLINED);
        btnImportTrigger.setOnClickListener(v -> showImportSourceDialog(false));
        LinearLayout.LayoutParams impTrigLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        trigBtnRow.addView(btnImportTrigger, impTrigLp);
        cardTriggers.addView(trigBtnRow);
        etTriggerSearch = makeOutlinedInput(cardTriggers, getString(R.string.hint_trigger_search), false);
        etTriggerSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                lastNotificationTriggersSignature = null;
                refreshNotificationTriggersCard();
            }
        });

        notificationTriggersContainer = new LinearLayout(this);
        notificationTriggersContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(8);
        cardTriggers.addView(notificationTriggersContainer, tLp);

        return page;
    }

    // Tab 10: 자동화 · 저장된 변수
    private View buildTabScriptVars() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardVars = makeCard(root, getString(R.string.card_script_vars));
        tvScriptVarsSummary = makeBodyText(cardVars, 12.5f, false);
        tvScriptVarsSummary.setTextIsSelectable(false);
        tvScriptVarsSummary.setFocusable(false);
        tvScriptVarsSummary.setTextColor(colTextSecondary);
        tvScriptVarsSummary.setSingleLine(true);

        LinearLayout varBtnRow = new LinearLayout(this);
        varBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        varBtnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams vbrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vbrLp.topMargin = dp(8);
        varBtnRow.setLayoutParams(vbrLp);

        Button btnAddVar = makeCompactPillButton(getString(R.string.btn_add_var), Style.FILLED);
        btnAddVar.setOnClickListener(v -> showEditScriptVarDialog(null, null));
        LinearLayout.LayoutParams addVarLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        addVarLp.rightMargin = dp(6);
        varBtnRow.addView(btnAddVar, addVarLp);

        Button btnClearVars = makeCompactPillButton(getString(R.string.btn_clear_all_vars), Style.OUTLINED);
        btnClearVars.setOnClickListener(v -> {
            int cnt = ScriptVarStore.count(this);
            if (cnt == 0) {
                Toast.makeText(this, getString(R.string.vars_empty), Toast.LENGTH_SHORT).show();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle(getString(R.string.dlg_vars_clear_title))
                    .setMessage(getString(R.string.dlg_vars_clear_msg_fmt, cnt))
                    .setPositiveButton(getString(R.string.btn_delete), (d, w) -> {
                        ScriptVarStore.clearAll(this);
                        expandedScriptVarKeys.clear();
                        lastScriptVarsSignature = null;
                        refreshScriptVarsCard();
                        Toast.makeText(this, getString(R.string.toast_var_deleted), Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(getString(R.string.btn_cancel), null)
                    .show();
        });
        LinearLayout.LayoutParams clrVarLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        varBtnRow.addView(btnClearVars, clrVarLp);
        cardVars.addView(varBtnRow);

        etScriptVarSearch = makeOutlinedInput(cardVars, getString(R.string.hint_var_search), false);
        etScriptVarSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence cs, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence cs, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable ed) {
                lastScriptVarsSignature = null;
                refreshScriptVarsCard();
            }
        });

        scriptVarsContainer = new LinearLayout(this);
        scriptVarsContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        svLp.topMargin = dp(8);
        cardVars.addView(scriptVarsContainer, svLp);

        return page;
    }

    private void refreshScriptVarsCard() {
        if (scriptVarsContainer == null || tvScriptVarsSummary == null) return;
        int totalCount = ScriptVarStore.count(this);
        long bytes = ScriptVarStore.totalBytes(this);
        String sizeText = bytes >= 1024L * 1024L
                ? String.format(java.util.Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
                : String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0);
        setTextIfChanged(tvScriptVarsSummary, getString(R.string.vars_summary_fmt, totalCount, sizeText));

        String query = etScriptVarSearch != null && etScriptVarSearch.getText() != null
                ? etScriptVarSearch.getText().toString().trim()
                : "";

        java.util.List<String> keys = ScriptVarStore.listKeys(this, query);

        StringBuilder sig = new StringBuilder();
        sig.append(ScriptVarStore.getVersion()).append('|').append(totalCount).append('|').append(query).append('|');
        for (String k : keys) {
            if (expandedScriptVarKeys.contains(k)) sig.append(k).append(',');
        }
        String newSig = sig.toString();
        if (newSig.equals(lastScriptVarsSignature)) return;
        lastScriptVarsSignature = newSig;

        scriptVarsContainer.removeAllViews();
        if (keys.isEmpty()) {
            TextView empty = makeBodyText(scriptVarsContainer, 12.5f, false);
            empty.setText(getString(totalCount == 0 ? R.string.vars_empty : R.string.vars_no_match));
            empty.setTextColor(colTextSecondary);
            empty.setPadding(dp(4), dp(8), dp(4), dp(8));
            return;
        }

        for (String key : keys) {
            final boolean isExpanded = expandedScriptVarKeys.contains(key);
            final Object valObj = isExpanded ? ScriptVarStore.getVar(this, key) : null;

            LinearLayout itemCard = new LinearLayout(this);
            itemCard.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor(isDark ? 0x16FFFFFF : 0x0A0F172A);
            bg.setStroke(dp(1), isDark ? 0x22FFFFFF : 0x180F172A);
            itemCard.setBackground(bg);
            itemCard.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = dp(8);
            itemCard.setLayoutParams(cardLp);

            // Header row: variable name ONLY + expand chevron
            LinearLayout headerRow = new LinearLayout(this);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);
            headerRow.setClickable(true);
            headerRow.setFocusable(true);

            TextView tvKey = new TextView(this);
            tvKey.setText(key);
            tvKey.setTextSize(13.5f);
            tvKey.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tvKey.setTextColor(colTextPrimary);
            tvKey.setSingleLine(true);
            tvKey.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams keyLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            headerRow.addView(tvKey, keyLp);

            android.widget.ImageView ivArrow = new android.widget.ImageView(this);
            ivArrow.setImageResource(R.drawable.ic_expand_more);
            ivArrow.setColorFilter(colTextSecondary);
            ivArrow.setRotation(isExpanded ? 180f : 0f);
            LinearLayout.LayoutParams arrowLp = new LinearLayout.LayoutParams(dp(20), dp(20));
            arrowLp.leftMargin = dp(8);
            headerRow.addView(ivArrow, arrowLp);

            headerRow.setOnClickListener(v -> {
                if (expandedScriptVarKeys.contains(key)) {
                    expandedScriptVarKeys.remove(key);
                } else {
                    expandedScriptVarKeys.add(key);
                }
                lastScriptVarsSignature = null;
                refreshScriptVarsCard();
            });
            itemCard.addView(headerRow);

            if (isExpanded) {
                String formattedVal;
                if (valObj instanceof org.json.JSONObject) {
                    try {
                        formattedVal = ((org.json.JSONObject) valObj).toString(2);
                    } catch (Exception e) {
                        formattedVal = String.valueOf(valObj);
                    }
                } else if (valObj instanceof org.json.JSONArray) {
                    try {
                        formattedVal = ((org.json.JSONArray) valObj).toString(2);
                    } catch (Exception e) {
                        formattedVal = String.valueOf(valObj);
                    }
                } else {
                    formattedVal = valObj == null ? "" : String.valueOf(valObj);
                }

                String displayVal = formattedVal.length() > 8000
                        ? formattedVal.substring(0, 8000) + "\n\n" + getString(R.string.truncation_total_chars_fmt, formattedVal.length())
                        : formattedVal;
                TextView tvVal = new TextView(this);
                tvVal.setText(displayVal);
                tvVal.setTextSize(12f);
                tvVal.setTypeface(Typeface.MONOSPACE);
                tvVal.setTextColor(colTextPrimary);
                tvVal.setTextIsSelectable(true);
                GradientDrawable valBg = new GradientDrawable();
                valBg.setCornerRadius(dp(8));
                valBg.setColor(isDark ? 0x26000000 : 0x10000000);
                tvVal.setBackground(valBg);
                tvVal.setPadding(dp(10), dp(8), dp(10), dp(8));
                LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                valLp.topMargin = dp(8);
                itemCard.addView(tvVal, valLp);

                LinearLayout actRow = new LinearLayout(this);
                actRow.setOrientation(LinearLayout.HORIZONTAL);
                actRow.setGravity(Gravity.END);
                LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                actLp.topMargin = dp(8);
                actRow.setLayoutParams(actLp);

                final String copyVal = formattedVal;
                Button btnCopy = makeCompactPillButton(getString(R.string.btn_copy), Style.TONAL);
                btnCopy.setOnClickListener(v -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText(key, copyVal));
                    }
                    Toast.makeText(this, getString(R.string.toast_var_copied), Toast.LENGTH_SHORT).show();
                });
                LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                b1Lp.rightMargin = dp(6);
                actRow.addView(btnCopy, b1Lp);

                Button btnEdit = makeCompactPillButton(getString(R.string.btn_edit), Style.OUTLINED);
                btnEdit.setOnClickListener(v -> showEditScriptVarDialog(key, copyVal));
                LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                b2Lp.rightMargin = dp(6);
                actRow.addView(btnEdit, b2Lp);

                Button btnDel = makeCompactPillButton(getString(R.string.btn_delete), Style.OUTLINED);
                btnDel.setOnClickListener(v -> new AlertDialog.Builder(this)
                        .setTitle(getString(R.string.dlg_var_delete_title))
                        .setMessage(getString(R.string.dlg_var_delete_msg_fmt, key))
                        .setPositiveButton(getString(R.string.btn_delete), (d, w) -> {
                            ScriptVarStore.delVar(this, key);
                            expandedScriptVarKeys.remove(key);
                            lastScriptVarsSignature = null;
                            refreshScriptVarsCard();
                            Toast.makeText(this, getString(R.string.toast_var_deleted), Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton(getString(R.string.btn_cancel), null)
                        .show());
                actRow.addView(btnDel);

                itemCard.addView(actRow);
            }

            scriptVarsContainer.addView(itemCard);
        }
    }

    private void showEditScriptVarDialog(String existingKey, String existingVal) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(10), dp(18), dp(4));

        EditText etKey = makeOutlinedInput(form, getString(R.string.hint_var_key), false);
        if (existingKey != null) {
            etKey.setText(existingKey);
            etKey.setEnabled(false);
        }
        EditText etVal = makeOutlinedInput(form, getString(R.string.hint_var_value), false);
        etVal.setSingleLine(false);
        etVal.setMinLines(3);
        etVal.setMaxLines(8);
        etVal.setGravity(Gravity.TOP | Gravity.START);
        etVal.setTypeface(Typeface.MONOSPACE);
        if (existingVal != null) {
            etVal.setText(existingVal);
        }

        new AlertDialog.Builder(this)
                .setTitle(getString(existingKey == null ? R.string.dlg_var_add_title : R.string.dlg_var_edit_title))
                .setView(form)
                .setPositiveButton(getString(R.string.btn_save), (d, w) -> {
                    String k = etKey.getText() != null ? etKey.getText().toString().trim() : "";
                    if (k.isEmpty()) {
                        Toast.makeText(this, getString(R.string.toast_var_key_empty), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String raw = etVal.getText() != null ? etVal.getText().toString() : "";
                    Object parsed = raw;
                    String trimmed = raw.trim();
                    if ((trimmed.startsWith("{") && trimmed.endsWith("}"))
                            || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
                        try {
                            parsed = new org.json.JSONTokener(trimmed).nextValue();
                        } catch (Exception ignored) {
                            parsed = raw;
                        }
                    }
                    ScriptVarStore.setVar(this, k, parsed);
                    expandedScriptVarKeys.add(k);
                    lastScriptVarsSignature = null;
                    refreshScriptVarsCard();
                    Toast.makeText(this, getString(R.string.toast_var_saved), Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .show();
    }

    // Tab: 자동화 · AI 기록 (AI 실행 트레이스 → goja 루틴 원클릭 변환)
    private View buildTabAiTraces() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout card = makeCard(root, getString(R.string.ai_trace_title));
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        tvAiTracesSummary = makeBodyText(topRow, 12.5f, false);
        tvAiTracesSummary.setTextColor(colTextSecondary);
        tvAiTracesSummary.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnExportJsonl = makeMaterialButton(topRow, getString(R.string.ai_trace_export_jsonl), Style.TONAL);
        btnExportJsonl.setMinHeight(dp(36));
        btnExportJsonl.setMinimumHeight(dp(36));
        btnExportJsonl.setPadding(dp(12), 0, dp(12), 0);
        btnExportJsonl.setGravity(Gravity.CENTER);
        btnExportJsonl.setIncludeFontPadding(false);
        btnExportJsonl.setSingleLine(true);
        btnExportJsonl.setTextSize(12f);
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(36));
        expLp.leftMargin = dp(8);
        btnExportJsonl.setLayoutParams(expLp);
        btnExportJsonl.setOnClickListener(v -> startExportCustomDatasetSave());

        Button btnClearAll = makeMaterialButton(topRow, getString(R.string.ai_trace_clear_all), Style.OUTLINED);
        btnClearAll.setMinHeight(dp(36));
        btnClearAll.setMinimumHeight(dp(36));
        btnClearAll.setPadding(dp(12), 0, dp(12), 0);
        btnClearAll.setGravity(Gravity.CENTER);
        btnClearAll.setIncludeFontPadding(false);
        btnClearAll.setSingleLine(true);
        btnClearAll.setTextSize(12f);
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(36));
        clrLp.leftMargin = dp(6);
        btnClearAll.setLayoutParams(clrLp);
        btnClearAll.setOnClickListener(v -> confirmClearAllAiTraces());
        card.addView(topRow);

        aiTracesListContainer = new LinearLayout(this);
        aiTracesListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = dp(10);
        card.addView(aiTracesListContainer, listLp);

        refreshAiTracesUi();
        return page;
    }

    private void refreshAiTracesUi() {
        if (aiTracesListContainer == null) return;
        List<AiTraceRecorder.TraceSession> sessions = AiTraceRecorder.listSessions(this);
        if (tvAiTracesSummary != null) {
            tvAiTracesSummary.setText(getString(R.string.ai_trace_summary_fmt, sessions.size(), AiTraceRecorder.MAX_SESSIONS));
        }
        aiTracesListContainer.removeAllViews();
        if (sessions.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.ai_trace_empty_message);
            empty.setTextSize(13f);
            empty.setTextColor(colTextSecondary);
            empty.setPadding(dp(4), dp(12), dp(4), dp(8));
            aiTracesListContainer.addView(empty);
            return;
        }
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("MM/dd HH:mm", Locale.getDefault());
        int renderLimit = Math.min(sessions.size(), 100);
        for (int i = 0; i < renderLimit; i++) {
            final AiTraceRecorder.TraceSession sess = sessions.get(i);
            LinearLayout itemCard = new LinearLayout(this);
            itemCard.setOrientation(LinearLayout.VERTICAL);
            itemCard.setPadding(dp(14), dp(12), dp(14), dp(12));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setColor(colSurfaceAlt);
            bg.setStroke(dp(1), colOutline);
            itemCard.setBackground(bg);

            TextView tvTitle = new TextView(this);
            tvTitle.setText(AiTraceRecorder.suggestRoutineTitle(sess));
            tvTitle.setTextSize(14.5f);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvTitle.setTextColor(colTextPrimary);
            itemCard.addView(tvTitle);

            TextView tvMeta = new TextView(this);
            tvMeta.setText(getString(R.string.ai_trace_meta_fmt, sess.clientName,
                    fmt.format(new Date(sess.startedMs)), sess.steps.size(), getString(R.string.ai_trace_steps),
                    getString(sess.finished ? R.string.ai_trace_complete : R.string.ai_trace_in_progress)));
            tvMeta.setTextSize(12f);
            tvMeta.setTextColor(colTextSecondary);
            LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            metaLp.topMargin = dp(2);
            itemCard.addView(tvMeta, metaLp);

            final boolean hasMoreSteps = sess.steps.size() > 4;
            final boolean isTraceExpanded = expandedTraceIds.contains(sess.id);
            final java.text.SimpleDateFormat stepTimeFmt = new java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault());
            StringBuilder preview = new StringBuilder();
            if (isTraceExpanded) {
                for (int j = 0; j < sess.steps.size(); j++) {
                    if (j > 0) preview.append("\n");
                    AiTraceRecorder.TraceStep st = sess.steps.get(j);
                    preview.append(j + 1).append(". ").append(st.summary);
                    if (st.ts > 0L) {
                        preview.append("  (").append(stepTimeFmt.format(new Date(st.ts))).append(")");
                    }
                }
            } else {
                int showCount = Math.min(4, sess.steps.size());
                for (int j = 0; j < showCount; j++) {
                    if (j > 0) preview.append(" → ");
                    preview.append(sess.steps.get(j).summary);
                }
                if (hasMoreSteps) {
                    preview.append(" … (+").append(sess.steps.size() - showCount).append(")");
                }
            }
            TextView tvPreview = new TextView(this);
            tvPreview.setText(preview.toString());
            tvPreview.setTextSize(12f);
            tvPreview.setTextColor(colTextPrimary);
            if (isTraceExpanded) {
                tvPreview.setLineSpacing(dp(2), 1.05f);
            }
            LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pvLp.topMargin = dp(6);
            itemCard.addView(tvPreview, pvLp);

            if (hasMoreSteps || isTraceExpanded) {
                TextView tvToggle = new TextView(this);
                tvToggle.setText(isTraceExpanded ? getString(R.string.ai_trace_collapse)
                        : getString(R.string.ai_trace_view_all_steps_fmt, sess.steps.size()));
                tvToggle.setTextSize(11.5f);
                tvToggle.setTextColor(colPrimary);
                LinearLayout.LayoutParams tgLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                tgLp.topMargin = dp(4);
                itemCard.addView(tvToggle, tgLp);

                View.OnClickListener toggleSteps = v -> {
                    if (expandedTraceIds.contains(sess.id)) {
                        expandedTraceIds.remove(sess.id);
                    } else {
                        expandedTraceIds.add(sess.id);
                    }
                    refreshAiTracesUi();
                };
                tvPreview.setOnClickListener(toggleSteps);
                tvToggle.setOnClickListener(toggleSteps);
                itemCard.setOnClickListener(toggleSteps);
            }

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            brLp.topMargin = dp(10);

            Button btnSave = makeMaterialButton(btnRow, getString(R.string.ai_trace_save_routine), Style.FILLED);
            btnSave.setMinHeight(dp(38));
            btnSave.setMinimumHeight(dp(38));
            btnSave.setPadding(dp(10), 0, dp(10), 0);
            btnSave.setGravity(Gravity.CENTER);
            btnSave.setIncludeFontPadding(false);
            btnSave.setSingleLine(true);
            btnSave.setTextSize(12.5f);
            btnSave.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1.2f));
            btnSave.setOnClickListener(v -> showSaveTraceAsRoutineDialog(sess));

            Button btnCode = makeMaterialButton(btnRow, getString(R.string.ai_trace_code), Style.OUTLINED);
            btnCode.setMinHeight(dp(38));
            btnCode.setMinimumHeight(dp(38));
            btnCode.setPadding(dp(10), 0, dp(10), 0);
            btnCode.setGravity(Gravity.CENTER);
            btnCode.setIncludeFontPadding(false);
            btnCode.setSingleLine(true);
            btnCode.setTextSize(12.5f);
            LinearLayout.LayoutParams codeLp = new LinearLayout.LayoutParams(0, dp(38), 0.9f);
            codeLp.leftMargin = dp(8);
            btnCode.setLayoutParams(codeLp);
            btnCode.setOnClickListener(v -> showTraceCodeDialog(sess));

            Button btnDel = makeMaterialButton(btnRow, getString(R.string.ai_trace_delete), Style.OUTLINED);
            btnDel.setMinHeight(dp(38));
            btnDel.setMinimumHeight(dp(38));
            btnDel.setPadding(dp(10), 0, dp(10), 0);
            btnDel.setGravity(Gravity.CENTER);
            btnDel.setIncludeFontPadding(false);
            btnDel.setSingleLine(true);
            btnDel.setTextSize(12.5f);
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(0, dp(38), 0.8f);
            delLp.leftMargin = dp(8);
            btnDel.setLayoutParams(delLp);
            btnDel.setOnClickListener(v -> {
                expandedTraceIds.remove(sess.id);
                AiTraceRecorder.deleteSession(this, sess.id);
                refreshAiTracesUi();
            });

            itemCard.addView(btnRow, brLp);

            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) cLp.topMargin = dp(10);
            aiTracesListContainer.addView(itemCard, cLp);
        }
        if (sessions.size() > renderLimit) {
            TextView tvMore = new TextView(this);
            tvMore.setText(getString(R.string.ai_trace_recent_limit_fmt, renderLimit) + " "
                    + getString(R.string.ai_trace_recent_export_note_fmt, sessions.size()));
            tvMore.setTextSize(12f);
            tvMore.setTextColor(colTextSecondary);
            tvMore.setPadding(dp(4), dp(12), dp(4), dp(4));
            aiTracesListContainer.addView(tvMore);
        }
    }

    private void showTraceCodeDialog(AiTraceRecorder.TraceSession sess) {
        String code = AiTraceRecorder.generateGojaScript(sess);
        ScrollView sv = new ScrollView(this);
        sv.setPadding(dp(16), dp(12), dp(16), dp(12));
        TextView tv = new TextView(this);
        tv.setText(code);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(colTextPrimary);
        tv.setTextIsSelectable(true);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(AiTraceRecorder.suggestRoutineTitle(sess))
                .setView(sv)
                .setPositiveButton(R.string.ai_trace_save_routine, (d, w) -> showSaveTraceAsRoutineDialog(sess))
                .setNegativeButton(R.string.ai_trace_close, null)
                .show();
    }

    private void showSaveTraceAsRoutineDialog(AiTraceRecorder.TraceSession sess) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(8));

        EditText etTitle = new EditText(this);
        etTitle.setHint(R.string.ai_trace_routine_name_hint);
        etTitle.setText(AiTraceRecorder.suggestRoutineTitle(this, sess));
        etTitle.setSingleLine(true);
        box.addView(etTitle);

        EditText etDesc = new EditText(this);
        etDesc.setHint(R.string.ai_trace_description_hint);
        etDesc.setText(getString(R.string.ai_trace_converted_desc_fmt, sess.clientName, sess.steps.size()));
        etDesc.setMinLines(2);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(8);
        box.addView(etDesc, dLp);

        new AlertDialog.Builder(this)
                .setTitle(R.string.ai_trace_dialog_title)
                .setView(box)
                .setPositiveButton(R.string.ai_trace_save, (d, w) -> {
                    String title = etTitle.getText().toString().trim();
                    if (title.isEmpty()) title = AiTraceRecorder.suggestRoutineTitle(this, sess);
                    String desc = etDesc.getText().toString().trim();
                    String code = AiTraceRecorder.generateGojaScript(sess);
                    try {
                        org.json.JSONArray tags = new org.json.JSONArray();
                        tags.put("ai-trace");
                        org.json.JSONObject res = AutomationStore.saveRoutine(
                                this, "", title, desc, code, 120, tags, "default");
                        if (res.optBoolean("ok", false)) {
                            Toast.makeText(this, getString(R.string.ai_trace_saved_routine_fmt, title), Toast.LENGTH_SHORT).show();
                            refreshUi();
                            if (pager != null) {
                                pager.goToPage(9, true);
                                updatePageSelection(9);
                            }
                        } else {
                            Toast.makeText(this, getString(R.string.ai_trace_save_failed_fmt, res.optString("error", "")), Toast.LENGTH_SHORT).show();
                        }
                    } catch (Exception e) {
                        Toast.makeText(this, getString(R.string.ai_trace_save_error_fmt, e.getMessage()), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.ai_trace_cancel, null)
                .show();
    }

    // Tab 6: 자동화 · 백업·복구
    private View buildTabAutomationBackup() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardStatus = makeCard(root, getString(R.string.card_backup_status));
        tvBackupSummary = makeBodyText(cardStatus, 13f, false);

        LinearLayout cardZip = makeCard(root, getString(R.string.card_backup_zip));
        LinearLayout swRow = new LinearLayout(this);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        swRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvVars = new TextView(this);
        tvVars.setText(getString(R.string.label_include_script_vars));
        tvVars.setTextSize(13f);
        tvVars.setTextColor(colTextPrimary);
        swRow.addView(tvVars, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch swIncludeVars = new Switch(this);
        styleMaterialSwitch(swIncludeVars);
        swIncludeVars.setChecked(backupIncludeVars);
        swIncludeVars.setOnCheckedChangeListener((bv, checked) -> backupIncludeVars = checked);
        swRow.addView(swIncludeVars);
        cardZip.addView(swRow);

        LinearLayout zipBtnRow = new LinearLayout(this);
        zipBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams zbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        zbLp.topMargin = dp(10);
        Button btnSaveZip = makeMaterialButton(zipBtnRow, getString(R.string.btn_save_zip), Style.OUTLINED);
        LinearLayout.LayoutParams halfLeft = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        halfLeft.rightMargin = dp(8);
        btnSaveZip.setLayoutParams(halfLeft);
        btnSaveZip.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/zip");
            intent.putExtra(Intent.EXTRA_TITLE, AutomationBackupHelper.makeBackupZipName());
            startActivityForResult(intent, REQ_CREATE_BACKUP_ZIP);
        });
        Button btnShareZip = makeMaterialButton(zipBtnRow, getString(R.string.btn_share_zip), Style.FILLED);
        btnShareZip.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btnShareZip.setOnClickListener(v -> {
            final boolean incVars = backupIncludeVars;
            new Thread(() -> {
                try {
                    String name = AutomationBackupHelper.makeBackupZipName();
                    java.io.File outFile = ApkFileProvider.createExportFile(this, name);
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile)) {
                        AutomationBackupHelper.writeFullBackupZip(this, fos, incVars);
                    }
                    Uri uri = ApkFileProvider.getExportUri(this, outFile.getName());
                    runOnUiThread(() -> {
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("application/zip");
                        share.putExtra(Intent.EXTRA_STREAM, uri);
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(share, getString(R.string.chooser_share_backup_zip)));
                    });
                } catch (Throwable e) {
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())),
                            Toast.LENGTH_SHORT).show());
                }
            }, "backup-zip-share").start();
        });
        cardZip.addView(zipBtnRow, zbLp);

        LinearLayout cardRestore = makeCard(root, getString(R.string.card_restore_import));
        LinearLayout segRestore = makeSegmentedSection(
                cardRestore,
                getString(R.string.label_restore_mode),
                new String[]{getString(R.string.opt_restore_merge), getString(R.string.opt_restore_replace)},
                new String[]{"merge", "replace"},
                tag -> restoreModeTag = tag);
        setSelectedSegmentByTag(segRestore, restoreModeTag);

        LinearLayout resBtnRow = new LinearLayout(this);
        resBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rbLp.topMargin = dp(10);
        Button btnOpenImport = makeMaterialButton(resBtnRow, getString(R.string.btn_open_file), Style.OUTLINED);
        btnOpenImport.setLayoutParams(halfLeft);
        btnOpenImport.setOnClickListener(v -> {
            pendingImportAllowReplace = true;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, REQ_OPEN_IMPORT_FILE);
        });
        Button btnClipboardImport = makeMaterialButton(resBtnRow, getString(R.string.btn_import_clipboard), Style.TONAL);
        btnClipboardImport.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btnClipboardImport.setOnClickListener(v -> importFromClipboard(true));
        cardRestore.addView(resBtnRow, rbLp);

        LinearLayout cardReset = makeCard(root, getString(R.string.card_automation_reset));
        TextView tvResetDesc = makeBodyText(cardReset, 12.5f, false);
        tvResetDesc.setTextColor(colTextSecondary);
        tvResetDesc.setText(getString(R.string.desc_automation_reset));
        Button btnResetAll = makeMaterialButton(cardReset, getString(R.string.btn_reset_all_automation), Style.DANGER);
        btnResetAll.setOnClickListener(v -> showResetAllAutomationDialog());

        return page;
    }

    // Tab 4: 인증된 리스트
    private View buildTabAuthenticatedList() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardSessions = makeCard(root, getString(R.string.card_sessions));
        tvSessionsHeader = makeBodyText(cardSessions, 13.5f, false);

        sessionsListContainer = new LinearLayout(this);
        sessionsListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(8);
        sessionsListContainer.setLayoutParams(slp);
        cardSessions.addView(sessionsListContainer);

        Button btnRevoke = makeMaterialButton(cardSessions, getString(R.string.btn_revoke_all_sessions), Style.DANGER);
        btnRevoke.setOnClickListener(v -> {
            auth.revokeAllSessions();
            OAuthManager.getInstance(this).revokeAllTokens();
            ScreenLeaseManager.getInstance().clearAll();
            lastSessionsSignature = null;
            refreshUi();
            Toast.makeText(this, getString(R.string.toast_revoked_all_sessions), Toast.LENGTH_SHORT).show();
        });

        return page;
    }

    // Tab 3: 로그
    private android.widget.ImageView makeCardIconAction(int iconRes, String label, int tintColor, int bgColor, int strokeColor, Runnable onClick) {
        android.widget.ImageView iv = new android.widget.ImageView(this);
        iv.setContentDescription(label);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            iv.setTooltipText(label);
        }
        iv.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        iv.setImageResource(iconRes);
        iv.setColorFilter(tintColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(bgColor);
        bg.setStroke(dp(1), strokeColor);
        iv.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), bg, bg));
        iv.setOnClickListener(v -> onClick.run());
        return iv;
    }

    private View buildTabLogs() {
        logsPageRoot = new LinearLayout(this);
        LinearLayout page = logsPageRoot;
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(8), dp(14), dp(86) + navBarBottomInset);

        LinearLayout cardLogs = makeCard(page, null);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        cardLogs.setLayoutParams(cardLp);

        // Clean header row: Title + stats on left, compact icon actions on right
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        cardLogs.addView(headerRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        headerRow.addView(titleCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(getString(R.string.card_logs));
        tvTitle.setTextSize(15.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(colTextPrimary);
        titleCol.addView(tvTitle);

        tvLogStats = new TextView(this);
        tvLogStats.setTextSize(11.5f);
        tvLogStats.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statsLp.topMargin = dp(2);
        titleCol.addView(tvLogStats, statsLp);

        android.widget.ImageView btnCopyLogs = makeCardIconAction(
                R.drawable.ic_log_copy, getString(R.string.btn_copy),
                colTextSecondary, colSurfaceAlt, colOutline,
                () -> copyText("mcp_logs", tvLogs.getText().toString()));
        LinearLayout.LayoutParams ic1Lp = new LinearLayout.LayoutParams(dp(34), dp(34));
        ic1Lp.leftMargin = dp(8);
        headerRow.addView(btnCopyLogs, ic1Lp);

        android.widget.ImageView btnExportLogs = makeCardIconAction(
                R.drawable.ic_log_share, getString(R.string.btn_export_share),
                colPrimary, colSurfaceAlt, colOutline,
                this::exportLogsAsync);
        LinearLayout.LayoutParams ic2Lp = new LinearLayout.LayoutParams(dp(34), dp(34));
        ic2Lp.leftMargin = dp(6);
        headerRow.addView(btnExportLogs, ic2Lp);

        int dangerTint = isDark ? 0xFFF28B82 : 0xFFD93025;
        int dangerBg = isDark ? 0x336E1E1A : 0x1AD93025;
        int dangerStroke = isDark ? 0x66A33B34 : 0x44D93025;
        android.widget.ImageView btnClearLogs = makeCardIconAction(
                R.drawable.ic_log_delete, getString(R.string.btn_reset),
                dangerTint, dangerBg, dangerStroke,
                () -> {
                    McpBridgeService.clearLogs(this, logFilterMode);
                    refreshUi();
                    Toast.makeText(this, getString(R.string.toast_logs_cleared), Toast.LENGTH_SHORT).show();
                });
        LinearLayout.LayoutParams ic3Lp = new LinearLayout.LayoutParams(dp(34), dp(34));
        ic3Lp.leftMargin = dp(6);
        headerRow.addView(btnClearLogs, ic3Lp);

        // Sleek unified segmented control for log category filtering
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        filterRow.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable segTrackBg = new GradientDrawable();
        segTrackBg.setCornerRadius(dp(12));
        segTrackBg.setColor(colSurfaceAlt);
        segTrackBg.setStroke(dp(1), colOutline);
        filterRow.setBackground(segTrackBg);
        LinearLayout.LayoutParams fRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fRowLp.topMargin = dp(10);
        fRowLp.bottomMargin = dp(10);
        filterRow.setLayoutParams(fRowLp);

        logFilterChips.clear();
        String[] filterLabels = new String[]{
                getString(R.string.log_filter_all),
                getString(R.string.log_filter_server),
                getString(R.string.log_filter_sched),
                getString(R.string.log_filter_trigger)
        };
        for (int i = 0; i < filterLabels.length; i++) {
            final int modeIdx = i;
            TextView chip = new TextView(this);
            chip.setText(filterLabels[i]);
            chip.setTextSize(12f);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setMaxLines(1);
            chip.setPadding(dp(6), dp(6), dp(6), dp(6));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            chip.setLayoutParams(cLp);
            chip.setOnClickListener(v -> {
                logFilterMode = modeIdx;
                updateLogFilterChips();
                refreshUi();
                if (svLogs != null) scrollLogsToBottom();
            });
            logFilterChips.add(chip);
            filterRow.addView(chip);
        }
        updateLogFilterChips();
        cardLogs.addView(filterRow);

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

    private void updateLogFilterChips() {
        for (int i = 0; i < logFilterChips.size(); i++) {
            TextView chip = logFilterChips.get(i);
            boolean active = (i == logFilterMode);
            if (active) {
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(9));
                bg.setColor(colPrimary);
                chip.setBackground(bg);
                chip.setTextColor(colOnPrimary);
                chip.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                chip.setBackground(null);
                chip.setTextColor(colTextSecondary);
                chip.setTypeface(Typeface.DEFAULT);
            }
        }
    }

    private void openLogsTabWithFilter(int filterMode) {
        logFilterMode = Math.max(0, Math.min(3, filterMode));
        updateLogFilterChips();
        refreshUi();
        if (pager != null) {
            pager.goToPage(16, true);
        }
        if (svLogs != null) {
            scrollLogsToBottom();
        }
    }

    // Tab 6: 버전 및 업데이트
    private View buildTabLocalLlm() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        segLocalLlmSubTab = buildLocalLlmSubTabBar(root);

        localLlmSecAgent = new LinearLayout(this);
        localLlmSecAgent.setOrientation(LinearLayout.VERTICAL);
        root.addView(localLlmSecAgent, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        localLlmSecVision = new LinearLayout(this);
        localLlmSecVision.setOrientation(LinearLayout.VERTICAL);
        localLlmSecVision.setVisibility(View.GONE);
        root.addView(localLlmSecVision, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        localLlmSecModels = new LinearLayout(this);
        localLlmSecModels.setOrientation(LinearLayout.VERTICAL);
        localLlmSecModels.setVisibility(View.GONE);
        root.addView(localLlmSecModels, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Card 1: Engine status & performance settings (in Models & Engine sub-tab)
        LinearLayout cardEngine = makeCard(localLlmSecModels, getString(R.string.local_llm_engine_title));
        buildLocalLlmDashboard(cardEngine);

        LinearLayout segGpu = makeSegmentedSection(
                cardEngine,
                getString(R.string.local_llm_backend_label),
                new String[]{getString(R.string.local_llm_backend_auto), "NPU", "Vulkan", "OpenCL", "CPU"},
                new String[]{
                        LocalLlmManager.GPU_MODE_AUTO,
                        LocalLlmManager.GPU_MODE_HEXAGON,
                        LocalLlmManager.GPU_MODE_VULKAN,
                        LocalLlmManager.GPU_MODE_OPENCL,
                        LocalLlmManager.GPU_MODE_CPU
                },
                tag -> {
                    LocalLlmManager.setGpuMode(this, tag);
                    refreshLocalLlmUi();
                    unloadLocalLlmSafely(getString(R.string.local_llm_backend_unload_reason_fmt, tag));
                });
        setSelectedSegmentByTag(segGpu, LocalLlmManager.getGpuMode(this));

        LinearLayout segUnload = makeSegmentedSection(
                cardEngine,
                getString(R.string.local_llm_idle_unload_label),
                new String[]{getString(R.string.local_llm_idle_30_seconds), getString(R.string.local_llm_idle_60_seconds), getString(R.string.local_llm_idle_3_minutes), getString(R.string.local_llm_idle_keep_loaded)},
                new String[]{"30", "60", "180", "0"},
                tag -> {
                    int sec = 60;
                    try { sec = Integer.parseInt(tag); } catch (Exception ignored) {}
                    LocalLlmManager.setIdleUnloadSec(this, sec);
                    refreshLocalLlmUi();
                });
        setSelectedSegmentByTag(segUnload, String.valueOf(LocalLlmManager.getIdleUnloadSec(this)));

        LinearLayout segCtx = makeSegmentedSection(
                cardEngine,
                getString(R.string.local_llm_context_size_label),
                new String[]{getString(R.string.local_llm_context_2048_recommended), "4096"},
                new String[]{"2048", "4096"},
                tag -> {
                    int ctxSz = "4096".equals(tag) ? 4096 : 2048;
                    LocalLlmManager.setContextSize(this, ctxSz);
                    refreshLocalLlmUi();
                    unloadLocalLlmSafely(getString(R.string.local_llm_context_unload_reason_fmt, ctxSz));
                });
        setSelectedSegmentByTag(segCtx, String.valueOf(LocalLlmManager.getContextSize(this)));

        LinearLayout segThinking = makeSegmentedSection(
                cardEngine,
                getString(R.string.local_llm_thinking_mode_label),
                new String[]{
                        getString(R.string.local_llm_thinking_off_fast),
                        getString(R.string.local_llm_thinking_on_deep)
                },
                new String[]{"0", "1"},
                tag -> {
                    LocalLlmManager.setThinkingModeEnabled(this, "1".equals(tag));
                    refreshLocalLlmUi();
                });
        setSelectedSegmentByTag(segThinking, LocalLlmManager.isThinkingModeEnabled(this) ? "1" : "0");

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        actLp.topMargin = dp(10);
        cardEngine.addView(actionRow, actLp);

        Button btnUnload = makeMaterialButton(actionRow, getString(R.string.local_llm_unload_now), Style.OUTLINED);
        btnUnload.setTextSize(12f);
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        uLp.rightMargin = dp(6);
        btnUnload.setLayoutParams(uLp);
        btnUnload.setOnClickListener(v -> unloadLocalLlmSafely(getString(R.string.local_llm_memory_released)));

        Button btnTest = makeMaterialButton(actionRow, getString(R.string.local_llm_quick_test), Style.FILLED);
        btnTest.setTextSize(12f);
        btnTest.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btnTest.setOnClickListener(v -> {
            if (tvLocalLlmTestOutput != null) {
                tvLocalLlmTestOutput.setVisibility(View.VISIBLE);
                tvLocalLlmTestOutput.setText(R.string.local_llm_inference_loading);
            }
            new Thread(() -> {
                boolean thinkingOn = LocalLlmManager.isThinkingModeEnabled(this);
                String testUserPrompt = getString(R.string.local_llm_test_user_prompt);
                if (!thinkingOn) {
                    testUserPrompt = testUserPrompt + " /no_think";
                }
                org.json.JSONObject res = LocalLlmManager.generate(
                        this,
                        getString(R.string.local_llm_test_sys_prompt),
                        testUserPrompt,
                        thinkingOn ? 384 : 96,
                        0.2f,
                        false);
                runOnUiThread(() -> {
                    refreshLocalLlmUi();
                    if (tvLocalLlmTestOutput != null) {
                        tvLocalLlmTestOutput.setVisibility(View.VISIBLE);
                        if (res.optBoolean("ok", false)) {
                            String txt = res.optString("text", "");
                            String bk = res.optString("backend", "");
                            String fb = res.optString("fallback_trace", "");
                            double tps = res.optDouble("tok_per_sec", 0.0);
                            long ms = res.optLong("elapsed_ms", 0L);
                            String bkLabel = fb.isEmpty() ? bk : (bk + " · " + getString(R.string.local_llm_status_fallback_fmt, fb));
                            tvLocalLlmTestOutput.setText(String.format(
                                    java.util.Locale.US,
                                    "[%s · %.1f tok/s · %dms]\n%s",
                                    bkLabel, tps, ms, txt));
                        } else {
                            String err = res.optString("hint", res.optString("error", getString(R.string.common_failed)));
                            tvLocalLlmTestOutput.setText(getString(R.string.local_llm_test_failed_fmt, err));
                        }
                    }
                });
            }, "local-llm-test").start();
        });

        tvLocalLlmTestOutput = makeBodyText(cardEngine, 12.5f, false);
        tvLocalLlmTestOutput.setVisibility(View.GONE);
        tvLocalLlmTestOutput.setTextColor(colTextPrimary);
        tvLocalLlmTestOutput.setLineSpacing(dp(2), 1.0f);
        tvLocalLlmTestOutput.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable toBg = new GradientDrawable();
        toBg.setCornerRadius(dp(12));
        toBg.setColor(colSurfaceAlt);
        toBg.setStroke(dp(1), colOutline);
        tvLocalLlmTestOutput.setBackground(toBg);
        LinearLayout.LayoutParams toLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        toLp.topMargin = dp(10);
        tvLocalLlmTestOutput.setLayoutParams(toLp);

        // Card 1.5: On-device Local LLM -> A11y MCP Agent runner (in Agent sub-tab)
        LinearLayout cardAgent = makeCard(localLlmSecAgent, getString(R.string.local_llm_agent_title));
        tvAgentModeBadge = makeBodyText(cardAgent, 12f, true);
        tvAgentModeBadge.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable ambBg = new GradientDrawable();
        ambBg.setCornerRadius(dp(10));
        ambBg.setColor(isDark ? 0xFF1A2638 : 0xFFEAF2FF);
        ambBg.setStroke(dp(1), isDark ? 0xFF2D4363 : 0xFFC5DBFA);
        tvAgentModeBadge.setBackground(ambBg);
        LinearLayout.LayoutParams ambLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ambLp.topMargin = dp(4);
        ambLp.bottomMargin = dp(6);
        tvAgentModeBadge.setLayoutParams(ambLp);
        tvAgentModeBadge.setOnClickListener(v -> selectLocalLlmSubTab("models"));
        TextView tvAgentHint = makeBodyText(cardAgent, 12f, false);
        tvAgentHint.setText(R.string.local_llm_agent_hint);

        LinearLayout agentPromptRow = new LinearLayout(this);
        agentPromptRow.setOrientation(LinearLayout.HORIZONTAL);
        agentPromptRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams agPrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        agPrLp.topMargin = dp(8);
        cardAgent.addView(agentPromptRow, agPrLp);

        EditText etAgentPrompt = new EditText(this);
        etAgentPrompt.setHint(R.string.local_llm_agent_prompt_hint);
        etAgentPrompt.setSingleLine(true);
        etAgentPrompt.setTextSize(12.5f);
        etAgentPrompt.setTextColor(colTextPrimary);
        etAgentPrompt.setHintTextColor(colTextSecondary);
        etAgentPrompt.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable agEtBg = new GradientDrawable();
        agEtBg.setCornerRadius(dp(10));
        agEtBg.setColor(colSurfaceAlt);
        agEtBg.setStroke(dp(1), colOutline);
        etAgentPrompt.setMinHeight(dp(42));
        etAgentPrompt.setBackground(agEtBg);
        LinearLayout.LayoutParams agEtLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        agEtLp.rightMargin = dp(8);
        agentPromptRow.addView(etAgentPrompt, agEtLp);

        Button btnAgentVoice = makeBalancedPillButton("🎤", Style.TONAL, false);
        btnAgentVoice.setPadding(0, 0, 0, 0);
        btnAgentVoice.setMinWidth(dp(44));
        btnAgentVoice.setMinimumWidth(dp(44));
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(44), dp(42));
        agentPromptRow.addView(btnAgentVoice, avLp);

        LinearLayout agentStepRow = new LinearLayout(this);
        agentStepRow.setOrientation(LinearLayout.HORIZONTAL);
        agentStepRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams agStLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        agStLp.topMargin = dp(8);
        cardAgent.addView(agentStepRow, agStLp);

        TextView tvStepLbl = new TextView(this);
        tvStepLbl.setText(R.string.local_llm_agent_max_steps);
        tvStepLbl.setTextSize(12f);
        tvStepLbl.setTextColor(colTextSecondary);
        agentStepRow.addView(tvStepLbl, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        EditText etAgentSteps = new EditText(this);
        etAgentSteps.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        etAgentSteps.setSingleLine(true);
        etAgentSteps.setGravity(android.view.Gravity.CENTER);
        etAgentSteps.setText(String.valueOf(LocalLlmManager.getAgentMaxSteps(this)));
        etAgentSteps.setTextSize(12.5f);
        etAgentSteps.setTextColor(colTextPrimary);
        etAgentSteps.setPadding(dp(8), dp(6), dp(8), dp(6));
        etAgentSteps.setBackground(makePillDrawable(colSurfaceAlt, colOutline, 8));
        LinearLayout.LayoutParams stEtLp = new LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT);
        stEtLp.rightMargin = dp(6);
        agentStepRow.addView(etAgentSteps, stEtLp);

        TextView tvStepUnit = new TextView(this);
        tvStepUnit.setText(R.string.local_llm_agent_step_unit);
        tvStepUnit.setTextSize(12f);
        tvStepUnit.setTextColor(colTextSecondary);
        agentStepRow.addView(tvStepUnit);

        LinearLayout agentBtnRow = new LinearLayout(this);
        agentBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams agBrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        agBrLp.topMargin = dp(10);
        cardAgent.addView(agentBtnRow, agBrLp);

        Button btnAgentRun = makeBalancedPillButton(getString(R.string.local_llm_agent_run), Style.FILLED, false);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        arLp.rightMargin = dp(4);
        agentBtnRow.addView(btnAgentRun, arLp);

        Button btnAgentStop = makeBalancedPillButton(getString(R.string.local_llm_agent_stop), Style.OUTLINED, false);
        btnAgentStop.setEnabled(false);
        LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        asLp.leftMargin = dp(4);
        agentBtnRow.addView(btnAgentStop, asLp);

        TextView tvAgentLog = makeBodyText(cardAgent, 12f, false);
        tvAgentLog.setVisibility(View.GONE);
        tvAgentLog.setTextColor(colTextPrimary);
        tvAgentLog.setLineSpacing(dp(2), 1.0f);
        tvAgentLog.setPadding(dp(12), dp(10), dp(12), dp(10));
        tvAgentLog.setBackground(makePillDrawable(colSurfaceAlt, colOutline, 12));
        LinearLayout.LayoutParams agLogLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        agLogLp.topMargin = dp(10);
        tvAgentLog.setLayoutParams(agLogLp);

        LinearLayout agentLogFooter = new LinearLayout(this);
        agentLogFooter.setOrientation(LinearLayout.HORIZONTAL);
        agentLogFooter.setGravity(android.view.Gravity.END);
        LinearLayout.LayoutParams agLfLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        agLfLp.topMargin = dp(6);
        cardAgent.addView(agentLogFooter, agLfLp);

        Button btnAgentClear = makeBalancedPillButton(getString(R.string.local_llm_agent_clear), Style.OUTLINED, false);
        btnAgentClear.setTextSize(11.5f);
        btnAgentClear.setPadding(dp(14), 0, dp(14), 0);
        btnAgentClear.setEnabled(false);
        btnAgentClear.setVisibility(View.GONE);
        agentLogFooter.addView(btnAgentClear, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)));

        btnAgentClear.setOnClickListener(v -> {
            tvAgentLog.setText("");
            tvAgentLog.setVisibility(View.GONE);
            btnAgentClear.setEnabled(false);
            btnAgentClear.setVisibility(View.GONE);
        });

        btnAgentStop.setOnClickListener(v -> {
            btnAgentStop.setEnabled(false);
            btnAgentStop.setText(R.string.local_llm_agent_stopping);
            LocalLlmAgent.cancel();
        });

        btnAgentRun.setOnClickListener(v -> {
            String goal = etAgentPrompt.getText() != null ? etAgentPrompt.getText().toString().trim() : "";
            if (goal.isEmpty()) {
                Toast.makeText(this, R.string.local_llm_agent_instruction_required, Toast.LENGTH_SHORT).show();
                return;
            }
            if (LocalLlmAgent.isRunning()) {
                Toast.makeText(this, R.string.local_llm_agent_already_running, Toast.LENGTH_SHORT).show();
                return;
            }
            btnAgentRun.setEnabled(false);
            btnAgentRun.setText(R.string.local_llm_agent_running);
            btnAgentStop.setEnabled(true);
            btnAgentStop.setText(R.string.local_llm_agent_stop);
            btnAgentClear.setEnabled(false);
            tvAgentLog.setVisibility(View.VISIBLE);
            StringBuilder logBuf = new StringBuilder();
            String startTs = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
            logBuf.append("[").append(startTs).append("] ").append(getString(R.string.local_llm_goal_prefix_fmt, goal));
            tvAgentLog.setText(logBuf.toString());

            int chosenSteps = LocalLlmManager.getAgentMaxSteps(this);
            try {
                String sStr = etAgentSteps.getText() != null ? etAgentSteps.getText().toString().trim() : "";
                if (!sStr.isEmpty()) {
                    chosenSteps = Math.max(1, Math.min(30, Integer.parseInt(sStr)));
                }
            } catch (Exception ignored) {
            }
            etAgentSteps.setText(String.valueOf(chosenSteps));
            LocalLlmManager.setAgentMaxSteps(this, chosenSteps);
            final int runMaxSteps = chosenSteps;

            new Thread(() -> {
                org.json.JSONObject res = LocalLlmAgent.run(this, goal, runMaxSteps, 0.1f, (step, maxSteps, msg) -> {
                    final String stepTs = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
                    runOnUiThread(() -> {
                        logBuf.append("\n[").append(stepTs).append("] [").append(step).append("/").append(maxSteps).append("] ").append(msg);
                        tvAgentLog.setText(logBuf.toString());
                    });
                });
                runOnUiThread(() -> {
                    btnAgentRun.setEnabled(true);
                    btnAgentRun.setText(R.string.local_llm_agent_run);
                    btnAgentStop.setEnabled(false);
                    btnAgentStop.setText(R.string.local_llm_agent_stop);
                    btnAgentClear.setEnabled(true);
                    btnAgentClear.setVisibility(View.VISIBLE);
                    refreshLocalLlmUi();
                    if (!res.optBoolean("ok", false)) {
                        String err = res.optString("error", getString(R.string.common_failed));
                        String errTs = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
                        logBuf.append("\n[").append(errTs).append("] ").append(getString(R.string.error_fmt, err));
                        tvAgentLog.setText(logBuf.toString());
                    }
                });
            }, "local-llm-agent").start();
        });

        View voiceDivider = new View(this);
        voiceDivider.setBackgroundColor(colOutline);
        LinearLayout.LayoutParams vdLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        vdLp.topMargin = dp(14);
        vdLp.bottomMargin = dp(10);
        cardAgent.addView(voiceDivider, vdLp);

        TextView tvVoiceSection = makeBodyText(cardAgent, 12.5f, true);
        tvVoiceSection.setText(R.string.voice_cmd_section_title);
        tvVoiceSection.setTextColor(colPrimary);

        LinearLayout segVoiceMode = makeSegmentedSection(
                cardAgent,
                getString(R.string.voice_cmd_mode_label),
                new String[]{
                        getString(R.string.voice_cmd_mode_once),
                        getString(R.string.voice_cmd_mode_continuous)
                },
                new String[]{"0", "1"},
                tag -> VoiceCommandManager.setContinuousMode(this, "1".equals(tag)));
        setSelectedSegmentByTag(segVoiceMode, VoiceCommandManager.isContinuousMode(this) ? "1" : "0");

        LinearLayout segVoiceTts = makeSegmentedSection(
                cardAgent,
                getString(R.string.voice_cmd_tts_label),
                new String[]{getString(R.string.opt_on), getString(R.string.opt_off)},
                new String[]{"1", "0"},
                tag -> VoiceCommandManager.setTtsEnabled(this, "1".equals(tag)));
        setSelectedSegmentByTag(segVoiceTts, VoiceCommandManager.isTtsEnabled(this) ? "1" : "0");

        TextView tvWakeLbl = new TextView(this);
        tvWakeLbl.setText(R.string.voice_cmd_wake_word_label);
        tvWakeLbl.setTextSize(12f);
        tvWakeLbl.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams wlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wlLp.topMargin = dp(10);
        wlLp.bottomMargin = dp(4);
        cardAgent.addView(tvWakeLbl, wlLp);

        EditText etWakeWord = new EditText(this);
        etWakeWord.setHint(R.string.voice_cmd_wake_word_hint);
        etWakeWord.setSingleLine(true);
        etWakeWord.setText(VoiceCommandManager.getWakeWord(this));
        etWakeWord.setTextSize(12.5f);
        etWakeWord.setTextColor(colTextPrimary);
        etWakeWord.setHintTextColor(colTextSecondary);
        etWakeWord.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable wwBg = new GradientDrawable();
        wwBg.setCornerRadius(dp(10));
        wwBg.setColor(colSurfaceAlt);
        wwBg.setStroke(dp(1), colOutline);
        etWakeWord.setBackground(wwBg);
        etWakeWord.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                VoiceCommandManager.setWakeWord(MainActivity.this, s != null ? s.toString() : "");
            }
        });
        cardAgent.addView(etWakeWord, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        Runnable[] refresh_btnAgentWhisperStt = new Runnable[1];
        LinearLayout segAgentWhisperTier = makeSegmentedSection(
                cardAgent,
                "로컬 상시 STT 모델 (SenseVoice / Whisper)",
                new String[]{"⚡SenseVoice★", "Base 57M", "Small 181M", "Turbo 547M"},
                new String[]{LocalWhisperStt.TIER_SENSEVOICE, LocalWhisperStt.TIER_BASE, LocalWhisperStt.TIER_SMALL, LocalWhisperStt.TIER_TURBO},
                tag -> {
                    LocalWhisperStt.setSelectedTier(this, tag);
                    if (refresh_btnAgentWhisperStt[0] != null) refresh_btnAgentWhisperStt[0].run();
                });
        setSelectedSegmentByTag(segAgentWhisperTier, LocalWhisperStt.getSelectedTier(this));

        Button btnAgentWhisperStt = makeBalancedPillButton("", Style.OUTLINED, false);
        refresh_btnAgentWhisperStt[0] = () -> {
            String lbl = LocalWhisperStt.getDisplayLabelForTier(LocalWhisperStt.getSelectedTier(this));
            String eng = LocalWhisperStt.getEngineDisplayName(this);
            if (LocalWhisperStt.isReady(this)) {
                btnAgentWhisperStt.setText("✓ " + lbl + " 준비됨 (연속 듣기 지원)");
                applyButtonStyle(btnAgentWhisperStt, Style.TONAL);
            } else if (LocalWhisperStt.isNativeAvailable(this)) {
                btnAgentWhisperStt.setText("📥 " + lbl + " 다운로드");
                applyButtonStyle(btnAgentWhisperStt, Style.OUTLINED);
            } else {
                btnAgentWhisperStt.setText("⚠️ " + eng + " 네이티브 라이브러리 없음");
                applyButtonStyle(btnAgentWhisperStt, Style.OUTLINED);
            }
        };
        refresh_btnAgentWhisperStt[0].run();
        LinearLayout.LayoutParams btnAgentWhisperSttLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        btnAgentWhisperSttLp.topMargin = dp(8);
        cardAgent.addView(btnAgentWhisperStt, btnAgentWhisperSttLp);
        btnAgentWhisperStt.setOnClickListener(v -> {
            if (!LocalWhisperStt.isNativeAvailable(this)) {
                Toast.makeText(this, LocalWhisperStt.getEngineDisplayName(this) + " 네이티브 라이브러리가 포함되지 않은 빌드입니다.", Toast.LENGTH_SHORT).show();
                return;
            }
            String lbl = LocalWhisperStt.getDisplayLabelForTier(LocalWhisperStt.getSelectedTier(this));
            if (LocalWhisperStt.isReady(this)) {
                VoiceCommandManager.setContinuousMode(this, true);
                setSelectedSegmentByTag(segVoiceMode, "1");
                Toast.makeText(this, lbl + " 상시 대기 준비됨 (연속 듣기 ON)", Toast.LENGTH_SHORT).show();
                return;
            }
            if (LocalWhisperStt.isDownloading()) return;
            btnAgentWhisperStt.setEnabled(false);
            btnAgentWhisperStt.setText("⏳ " + lbl + " 다운로드 중... 0%");
            LocalWhisperStt.downloadModel(this, new LocalWhisperStt.DownloadListener() {
                @Override
                public void onProgress(int percent, long downloadedBytes, long totalBytes) {
                    if (isFinishing() || isDestroyed()) return;
                    btnAgentWhisperStt.setText("⏳ " + lbl + " 다운로드 중... " + (percent >= 0 ? (percent + "%") : (downloadedBytes / (1024 * 1024) + "MB")));
                }

                @Override
                public void onComplete(boolean ok, String message) {
                    if (isFinishing() || isDestroyed()) return;
                    btnAgentWhisperStt.setEnabled(true);
                    if (ok) {
                        refresh_btnAgentWhisperStt[0].run();
                        VoiceCommandManager.setContinuousMode(MainActivity.this, true);
                        setSelectedSegmentByTag(segVoiceMode, "1");
                        Toast.makeText(MainActivity.this, lbl + " 준비 완료! 연속 듣기로 끊김 없이 명령할 수 있습니다.", Toast.LENGTH_LONG).show();
                    } else {
                        refresh_btnAgentWhisperStt[0].run();
                        Toast.makeText(MainActivity.this, "다운로드 실패: " + message, Toast.LENGTH_LONG).show();
                    }
                }
            });
        });

        Button btnVoiceOverlay = makeBalancedPillButton(
                getString(VoiceCommandOverlay.isShowing() ? R.string.voice_cmd_overlay_close : R.string.voice_cmd_overlay_open),
                Style.TONAL,
                true);
        LinearLayout.LayoutParams voLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        voLp.topMargin = dp(10);
        cardAgent.addView(btnVoiceOverlay, voLp);

        TextView tvVoiceTip = makeBodyText(cardAgent, 11.5f, false);
        tvVoiceTip.setText(R.string.voice_cmd_overlay_tip);
        tvVoiceTip.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams vtLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vtLp.topMargin = dp(6);
        tvVoiceTip.setLayoutParams(vtLp);

        btnAgentVoice.setOnClickListener(v -> {
            if (!VoiceCommandManager.hasAudioPermission(this)) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 9201);
                Toast.makeText(this, R.string.voice_cmd_perm_required, Toast.LENGTH_SHORT).show();
                return;
            }
            VoiceCommandManager.State st = VoiceCommandManager.getState();
            if (st == VoiceCommandManager.State.LISTENING) {
                VoiceCommandManager.stopListeningOnly();
            } else if (st == VoiceCommandManager.State.RUNNING || st == VoiceCommandManager.State.SPEAKING) {
                VoiceCommandManager.stopAll();
            } else {
                VoiceCommandManager.startListening(this, VoiceCommandManager.isContinuousMode(this));
            }
        });

        btnVoiceOverlay.setOnClickListener(v -> {
            if (VoiceCommandOverlay.isShowing()) {
                VoiceCommandOverlay.hide();
                btnVoiceOverlay.setText(R.string.voice_cmd_overlay_open);
            } else {
                if (!VoiceCommandManager.hasAudioPermission(this)) {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 9201);
                    Toast.makeText(this, R.string.voice_cmd_perm_required, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (VoiceCommandOverlay.show(this)) {
                    btnVoiceOverlay.setText(R.string.voice_cmd_overlay_close);
                    boolean useCont = VoiceCommandManager.isContinuousMode(this) && LocalWhisperStt.isReady(this);
                    VoiceCommandManager.startListening(this, useCont);
                }
            }
        });

        if (localLlmVoiceListener != null) {
            VoiceCommandManager.removeListener(localLlmVoiceListener);
        }
        final StringBuilder voiceLogBuf = new StringBuilder();
        localLlmVoiceListener = new VoiceCommandManager.VoiceListener() {
            @Override
            public void onStateChanged(VoiceCommandManager.State state, String detail) {
                if (isFinishing() || isDestroyed()) return;
                if (state == VoiceCommandManager.State.LISTENING) {
                    btnAgentVoice.setText("⏹");
                    applyButtonStyle(btnAgentVoice, Style.DANGER);
                } else if (state == VoiceCommandManager.State.RUNNING) {
                    btnAgentVoice.setText("⚡");
                    applyButtonStyle(btnAgentVoice, Style.FILLED);
                    btnAgentRun.setEnabled(false);
                    btnAgentStop.setEnabled(true);
                } else {
                    btnAgentVoice.setText("🎤");
                    applyButtonStyle(btnAgentVoice, Style.TONAL);
                    if (!LocalLlmAgent.isRunning()) {
                        btnAgentRun.setEnabled(true);
                        btnAgentRun.setText(R.string.local_llm_agent_run);
                        btnAgentStop.setEnabled(false);
                        btnAgentStop.setText(R.string.local_llm_agent_stop);
                    }
                }
                btnVoiceOverlay.setText(VoiceCommandOverlay.isShowing()
                        ? R.string.voice_cmd_overlay_close
                        : R.string.voice_cmd_overlay_open);
                setSelectedSegmentByTag(segVoiceMode, VoiceCommandManager.isContinuousMode(MainActivity.this) ? "1" : "0");
            }

            @Override
            public void onPartialText(String text) {
                if (isFinishing() || isDestroyed()) return;
                etAgentPrompt.setText(text);
                etAgentPrompt.setSelection(text.length());
            }

            @Override
            public void onFinalCommand(String command) {
                if (isFinishing() || isDestroyed()) return;
                etAgentPrompt.setText(command);
                etAgentPrompt.setSelection(command.length());
                voiceLogBuf.setLength(0);
                String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
                voiceLogBuf.append("[").append(ts).append("] 🎤 ").append(getString(R.string.local_llm_goal_prefix_fmt, command));
                tvAgentLog.setVisibility(View.VISIBLE);
                tvAgentLog.setText(voiceLogBuf.toString());
                btnAgentClear.setEnabled(false);
            }

            @Override
            public void onAgentStep(int step, int maxSteps, String msg) {
                if (isFinishing() || isDestroyed()) return;
                String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
                voiceLogBuf.append("\n[").append(ts).append("] [").append(step).append("/").append(maxSteps).append("] ").append(msg);
                tvAgentLog.setVisibility(View.VISIBLE);
                tvAgentLog.setText(voiceLogBuf.toString());
            }

            @Override
            public void onAgentFinished(boolean ok, String summary) {
                if (isFinishing() || isDestroyed()) return;
                String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
                voiceLogBuf.append("\n[").append(ts).append("] ").append(ok ? "✓ " : "✗ ").append(summary);
                tvAgentLog.setVisibility(View.VISIBLE);
                tvAgentLog.setText(voiceLogBuf.toString());
                btnAgentClear.setEnabled(true);
                btnAgentClear.setVisibility(View.VISIBLE);
                refreshLocalLlmUi();
            }
        };
        VoiceCommandManager.addListener(localLlmVoiceListener);


        // --- Sub-tab 2: Dedicated Vision GUI Hub (Sico-GUI 2B / 4B) ---
        LinearLayout cardVisionStatus = makeCard(localLlmSecVision, getString(R.string.local_llm_vision_hub_title));
        TextView tvVisionDesc = makeBodyText(cardVisionStatus, 12f, false);
        tvVisionDesc.setText(R.string.local_llm_vision_hub_desc);

        tvVisionStatusBanner = makeBodyText(cardVisionStatus, 12.5f, true);
        tvVisionStatusBanner.setPadding(dp(12), dp(10), dp(12), dp(10));
        tvVisionStatusBanner.setBackground(makePillDrawable(colSurfaceAlt, colOutline, 12));
        LinearLayout.LayoutParams vsbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vsbLp.topMargin = dp(8);
        tvVisionStatusBanner.setLayoutParams(vsbLp);

        visionQuickActionsBox = new LinearLayout(this);
        visionQuickActionsBox.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams vqaLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vqaLp.topMargin = dp(8);
        cardVisionStatus.addView(visionQuickActionsBox, vqaLp);

        LinearLayout cardVisionRun = makeCard(localLlmSecVision, getString(R.string.local_llm_vision_run_title));
        TextView tvVisionRunHint = makeBodyText(cardVisionRun, 12f, false);
        tvVisionRunHint.setText(R.string.local_llm_vision_run_hint);

        LinearLayout visionPromptRow = new LinearLayout(this);
        visionPromptRow.setOrientation(LinearLayout.HORIZONTAL);
        visionPromptRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams vprLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vprLp.topMargin = dp(8);
        cardVisionRun.addView(visionPromptRow, vprLp);

        EditText etVisionPrompt = new EditText(this);
        etVisionPrompt.setHint(R.string.local_llm_vision_prompt_hint);
        etVisionPrompt.setSingleLine(true);
        etVisionPrompt.setTextSize(12.5f);
        etVisionPrompt.setTextColor(colTextPrimary);
        etVisionPrompt.setHintTextColor(colTextSecondary);
        etVisionPrompt.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable vEtBg = new GradientDrawable();
        vEtBg.setCornerRadius(dp(10));
        vEtBg.setColor(colSurfaceAlt);
        vEtBg.setStroke(dp(1), colOutline);
        etVisionPrompt.setMinHeight(dp(42));
        etVisionPrompt.setBackground(vEtBg);
        LinearLayout.LayoutParams vEtLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        vEtLp.rightMargin = dp(8);
        visionPromptRow.addView(etVisionPrompt, vEtLp);

        Button btnVisionVoice = makeBalancedPillButton("🎤", Style.TONAL, false);
        btnVisionVoice.setPadding(0, 0, 0, 0);
        btnVisionVoice.setMinWidth(dp(44));
        btnVisionVoice.setMinimumWidth(dp(44));
        LinearLayout.LayoutParams vvLp = new LinearLayout.LayoutParams(dp(44), dp(42));
        visionPromptRow.addView(btnVisionVoice, vvLp);
        btnVisionVoice.setOnClickListener(v -> {
            if (!ensureVisionModelReady()) return;
            if (!VoiceCommandManager.hasAudioPermission(this)) {
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 9201);
                Toast.makeText(this, R.string.voice_cmd_perm_required, Toast.LENGTH_SHORT).show();
                return;
            }
            VoiceCommandManager.State st = VoiceCommandManager.getState();
            if (st == VoiceCommandManager.State.LISTENING) {
                VoiceCommandManager.stopListeningOnly();
            } else if (st == VoiceCommandManager.State.RUNNING || st == VoiceCommandManager.State.SPEAKING) {
                VoiceCommandManager.stopAll();
            } else {
                VoiceCommandManager.startListening(this, VoiceCommandManager.isContinuousMode(this));
            }
        });

        LinearLayout visionChipRow = new LinearLayout(this);
        visionChipRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams vcrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vcrLp.topMargin = dp(8);
        cardVisionRun.addView(visionChipRow, vcrLp);

        TextView btnChipSummarize = new TextView(this);
        btnChipSummarize.setText("✦ " + getString(R.string.local_llm_vision_chip_summary));
        btnChipSummarize.setGravity(android.view.Gravity.CENTER);
        btnChipSummarize.setTextSize(11.5f);
        btnChipSummarize.setTextColor(colTextSecondary);
        btnChipSummarize.setSingleLine(true);
        btnChipSummarize.setBackground(makePillDrawable(colSurfaceAlt, colOutline, 16));
        btnChipSummarize.setPadding(dp(10), 0, dp(10), 0);
        LinearLayout.LayoutParams c1Lp = new LinearLayout.LayoutParams(0, dp(32), 1f);
        c1Lp.rightMargin = dp(4);
        visionChipRow.addView(btnChipSummarize, c1Lp);
        btnChipSummarize.setOnClickListener(v -> etVisionPrompt.setText(R.string.local_llm_vision_chip_summary_prompt));

        TextView btnChipButtons = new TextView(this);
        btnChipButtons.setText("✦ " + getString(R.string.local_llm_vision_chip_buttons));
        btnChipButtons.setGravity(android.view.Gravity.CENTER);
        btnChipButtons.setTextSize(11.5f);
        btnChipButtons.setTextColor(colTextSecondary);
        btnChipButtons.setSingleLine(true);
        btnChipButtons.setBackground(makePillDrawable(colSurfaceAlt, colOutline, 16));
        btnChipButtons.setPadding(dp(10), 0, dp(10), 0);
        LinearLayout.LayoutParams c2Lp = new LinearLayout.LayoutParams(0, dp(32), 1f);
        c2Lp.leftMargin = dp(4);
        visionChipRow.addView(btnChipButtons, c2Lp);
        btnChipButtons.setOnClickListener(v -> etVisionPrompt.setText(R.string.local_llm_vision_chip_buttons_prompt));

        LinearLayout visionStepRow = new LinearLayout(this);
        visionStepRow.setOrientation(LinearLayout.HORIZONTAL);
        visionStepRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams vsrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vsrLp.topMargin = dp(10);
        cardVisionRun.addView(visionStepRow, vsrLp);

        TextView tvVisionStepLbl = new TextView(this);
        tvVisionStepLbl.setText(R.string.local_llm_agent_max_steps);
        tvVisionStepLbl.setTextSize(12f);
        tvVisionStepLbl.setTextColor(colTextSecondary);
        visionStepRow.addView(tvVisionStepLbl, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        EditText etVisionSteps = new EditText(this);
        etVisionSteps.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        etVisionSteps.setSingleLine(true);
        etVisionSteps.setGravity(android.view.Gravity.CENTER);
        etVisionSteps.setTextSize(12.5f);
        etVisionSteps.setTextColor(colTextPrimary);
        etVisionSteps.setPadding(dp(8), dp(6), dp(8), dp(6));
        etVisionSteps.setBackground(makePillDrawable(colSurfaceAlt, colOutline, 8));
        etVisionSteps.setText(String.valueOf(LocalLlmManager.getAgentMaxSteps(this)));
        LinearLayout.LayoutParams vstLp = new LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT);
        vstLp.rightMargin = dp(6);
        visionStepRow.addView(etVisionSteps, vstLp);

        TextView tvVisionStepUnit = new TextView(this);
        tvVisionStepUnit.setText(R.string.local_llm_agent_step_unit);
        tvVisionStepUnit.setTextSize(12f);
        tvVisionStepUnit.setTextColor(colTextSecondary);
        visionStepRow.addView(tvVisionStepUnit);

        LinearLayout visionBtnRow = new LinearLayout(this);
        visionBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams vbrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vbrLp.topMargin = dp(10);
        cardVisionRun.addView(visionBtnRow, vbrLp);

        Button btnVisionRun = makeBalancedPillButton(getString(R.string.local_llm_vision_run_btn), Style.FILLED, false);
        LinearLayout.LayoutParams vrLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        vrLp.rightMargin = dp(4);
        visionBtnRow.addView(btnVisionRun, vrLp);

        Button btnVisionStop = makeBalancedPillButton(getString(R.string.local_llm_agent_stop), Style.OUTLINED, false);
        btnVisionStop.setEnabled(false);
        LinearLayout.LayoutParams vsLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        vsLp.leftMargin = dp(4);
        visionBtnRow.addView(btnVisionStop, vsLp);

        TextView tvVisionLog = makeBodyText(cardVisionRun, 12f, false);
        tvVisionLog.setVisibility(View.GONE);
        tvVisionLog.setTextColor(colTextPrimary);
        tvVisionLog.setLineSpacing(dp(2), 1.0f);
        tvVisionLog.setPadding(dp(12), dp(10), dp(12), dp(10));
        tvVisionLog.setBackground(makePillDrawable(colSurfaceAlt, colOutline, 12));
        LinearLayout.LayoutParams vLogLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vLogLp.topMargin = dp(10);
        tvVisionLog.setLayoutParams(vLogLp);

        LinearLayout visionLogFooter = new LinearLayout(this);
        visionLogFooter.setOrientation(LinearLayout.HORIZONTAL);
        visionLogFooter.setGravity(android.view.Gravity.END);
        LinearLayout.LayoutParams vLfLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vLfLp.topMargin = dp(6);
        cardVisionRun.addView(visionLogFooter, vLfLp);

        Button btnVisionClear = makeBalancedPillButton(getString(R.string.local_llm_agent_clear), Style.OUTLINED, false);
        btnVisionClear.setTextSize(11.5f);
        btnVisionClear.setPadding(dp(14), 0, dp(14), 0);
        btnVisionClear.setEnabled(false);
        btnVisionClear.setVisibility(View.GONE);
        visionLogFooter.addView(btnVisionClear, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)));

        btnVisionClear.setOnClickListener(v -> {
            tvVisionLog.setText("");
            tvVisionLog.setVisibility(View.GONE);
            btnVisionClear.setEnabled(false);
            btnVisionClear.setVisibility(View.GONE);
        });

        btnVisionStop.setOnClickListener(v -> {
            btnVisionStop.setEnabled(false);
            btnVisionStop.setText(R.string.local_llm_agent_stopping);
            LocalLlmAgent.cancel();
        });

        btnVisionRun.setOnClickListener(v -> {
            String goal = etVisionPrompt.getText() != null ? etVisionPrompt.getText().toString().trim() : "";
            if (goal.isEmpty()) {
                Toast.makeText(this, R.string.local_llm_agent_instruction_required, Toast.LENGTH_SHORT).show();
                return;
            }
            if (!LocalLlmManager.isActiveModelVisionCapable(this)) {
                String foundVision = null;
                for (LocalLlmManager.ModelPreset p : LocalLlmManager.PRESETS) {
                    if (p.isVisionModel() && LocalLlmManager.isPresetInstalled(this, p)) {
                        foundVision = p.fileName;
                        break;
                    }
                }
                if (foundVision != null) {
                    LocalLlmManager.setActiveModelName(this, foundVision);
                    refreshLocalLlmUi();
                } else {
                    Toast.makeText(this, R.string.local_llm_vision_need_model, Toast.LENGTH_LONG).show();
                    selectLocalLlmSubTab("models");
                    return;
                }
            }
            if (LocalLlmAgent.isRunning()) {
                Toast.makeText(this, R.string.local_llm_agent_already_running, Toast.LENGTH_SHORT).show();
                return;
            }
            btnVisionRun.setEnabled(false);
            btnVisionRun.setText(R.string.local_llm_agent_running);
            btnVisionStop.setEnabled(true);
            btnVisionStop.setText(R.string.local_llm_agent_stop);
            btnVisionClear.setEnabled(false);
            tvVisionLog.setVisibility(View.VISIBLE);
            StringBuilder logBuf = new StringBuilder();
            String startTs = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
            logBuf.append("[").append(startTs).append("] [Vision] ").append(getString(R.string.local_llm_goal_prefix_fmt, goal));
            tvVisionLog.setText(logBuf.toString());

            int chosenSteps = LocalLlmManager.getAgentMaxSteps(this);
            try {
                String sStr = etVisionSteps.getText() != null ? etVisionSteps.getText().toString().trim() : "";
                if (!sStr.isEmpty()) {
                    chosenSteps = Math.max(1, Math.min(30, Integer.parseInt(sStr)));
                }
            } catch (Exception ignored) {
            }
            etVisionSteps.setText(String.valueOf(chosenSteps));
            LocalLlmManager.setAgentMaxSteps(this, chosenSteps);
            final int runMaxSteps = chosenSteps;

            new Thread(() -> {
                org.json.JSONObject res = LocalLlmAgent.run(this, goal, runMaxSteps, 0.1f, (step, maxSteps, msg) -> {
                    final String stepTs = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
                    runOnUiThread(() -> {
                        logBuf.append("\n[").append(stepTs).append("] [").append(step).append("/").append(maxSteps).append("] ").append(msg);
                        tvVisionLog.setText(logBuf.toString());
                    });
                });
                runOnUiThread(() -> {
                    btnVisionRun.setEnabled(true);
                    btnVisionRun.setText(R.string.local_llm_vision_run_btn);
                    btnVisionStop.setEnabled(false);
                    btnVisionStop.setText(R.string.local_llm_agent_stop);
                    btnVisionClear.setEnabled(true);
                    btnVisionClear.setVisibility(View.VISIBLE);
                    refreshLocalLlmUi();
                    if (!res.optBoolean("ok", false)) {
                        String err = res.optString("error", getString(R.string.common_failed));
                        String errTs = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
                        logBuf.append("\n[").append(errTs).append("] ").append(getString(R.string.error_fmt, err));
                        tvVisionLog.setText(logBuf.toString());
                    }
                });
            }, "local-llm-vision-agent").start();
        });

        // Card 2.3: Real-time Vision Voice Test & Floating Overlay
        LinearLayout cardVisionLive = makeCard(localLlmSecVision, getString(R.string.local_llm_vision_live_title));
        TextView tvVisionLiveHint = makeBodyText(cardVisionLive, 12f, false);
        tvVisionLiveHint.setText(R.string.local_llm_vision_live_hint);

        LinearLayout segVisionVoiceMode = makeSegmentedSection(
                cardVisionLive,
                getString(R.string.voice_cmd_mode_label),
                new String[]{getString(R.string.voice_cmd_mode_once), getString(R.string.voice_cmd_mode_continuous)},
                new String[]{"0", "1"},
                tag -> VoiceCommandManager.setContinuousMode(this, "1".equals(tag)));
        setSelectedSegmentByTag(segVisionVoiceMode, VoiceCommandManager.isContinuousMode(this) ? "1" : "0");

        LinearLayout segVisionVoiceTts = makeSegmentedSection(
                cardVisionLive,
                getString(R.string.voice_cmd_tts_label),
                new String[]{getString(R.string.opt_off), getString(R.string.opt_on)},
                new String[]{"0", "1"},
                tag -> VoiceCommandManager.setTtsEnabled(this, "1".equals(tag)));
        setSelectedSegmentByTag(segVisionVoiceTts, VoiceCommandManager.isTtsEnabled(this) ? "1" : "0");

        Runnable[] refresh_btnWhisperStt = new Runnable[1];
        LinearLayout segVisionWhisperTier = makeSegmentedSection(
                cardVisionLive,
                "로컬 상시 STT 모델 (SenseVoice / Whisper)",
                new String[]{"⚡SenseVoice★", "Base 57M", "Small 181M", "Turbo 547M"},
                new String[]{LocalWhisperStt.TIER_SENSEVOICE, LocalWhisperStt.TIER_BASE, LocalWhisperStt.TIER_SMALL, LocalWhisperStt.TIER_TURBO},
                tag -> {
                    LocalWhisperStt.setSelectedTier(this, tag);
                    if (refresh_btnWhisperStt[0] != null) refresh_btnWhisperStt[0].run();
                });
        setSelectedSegmentByTag(segVisionWhisperTier, LocalWhisperStt.getSelectedTier(this));

        Button btnWhisperStt = makeBalancedPillButton("", Style.OUTLINED, false);
        refresh_btnWhisperStt[0] = () -> {
            String lbl = LocalWhisperStt.getDisplayLabelForTier(LocalWhisperStt.getSelectedTier(this));
            String eng = LocalWhisperStt.getEngineDisplayName(this);
            if (LocalWhisperStt.isReady(this)) {
                btnWhisperStt.setText("✓ " + lbl + " 준비됨 (연속 듣기 지원)");
                applyButtonStyle(btnWhisperStt, Style.TONAL);
            } else if (LocalWhisperStt.isNativeAvailable(this)) {
                btnWhisperStt.setText("📥 " + lbl + " 다운로드");
                applyButtonStyle(btnWhisperStt, Style.OUTLINED);
            } else {
                btnWhisperStt.setText("⚠️ " + eng + " 네이티브 라이브러리 없음");
                applyButtonStyle(btnWhisperStt, Style.OUTLINED);
            }
        };
        refresh_btnWhisperStt[0].run();
        LinearLayout.LayoutParams btnWhisperSttLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        btnWhisperSttLp.topMargin = dp(8);
        cardVisionLive.addView(btnWhisperStt, btnWhisperSttLp);
        btnWhisperStt.setOnClickListener(v -> {
            if (!LocalWhisperStt.isNativeAvailable(this)) {
                Toast.makeText(this, LocalWhisperStt.getEngineDisplayName(this) + " 네이티브 라이브러리가 포함되지 않은 빌드입니다.", Toast.LENGTH_SHORT).show();
                return;
            }
            String lbl = LocalWhisperStt.getDisplayLabelForTier(LocalWhisperStt.getSelectedTier(this));
            if (LocalWhisperStt.isReady(this)) {
                VoiceCommandManager.setContinuousMode(this, true);
                setSelectedSegmentByTag(segVisionVoiceMode, "1");
                Toast.makeText(this, lbl + " 상시 대기 준비됨 (연속 듣기 ON)", Toast.LENGTH_SHORT).show();
                return;
            }
            if (LocalWhisperStt.isDownloading()) return;
            btnWhisperStt.setEnabled(false);
            btnWhisperStt.setText("⏳ " + lbl + " 다운로드 중... 0%");
            LocalWhisperStt.downloadModel(this, new LocalWhisperStt.DownloadListener() {
                @Override
                public void onProgress(int percent, long downloadedBytes, long totalBytes) {
                    if (isFinishing() || isDestroyed()) return;
                    btnWhisperStt.setText("⏳ " + lbl + " 다운로드 중... " + (percent >= 0 ? (percent + "%") : (downloadedBytes / (1024 * 1024) + "MB")));
                }

                @Override
                public void onComplete(boolean ok, String message) {
                    if (isFinishing() || isDestroyed()) return;
                    btnWhisperStt.setEnabled(true);
                    if (ok) {
                        refresh_btnWhisperStt[0].run();
                        VoiceCommandManager.setContinuousMode(MainActivity.this, true);
                        setSelectedSegmentByTag(segVisionVoiceMode, "1");
                        Toast.makeText(MainActivity.this, lbl + " 준비 완료! 연속 듣기로 끊김 없이 명령할 수 있습니다.", Toast.LENGTH_LONG).show();
                    } else {
                        refresh_btnWhisperStt[0].run();
                        Toast.makeText(MainActivity.this, "다운로드 실패: " + message, Toast.LENGTH_LONG).show();
                    }
                }
            });
        });

        LinearLayout visionLiveBtnRow = new LinearLayout(this);
        visionLiveBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams vlbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vlbLp.topMargin = dp(10);
        cardVisionLive.addView(visionLiveBtnRow, vlbLp);

        Button btnVisionLiveListen = makeBalancedPillButton(getString(R.string.local_llm_vision_live_start), Style.FILLED, false);
        LinearLayout.LayoutParams vllLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        vllLp.rightMargin = dp(4);
        visionLiveBtnRow.addView(btnVisionLiveListen, vllLp);

        Button btnVisionLiveOverlay = makeBalancedPillButton(
                getString(VoiceCommandOverlay.isShowing() ? R.string.local_llm_vision_overlay_close : R.string.local_llm_vision_overlay_open),
                Style.TONAL, false);
        LinearLayout.LayoutParams vloLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        vloLp.leftMargin = dp(4);
        visionLiveBtnRow.addView(btnVisionLiveOverlay, vloLp);

        TextView tvVisionLiveState = makeBodyText(cardVisionLive, 11.5f, false);
        tvVisionLiveState.setText(R.string.voice_cmd_pill_ready);
        LinearLayout.LayoutParams vlsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vlsLp.topMargin = dp(6);
        tvVisionLiveState.setLayoutParams(vlsLp);

        Runnable ensureVisionModelOrPrompt = () -> {};
        btnVisionLiveListen.setOnClickListener(v -> {
            if (!ensureVisionModelReady()) return;
            if (!VoiceCommandManager.hasAudioPermission(this)) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 9201);
                Toast.makeText(this, R.string.voice_cmd_perm_required, Toast.LENGTH_SHORT).show();
                return;
            }
            VoiceCommandManager.State st = VoiceCommandManager.getState();
            if (st == VoiceCommandManager.State.LISTENING) {
                VoiceCommandManager.stopListeningOnly();
            } else if (st == VoiceCommandManager.State.RUNNING || st == VoiceCommandManager.State.SPEAKING) {
                VoiceCommandManager.stopAll();
            } else {
                VoiceCommandManager.startListening(this, VoiceCommandManager.isContinuousMode(this));
            }
        });

        btnVisionLiveOverlay.setOnClickListener(v -> {
            if (VoiceCommandOverlay.isShowing()) {
                VoiceCommandOverlay.hide();
                btnVisionLiveOverlay.setText(R.string.local_llm_vision_overlay_open);
            } else {
                if (!ensureVisionModelReady()) return;
                if (!VoiceCommandManager.hasAudioPermission(this)) {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 9201);
                    Toast.makeText(this, R.string.voice_cmd_perm_required, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (VoiceCommandOverlay.show(this)) {
                    btnVisionLiveOverlay.setText(R.string.local_llm_vision_overlay_close);
                    boolean useCont = VoiceCommandManager.isContinuousMode(this) && LocalWhisperStt.isReady(this);
                    VoiceCommandManager.startListening(this, useCont);
                }
            }
        });

        if (localLlmVisionVoiceListener != null) {
            VoiceCommandManager.removeListener(localLlmVisionVoiceListener);
        }
        final StringBuilder visionVoiceLogBuf = new StringBuilder();
        localLlmVisionVoiceListener = new VoiceCommandManager.VoiceListener() {
            @Override
            public void onStateChanged(VoiceCommandManager.State state, String detail) {
                if (isFinishing() || isDestroyed()) return;
                if (state == VoiceCommandManager.State.LISTENING) {
                    btnVisionVoice.setText("⏹");
                    btnVisionLiveListen.setText(R.string.local_llm_vision_live_stop);
                } else if (state == VoiceCommandManager.State.RUNNING) {
                    btnVisionVoice.setText("⏹");
                    btnVisionLiveListen.setText(R.string.local_llm_agent_stop);
                } else {
                    btnVisionVoice.setText("🎤");
                    btnVisionLiveListen.setText(R.string.local_llm_vision_live_start);
                }
                if (detail != null && !detail.isEmpty()) {
                    tvVisionLiveState.setText(detail);
                }
                btnVisionLiveOverlay.setText(VoiceCommandOverlay.isShowing()
                        ? R.string.local_llm_vision_overlay_close
                        : R.string.local_llm_vision_overlay_open);
                setSelectedSegmentByTag(segVisionVoiceMode, VoiceCommandManager.isContinuousMode(MainActivity.this) ? "1" : "0");
                setSelectedSegmentByTag(segVisionVoiceTts, VoiceCommandManager.isTtsEnabled(MainActivity.this) ? "1" : "0");
            }

            @Override
            public void onPartialText(String text) {
                if (isFinishing() || isDestroyed()) return;
                tvVisionLiveState.setText("🎤 “" + text + "”");
            }

            @Override
            public void onFinalCommand(String command) {
                if (isFinishing() || isDestroyed()) return;
                if (!LocalLlmManager.isActiveModelVisionCapable(MainActivity.this)) return;
                etVisionPrompt.setText(command);
                visionVoiceLogBuf.setLength(0);
                String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
                visionVoiceLogBuf.append("[").append(ts).append("] 🎤 [Vision] ")
                        .append(getString(R.string.local_llm_goal_prefix_fmt, command));
                tvVisionLog.setVisibility(View.VISIBLE);
                tvVisionLog.setText(visionVoiceLogBuf.toString());
                btnVisionRun.setEnabled(false);
                btnVisionStop.setEnabled(true);
                btnVisionClear.setEnabled(false);
                btnVisionClear.setVisibility(View.GONE);
            }

            @Override
            public void onAgentStep(int step, int maxSteps, String msg) {
                if (isFinishing() || isDestroyed()) return;
                if (!LocalLlmManager.isActiveModelVisionCapable(MainActivity.this)) return;
                String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
                visionVoiceLogBuf.append("\n[").append(ts).append("] [").append(step).append("/").append(maxSteps).append("] ").append(msg);
                tvVisionLog.setVisibility(View.VISIBLE);
                tvVisionLog.setText(visionVoiceLogBuf.toString());
            }

            @Override
            public void onAgentFinished(boolean ok, String summary) {
                if (isFinishing() || isDestroyed()) return;
                if (!LocalLlmManager.isActiveModelVisionCapable(MainActivity.this)) return;
                btnVisionRun.setEnabled(true);
                btnVisionRun.setText(R.string.local_llm_vision_run_btn);
                btnVisionStop.setEnabled(false);
                btnVisionStop.setText(R.string.local_llm_agent_stop);
                btnVisionClear.setEnabled(true);
                btnVisionClear.setVisibility(View.VISIBLE);
                refreshLocalLlmUi();
            }
        };
        VoiceCommandManager.addListener(localLlmVisionVoiceListener);

        // Card 1.8: Custom LLM Training Dataset Export (custom_dataset.jsonl, in Models & Engine sub-tab)
        LinearLayout cardDataset = makeCard(localLlmSecModels, getString(R.string.local_llm_dataset_title));
        TextView tvDsHint = makeBodyText(cardDataset, 12f, false);
        tvDsHint.setText(getString(R.string.local_llm_dataset_hint_fmt, AiTraceRecorder.MAX_SESSIONS));

        tvLocalLlmDatasetSummary = makeBodyText(cardDataset, 12.5f, true);
        tvLocalLlmDatasetSummary.setTextColor(colPrimary);
        LinearLayout.LayoutParams dsSumLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dsSumLp.topMargin = dp(6);
        tvLocalLlmDatasetSummary.setLayoutParams(dsSumLp);

        LinearLayout dsBtnRow = new LinearLayout(this);
        dsBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams dsBrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dsBrLp.topMargin = dp(10);
        cardDataset.addView(dsBtnRow, dsBrLp);

        Button btnDsSave = makeMaterialButton(dsBtnRow, getString(R.string.local_llm_dataset_save), Style.FILLED);
        btnDsSave.setTextSize(12f);
        btnDsSave.setSingleLine(true);
        LinearLayout.LayoutParams dsSaveLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f);
        dsSaveLp.rightMargin = dp(6);
        btnDsSave.setLayoutParams(dsSaveLp);
        btnDsSave.setOnClickListener(v -> startExportCustomDatasetSave());

        Button btnDsShare = makeMaterialButton(dsBtnRow, getString(R.string.local_llm_dataset_share), Style.TONAL);
        btnDsShare.setTextSize(12f);
        btnDsShare.setSingleLine(true);
        LinearLayout.LayoutParams dsShareLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.75f);
        dsShareLp.rightMargin = dp(6);
        btnDsShare.setLayoutParams(dsShareLp);
        btnDsShare.setOnClickListener(v -> shareCustomDatasetJsonl());

        Button btnDsClear = makeMaterialButton(dsBtnRow, getString(R.string.local_llm_dataset_clear_all), Style.OUTLINED);
        btnDsClear.setTextSize(12f);
        btnDsClear.setSingleLine(true);
        btnDsClear.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f));
        btnDsClear.setOnClickListener(v -> confirmClearAllAiTraces());

        // Card 2: Recommended GGUF Models (in Models & Engine sub-tab)
        LinearLayout cardPresets = makeCard(localLlmSecModels, getString(R.string.local_llm_recommended_models_title));
        TextView tvPresetHint = makeBodyText(cardPresets, 12f, false);
        tvPresetHint.setText(R.string.local_llm_preset_hint);

        tvLocalLlmDownloadStatus = makeBodyText(cardPresets, 12f, true);
        tvLocalLlmDownloadStatus.setVisibility(View.GONE);
        pbLocalLlmDownload = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbLocalLlmDownload.setMax(100);
        pbLocalLlmDownload.setVisibility(View.GONE);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(8));
        pbLp.topMargin = dp(6);
        cardPresets.addView(pbLocalLlmDownload, pbLp);

        btnLocalLlmCancelDownload = makeMaterialButton(cardPresets, getString(R.string.local_llm_cancel_download), Style.OUTLINED);
        btnLocalLlmCancelDownload.setVisibility(View.GONE);
        btnLocalLlmCancelDownload.setTextSize(12f);
        LinearLayout.LayoutParams cdLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cdLp.topMargin = dp(6);
        btnLocalLlmCancelDownload.setLayoutParams(cdLp);
        btnLocalLlmCancelDownload.setOnClickListener(v -> {
            btnLocalLlmCancelDownload.setEnabled(false);
            btnLocalLlmCancelDownload.setText(R.string.local_llm_cancelling);
            if (tvLocalLlmDownloadStatus != null) {
                tvLocalLlmDownloadStatus.setText(R.string.local_llm_cancelling_download);
            }
            LocalLlmManager.cancelDownload();
        });

        localLlmPresetContainer = new LinearLayout(this);
        localLlmPresetContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams pcLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pcLp.topMargin = dp(8);
        cardPresets.addView(localLlmPresetContainer, pcLp);

        // Card 3: Custom GGUF URL / Local file import (in Models & Engine sub-tab)
        LinearLayout cardCustom = makeCard(localLlmSecModels, getString(R.string.local_llm_add_custom_gguf));
        EditText etCustomUrl = new EditText(this);
        etCustomUrl.setHint("https://huggingface.co/.../model.gguf");
        etCustomUrl.setSingleLine(true);
        etCustomUrl.setTextSize(12.5f);
        etCustomUrl.setTextColor(colTextPrimary);
        etCustomUrl.setHintTextColor(colTextSecondary);
        etCustomUrl.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable etBg = new GradientDrawable();
        etBg.setCornerRadius(dp(10));
        etBg.setColor(colSurfaceAlt);
        etBg.setStroke(dp(1), colOutline);
        etCustomUrl.setBackground(etBg);
        cardCustom.addView(etCustomUrl, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout customBtnRow = new LinearLayout(this);
        customBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cbLp.topMargin = dp(8);
        cardCustom.addView(customBtnRow, cbLp);

        Button btnUrlDl = makeMaterialButton(customBtnRow, getString(R.string.local_llm_download_from_url), Style.FILLED);
        btnUrlDl.setTextSize(12f);
        LinearLayout.LayoutParams udlLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        udlLp.rightMargin = dp(6);
        btnUrlDl.setLayoutParams(udlLp);
        btnUrlDl.setOnClickListener(v -> {
            String url = etCustomUrl.getText() != null ? etCustomUrl.getText().toString().trim() : "";
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                Toast.makeText(this, R.string.local_llm_invalid_gguf_url, Toast.LENGTH_SHORT).show();
                return;
            }
            String fname = url.substring(url.lastIndexOf('/') + 1);
            int q = fname.indexOf('?');
            if (q >= 0) fname = fname.substring(0, q);
            if (fname.isEmpty()) fname = "custom_model.gguf";
            startLocalLlmDownload(url, fname);
        });

        Button btnPickGguf = makeMaterialButton(customBtnRow, getString(R.string.local_llm_import_file_device), Style.OUTLINED);
        btnPickGguf.setTextSize(12f);
        btnPickGguf.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btnPickGguf.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            try {
                startActivityForResult(intent, REQ_PICK_LLM_GGUF);
            } catch (Exception e) {
                Toast.makeText(this, R.string.local_llm_file_picker_unavailable, Toast.LENGTH_SHORT).show();
            }
        });

        localLlmCustomListContainer = new LinearLayout(this);
        localLlmCustomListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clLp.topMargin = dp(8);
        cardCustom.addView(localLlmCustomListContainer, clLp);

        selectLocalLlmSubTab(localLlmSubTabSelection);
        refreshLocalLlmUi();
        return page;
    }

    private LinearLayout buildLocalLlmSubTabBar(LinearLayout parent) {
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setGravity(android.view.Gravity.CENTER_VERTICAL);
        track.setPadding(dp(4), dp(4), dp(4), dp(4));
        track.setMinimumHeight(dp(44));
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setCornerRadius(dp(22));
        trackBg.setColor(isDark ? 0xFF171A20 : 0xFFE8EDF5);
        trackBg.setStroke(dp(1), colOutline);
        track.setBackground(trackBg);

        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        trackLp.topMargin = dp(8);
        trackLp.bottomMargin = dp(10);
        parent.addView(track, trackLp);

        String[] labels = new String[]{
                getString(R.string.local_llm_subtab_agent),
                getString(R.string.local_llm_subtab_models)
        };
        String[] tags = new String[]{"agent", "models"};
        int[] icons = new int[]{
                R.drawable.ic_llm_agent,
                R.drawable.ic_llm_models
        };

        for (int i = 0; i < tags.length; i++) {
            final String t = tags[i];
            LinearLayout item = new LinearLayout(this);
            item.setTag(t);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(android.view.Gravity.CENTER);
            item.setClickable(true);
            item.setFocusable(true);
            item.setPadding(dp(6), dp(6), dp(6), dp(6));

            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageResource(icons[i]);
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(15), dp(15));
            ivLp.rightMargin = dp(5);
            item.addView(iv, ivLp);

            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextSize(12.5f);
            tv.setSingleLine(true);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.addView(tv);

            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i > 0) itemLp.leftMargin = dp(2);
            track.addView(item, itemLp);
            item.setOnClickListener(v -> selectLocalLlmSubTab(t));
        }
        return track;
    }

    private void selectLocalLlmSubTab(String tag) {
        if (tag == null || tag.isEmpty() || "vision".equals(tag)) tag = "agent";
        localLlmSubTabSelection = tag;
        if (segLocalLlmSubTab != null) {
            for (int i = 0; i < segLocalLlmSubTab.getChildCount(); i++) {
                View child = segLocalLlmSubTab.getChildAt(i);
                if (!(child instanceof LinearLayout)) continue;
                LinearLayout item = (LinearLayout) child;
                boolean selected = tag.equals(item.getTag());
                if (selected) {
                    GradientDrawable pill = new GradientDrawable();
                    pill.setCornerRadius(dp(18));
                    pill.setColor(isDark ? 0xFF23334B : 0xFFFFFFFF);
                    pill.setStroke(dp(1), colPrimary);
                    item.setBackground(pill);
                    item.setElevation(dp(2));
                } else {
                    item.setBackground(null);
                    item.setElevation(0f);
                }
                for (int j = 0; j < item.getChildCount(); j++) {
                    View sub = item.getChildAt(j);
                    if (sub instanceof android.widget.ImageView) {
                        ((android.widget.ImageView) sub).setColorFilter(selected ? colPrimary : colTextSecondary);
                    } else if (sub instanceof TextView) {
                        TextView tv = (TextView) sub;
                        tv.setTextColor(selected ? colPrimary : colTextSecondary);
                        tv.setTypeface(Typeface.create("sans-serif-medium", selected ? Typeface.BOLD : Typeface.NORMAL));
                    }
                }
            }
        }
        if (localLlmSecAgent != null) {
            localLlmSecAgent.setVisibility("agent".equals(tag) ? View.VISIBLE : View.GONE);
        }
        if (localLlmSecVision != null) {
            localLlmSecVision.setVisibility(View.GONE);
        }
        if (localLlmSecModels != null) {
            localLlmSecModels.setVisibility("models".equals(tag) ? View.VISIBLE : View.GONE);
        }
        if ("vision".equals(tag)) {
            refreshVisionHubUi();
        }
    }


    private boolean ensureVisionModelReady() {
        if (LocalLlmManager.isActiveModelVisionCapable(this)) {
            return true;
        }
        for (LocalLlmManager.ModelPreset p : LocalLlmManager.PRESETS) {
            if (p.isVisionModel() && LocalLlmManager.isPresetInstalled(this, p)) {
                LocalLlmManager.setActiveModelName(this, p.fileName);
                refreshLocalLlmUi();
                return true;
            }
        }
        Toast.makeText(this, R.string.local_llm_vision_need_model, Toast.LENGTH_LONG).show();
        selectLocalLlmSubTab("models");
        return false;
    }

    private void refreshVisionHubUi() {
        if (tvVisionStatusBanner == null || visionQuickActionsBox == null) return;
        String active = LocalLlmManager.getActiveModelName(this);
        boolean activeIsVision = LocalLlmManager.isActiveModelVisionCapable(this);
        java.util.List<LocalLlmManager.ModelPreset> installedVision = new java.util.ArrayList<>();
        for (LocalLlmManager.ModelPreset p : LocalLlmManager.PRESETS) {
            if (p.isVisionModel() && LocalLlmManager.isPresetInstalled(this, p)) {
                installedVision.add(p);
            }
        }
        visionQuickActionsBox.removeAllViews();
        if (activeIsVision) {
            tvVisionStatusBanner.setText(getString(R.string.local_llm_vision_status_ready_fmt, active));
            tvVisionStatusBanner.setTextColor(colPrimary);
            if (installedVision.size() > 1) {
                for (int i = 0; i < installedVision.size(); i++) {
                    LocalLlmManager.ModelPreset p = installedVision.get(i);
                    boolean isAct = p.fileName.equals(active);
                    String shortName = "sico-gui-2b".equals(p.id) ? "Sico-GUI 2B"
                            : ("sico-gui-4b".equals(p.id) ? "Sico-GUI 4B" : p.id);
                    Button b = makeBalancedPillButton(
                            isAct ? ("✓ " + shortName) : shortName,
                            isAct ? Style.TONAL : Style.OUTLINED, false);
                    b.setTextSize(12f);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
                    if (i > 0) lp.leftMargin = dp(8);
                    visionQuickActionsBox.addView(b, lp);
                    if (!isAct) {
                        b.setOnClickListener(v -> {
                            LocalLlmManager.setActiveModelName(this, p.fileName);
                            refreshLocalLlmUi();
                        });
                    }
                }
            }
        } else if (!installedVision.isEmpty()) {
            tvVisionStatusBanner.setText(getString(R.string.local_llm_vision_status_switch_fmt,
                    active.isEmpty() ? "-" : active));
            tvVisionStatusBanner.setTextColor(colTextPrimary);
            for (int i = 0; i < installedVision.size(); i++) {
                LocalLlmManager.ModelPreset p = installedVision.get(i);
                Button b = makeBalancedPillButton(
                        getString(R.string.local_llm_vision_use_fmt, p.id.equals("sico-gui-2b") ? "Sico-GUI 2B" : "Sico-GUI 4B"),
                        Style.FILLED, false);
                b.setTextSize(11.5f);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
                if (i > 0) lp.leftMargin = dp(6);
                visionQuickActionsBox.addView(b, lp);
                b.setOnClickListener(v -> {
                    LocalLlmManager.setActiveModelName(this, p.fileName);
                    refreshLocalLlmUi();
                });
            }
        } else {
            tvVisionStatusBanner.setText(R.string.local_llm_vision_status_none);
            tvVisionStatusBanner.setTextColor(colTextSecondary);
            Button btnGoDl = makeBalancedPillButton(getString(R.string.local_llm_vision_go_download), Style.FILLED, false);
            btnGoDl.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(42)));
            visionQuickActionsBox.addView(btnGoDl);
            btnGoDl.setOnClickListener(v -> selectLocalLlmSubTab("models"));
        }
    }


    private boolean isLocalLlmPresetFile(String fileName) {
        if (fileName == null || fileName.isEmpty()) return false;
        for (LocalLlmManager.ModelPreset p : LocalLlmManager.PRESETS) {
            if (fileName.equals(p.fileName)) return true;
        }
        return false;
    }

    private void startLocalLlmDownload(String url, String fileName) {
        if (LocalLlmManager.isDownloading()) {
            Toast.makeText(this, R.string.local_llm_download_already_running, Toast.LENGTH_SHORT).show();
            return;
        }
        boolean isPreset = isLocalLlmPresetFile(fileName);
        if (isPreset) {
            hideLocalLlmDownloadBar();
            inlineDlFile = fileName;
            inlineDlText = getString(R.string.local_llm_download_preparing);
            inlineDlPercent = 0;
        } else {
            inlineDlFile = "";
            if (tvLocalLlmDownloadStatus != null) {
                tvLocalLlmDownloadStatus.setVisibility(View.VISIBLE);
                tvLocalLlmDownloadStatus.setText(getString(R.string.local_llm_download_preparing_file_fmt, fileName));
            }
            if (pbLocalLlmDownload != null) {
                pbLocalLlmDownload.setVisibility(View.VISIBLE);
                pbLocalLlmDownload.setProgress(0);
            }
            if (btnLocalLlmCancelDownload != null) {
                btnLocalLlmCancelDownload.setEnabled(true);
                btnLocalLlmCancelDownload.setText(R.string.local_llm_cancel_download);
                btnLocalLlmCancelDownload.setVisibility(View.VISIBLE);
            }
        }
        LocalLlmManager.downloadModelAsync(this, url, fileName, new LocalLlmManager.DownloadListener() {
            @Override
            public void onProgress(String fn, long downloadedBytes, long totalBytes, int percent) {
                runOnUiThread(() -> {
                    double dlMb = downloadedBytes / (1024.0 * 1024.0);
                    String txt = totalBytes > 0
                            ? String.format(java.util.Locale.US, getString(R.string.local_llm_download_progress_total_fmt), percent, dlMb, totalBytes / (1024.0 * 1024.0))
                            : String.format(java.util.Locale.US, getString(R.string.local_llm_download_progress_mb_fmt), dlMb);
                    if (isPreset && fn.equals(inlineDlFile)) {
                        inlineDlText = txt;
                        inlineDlPercent = Math.max(0, percent);
                        if (tvInlineDlStatus != null) {
                            tvInlineDlStatus.setText(txt);
                        }
                        if (pbInlineDl != null && percent >= 0) {
                            pbInlineDl.setProgress(percent);
                        }
                    } else {
                        if (tvLocalLlmDownloadStatus != null) {
                            tvLocalLlmDownloadStatus.setText(txt);
                        }
                        if (pbLocalLlmDownload != null && percent >= 0) {
                            pbLocalLlmDownload.setProgress(percent);
                        }
                    }
                });
            }

            @Override
            public void onComplete(String fn, java.io.File file) {
                runOnUiThread(() -> {
                    inlineDlFile = "";
                    inlineDlText = "";
                    inlineDlPercent = 0;
                    hideLocalLlmDownloadBar();
                    Toast.makeText(MainActivity.this, getString(R.string.local_llm_download_complete_fmt, fn), Toast.LENGTH_SHORT).show();
                    refreshLocalLlmUi();
                });
            }

            @Override
            public void onError(String fn, String errorMessage) {
                runOnUiThread(() -> {
                    if (!LocalLlmManager.isDownloading()) {
                        inlineDlFile = "";
                        inlineDlText = "";
                        inlineDlPercent = 0;
                        hideLocalLlmDownloadBar();
                    }
                    String detail = errorMessage != null ? errorMessage : "";
                    boolean cancelled = detail.contains("취소") || detail.toLowerCase(java.util.Locale.US).contains("cancel");
                    String displayMessage = cancelled ? detail : getString(R.string.local_llm_download_failed_fmt, detail);
                    Toast.makeText(MainActivity.this, displayMessage, Toast.LENGTH_SHORT).show();
                    refreshLocalLlmUi();
                });
            }
        });
        if (isPreset) {
            refreshLocalLlmUi();
        }
    }

    private void hideLocalLlmDownloadBar() {
        if (tvLocalLlmDownloadStatus != null) tvLocalLlmDownloadStatus.setVisibility(View.GONE);
        if (pbLocalLlmDownload != null) pbLocalLlmDownload.setVisibility(View.GONE);
        if (btnLocalLlmCancelDownload != null) btnLocalLlmCancelDownload.setVisibility(View.GONE);
    }

    private static String formatMbOrGb(long mb) {
        if (mb <= 0) return "0 MB";
        if (mb >= 1024) {
            return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0);
        }
        return mb + " MB";
    }

    private void refreshLocalLlmStatusText(boolean allowNativeCall) {
        if (tvLocalLlmStatus == null) return;
        org.json.JSONObject st = allowNativeCall
                ? LocalLlmManager.getStatusJson(this)
                : LocalLlmManager.getLiveStatusJson(this);
        renderLocalLlmStatusText(st);
    }

    private String compactGpuName(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = s.replace("QUALCOMM ", "").replace("Qualcomm ", "");
        s = s.replace("(TM)", "").replace("(R)", "");
        s = s.replaceAll("\\s+", " ").trim();
        return s;
    }

    private GradientDrawable makePillDrawable(int bgColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(radiusDp));
        gd.setColor(bgColor);
        if (strokeColor != 0) {
            gd.setStroke(dp(1), strokeColor);
        }
        return gd;
    }

    private TextView makeDashboardTile(LinearLayout parent, String title, boolean addRightMargin, TextView[] outState, TextView[] outSub) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(10), dp(8), dp(10), dp(8));
        tile.setBackground(makePillDrawable(isDark ? 0xFF161920 : 0xFFF7F9FC, colOutline, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (addRightMargin) {
            lp.rightMargin = dp(6);
        }
        parent.addView(tile, lp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        tile.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(11.5f);
        tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvTitle.setTextColor(colTextSecondary);
        top.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvState = new TextView(this);
        tvState.setTextSize(11f);
        tvState.setTypeface(null, android.graphics.Typeface.BOLD);
        tvState.setTextColor(colTextSecondary);
        top.addView(tvState);

        TextView tvSub = new TextView(this);
        tvSub.setTextSize(11.5f);
        tvSub.setTextColor(colTextPrimary);
        tvSub.setSingleLine(true);
        tvSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(3);
        tile.addView(tvSub, subLp);

        outState[0] = tvState;
        outSub[0] = tvSub;
        return tvSub;
    }

    private TextView makeStatColumn(LinearLayout parent, String label, boolean addRightMargin) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(6), dp(8), dp(6), dp(8));
        col.setBackground(makePillDrawable(isDark ? 0xFF161920 : 0xFFF7F9FC, 0, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (addRightMargin) {
            lp.rightMargin = dp(6);
        }
        parent.addView(col, lp);

        TextView tvVal = new TextView(this);
        tvVal.setText("-");
        tvVal.setTextSize(13f);
        tvVal.setTypeface(null, android.graphics.Typeface.BOLD);
        tvVal.setTextColor(colTextPrimary);
        tvVal.setSingleLine(true);
        tvVal.setGravity(android.view.Gravity.CENTER);
        col.addView(tvVal, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvLbl = new TextView(this);
        tvLbl.setText(label);
        tvLbl.setTextSize(10.5f);
        tvLbl.setTextColor(colTextSecondary);
        tvLbl.setGravity(android.view.Gravity.CENTER);
        LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lblLp.topMargin = dp(2);
        col.addView(tvLbl, lblLp);

        return tvVal;
    }

    private void buildLocalLlmDashboard(LinearLayout cardEngine) {
        LinearLayout dash = new LinearLayout(this);
        dash.setOrientation(LinearLayout.VERTICAL);
        dash.setPadding(dp(12), dp(12), dp(12), dp(12));
        dash.setBackground(makePillDrawable(colSurfaceAlt, colOutline, 14));
        LinearLayout.LayoutParams dashLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dashLp.topMargin = dp(2);
        dashLp.bottomMargin = dp(6);
        cardEngine.addView(dash, dashLp);

        // Row 1: Engine status dot + title + accelerator badge
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        dash.addView(headerRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        vLocalLlmStatusDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(0xFF34D399);
        vLocalLlmStatusDot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.rightMargin = dp(8);
        headerRow.addView(vLocalLlmStatusDot, dotLp);

        tvLocalLlmStatus = new TextView(this);
        tvLocalLlmStatus.setTextSize(13.5f);
        tvLocalLlmStatus.setTypeface(null, android.graphics.Typeface.BOLD);
        tvLocalLlmStatus.setTextColor(colTextPrimary);
        headerRow.addView(tvLocalLlmStatus, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        tvLocalLlmStateBadge = new TextView(this);
        tvLocalLlmStateBadge.setTextSize(10.5f);
        tvLocalLlmStateBadge.setTypeface(null, android.graphics.Typeface.BOLD);
        tvLocalLlmStateBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
        tvLocalLlmStateBadge.setTextColor(colOnTonal);
        tvLocalLlmStateBadge.setBackground(makePillDrawable(colTonalBg, 0, 99));
        headerRow.addView(tvLocalLlmStateBadge);

        tvLocalLlmStateSub = new TextView(this);
        tvLocalLlmStateSub.setTextSize(11.5f);
        tvLocalLlmStateSub.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(3);
        subLp.leftMargin = dp(16);
        dash.addView(tvLocalLlmStateSub, subLp);

        // Subtle divider
        View div = new View(this);
        div.setBackgroundColor(isDark ? 0x22FFFFFF : 0x18000000);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        divLp.topMargin = dp(10);
        divLp.bottomMargin = dp(9);
        dash.addView(div, divLp);

        // Row 2: Active model highlight
        TextView tvModelLbl = new TextView(this);
        tvModelLbl.setText(R.string.local_llm_active_model_label);
        tvModelLbl.setTextSize(10.5f);
        tvModelLbl.setTextColor(colTextSecondary);
        dash.addView(tvModelLbl);

        tvLocalLlmModelName = new TextView(this);
        tvLocalLlmModelName.setTextSize(12.5f);
        tvLocalLlmModelName.setTypeface(null, android.graphics.Typeface.BOLD);
        tvLocalLlmModelName.setTextColor(colTextPrimary);
        tvLocalLlmModelName.setSingleLine(true);
        tvLocalLlmModelName.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams mnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mnLp.topMargin = dp(2);
        dash.addView(tvLocalLlmModelName, mnLp);

        // Row 3a: Hexagon NPU backend tile
        LinearLayout npuRow = new LinearLayout(this);
        npuRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams npuLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        npuLp.topMargin = dp(10);
        dash.addView(npuRow, npuLp);

        TextView[] hxState = new TextView[1];
        TextView[] hxSub = new TextView[1];
        makeDashboardTile(npuRow, "Hexagon NPU", false, hxState, hxSub);
        tvLocalLlmHexagonState = hxState[0];
        tvLocalLlmHexagonSub = hxSub[0];

        // Row 3b: 2-column GPU backend tiles (OpenCL / Vulkan)
        LinearLayout gpuRow = new LinearLayout(this);
        gpuRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams gpuLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gpuLp.topMargin = dp(6);
        dash.addView(gpuRow, gpuLp);

        TextView[] clState = new TextView[1];
        TextView[] clSub = new TextView[1];
        makeDashboardTile(gpuRow, "OpenCL", true, clState, clSub);
        tvLocalLlmOpenClState = clState[0];
        tvLocalLlmOpenClSub = clSub[0];

        TextView[] vkState = new TextView[1];
        TextView[] vkSub = new TextView[1];
        makeDashboardTile(gpuRow, "Vulkan", false, vkState, vkSub);
        tvLocalLlmVulkanState = vkState[0];
        tvLocalLlmVulkanSub = vkSub[0];

        // Row 4: 3-column memory metrics
        LinearLayout statRow = new LinearLayout(this);
        statRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = dp(8);
        dash.addView(statRow, srLp);

        tvLocalLlmStatAppRam = makeStatColumn(statRow, getString(R.string.local_llm_app_ram_label), true);
        tvLocalLlmStatModelRam = makeStatColumn(statRow, getString(R.string.local_llm_model_ram_label), true);
        tvLocalLlmStatFreeRam = makeStatColumn(statRow, getString(R.string.local_llm_available_ram_label), false);

        // Optional warning / crash / error notice pill
        tvLocalLlmNotice = new TextView(this);
        tvLocalLlmNotice.setTextSize(11.5f);
        tvLocalLlmNotice.setPadding(dp(10), dp(6), dp(10), dp(6));
        tvLocalLlmNotice.setVisibility(View.GONE);
        tvLocalLlmNotice.setTextColor(isDark ? 0xFFFDE68A : 0xFF92400E);
        tvLocalLlmNotice.setBackground(makePillDrawable(isDark ? 0x33F59E0B : 0x22F59E0B, isDark ? 0x66F59E0B : 0x55D97706, 8));
        LinearLayout.LayoutParams ntLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ntLp.topMargin = dp(8);
        dash.addView(tvLocalLlmNotice, ntLp);
    }

    private void renderLocalLlmStatusText(org.json.JSONObject st) {
        if (tvLocalLlmStatus == null || st == null) return;
        boolean hasNative = st.optBoolean("native_loaded", false);
        boolean gpuAvail = st.optBoolean("gpu_available", false);
        String gpuName = st.optString("gpu_name", "");
        boolean hexagonAvail = st.optBoolean("hexagon_available", false);
        String hexagonName = st.optString("hexagon_name", "");
        boolean openclAvail = st.optBoolean("opencl_available", false);
        String openclName = st.optString("opencl_name", "");
        boolean vulkanAvail = st.optBoolean("vulkan_available", false);
        String vulkanName = st.optString("vulkan_name", "");
        boolean loaded = st.optBoolean("model_loaded", false);
        String runState = st.optString("runtime_state", loaded ? "loaded" : "unloaded");
        String loadedBk = st.optString("loaded_backend", "none");
        String activeModel = st.optString("active_model", "");
        long modelMb = st.optLong("loaded_model_mb", 0L);
        long modelRamMb = st.optLong("model_ram_mb", 0L);
        long rssMb = st.optLong("app_rss_mb", -1L);
        long availMb = st.optLong("device_avail_mb", -1L);
        long remainSec = st.optLong("unload_remain_sec", 0L);
        String fbTrace = st.optString("fallback_trace", "");
        String lastBk = st.optString("last_backend", "");
        boolean vkCrashed = st.optBoolean("vulkan_crashed", false);
        boolean clCrashed = st.optBoolean("opencl_crashed", false);

        int colGreen = isDark ? 0xFF34D399 : 0xFF059669;
        int colAmber = isDark ? 0xFFFBBF24 : 0xFFD97706;
        int colRed = isDark ? 0xFFF87171 : 0xFFDC2626;

        int dotColor = colGreen;
        String title;
        String sub;
        String badgeText = getString(R.string.local_llm_status_idle);
        int badgeBg = isDark ? 0xFF2B3447 : 0xFFE2E8F0;
        int badgeFg = isDark ? 0xFFD3E3FD : 0xFF334155;

        if (!hasNative) {
            dotColor = colRed;
            title = getString(R.string.local_llm_status_engine_missing);
            sub = getString(R.string.local_llm_status_install_official_apk);
            badgeText = "OFF";
            badgeBg = colDangerBg;
            badgeFg = colOnDanger;
        } else if ("loading".equals(runState)) {
            dotColor = colPrimary;
            title = getString(R.string.local_llm_status_model_loading);
            sub = getString(R.string.local_llm_status_loading_weights);
            badgeText = "LOADING";
            badgeBg = colTonalBg;
            badgeFg = colOnTonal;
        } else if ("generating".equals(runState)) {
            dotColor = colPrimary;
            title = getString(R.string.local_llm_status_inference_running);
            String bk = lastBk.isEmpty() ? loadedBk : lastBk;
            sub = fbTrace.isEmpty()
                    ? getString(R.string.local_llm_status_acceleration_backend_fmt, bk)
                    : getString(R.string.local_llm_status_fallback_fmt, fbTrace);
            badgeText = bk.isEmpty() || "none".equals(bk) ? "RUN" : bk.toUpperCase(java.util.Locale.US);
            badgeBg = colTonalBg;
            badgeFg = colOnTonal;
        } else if (loaded) {
            dotColor = colGreen;
            title = getString(R.string.local_llm_status_model_loaded);
            sub = remainSec > 0
                    ? getString(R.string.local_llm_status_unload_remaining_fmt, remainSec)
                    : getString(R.string.local_llm_status_memory_resident);
            badgeText = loadedBk.isEmpty() || "none".equals(loadedBk) ? "LOADED" : loadedBk.toUpperCase(java.util.Locale.US);
            badgeBg = isDark ? 0x2634D399 : 0x1F059669;
            badgeFg = colGreen;
        } else {
            dotColor = activeModel.isEmpty() ? colAmber : colGreen;
            title = getString(R.string.local_llm_status_llama_ready);
            sub = activeModel.isEmpty() ? getString(R.string.local_llm_download_model_hint) : getString(R.string.local_llm_status_unloaded_auto_load);
            if (!lastBk.isEmpty()) {
                badgeText = lastBk.toUpperCase(java.util.Locale.US);
                badgeBg = colTonalBg;
                badgeFg = colOnTonal;
            }
        }

        if (vLocalLlmStatusDot != null && vLocalLlmStatusDot.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) vLocalLlmStatusDot.getBackground()).setColor(dotColor);
        }
        tvLocalLlmStatus.setText(title);
        if (tvLocalLlmStateSub != null) tvLocalLlmStateSub.setText(sub);
        if (tvLocalLlmStateBadge != null) {
            tvLocalLlmStateBadge.setText(badgeText);
            tvLocalLlmStateBadge.setTextColor(badgeFg);
            tvLocalLlmStateBadge.setBackground(makePillDrawable(badgeBg, 0, 99));
        }
        if (tvLocalLlmModelName != null) {
            tvLocalLlmModelName.setText(activeModel.isEmpty() ? getString(R.string.local_llm_status_no_model_selected) : activeModel);
            tvLocalLlmModelName.setTextColor(activeModel.isEmpty() ? colTextSecondary : colTextPrimary);
        }

        if (tvLocalLlmHexagonState != null && tvLocalLlmHexagonSub != null) {
            if (hasNative && hexagonAvail) {
                tvLocalLlmHexagonState.setText("● " + getString(R.string.local_llm_status_supported));
                tvLocalLlmHexagonState.setTextColor(colGreen);
                String nm = compactGpuName(hexagonName);
                tvLocalLlmHexagonSub.setText(nm.isEmpty() ? getString(R.string.local_llm_status_gpu_acceleration_available) : nm);
            } else {
                tvLocalLlmHexagonState.setText("○ " + getString(R.string.local_llm_status_not_supported));
                tvLocalLlmHexagonState.setTextColor(colTextSecondary);
                tvLocalLlmHexagonSub.setText(hasNative ? getString(R.string.local_llm_status_cpu_other_backend) : getString(R.string.local_llm_status_engine_required));
            }
        }
        if (tvLocalLlmOpenClState != null && tvLocalLlmOpenClSub != null) {
            if (hasNative && openclAvail) {
                tvLocalLlmOpenClState.setText("● " + getString(R.string.local_llm_status_supported));
                tvLocalLlmOpenClState.setTextColor(colGreen);
                String nm = compactGpuName(openclName);
                tvLocalLlmOpenClSub.setText(nm.isEmpty() ? getString(R.string.local_llm_status_gpu_acceleration_available) : nm);
            } else {
                tvLocalLlmOpenClState.setText("○ " + getString(R.string.local_llm_status_not_supported));
                tvLocalLlmOpenClState.setTextColor(colTextSecondary);
                tvLocalLlmOpenClSub.setText(hasNative ? getString(R.string.local_llm_status_cpu_other_backend) : getString(R.string.local_llm_status_engine_required));
            }
        }
        if (tvLocalLlmVulkanState != null && tvLocalLlmVulkanSub != null) {
            if (hasNative && vulkanAvail) {
                tvLocalLlmVulkanState.setText("● " + getString(R.string.local_llm_status_supported));
                tvLocalLlmVulkanState.setTextColor(colGreen);
                String nm = compactGpuName(vulkanName);
                tvLocalLlmVulkanSub.setText(nm.isEmpty() ? getString(R.string.local_llm_status_gpu_acceleration_available) : nm);
            } else if (hasNative && gpuAvail && !openclAvail) {
                tvLocalLlmVulkanState.setText("● " + getString(R.string.local_llm_status_supported));
                tvLocalLlmVulkanState.setTextColor(colGreen);
                String nm = compactGpuName(gpuName);
                tvLocalLlmVulkanSub.setText(nm.isEmpty() ? getString(R.string.local_llm_status_gpu_acceleration_available) : nm);
            } else {
                tvLocalLlmVulkanState.setText("○ " + getString(R.string.local_llm_status_not_supported));
                tvLocalLlmVulkanState.setTextColor(colTextSecondary);
                tvLocalLlmVulkanSub.setText(hasNative ? getString(R.string.local_llm_status_cpu_other_backend) : getString(R.string.local_llm_status_engine_required));
            }
        }

        if (tvLocalLlmStatAppRam != null) {
            tvLocalLlmStatAppRam.setText(rssMb > 0 ? formatMbOrGb(rssMb) : "-");
        }
        if (tvLocalLlmStatModelRam != null) {
            if (modelRamMb > 0) {
                tvLocalLlmStatModelRam.setText(formatMbOrGb(modelRamMb));
            } else if (loaded && modelMb > 0) {
                tvLocalLlmStatModelRam.setText("~" + formatMbOrGb(modelMb));
            } else {
                tvLocalLlmStatModelRam.setText(loaded ? getString(R.string.local_llm_loaded_label) : "-");
            }
        }
        if (tvLocalLlmStatFreeRam != null) {
            tvLocalLlmStatFreeRam.setText(availMb > 0 ? formatMbOrGb(availMb) : "-");
        }

        if (tvLocalLlmNotice != null) {
            StringBuilder notice = new StringBuilder();
            if (!hasNative) {
                String nerr = st.optString("native_error", "");
                if (!nerr.isEmpty()) notice.append(getString(R.string.error_fmt, nerr));
            }
            if (!fbTrace.isEmpty() && !"generating".equals(runState)) {
                if (notice.length() > 0) notice.append("\n");
                notice.append(getString(R.string.local_llm_status_fallback_history_fmt, fbTrace));
            }
            if (vkCrashed || clCrashed) {
                if (notice.length() > 0) notice.append("\n");
                notice.append(getString(R.string.local_llm_status_previous_crash));
                if (vkCrashed) notice.append(getString(R.string.local_llm_status_vulkan_skipped));
                if (clCrashed) notice.append(getString(R.string.local_llm_status_opencl_skipped));
            }
            if (notice.length() > 0) {
                tvLocalLlmNotice.setText(notice.toString().trim());
                tvLocalLlmNotice.setVisibility(View.VISIBLE);
            } else {
                tvLocalLlmNotice.setVisibility(View.GONE);
            }
        }
    }

    private void unloadLocalLlmSafely(String doneToast) {
        boolean busy = LocalLlmAgent.isRunning() || LocalLlmManager.isInferenceBusy();
        if (LocalLlmAgent.isRunning()) {
            LocalLlmAgent.cancel();
        } else if (LocalLlmManager.isInferenceBusy()) {
            LocalLlmManager.cancelGeneration();
        }
        if (busy) {
            Toast.makeText(this, R.string.local_llm_apply_after_inference_hint, Toast.LENGTH_SHORT).show();
        }
        LocalLlmManager.unloadAsync(() -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            refreshLocalLlmUi();
            if (doneToast != null && !doneToast.isEmpty()) {
                Toast.makeText(this, doneToast, Toast.LENGTH_SHORT).show();
            }
        }));
    }

    private void deleteLocalLlmModelSafely(String fileName) {
        boolean busy = LocalLlmAgent.isRunning() || LocalLlmManager.isInferenceBusy();
        if (LocalLlmAgent.isRunning()) {
            LocalLlmAgent.cancel();
        }
        if (busy) {
            Toast.makeText(this, R.string.local_llm_delete_after_inference_hint, Toast.LENGTH_SHORT).show();
        }
        LocalLlmManager.deleteModelAsync(this, fileName, () -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            refreshLocalLlmUi();
            Toast.makeText(this, R.string.toast_deleted, Toast.LENGTH_SHORT).show();
        }));
    }

    private void startExportCustomDatasetSave() {
        AiTraceRecorder.DatasetExportStats stats = AiTraceRecorder.getTrainingDatasetStats(this);
        if (stats.totalSamples <= 0) {
            Toast.makeText(this, R.string.local_llm_dataset_no_export, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/octet-stream");
        intent.putExtra(Intent.EXTRA_TITLE, "custom_dataset.jsonl");
        startActivityForResult(intent, REQ_CREATE_LLM_DATASET);
    }

    private void shareCustomDatasetJsonl() {
        AiTraceRecorder.DatasetExportStats stats = AiTraceRecorder.getTrainingDatasetStats(this);
        if (stats.totalSamples <= 0) {
            Toast.makeText(this, R.string.local_llm_dataset_no_share, Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            try {
                java.io.File outFile = ApkFileProvider.createExportFile(this, "custom_dataset.jsonl");
                AiTraceRecorder.DatasetExportStats res;
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile)) {
                    res = AiTraceRecorder.writeTrainingDatasetJsonl(this, fos);
                }
                Uri uri = ApkFileProvider.getExportUri(this, outFile.getName());
                runOnUiThread(() -> {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("application/octet-stream");
                    share.putExtra(Intent.EXTRA_STREAM, uri);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(
                            share,
                            getString(R.string.local_llm_dataset_share_chooser_fmt, res.exportedSessions, res.totalSamples)));
                });
            } catch (Throwable e) {
                runOnUiThread(() -> Toast.makeText(this,
                        getString(R.string.local_llm_dataset_share_failed_fmt, e.getMessage()),
                        Toast.LENGTH_SHORT).show());
            }
        }, "share-llm-dataset").start();
    }

    private void confirmClearAllAiTraces() {
        AiTraceRecorder.DatasetExportStats stats = AiTraceRecorder.getTrainingDatasetStats(this);
        if (stats.totalSessions <= 0) {
            Toast.makeText(this, R.string.ai_trace_no_records_to_delete, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.ai_trace_clear_confirm_title)
                .setMessage(getString(R.string.ai_trace_clear_confirm_message, stats.totalSessions, stats.totalSamples))
                .setPositiveButton(R.string.ai_trace_clear_all, (d, w) -> {
                    expandedTraceIds.clear();
                    AiTraceRecorder.clearAll(this);
                    refreshAiTracesUi();
                    refreshLocalLlmUi();
                    Toast.makeText(this, R.string.ai_trace_clear_success, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.ai_trace_cancel, null)
                .show();
    }

    private void updateLocalLlmDatasetSummaryUi() {
        if (tvLocalLlmDatasetSummary == null) return;
        AiTraceRecorder.DatasetExportStats stats = AiTraceRecorder.getTrainingDatasetStats(this);
        tvLocalLlmDatasetSummary.setText(getString(R.string.local_llm_dataset_summary_fmt, stats.exportedSessions, stats.totalSamples, stats.totalSessions, AiTraceRecorder.MAX_SESSIONS));
    }

    private void refreshLocalLlmUi() {
        updateLocalLlmDatasetSummaryUi();
        refreshVisionHubUi();
        if (tvLocalLlmStatus == null) return;
        org.json.JSONObject st = (LocalLlmManager.isInferenceBusy() || LocalLlmAgent.isRunning())
                ? LocalLlmManager.getLiveStatusJson(this)
                : LocalLlmManager.getStatusJson(this);
        renderLocalLlmStatusText(st);
        String activeModel = st.optString("active_model", "");
        if (tvAgentModeBadge != null) {
            boolean isVlm = LocalLlmManager.isActiveModelVisionCapable(this);
            if (activeModel == null || activeModel.isEmpty()) {
                tvAgentModeBadge.setText("⚠️ 모델 미선택 · 탭하여 모델·엔진에서 선택");
                tvAgentModeBadge.setTextColor(isDark ? 0xFFFBBF24 : 0xFFB45309);
            } else if (isVlm) {
                tvAgentModeBadge.setText("👁️ 비전(VLM) 에이전트 모드 · " + activeModel);
                tvAgentModeBadge.setTextColor(isDark ? 0xFF93C5FD : 0xFF1D4ED8);
            } else {
                tvAgentModeBadge.setText("⚡ 텍스트 에이전트 모드 · " + activeModel);
                tvAgentModeBadge.setTextColor(isDark ? 0xFF67E8F9 : 0xFF0E7490);
            }
        }

        if (localLlmPresetContainer != null) {
            localLlmPresetContainer.removeAllViews();
            tvInlineDlStatus = null;
            pbInlineDl = null;
            String curDlFile = LocalLlmManager.isDownloading() ? LocalLlmManager.getActiveDownloadFile() : "";
            boolean anyDownloading = !curDlFile.isEmpty();
            java.util.Set<String> presetFiles = new java.util.HashSet<>();
            for (LocalLlmManager.ModelPreset preset : LocalLlmManager.PRESETS) {
                presetFiles.add(preset.fileName);
                boolean installed = LocalLlmManager.isPresetInstalled(this, preset);
                boolean isActive = preset.fileName.equals(activeModel);
                boolean isDownloadingThis = !curDlFile.isEmpty() && preset.fileName.equals(curDlFile);

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(10), dp(10), dp(10), dp(10));
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(12));
                bg.setColor(colSurfaceAlt);
                bg.setStroke(dp(1), isActive ? colPrimary : colOutline);
                row.setBackground(bg);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rLp.topMargin = dp(8);
                localLlmPresetContainer.addView(row, rLp);

                TextView tvName = makeBodyText(row, 13.5f, true);
                tvName.setText(preset.getLocalizedDisplayName(this) + (isActive ? getString(R.string.local_llm_in_use_suffix_spaced) : ""));

                TextView tvMeta = makeBodyText(row, 11.5f, true);
                tvMeta.setTextColor(colPrimary);
                tvMeta.setText(preset.sizeLabel + " · " + preset.getLocalizedBadge(this));

                String localizedSpec = preset.getLocalizedRecommendedSpec(this);
                if (localizedSpec != null && !localizedSpec.isEmpty()) {
                    TextView tvSpec = makeBodyText(row, 11f, false);
                    tvSpec.setTextColor(colTextSecondary);
                    tvSpec.setText(localizedSpec);
                }
                String localizedDesc = preset.getLocalizedDescription(this);
                if (localizedDesc != null && !localizedDesc.isEmpty()) {
                    TextView tvDesc = makeBodyText(row, 11.5f, false);
                    tvDesc.setTextColor(colTextPrimary);
                    tvDesc.setText(localizedDesc);
                    LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    dLp.topMargin = dp(3);
                    tvDesc.setLayoutParams(dLp);
                }

                LinearLayout btns = new LinearLayout(this);
                btns.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                bLp.topMargin = dp(8);
                row.addView(btns, bLp);

                if (!installed && isDownloadingThis) {
                    TextView dlTxt = makeBodyText(row, 12f, true);
                    dlTxt.setText(!inlineDlText.isEmpty()
                            ? inlineDlText
                            : getString(R.string.local_llm_download_progress_percent_fmt, LocalLlmManager.getActiveDownloadPercent()));
                    LinearLayout.LayoutParams dtLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    dtLp.topMargin = dp(6);
                    dlTxt.setLayoutParams(dtLp);
                    tvInlineDlStatus = dlTxt;

                    android.widget.ProgressBar dlPb = new android.widget.ProgressBar(
                            this, null, android.R.attr.progressBarStyleHorizontal);
                    dlPb.setMax(100);
                    dlPb.setProgress(Math.max(inlineDlPercent, LocalLlmManager.getActiveDownloadPercent()));
                    LinearLayout.LayoutParams dpLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(8));
                    dpLp.topMargin = dp(4);
                    row.addView(dlPb, dpLp);
                    pbInlineDl = dlPb;

                    Button btnCancel = makeMaterialButton(btns, getString(R.string.local_llm_cancel_download), Style.OUTLINED);
                    btnCancel.setTextSize(12f);
                    btnCancel.setLayoutParams(new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                    btnCancel.setOnClickListener(v -> {
                        btnCancel.setEnabled(false);
                        btnCancel.setText(R.string.local_llm_cancelling);
                        inlineDlText = getString(R.string.local_llm_cancelling_download);
                        if (tvInlineDlStatus != null) {
                            tvInlineDlStatus.setText(inlineDlText);
                        }
                        LocalLlmManager.cancelDownload();
                    });
                } else if (!installed) {
                    Button btnDl = makeMaterialButton(btns,
                            anyDownloading ? getString(R.string.local_llm_another_model_downloading) : getString(R.string.local_llm_download_size_fmt, preset.sizeLabel),
                            Style.FILLED);
                    btnDl.setTextSize(12f);
                    btnDl.setEnabled(!anyDownloading);
                    btnDl.setAlpha(anyDownloading ? 0.45f : 1.0f);
                    btnDl.setLayoutParams(new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                    btnDl.setOnClickListener(v -> startLocalLlmDownload(preset.url, preset.fileName));
                } else {
                    Button btnUse = makeMaterialButton(btns, getString(isActive ? R.string.local_llm_selected : R.string.local_llm_use_this_model), isActive ? Style.OUTLINED : Style.FILLED);
                    btnUse.setEnabled(!isActive);
                    btnUse.setTextSize(12f);
                    LinearLayout.LayoutParams useLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    useLp.rightMargin = dp(6);
                    btnUse.setLayoutParams(useLp);
                    btnUse.setOnClickListener(v -> {
                        LocalLlmManager.setActiveModelName(this, preset.fileName);
                        unloadLocalLlmSafely(getString(R.string.local_llm_active_model_changed_fmt, preset.displayName));
                        refreshLocalLlmUi();
                    });

                    Button btnDel = makeMaterialButton(btns, getString(R.string.btn_delete), Style.OUTLINED);
                    btnDel.setTextSize(12f);
                    btnDel.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f));
                    btnDel.setOnClickListener(v -> deleteLocalLlmModelSafely(preset.fileName));
                }
            }

            if (localLlmCustomListContainer != null) {
                localLlmCustomListContainer.removeAllViews();
                for (java.io.File f : LocalLlmManager.listInstalledModels(this)) {
                    if (presetFiles.contains(f.getName())) continue;
                    boolean isActive = f.getName().equals(activeModel);
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    rLp.topMargin = dp(6);
                    localLlmCustomListContainer.addView(row, rLp);

                    TextView tv = makeBodyText(row, 12f, isActive);
                    long mb = Math.round(f.length() / (1024.0 * 1024.0));
                    tv.setText(f.getName() + " (" + mb + " MB)" + (isActive ? getString(R.string.local_llm_in_use_suffix) : ""));
                    tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                    if (!isActive) {
                        Button bSel = makeMaterialButton(row, getString(R.string.auto_dialog_select), Style.OUTLINED);
                        bSel.setTextSize(11f);
                        bSel.setOnClickListener(v -> {
                            LocalLlmManager.setActiveModelName(this, f.getName());
                            unloadLocalLlmSafely(getString(R.string.local_llm_active_model_changed_fmt, f.getName()));
                            refreshLocalLlmUi();
                        });
                    }
                    Button bDel = makeMaterialButton(row, getString(R.string.btn_delete), Style.OUTLINED);
                    bDel.setTextSize(11f);
                    bDel.setOnClickListener(v -> deleteLocalLlmModelSafely(f.getName()));
                }
            }
        }
    }

    private View buildTabVersion() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardVer = makeCard(root, getString(R.string.card_version));
        tvVersionInfo = makeBodyText(cardVer, 13.5f, true);

        LinearLayout verBtnRow = new LinearLayout(this);
        verBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        verBtnRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams verRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        verRowLp.topMargin = dp(10);
        cardVer.addView(verBtnRow, verRowLp);

        btnCheckUpdate = makeMaterialButton(verBtnRow, getString(R.string.btn_check_update), Style.OUTLINED);
        btnCheckUpdate.setSingleLine(true);
        btnCheckUpdate.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btnCheckUpdate.setTextSize(11.5f);
        applyTopButtonIcon(btnCheckUpdate, R.drawable.ic_ver_check, Style.OUTLINED);
        LinearLayout.LayoutParams chkLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        chkLp.rightMargin = dp(6);
        btnCheckUpdate.setLayoutParams(chkLp);
        btnCheckUpdate.setOnClickListener(v -> {
            tvUpdateProgress.setVisibility(View.GONE);
            Toast.makeText(this, getString(R.string.toast_checking_update), Toast.LENGTH_SHORT).show();
            AppUpdateHelper.checkLatestAsync(this, true, () -> {
                refreshUi();
                AppUpdateHelper.UpdateInfo info = AppUpdateHelper.getCachedInfo(this);
                if (info.checking) return;
                if (info.error != null && !info.error.isEmpty()) {
                    Toast.makeText(this, getString(R.string.toast_check_update_fail_fmt, info.error), Toast.LENGTH_SHORT).show();
                } else if (info.updateAvailable && info.latestTag != null && !info.latestTag.isEmpty()) {
                    Toast.makeText(this, getString(R.string.toast_new_version_fmt, info.latestTag), Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, getString(R.string.toast_already_latest_fmt, info.currentVersion), Toast.LENGTH_SHORT).show();
                }
            });
        });

        btnDoUpdate = makeMaterialButton(verBtnRow, getString(R.string.btn_update), Style.FILLED);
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
            btnDoUpdate.setText(getString(R.string.btn_preparing));
            tvUpdateProgress.setVisibility(View.VISIBLE);
            tvUpdateProgress.setText(getString(!isLite && ShizukuBridge.hasPermission() ? R.string.progress_shizuku_prep : R.string.progress_apk_prep));
            AppUpdateHelper.InstallCallback installCb = new AppUpdateHelper.InstallCallback() {
                @Override
                public void onProgress(String message) {
                    btnDoUpdate.setText(getString(R.string.btn_in_progress));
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

        Button btnOpenReleases = makeMaterialButton(verBtnRow, getString(R.string.btn_releases), Style.TONAL);
        btnOpenReleases.setSingleLine(true);
        btnOpenReleases.setEllipsize(android.text.TextUtils.TruncateAt.END);
        btnOpenReleases.setTextSize(11.5f);
        applyTopButtonIcon(btnOpenReleases, R.drawable.ic_ver_release, Style.TONAL);
        btnOpenReleases.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btnOpenReleases.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdateHelper.RELEASE_PAGE_URL)));
            } catch (Exception e) {
                Toast.makeText(this, getString(R.string.toast_browser_error), Toast.LENGTH_SHORT).show();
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

        LinearLayout cardHistory = makeCard(root, getString(R.string.card_release_history));
        TextView tvHistoryHint = makeBodyText(cardHistory, 12.5f, false);
        tvHistoryHint.setTextColor(colTextSecondary);
        tvHistoryHint.setText(getString(R.string.hint_release_history));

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
                if (i == 0) badge.append(getString(R.string.badge_latest));
                if (!curVer.isEmpty() && curVer.equals(normTag)) badge.append(getString(R.string.badge_current));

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
                        : getString(R.string.release_no_notes));
                detailBox.addView(tvBody);

                LinearLayout btnRow = new LinearLayout(this);
                btnRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                brLp.topMargin = dp(8);
                btnRow.setLayoutParams(brLp);

                Button btnWeb = makeCompactPillButton(getString(R.string.btn_view_github), Style.OUTLINED);
                btnWeb.setOnClickListener(bv -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(entry.htmlUrl)));
                    } catch (Exception ignored) {
                        Toast.makeText(this, getString(R.string.toast_browser_error), Toast.LENGTH_SHORT).show();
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
                Button btnMore = makeCompactPillButton(getString(R.string.btn_show_more_fmt, remaining), Style.OUTLINED);
                btnMore.setTag("more_footer");
                btnMore.setOnClickListener(mv -> appendNextBatchRef[0].run());
                releasesListContainer.addView(btnMore);
            }
        };

        Button btnLoadReleases = makeMaterialButton(cardHistory, getString(R.string.btn_load_releases), Style.OUTLINED);
        btnLoadReleases.setOnClickListener(v -> {
            btnLoadReleases.setEnabled(false);
            btnLoadReleases.setText(getString(R.string.btn_loading_releases));
            AppUpdateHelper.fetchRecentReleasesAsync(this, (ok, releases, err) -> {
                btnLoadReleases.setEnabled(true);
                btnLoadReleases.setText(getString(R.string.btn_refresh_releases));
                releasesListContainer.removeAllViews();
                loadedReleases.clear();
                shownReleaseCount[0] = 0;
                if (!ok) {
                    TextView tvErr = makeBodyText(releasesListContainer, 12.5f, false);
                    tvErr.setTextColor(colTextSecondary);
                    tvErr.setText(getString(R.string.err_load_releases_fmt, err));
                    return;
                }
                if (releases.isEmpty()) {
                    TextView tvEmpty = makeBodyText(releasesListContainer, 12.5f, false);
                    tvEmpty.setTextColor(colTextSecondary);
                    tvEmpty.setText(getString(R.string.releases_empty));
                    return;
                }
                loadedReleases.addAll(releases);
                appendNextBatchRef[0].run();
            });
        });
        cardHistory.addView(releasesListContainer);

        return page;
    }


    // Tab 11: 설정 · 오픈소스 라이선스
    private View buildTabLicenses() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView page = makeTabScrollPage(holder, true);
        LinearLayout root = holder[0];

        LinearLayout cardIntro = makeCard(root, getString(R.string.card_oss_licenses));
        TextView tvIntro = makeBodyText(cardIntro, 12.5f, false);
        tvIntro.setText(getString(R.string.oss_intro));
        tvIntro.setTextColor(colTextSecondary);

        HorizontalScrollView licScroll = new HorizontalScrollView(this);
        licScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams lsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lsLp.topMargin = dp(10);
        licScroll.setLayoutParams(lsLp);

        LinearLayout licBtnRow = new LinearLayout(this);
        licBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        licBtnRow.setGravity(Gravity.CENTER_VERTICAL);
        String[] licKeys = new String[]{"MIT", "Apache 2.0", "BSD-3-Clause", "ISC"};
        for (int i = 0; i < licKeys.length; i++) {
            final String lk = licKeys[i];
            TextView chip = new TextView(this);
            chip.setText(lk);
            chip.setTextSize(12f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setTextColor(colTextPrimary);
            chip.setSingleLine(true);
            chip.setMaxLines(1);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            GradientDrawable cBg = new GradientDrawable();
            cBg.setCornerRadius(dp(999));
            cBg.setColor(colSurfaceAlt);
            cBg.setStroke(dp(1), colOutline);
            chip.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), cBg, cBg));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < licKeys.length - 1) bLp.rightMargin = dp(6);
            chip.setLayoutParams(bLp);
            chip.setOnClickListener(v -> showFullLicenseTextDialog(lk));
            licBtnRow.addView(chip);
        }
        licScroll.addView(licBtnRow);
        cardIntro.addView(licScroll);

        LinearLayout cardAndroid = makeCard(root, getString(R.string.card_oss_android));
        String[][] androidLibs = new String[][]{
                {"A11yMCP", "MIT", "This project — Accessibility & MCP Automation Bridge", "https://github.com/djjproject/a11ymcp"},
                {"Shizuku API / AIDL / Provider", "MIT", "dev.rikka.shizuku — Privileged ADB/Shell binder bridge (libs/shizuku-*.jar)", "https://github.com/RikkaApps/Shizuku-API"},
                {"Shizuku Companion App (v13.7.0-thedjchi)", "Apache 2.0", "thedjchi/Shizuku — External companion app for wireless debugging & privileged shell", "https://github.com/thedjchi/Shizuku"},
                {"Rikka Refine Annotation", "MIT", "dev.rikka.tools.refine — Hidden API annotation support (libs/rikka-refine-annotation.jar)", "https://github.com/RikkaApps/HiddenApiRefinePlugin"},
                {"AndroidX Core / ExifInterface / Lifecycle", "Apache 2.0", "core 1.2.0, annotation 1.0.0, collection 1.0.0, exifinterface 1.0.0, lifecycle 2.0.0 (libs/)", "https://developer.android.com/jetpack/androidx"},
                {"Android Open Source Project (AOSP) & Material Symbols", "Apache 2.0", "Android SDK Platform 34 APIs & Material vector icons", "https://source.android.com"}
        };
        for (String[] item : androidLibs) {
            addLicenseItemRow(cardAndroid, item[0], item[1], item[2], item[3]);
        }

        LinearLayout cardAi = makeCard(root, getString(R.string.card_oss_ai));
        String[][] aiLibs = new String[][]{
                {"llama.cpp (ggml-org/llama.cpp)", "MIT", "On-device GGUF LLM inference engine (llama_jni/libllama_jni.so — Vulkan / OpenCL / CPU)", "https://github.com/ggml-org/llama.cpp"},
                {"Google Play Services ML Kit Text Recognition v2", "Apache 2.0", "5-script on-device OCR (Korean/Latin/Japanese/Chinese/Devanagari; libs/play-services-mlkit-text-recognition-*.jar, vision-common 17.3.0, common 18.11.0; subject to Google APIs ToS)", "https://developers.google.com/ml-kit/vision/text-recognition/v2"},
                {"Google Play Services Core & Firebase Components / Datatransport", "Apache 2.0", "play-services-base 18.5.0, basement 18.4.0, tasks 18.2.0, firebase-components/encoders, transport-runtime/cct, javax.inject (libs/)", "https://github.com/firebase/firebase-android-sdk"}
        };
        for (String[] item : aiLibs) {
            addLicenseItemRow(cardAi, item[0], item[1], item[2], item[3]);
        }

        LinearLayout cardGo = makeCard(root, getString(R.string.card_oss_go));
        String[][] goLibs = new String[][]{
                {"Tailscale (tsnet v1.106.6)", "BSD-3-Clause", "tailscale.com — Embedded WireGuard/Funnel HTTPS networking", "https://github.com/tailscale/tailscale"},
                {"tailscale/wireguard-go", "MIT", "Userspace WireGuard implementation", "https://github.com/tailscale/wireguard-go"},
                {"gVisor (gvisor.dev/gvisor)", "Apache 2.0", "Userspace TCP/IP netstack", "https://github.com/google/gvisor"},
                {"Goja (dop251/goja)", "MIT", "ECMAScript 5.1+ runtime in Go (PAC/proxy)", "https://github.com/dop251/goja"},
                {"Go Standard Library & golang.org/x/*", "BSD-3-Clause", "crypto, net, oauth2, sync, sys, term, text, time, exp", "https://go.dev"},
                {"coder/websocket (v1.8.15)", "ISC", "Minimal & idiomatic WebSocket library for Go", "https://github.com/coder/websocket"},
                {"klauspost/compress (v1.20.2)", "BSD-3-Clause", "Optimized Go compression packages (zstd/gzip/flate)", "https://github.com/klauspost/compress"},
                {"fxamacker/cbor & x448/float16", "MIT", "CBOR encoding/decoding & IEEE 754 float16", "https://github.com/fxamacker/cbor"},
                {"filippo.io/edwards25519 & ed25519consensus", "BSD-3-Clause", "Elliptic-curve Ed25519 cryptography", "https://github.com/FiloSottile/edwards25519"},
                {"tailscale/hujson, certstore, peercred, go-winio, web-client-prebuilt", "BSD-3-Clause", "Tailscale helper packages", "https://github.com/tailscale"},
                {"mdlayher/netlink, mdlayher/socket, rtnetlink, ethtool", "MIT", "Linux netlink & socket interface bindings", "https://github.com/mdlayher/netlink"},
                {"go4.org/mem & go4.org/netipx", "Apache 2.0", "IP address prefix sets & memory helpers", "https://github.com/go4org/netipx"},
                {"google/btree, google/go-cmp, google/pprof, groupcache", "Apache 2.0 / BSD-3-Clause", "Google Go core utility packages", "https://github.com/google"},
                {"dlclark/regexp2, gaissmai/bart, go-json-experiment/json, go-sourcemap", "MIT / BSD-3-Clause", "Regex, routing table, JSON v2 & sourcemap utilities", "https://pkg.go.dev"},
                {"godbus/dbus, huin/goupnp, pires/go-proxyproto, creachadair/msync, akutz/memconn, mitchellh/go-ps, wingoes, wintun, wireguard/windows", "MIT / BSD / Apache 2.0", "Transitive networking & platform helper modules (tsnet_jni/go.mod)", "https://github.com/djjproject/a11ymcp/blob/master/tsnet_jni/go.mod"}
        };
        for (String[] item : goLibs) {
            addLicenseItemRow(cardGo, item[0], item[1], item[2], item[3]);
        }

        return page;
    }

    private void addLicenseItemRow(LinearLayout parent, String name, String license, String desc, String url) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(colBg);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), bg, bg));
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(6);
        row.setLayoutParams(rLp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvName = new TextView(this);
        tvName.setText(name);
        tvName.setTextSize(13f);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        tvName.setTextColor(colTextPrimary);
        top.addView(tvName, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvBadge = new TextView(this);
        tvBadge.setText(license);
        tvBadge.setTextSize(10.5f);
        tvBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvBadge.setTextColor(colPrimary);
        tvBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable bBg = new GradientDrawable();
        bBg.setCornerRadius(dp(999));
        bBg.setColor(colTonalBg);
        tvBadge.setBackground(bBg);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bLp.leftMargin = dp(6);
        top.addView(tvBadge, bLp);
        row.addView(top);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(desc);
        tvDesc.setTextSize(11.5f);
        tvDesc.setTextColor(colTextSecondary);
        tvDesc.setPadding(0, dp(3), 0, 0);
        row.addView(tvDesc);

        row.setOnClickListener(v -> {
            if (url != null && !url.isEmpty()) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception e) {
                    Toast.makeText(this, getString(R.string.toast_browser_error), Toast.LENGTH_SHORT).show();
                }
            }
        });
        parent.addView(row);
    }

    private void showFullLicenseTextDialog(String licenseKey) {
        String body;
        if ("MIT".equals(licenseKey)) {
            body = "MIT License\n\n"
                    + "Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the \"Software\"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:\n\n"
                    + "The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.\n\n"
                    + "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.";
        } else if ("Apache 2.0".equals(licenseKey)) {
            body = "Apache License, Version 2.0\n\n"
                    + "Licensed under the Apache License, Version 2.0 (the \"License\"); you may not use this file except in compliance with the License. You may obtain a copy of the License at:\n\n"
                    + "http://www.apache.org/licenses/LICENSE-2.0\n\n"
                    + "Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an \"AS IS\" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and limitations under the License.";
        } else if ("BSD-3-Clause".equals(licenseKey)) {
            body = "BSD 3-Clause License\n\n"
                    + "Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met:\n\n"
                    + "1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.\n"
                    + "2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.\n"
                    + "3. Neither the name of the copyright holder nor the names of its contributors may be used to endorse or promote products derived from this software without specific prior written permission.\n\n"
                    + "THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS \"AS IS\" AND ANY EXPRESS OR IMPLIED WARRANTIES ARE DISCLAIMED.";
        } else {
            body = "ISC License\n\n"
                    + "Permission to use, copy, modify, and/or distribute this software for any purpose with or without fee is hereby granted, provided that the above copyright notice and this permission notice appear in all copies.\n\n"
                    + "THE SOFTWARE IS PROVIDED \"AS IS\" AND THE AUTHOR DISCLAIMS ALL WARRANTIES WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS.";
        }
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(body);
        tv.setTextSize(12f);
        tv.setTextColor(colTextSecondary);
        tv.setPadding(dp(18), dp(12), dp(18), dp(12));
        tv.setTextIsSelectable(true);
        sv.addView(tv);
        showCentered(new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.oss_license_text_title, licenseKey))
                .setView(sv)
                .setPositiveButton(getString(R.string.btn_close), null)
                .create());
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
            Toast.makeText(this, getString(R.string.toast_perms_updated), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (pendingBackReturnPage >= 0 && currentPage == 9 && pager != null) {
            int ret = pendingBackReturnPage;
            pendingBackReturnPage = -1;
            pager.goToPage(ret, true);
            updatePageSelection(ret);
            return;
        }
        super.onBackPressed();
    }

    private void detachExtraVdLiveSurface(int did) {
        final android.view.Surface surf = extraVdLiveSurfaces.remove(did);
        if (surf == null) return;
        new Thread(() -> {
            try {
                ShizukuBridge.setExtraVdSurface(did, null);
            } catch (Throwable ignored) {
            } finally {
                try { surf.release(); } catch (Throwable ignored) {}
            }
        }, "detach-extra-vd-surf-" + did).start();
    }

    private void detachAllExtraVdLiveSurfaces() {
        if (extraVdLiveSurfaces.isEmpty()) return;
        final java.util.Map<Integer, android.view.Surface> copy = new java.util.HashMap<>(extraVdLiveSurfaces);
        extraVdLiveSurfaces.clear();
        new Thread(() -> {
            for (java.util.Map.Entry<Integer, android.view.Surface> e : copy.entrySet()) {
                try {
                    ShizukuBridge.setExtraVdSurface(e.getKey(), null);
                } catch (Throwable ignored) {
                } finally {
                    if (e.getValue() != null) {
                        try { e.getValue().release(); } catch (Throwable ignored) {}
                    }
                }
            }
        }, "detach-all-extra-vd-surfs").start();
    }

    private void renderExtraVdPreviews(
            java.util.List<org.json.JSONObject> extras,
            String idsSummary) {
        if (tvExtraVdStatus == null || extraVdPreviewScroll == null || extraVdPreviewContainer == null || btnCloseExtraVds == null) {
            return;
        }
        if (extras == null || extras.isEmpty()) {
            detachAllExtraVdLiveSurfaces();
            tvExtraVdStatus.setVisibility(View.GONE);
            extraVdPreviewScroll.setVisibility(View.GONE);
            extraVdPreviewContainer.removeAllViews();
            lastExtraVdLayoutSig = "";
            btnCloseExtraVds.setVisibility(View.GONE);
            return;
        }
        tvExtraVdStatus.setText(getString(R.string.status_extra_vds_active, extras.size(), idsSummary));
        tvExtraVdStatus.setVisibility(View.VISIBLE);
        extraVdPreviewScroll.setVisibility(View.VISIBLE);
        btnCloseExtraVds.setVisibility(View.VISIBLE);

        StringBuilder sigSb = new StringBuilder();
        for (int i = 0; i < extras.size(); i++) {
            org.json.JSONObject it = extras.get(i);
            sigSb.append(it.optInt("display_id", -1)).append('|')
                    .append(it.optString("label", "")).append('|')
                    .append(it.optString("package", "")).append('|')
                    .append(it.optString("pulled_out_package", "")).append('|')
                    .append(it.optInt("width", 0)).append('x').append(it.optInt("height", 0)).append(';');
        }
        String newSig = sigSb.toString();
        if (newSig.equals(lastExtraVdLayoutSig) && extraVdPreviewContainer.getChildCount() == extras.size()) {
            return;
        }
        final int savedScrollX = extraVdPreviewScroll.getScrollX();
        detachAllExtraVdLiveSurfaces();
        lastExtraVdLayoutSig = newSig;
        extraVdPreviewContainer.removeAllViews();

        android.content.pm.PackageManager pm = getPackageManager();
        for (int i = 0; i < extras.size(); i++) {
            org.json.JSONObject item = extras.get(i);
            final int did = item.optInt("display_id", -1);
            final String label = item.optString("label", "vd");
            final String curPkg = item.optString("package", "").trim();
            final int curUid = item.optInt("user_id", -1);
            final String pulledPkg = item.optString("pulled_out_package", "").trim();
            final int pulledUid = item.optInt("pulled_out_user_id", -1);
            final boolean isPulledOut = curPkg.isEmpty() && !pulledPkg.isEmpty();
            final String targetPkg = isPulledOut ? pulledPkg : curPkg;
            final int targetUid = isPulledOut ? pulledUid : curUid;
            String appLabel = targetPkg;
            if (!targetPkg.isEmpty()) {
                try {
                    android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(targetPkg, 0);
                    CharSequence cs = pm.getApplicationLabel(ai);
                    if (cs != null && cs.length() > 0) appLabel = cs.toString();
                } catch (Throwable ignored) {
                }
            }

            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setPadding(dp(10), dp(10), dp(10), dp(10));
            android.graphics.drawable.GradientDrawable tileBg = new android.graphics.drawable.GradientDrawable();
            tileBg.setColor(colSurfaceAlt);
            tileBg.setCornerRadius(dp(14));
            tileBg.setStroke(dp(1), colOutline);
            tile.setBackground(tileBg);
            LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(dp(164), LinearLayout.LayoutParams.WRAP_CONTENT);
            tileLp.rightMargin = dp(10);
            tile.setLayoutParams(tileLp);

            TextView tvTitle = new TextView(this);
            tvTitle.setText("#" + did + " · " + label);
            tvTitle.setTextSize(12);
            tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            tvTitle.setTextColor(colTextPrimary);
            tvTitle.setSingleLine(true);
            tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tile.addView(tvTitle);

            TextView tvApp = new TextView(this);
            if (isPulledOut) {
                tvApp.setText(getString(R.string.extra_vd_pulled_out_fmt, appLabel));
            } else if (!appLabel.isEmpty()) {
                tvApp.setText(appLabel);
            } else {
                tvApp.setText(getString(R.string.extra_vd_idle));
            }
            tvApp.setTextSize(11);
            tvApp.setTextColor(colTextSecondary);
            tvApp.setSingleLine(true);
            tvApp.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tvApp.setPadding(0, dp(2), 0, dp(6));
            tile.addView(tvApp);

            android.widget.FrameLayout thumbBox = new android.widget.FrameLayout(this);
            android.graphics.drawable.GradientDrawable thumbBg = new android.graphics.drawable.GradientDrawable();
            thumbBg.setColor(0xFF101318);
            thumbBg.setCornerRadius(dp(10));
            thumbBox.setBackground(thumbBg);
            thumbBox.setClipToOutline(true);
            LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(200));
            thumbLp.bottomMargin = dp(8);
            thumbBox.setLayoutParams(thumbLp);

            final int vdW = Math.max(360, item.optInt("width", 1080));
            final int vdH = Math.max(640, item.optInt("height", 2400));
            if (isPulledOut) {
                TextView tvEmpty = new TextView(this);
                tvEmpty.setText(getString(R.string.extra_vd_preview_on_main));
                tvEmpty.setTextSize(11);
                tvEmpty.setTextColor(0xFF9AA3B2);
                tvEmpty.setGravity(android.view.Gravity.CENTER);
                tvEmpty.setPadding(dp(8), dp(8), dp(8), dp(8));
                thumbBox.addView(tvEmpty);
            } else {
                int boxMaxW = dp(144);
                int boxMaxH = dp(200);
                float aspect = (float) vdW / (float) vdH;
                int tvW;
                int tvH;
                if (aspect >= ((float) boxMaxW / (float) boxMaxH)) {
                    tvW = boxMaxW;
                    tvH = Math.max(dp(48), Math.round(boxMaxW / aspect));
                } else {
                    tvH = boxMaxH;
                    tvW = Math.max(dp(48), Math.round(boxMaxH * aspect));
                }
                android.view.TextureView tv = new android.view.TextureView(this);
                android.widget.FrameLayout.LayoutParams tvLp = new android.widget.FrameLayout.LayoutParams(tvW, tvH);
                tvLp.gravity = android.view.Gravity.CENTER;
                tv.setLayoutParams(tvLp);
                tv.setSurfaceTextureListener(new android.view.TextureView.SurfaceTextureListener() {
                    @Override
                    public void onSurfaceTextureAvailable(android.graphics.SurfaceTexture st, int w, int h) {
                        try {
                            st.setDefaultBufferSize(vdW, vdH);
                        } catch (Throwable ignored) {
                        }
                        final android.view.Surface surf = new android.view.Surface(st);
                        android.view.Surface old = extraVdLiveSurfaces.put(did, surf);
                        if (old != null && old != surf) {
                            try { old.release(); } catch (Throwable ignored) {}
                        }
                        new Thread(() -> {
                            boolean attached = ShizukuBridge.setExtraVdSurface(did, surf);
                            if (!attached) {
                                runOnUiThread(() -> {
                                    if (extraVdLiveSurfaces.get(did) == surf) {
                                        extraVdLiveSurfaces.remove(did);
                                    }
                                    try { surf.release(); } catch (Throwable ignored) {}
                                });
                            }
                        }, "attach-extra-vd-surf-" + did).start();
                    }

                    @Override
                    public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture st, int w, int h) {}

                    @Override
                    public boolean onSurfaceTextureDestroyed(android.graphics.SurfaceTexture st) {
                        detachExtraVdLiveSurface(did);
                        return true;
                    }

                    @Override
                    public void onSurfaceTextureUpdated(android.graphics.SurfaceTexture st) {}
                });
                thumbBox.addView(tv);
            }

            final String fAppLabel = appLabel;
            View.OnClickListener primaryAction = v -> {
                if (targetPkg.isEmpty()) {
                    Toast.makeText(this, getString(R.string.toast_extra_vd_no_app), Toast.LENGTH_SHORT).show();
                    return;
                }
                v.setEnabled(false);
                if (isPulledOut) {
                    new Thread(() -> {
                        boolean ok = ShizukuBridge.pushAppBackToExtraVd(getApplicationContext(), did, targetPkg, targetUid);
                        if (ok) {
                            VirtualDisplayOverlay.dismissReturnExtraVdPillIfMatches(did);
                        }
                        runOnUiThread(() -> {
                            v.setEnabled(true);
                            Toast.makeText(this,
                                    ok ? getString(R.string.toast_extra_vd_pushed_back, fAppLabel, did)
                                       : getString(R.string.toast_extra_vd_action_failed),
                                    Toast.LENGTH_SHORT).show();
                            lastExtraVdRefreshMs = 0L;
                            refreshUi();
                        });
                    }, "push-back-extra-vd").start();
                } else {
                    new Thread(() -> {
                        String raw = ShizukuBridge.moveExtraVdToMain(getApplicationContext(), did, targetPkg);
                        boolean ok = false;
                        try { ok = new org.json.JSONObject(raw).optBoolean("ok", false); } catch (Exception ignored) {}
                        final boolean fOk = ok;
                        runOnUiThread(() -> {
                            v.setEnabled(true);
                            if (fOk) {
                                VirtualDisplayOverlay.showReturnToExtraVdPill(
                                        getApplicationContext(), did, label, targetPkg, targetUid);
                            }
                            Toast.makeText(this,
                                    fOk ? getString(R.string.toast_extra_vd_pulled_main, fAppLabel)
                                        : getString(R.string.toast_extra_vd_action_failed),
                                    Toast.LENGTH_SHORT).show();
                            lastExtraVdRefreshMs = 0L;
                            refreshUi();
                        });
                    }, "pull-main-extra-vd").start();
                }
            };
            thumbBox.setOnClickListener(primaryAction);
            tile.addView(thumbBox);

            Button btnMove = makeMaterialButton(
                    tile,
                    isPulledOut ? getString(R.string.btn_extra_vd_push_back) : getString(R.string.btn_extra_vd_pull_main),
                    isPulledOut ? Style.FILLED : Style.TONAL);
            btnMove.setTextSize(11);
            btnMove.setPadding(dp(8), dp(4), dp(8), dp(4));
            btnMove.setMinHeight(dp(34));
            btnMove.setEnabled(!targetPkg.isEmpty());
            btnMove.setAlpha(targetPkg.isEmpty() ? 0.45f : 1.0f);
            btnMove.setOnClickListener(primaryAction);

            Button btnCloseOne = makeMaterialButton(tile, getString(R.string.btn_extra_vd_close_one), Style.OUTLINED);
            btnCloseOne.setTextSize(11);
            btnCloseOne.setPadding(dp(8), dp(4), dp(8), dp(4));
            btnCloseOne.setMinHeight(dp(32));
            btnCloseOne.setOnClickListener(v -> {
                v.setEnabled(false);
                new Thread(() -> {
                    boolean closed = ShizukuBridge.destroyExtraVirtualDisplay(getApplicationContext(), did);
                    VirtualDisplayOverlay.dismissReturnExtraVdPillIfMatches(did);
                    runOnUiThread(() -> {
                        if (closed) {
                            Toast.makeText(this, getString(R.string.toast_extra_vd_closed_one, did), Toast.LENGTH_SHORT).show();
                        }
                        lastExtraVdRefreshMs = 0L;
                        refreshUi();
                    });
                }, "close-one-extra-vd").start();
            });

            extraVdPreviewContainer.addView(tile);
        }
        if (savedScrollX > 0) {
            extraVdPreviewScroll.post(() -> extraVdPreviewScroll.scrollTo(savedScrollX, 0));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        activeMainRef = new java.lang.ref.WeakReference<>(this);
        applySecureScreenFlag(isSecureScreenEnabled());
        refreshVaultSummary();
        if (pager != null) {
            pager.snapImmediately();
        }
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
        detachAllExtraVdLiveSurfaces();
        lastExtraVdLayoutSig = "";
        lastExtraVdRefreshMs = 0L;
    }

    @Override
    protected void onDestroy() {
        detachAllExtraVdLiveSurfaces();
        if (localLlmVoiceListener != null) {
            VoiceCommandManager.removeListener(localLlmVoiceListener);
            localLlmVoiceListener = null;
        }
        if (localLlmVisionVoiceListener != null) {
            VoiceCommandManager.removeListener(localLlmVisionVoiceListener);
            localLlmVisionVoiceListener = null;
        }
        super.onDestroy();
    }

    private void refreshUi() {
        if (currentPage == 14) {
            refreshAiTracesUi();
        } else if (currentPage == 18) {
            refreshLocalLlmStatusText(false);
        }
        boolean a11yOk = McpAccessibilityService.isRunning();
        boolean notiOk = McpNotificationListenerService.isRunning();
        boolean shizukuAvail = ShizukuBridge.isAvailable();
        boolean shizukuPerm = shizukuAvail && ShizukuBridge.hasPermission();
        if (btnHeaderShizuku != null) {
            int shState = shizukuAvail ? (shizukuPerm ? 2 : 1) : 0;
            if (shState != lastHeaderShizukuState) {
                lastHeaderShizukuState = shState;
                int iconCol;
                int bgCol;
                int strokeCol;
                if (shState == 2) {
                    // ON + permitted: vivid emerald green
                    iconCol = isDark ? 0xFF34D399 : 0xFF059669;
                    bgCol = isDark ? 0x3334D399 : 0x2210B981;
                    strokeCol = isDark ? 0xCC34D399 : 0xAA059669;
                } else if (shState == 1) {
                    // Running, permission needed: amber
                    iconCol = isDark ? 0xFFFBBF24 : 0xFFD97706;
                    bgCol = isDark ? 0x33FBBF24 : 0x22D97706;
                    strokeCol = isDark ? 0xCCFBBF24 : 0xAAD97706;
                } else {
                    // OFF / stopped: clear muted red
                    iconCol = isDark ? 0xCCF87171 : 0xCCDC2626;
                    bgCol = isDark ? 0x24F87171 : 0x18DC2626;
                    strokeCol = isDark ? 0x77F87171 : 0x55DC2626;
                }
                GradientDrawable shBg = new GradientDrawable();
                shBg.setCornerRadius(dp(12));
                shBg.setColor(bgCol);
                shBg.setStroke(dp(1), strokeCol);
                btnHeaderShizuku.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), shBg, shBg));
                btnHeaderShizuku.setColorFilter(iconCol);
                ShizukuToggleWidgetProvider.requestUpdateAll(this);
            }
        }
        boolean overlayOk = Settings.canDrawOverlays(this);
        int vdId = ShizukuBridge.getVirtualDisplayId();
        boolean srvOk = McpBridgeService.isServerRunning();
        String launchMode = ShizukuBridge.getLaunchMode(this);
        String modeLabel;
        String btnLabel;
        if (ShizukuBridge.MODE_MAIN.equals(launchMode)) {
            modeLabel = getString(R.string.disp_main_label);
            btnLabel = getString(R.string.btn_vd_main_hint);
        } else if (ShizukuBridge.MODE_DESKTOP.equals(launchMode)) {
            modeLabel = getString(R.string.disp_desktop_label);
            btnLabel = getString(R.string.btn_vd_desktop_hint);
        } else {
            String phoneRes = getPhoneResolutionLabel();
            modeLabel = getString(R.string.disp_virtual_label, phoneRes);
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
                ? ts.state
                : getString(!TsnetBridge.isLoadAttempted() ? R.string.status_initializing : R.string.status_stopped);
        String tsUrlLine = (ts.running && !ts.funnelUrl.isEmpty()) ? ts.funnelUrl : "";
        int serverPort = McpBridgeService.getServerPort(this);
        String srvErr = McpBridgeService.getLastServerError();
        String srvLine = srvOk
                ? getString(R.string.status_running_port, serverPort)
                : (!srvErr.isEmpty() ? getString(R.string.status_error_fmt, srvErr) : getString(R.string.status_stopped));
        boolean authAlways = auth.isAuthAlwaysEnabled();
        boolean authWindow = auth.isAuthWindowActive();
        int authWinRem = auth.getPairingSecondsRemaining();
        String authGateLine = authAlways
                ? getString(R.string.status_allowed_always)
                : (authWindow ? getString(R.string.status_allowed_once_fmt, authWinRem) : getString(R.string.status_blocked_off));
        boolean vdShow = ShizukuBridge.isVdShowWindow(this);
        if (tvHeaderSubtitle != null) {
            AppUpdateHelper.UpdateInfo hInfo = AppUpdateHelper.getCachedInfo(this);
            String badge = "";
            if (hInfo.checked && (hInfo.error == null || hInfo.error.isEmpty())) {
                badge = getString(hInfo.updateAvailable ? R.string.ver_badge_available : R.string.ver_badge_latest);
            }
            if (btnHeaderUpdate != null) {
                int wantUpdVis = hInfo.updateAvailable ? View.VISIBLE : View.GONE;
                if (btnHeaderUpdate.getVisibility() != wantUpdVis) {
                    btnHeaderUpdate.setVisibility(wantUpdVis);
                }
            }
            if (4 < navLabels.size()) {
                setTextIfChanged(navLabels.get(4), getString(hInfo.updateAvailable ? R.string.nav_settings_update : NAV_TITLE_RES[4]));
            }
            String baseVer = (hInfo.currentVersion != null && !hInfo.currentVersion.isEmpty())
                    ? (getString(R.string.header_ver_build_fmt, hInfo.currentVersion, hInfo.currentCode) + (badge.isEmpty() ? "" : "  " + badge.trim()))
                    : "";
            setTextIfChanged(tvHeaderSubtitle, baseVer);
        }
        boolean useFunnel = uiPrefs == null || uiPrefs.getBoolean("use_funnel", true);
        String tsLabel = useFunnel ? "Tailscale Funnel" : "Tailscale (Tailnet)";
        boolean isLiteStatus = McpToolConfig.isLiteFlavor(this);
        boolean isSrvRunningNow = McpBridgeService.isServerRunning();
        String effectiveDispLine = "";
        String shizukuPillVal = "";
        int shizukuPillState = 0; // 0=off, 1=warn, 2=ok
        if (!isLiteStatus) {
            if (!shizukuPerm && !ShizukuBridge.MODE_MAIN.equals(launchMode)) {
                effectiveDispLine = getString(R.string.status_lite_fallback_disp);
            } else {
                effectiveDispLine = modeLabel + (ShizukuBridge.MODE_MAIN.equals(launchMode) ? "" : getString(vdShow ? R.string.status_tag_popup : R.string.status_tag_bubble));
            }
            if (!shizukuAvail) {
                shizukuPillVal = "OFF";
                shizukuPillState = 0;
            } else if (shizukuPerm) {
                shizukuPillVal = vdId > 0 ? ("OK · VD" + vdId) : "OK";
                shizukuPillState = 2;
            } else {
                shizukuPillVal = getString(R.string.local_llm_permission_needed_compact);
                shizukuPillState = 1;
            }
        }
        String topStatusSig = a11yOk + "|" + notiOk + "|" + shizukuPillVal + "|" + shizukuPillState + "|"
                + effectiveDispLine + "|" + isSrvRunningNow + "|" + srvLine + "|"
                + authAlways + "|" + authWindow + "|" + authGateLine + "|"
                + tsLabel + "|" + tsLine + "|" + tsUrlLine + "|" + isLiteStatus + "|" + isMaskTailscaleUrlEnabled();
        if (topStatusContainer != null && !topStatusSig.equals(lastTopStatusSignature)) {
            lastTopStatusSignature = topStatusSig;
            renderTopStatusDashboard(a11yOk, notiOk, isLiteStatus, shizukuPillVal, shizukuPillState,
                    effectiveDispLine, isSrvRunningNow, srvLine, (authAlways || authWindow), authGateLine,
                    tsLabel, tsLine, tsUrlLine);
        }
        setSelectedSegmentByTag(segVdVisibility, ShizukuBridge.getVdWindowMode(this));
        setSelectedSegmentByTag(segLaunchMode, launchMode);
        boolean fastPhoneUse = McpToolConfig.isPhoneUseFastModeEnabled(this);
        setSelectedSegmentByTag(segPhoneUseFastMode, fastPhoneUse ? "fast" : "all");
        if (tvPhoneUseFastHint != null) {
            int fastCount = McpToolConfig.getPhoneUseFastToolCount(this);
            int totalCount = McpToolConfig.getTotalCount(this);
            boolean fastActive = McpToolConfig.isPhoneUseFastModeActive(this);
            int hintRes = fastActive
                    ? R.string.hint_fast_phone_use_on
                    : (fastPhoneUse ? R.string.hint_fast_phone_use_waiting_main : R.string.hint_fast_phone_use_off);
            tvPhoneUseFastHint.setText(getString(hintRes, fastCount, totalCount));
        }
        boolean iso = ShizukuBridge.isVdIsolateFocus(this);
        setSelectedSegmentByTag(segFocusIsolate, iso ? "on" : "off");
        boolean screenOffRun = ShizukuBridge.isVdScreenOffRun(this);
        setSelectedSegmentByTag(segScreenOffVd, screenOffRun ? "on" : "off");
        if (segVdBackend != null) {
            setSelectedSegmentByTag(segVdBackend, ShizukuBridge.getVdBackendMode(this));
        }
        if (tvVdBackendHint != null) {
            int activeVdId = ShizukuBridge.getVirtualDisplayId();
            String rawBackend = ShizukuBridge.getLastVdBackendActive();
            String backendLabel = "vdm".equalsIgnoreCase(rawBackend)
                    ? "VDM"
                    : ("legacy".equalsIgnoreCase(rawBackend) ? "Legacy" : rawBackend);
            if (activeVdId > 0) {
                tvVdBackendHint.setText(getString(R.string.hint_vd_backend_active, backendLabel, activeVdId));
                tvVdBackendHint.setTextColor("vdm".equalsIgnoreCase(rawBackend) ? colPrimary : colTextSecondary);
            } else if (backendLabel != null && !backendLabel.isEmpty()) {
                tvVdBackendHint.setText(getString(R.string.hint_vd_backend_idle, backendLabel));
                tvVdBackendHint.setTextColor(colTextSecondary);
            } else {
                tvVdBackendHint.setText(getString(R.string.hint_vd_backend_none));
                tvVdBackendHint.setTextColor(colTextSecondary);
            }
        }
        if (segGatewayMode != null) {
            setSelectedSegmentByTag(segGatewayMode,
                    McpToolConfig.isGatewayModeEnabled(this) ? "on" : "off");
        }
        if (segDriftRecovery != null) {
            setSelectedSegmentByTag(segDriftRecovery,
                    ShizukuBridge.isVdDriftRecoveryEnabled(this) ? "on" : "off");
        }
        if (segAutoMute != null) {
            setSelectedSegmentByTag(segAutoMute,
                    BackgroundMuteManager.isEnabled(this) ? "on" : "off");
        }
        if (segScreenLease != null) {
            setSelectedSegmentByTag(segScreenLease,
                    ScreenLeaseManager.isEnabled(this) ? "on" : "off");
        }
        if (segMaxExtraVds != null) {
            int curMax = ShizukuBridge.getMaxExtraVirtualDisplays(this);
            String tag = curMax <= 2 ? "2" : (curMax <= 3 ? "3" : (curMax <= 5 ? "5" : "8"));
            setSelectedSegmentByTag(segMaxExtraVds, tag);
        }
        if (segExtraVdIdleTimeout != null) {
            int curMin = ShizukuBridge.getExtraVdIdleTimeoutMin(this);
            String tag = curMin <= 0 ? "0" : (curMin <= 10 ? "10" : (curMin <= 30 ? "30" : "60"));
            setSelectedSegmentByTag(segExtraVdIdleTimeout, tag);
        }
        boolean vdEnabled = !ShizukuBridge.MODE_MAIN.equals(launchMode);
        if (btnVdPip != null) {
            btnVdPip.setEnabled(vdEnabled);
            btnVdPip.setAlpha(vdEnabled ? 1.0f : 0.42f);
        }
        if (tvExtraVdStatus != null && btnCloseExtraVds != null && extraVdPreviewScroll != null
                && !McpToolConfig.isLiteFlavor(this)) {
            if (ShizukuBridge.hasPermission()) {
                long nowMs = android.os.SystemClock.uptimeMillis();
                if (currentPage == 0 && (nowMs - lastExtraVdRefreshMs) >= 2000L
                        && extraVdRefreshing.compareAndSet(false, true)) {
                    lastExtraVdRefreshMs = nowMs;
                    new Thread(() -> {
                        try {
                            org.json.JSONArray arr = ShizukuBridge.listVirtualDisplaysOrNull(getApplicationContext());
                            final java.util.List<org.json.JSONObject> extras = new java.util.ArrayList<>();
                            StringBuilder ids = new StringBuilder();
                            if (arr != null) {
                                for (int i = 0; i < arr.length(); i++) {
                                    org.json.JSONObject item = arr.optJSONObject(i);
                                    if (item != null && !item.optBoolean("is_primary", false)) {
                                        extras.add(item);
                                        int did = item.optInt("display_id", -1);
                                        if (ids.length() > 0) ids.append(", ");
                                        ids.append("#").append(did);
                                        String lbl = item.optString("label", "");
                                        if (!lbl.isEmpty()) ids.append("(").append(lbl).append(")");
                                    }
                                }
                            }
                            final String fIds = ids.toString();
                            runOnUiThread(() -> renderExtraVdPreviews(extras, fIds));
                        } finally {
                            extraVdRefreshing.set(false);
                        }
                    }, "refresh-extra-vds").start();
                }
            } else {
                tvExtraVdStatus.setVisibility(View.GONE);
                extraVdPreviewScroll.setVisibility(View.GONE);
                btnCloseExtraVds.setVisibility(View.GONE);
            }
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
                    CompletionCueHelper.getSoundStyle(this));
        }
        if (btnPauseToggle != null) {
            boolean paused = McpBridgeService.isPaused(this);
            setTextIfChanged(btnPauseToggle, getString(paused ? R.string.btn_resume_remote : R.string.btn_pause_remote));
            Style pauseStyle = paused ? Style.DANGER : Style.TONAL;
            applyButtonStyle(btnPauseToggle, pauseStyle);
            applyTopButtonIcon(btnPauseToggle, R.drawable.ic_srv_pause, pauseStyle);
        }
        if (segVolumeKillswitch != null) {
            setSelectedSegmentByTag(segVolumeKillswitch,
                    VolumePause.isKillswitchEnabled(this) ? "on" : "off");
        }
        if (segRiskGuard != null) {
            setSelectedSegmentByTag(segRiskGuard,
                    RiskGuard.isEnabled(this) ? "on" : "off");
        }
        if (segSensitiveConfirm != null) {
            setSelectedSegmentByTag(segSensitiveConfirm,
                    SensitiveActionGuard.isEnabled(this) ? "on" : "off");
        }
        if (btnBatteryOpt != null) {
            boolean ignored = isIgnoringBatteryOptimizationsSafe();
            btnBatteryOpt.setText(getString(ignored ? R.string.btn_battery_opt_ok : R.string.btn_battery_opt_need));
        }
        if (segSecureScreen != null) {
            setSelectedSegmentByTag(segSecureScreen,
                    isSecureScreenEnabled() ? "on" : "off");
        }
        if (segRoutineSecurityGuards != null) {
            boolean followGuards = RiskGuard.isApplyGuardsToRoutines(this);
            setSelectedSegmentByTag(segRoutineSecurityGuards, followGuards ? "on" : "off");
            if (tvRoutineSecurityGuardsHint != null) {
                setTextIfChanged(tvRoutineSecurityGuardsHint, getString(
                        followGuards ? R.string.desc_routine_guards_follow : R.string.desc_routine_guards_bypass));
            }
        }
        if (segDisconnectAlert != null) {
            setSelectedSegmentByTag(segDisconnectAlert,
                    McpBridgeService.isDisconnectAlertEnabled(this) ? "on" : "off");
        }
        setTextIfChanged(btnToolSettings, getString(R.string.btn_tool_settings_fmt,
                McpToolConfig.getEnabledCount(this), McpToolConfig.getTotalCount(this)));
        if (btnAppAccessSettings != null) {
            setTextIfChanged(btnAppAccessSettings, getString(R.string.btn_app_access_settings_fmt, AppAccessConfig.getSummaryLabel(this)));
        }
        setTextIfChanged(btnServerToggle, srvOk ? getString(R.string.btn_mcp_stop)
                : getString(R.string.btn_mcp_start));
        setTextIfChanged(btnMcpPort, getString(R.string.btn_mcp_port));
        Style desiredSrvStyle = srvOk ? Style.DANGER : Style.FILLED;
        if (lastServerBtnStyle != desiredSrvStyle) {
            lastServerBtnStyle = desiredSrvStyle;
            applyButtonStyle(btnServerToggle, desiredSrvStyle);
            applyTopButtonIcon(btnServerToggle, R.drawable.ic_srv_power, desiredSrvStyle);
        }

        // Auth (Tab 3)
        if (swAuthAccept != null && swAuthAccept.isChecked() != authAlways) {
            updatingAuthSwitch = true;
            swAuthAccept.setChecked(authAlways);
            updatingAuthSwitch = false;
        }
        if (tvAuthAcceptNote != null) {
            if (!authAlways && authWindow) {
                tvAuthAcceptNote.setVisibility(View.VISIBLE);
                setTextIfChanged(tvAuthAcceptNote, getString(R.string.auth_one_time_remaining_fmt, authWinRem));
            } else {
                tvAuthAcceptNote.setVisibility(View.GONE);
            }
        }
        String pair = auth.getActivePairingOtp();
        String pairText = pair != null
                ? getString(R.string.otp_pair_active_fmt, pair, auth.getPairingSecondsRemaining())
                : getString(R.string.otp_pair_none);
        setTextIfChanged(tvPairing, getString(R.string.otp_info_fmt, "", pairText).trim());
        boolean unlimited = auth.isSessionUnlimited();
        setSelectedSegmentByTag(segSessionTtl, unlimited ? "unlimited" : "24h");

        if (segOAuthTtl != null) {
            setSelectedSegmentByTag(segOAuthTtl, OAuthManager.getTtlPreset(this));
        }
        if (tvOAuthUrlChip != null) {
            OAuthManager oauthMgr = OAuthManager.getInstance(this);
            String base = resolveBaseUrl(ts);
            String fullMcpUrl = base + "/mcp";
            setTextIfChanged(tvOAuthUrlChip, isMaskTailscaleUrlEnabled() ? maskTailscaleText(fullMcpUrl) : fullMcpUrl);
            boolean oaReady = auth.isAuthAcceptingRequests();
            int gFg = isDark ? 0xFF81C995 : 0xFF137333;
            int gBg = isDark ? 0x2681C995 : 0x1A137333;
            int mFg = colTextSecondary;
            int mBg = colSurfaceAlt;
            if (tvOAuthStatusBadge != null) {
                String badgeTxt = oaReady
                        ? (pair != null ? getString(R.string.oauth_badge_active_otp, pair) : getString(R.string.oauth_badge_active))
                        : getString(R.string.oauth_badge_waiting);
                setTextIfChanged(tvOAuthStatusBadge, badgeTxt);
                tvOAuthStatusBadge.setTextColor(oaReady ? gFg : mFg);
                GradientDrawable bBg = new GradientDrawable();
                bBg.setCornerRadius(dp(999));
                bBg.setColor(oaReady ? gBg : mBg);
                tvOAuthStatusBadge.setBackground(bBg);
            }
            if (tvOAuthCountBadge != null) {
                setTextIfChanged(tvOAuthCountBadge,
                        getString(R.string.oauth_count_fmt, oauthMgr.getClientCount(), oauthMgr.getActiveTokens().size()));
            }
        }

        // Tailscale (Tab 4)
        if (segTsnetMode != null) {
            setSelectedSegmentByTag(segTsnetMode, useFunnel ? "funnel" : "tailnet");
        }
        if (tvTsStatusBadge != null) {
            int gFg = isDark ? 0xFF81C995 : 0xFF137333;
            int gBg = isDark ? 0x2681C995 : 0x1A137333;
            int aFg = isDark ? 0xFFFDD663 : 0xFFB06000;
            int aBg = isDark ? 0x26FDD663 : 0x1AB06000;
            boolean ok = ts.running && (ts.state != null && ts.state.toLowerCase(Locale.ROOT).contains("running"));
            boolean busy = ts.running && !ok;
            String modeTag = useFunnel ? "Funnel" : "Tailnet";
            setTextIfChanged(tvTsStatusBadge, (ok ? "● " : (busy ? "◐ " : "○ ")) + ts.state + " (" + modeTag + ")");
            tvTsStatusBadge.setTextColor(ok ? gFg : (busy ? aFg : colTextSecondary));
            GradientDrawable bBg = new GradientDrawable();
            bBg.setCornerRadius(dp(999));
            bBg.setColor(ok ? gBg : (busy ? aBg : colSurfaceAlt));
            tvTsStatusBadge.setBackground(bBg);
        }
        boolean maskTsDisplay = isMaskTailscaleUrlEnabled();
        if (tvTsUrlChip != null) {
            if (!ts.authUrl.isEmpty()) {
                String dispAuthUrl = maskTsDisplay ? maskTailscaleText(ts.authUrl) : ts.authUrl;
                setTextIfChanged(tvTsUrlChip, getString(R.string.login_required_fmt, dispAuthUrl));
                tvTsUrlChip.setVisibility(View.VISIBLE);
            } else if (!ts.funnelUrl.isEmpty()) {
                String dispFunnelUrl = maskTsDisplay ? maskTailscaleText(ts.funnelUrl) : ts.funnelUrl;
                setTextIfChanged(tvTsUrlChip, dispFunnelUrl);
                tvTsUrlChip.setVisibility(View.VISIBLE);
            } else {
                tvTsUrlChip.setVisibility(View.GONE);
            }
        }
        if (tvTsErrorBanner != null) {
            if (!ts.error.isEmpty()) {
                String dispErr = maskTsDisplay ? maskTailscaleText(ts.error) : ts.error;
                setTextIfChanged(tvTsErrorBanner, getString(R.string.error_fmt, dispErr));
                tvTsErrorBanner.setVisibility(View.VISIBLE);
            } else {
                tvTsErrorBanner.setVisibility(View.GONE);
            }
        }
        setTextIfChanged(btnTsnetToggle, ts.running
                ? getString(useFunnel ? R.string.btn_ts_stop_funnel : R.string.btn_ts_stop_tailnet)
                : getString(useFunnel ? R.string.btn_ts_start_funnel : R.string.btn_ts_start_tailnet));
        Style desiredTsStyle = ts.running ? Style.DANGER : Style.FILLED;
        if (lastTsnetBtnStyle != desiredTsStyle) {
            lastTsnetBtnStyle = desiredTsStyle;
            applyButtonStyle(btnTsnetToggle, desiredTsStyle);
        }
        setTextIfChanged(btnOpenAuthUrl, !ts.authUrl.isEmpty()
                ? getString(R.string.btn_ts_open_login)
                : getString(useFunnel ? R.string.btn_ts_copy_funnel : R.string.btn_ts_copy_tailnet));

        // Permissions summary (Tab 3)
        boolean locOk = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean calOk = checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
        boolean smsOk = checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
        boolean callOk = checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED;
        McpNotificationListenerService.ListenerState notiState = McpNotificationListenerService.getListenerState(this);
        String notiLabel = getString(notiState == McpNotificationListenerService.ListenerState.CONNECTED
                ? R.string.perm_allowed
                : (notiState == McpNotificationListenerService.ListenerState.GRANTED_UNBOUND
                ? R.string.perm_noti_rebind
                : R.string.perm_needed));
        String permText = getString(R.string.perm_base_fmt,
                getString(a11yOk ? R.string.perm_allowed : R.string.perm_denied),
                notiLabel,
                getString(overlayOk ? R.string.perm_allowed : R.string.perm_denied));
        if (tvWebhookStatus != null) {
            String wUrl = WebhookDispatcher.getUrl(this);
            String lastWh = WebhookDispatcher.getLastStatusSummary();
            if ("미전송".equals(lastWh)) lastWh = getString(R.string.webhook_not_sent);
            setTextIfChanged(tvWebhookStatus, getString(R.string.webhook_status_fmt,
                    getString(wUrl.isEmpty() ? R.string.webhook_inactive : R.string.webhook_active),
                    lastWh));
        }
        if (!isAnyDragReordering()) {
            refreshFavoriteRoutinesCard();
            refreshAutomationsCard();
            refreshScheduledTasksCard();
            refreshNotificationTriggersCard();
            refreshScriptVarsCard();
        }
        if (tvBackupSummary != null) {
            int rCnt = AutomationStore.list(this).size();
            int tCnt = ScheduledTaskStore.list(this).size();
            int vCnt = ScriptVarStore.count(this);
            int trCnt = NotificationTriggerStore.list(this).size();
            setTextIfChanged(tvBackupSummary, getString(R.string.backup_summary_fmt, rCnt, tCnt, trCnt, vCnt));
        }
        if (tvWadbStatus != null) {
            boolean wPaired = WadbClient.isPaired(this);
            int wPort = WadbClient.getConnectPort(this);
            String backendName = ShellBackendRegistry.get().getName();
            if ("wadb".equals(backendName) && (!wPaired || wPort <= 0)) {
                backendName = getString(R.string.wadb_disconnected);
            }
            setTextIfChanged(tvWadbStatus, getString(R.string.wadb_status_fmt,
                    getString(wPaired ? R.string.wadb_paired : R.string.wadb_unpaired),
                    wPort > 0 ? getString(R.string.wadb_port_fmt, wPort) : "",
                    backendName));
        }
        if (!McpToolConfig.isLiteFlavor(this)) {
            permText += getString(R.string.perm_full_extra_fmt,
                    getString(shizukuPerm ? R.string.perm_allowed : (shizukuAvail ? R.string.perm_approval_needed : R.string.perm_not_running)),
                    "") + " "
                    + (locOk ? "O" : "X") + " / " + (calOk ? "O" : "X") + " / "
                    + (smsOk ? "O" : "X") + " / " + (callOk ? "O" : "X");
        }
        setTextIfChanged(tvPermSummary, permText);

        // Authenticated Sessions List (Tab 4)
        List<OtpAuthManager.SessionInfo> activeSessions = auth.getActiveSessions();
        List<OAuthManager.TokenRecord> oauthTokens = OAuthManager.getInstance(this).getActiveTokens();
        int totalAuthCount = activeSessions.size() + oauthTokens.size();
        setTextIfChanged(tvSessionsHeader, getString(R.string.sessions_header_fmt, totalAuthCount));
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

        // Logs (Tab 8)
        List<String> filteredLogs = new java.util.ArrayList<>();
        if (logFilterMode == 2) {
            filteredLogs.addAll(McpBridgeService.getSchedLogs(this));
        } else if (logFilterMode == 3) {
            filteredLogs.addAll(McpBridgeService.getTriggerLogs(this));
        } else {
            List<String> logs = McpBridgeService.getRecentLogs(this);
            for (String l : logs) {
                if (l == null) continue;
                boolean isSched = l.contains("[SCHED]");
                boolean isTrig = l.contains("[TRIGGER]");
                if (logFilterMode == 0 || (logFilterMode == 1 && !isSched && !isTrig)) {
                    filteredLogs.add(l);
                }
            }
        }
        if (tvLogStats != null) {
            long bytes = McpHttpServer.getLogSizeBytesForFilter(this, logFilterMode);
            String sizeStr = bytes < 1024L * 1024L
                    ? String.format(Locale.US, "%.1f KB", bytes / 1024.0)
                    : String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
            setTextIfChanged(tvLogStats, getString(R.string.log_stats_filtered_fmt, sizeStr, filteredLogs.size()));
        }
        StringBuilder sb = new StringBuilder();
        if (filteredLogs.isEmpty()) {
            sb.append(getString(logFilterMode == 0 ? R.string.log_empty : R.string.log_empty_filtered));
        } else {
            boolean maskTsLogs = isMaskTailscaleUrlEnabled();
            boolean simplifyLogs = isMaskSimplifyLogsEnabled();
            for (String l : filteredLogs) {
                sb.append(formatLogLineForDisplay(l, maskTsLogs, simplifyLogs)).append('\n');
            }
        }
        String newLogText = sb.toString().trim();
        if (tvLogs != null && !newLogText.equals(tvLogs.getText().toString())) {
            String curTxt = tvLogs.getText().toString();
            boolean wasEmpty = curTxt.isEmpty()
                    || getString(R.string.log_empty).equals(curTxt)
                    || getString(R.string.log_empty_filtered).equals(curTxt);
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
            vb.append(getString(R.string.ver_line_edition_fmt, getString(isLite ? R.string.ver_edition_lite : R.string.ver_edition_full)));
            vb.append(getString(R.string.ver_line_current_fmt, uinfo.currentVersion))
                    .append(" (code ").append(uinfo.currentCode).append(")\n");
            if (uinfo.checking) {
                vb.append(getString(R.string.ver_line_latest_checking));
            } else if (!uinfo.error.isEmpty()) {
                vb.append(getString(R.string.ver_line_latest_fail_fmt, uinfo.error));
            } else if (uinfo.checked) {
                vb.append(getString(R.string.ver_line_latest_ok_fmt, !uinfo.latestTag.isEmpty() ? uinfo.latestTag : getString(R.string.ver_unknown), getString(uinfo.updateAvailable ? R.string.ver_status_new : R.string.ver_status_latest)));
            } else {
                vb.append(getString(R.string.ver_line_latest_unchecked));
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
                    String targetText = getString(uinfo.updateAvailable ? R.string.btn_update : R.string.btn_reinstall);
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
            empty.setText(getString(R.string.sessions_empty));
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
                    remStr = getString(R.string.dur_days_fmt, (int) (remMs / (24L * 60 * 60_000L)));
                } else if (remMs >= 60 * 60_000L) {
                    long hrs = remMs / (60 * 60_000L);
                    long mins = (remMs % (60 * 60_000L)) / 60_000L;
                    remStr = getString(R.string.dur_hours_mins_fmt, (int) hrs, (int) mins);
                } else {
                    remStr = getString(R.string.dur_mins_fmt, (int) Math.max(1L, remMs / 60_000L));
                }
                TextView tvMeta = new TextView(this);
                tvMeta.setText("ID: " + t.getMaskedId()
                        + getString(R.string.oauth_meta_fmt, McpScopeConfig.formatScopes(t.scopes), fmt.format(new Date(t.createdAt)), t.requestCount.get(), remStr));
                tvMeta.setTextSize(11.5f);
                tvMeta.setTypeface(Typeface.MONOSPACE);
                tvMeta.setTextColor(colTextSecondary);
                infoCol.addView(tvMeta);

                LinearLayout btnCol = new LinearLayout(this);
                btnCol.setOrientation(LinearLayout.VERTICAL);
                btnCol.setGravity(Gravity.END);

                Button btnRenameOne = makeCompactPillButton(getString(R.string.btn_rename), Style.TONAL);
                btnRenameOne.setOnClickListener(v -> showSessionRenameDialog(
                        getString(R.string.dlg_rename_oauth_title),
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

                Button btnRevokeOne = makeCompactPillButton(getString(R.string.btn_expire), Style.DANGER);
                btnRevokeOne.setOnClickListener(v -> {
                    OAuthManager.getInstance(this).revokeToken(t.tokenId);
                    ScreenLeaseManager.getInstance().clearAll();
                    lastSessionsSignature = null;
                    refreshUi();
                    Toast.makeText(this, getString(R.string.toast_oauth_expired), Toast.LENGTH_SHORT).show();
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
                remText = getString(R.string.opt_unlimited);
            } else {
                long remMin = Math.max(0L, (s.expiresAt - now) / 60_000L);
                remText = getString(R.string.dur_hours_mins_fmt, (int) (remMin / 60L), (int) (remMin % 60L));
            }
            TextView tvMeta = new TextView(this);
            tvMeta.setText(getString(R.string.session_meta_fmt, s.getMaskedToken(), fmt.format(new Date(s.createdAt)), s.requestCount.get(), remText));
            tvMeta.setTextSize(11.5f);
            tvMeta.setTypeface(Typeface.MONOSPACE);
            tvMeta.setTextColor(colTextSecondary);
            infoCol.addView(tvMeta);

            LinearLayout btnCol = new LinearLayout(this);
            btnCol.setOrientation(LinearLayout.VERTICAL);
            btnCol.setGravity(Gravity.END);

            Button btnRenameOne = makeCompactPillButton(getString(R.string.btn_rename), Style.TONAL);
            btnRenameOne.setOnClickListener(v -> showSessionRenameDialog(
                    getString(R.string.dlg_rename_session_title),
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

            Button btnRevokeOne = makeCompactPillButton(getString(R.string.btn_expire), Style.DANGER);
            btnRevokeOne.setOnClickListener(v -> {
                auth.revokeSession(s.token);
                lastSessionsSignature = null;
                refreshUi();
                Toast.makeText(this, getString(R.string.toast_session_expired), Toast.LENGTH_SHORT).show();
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
        showCentered(new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setPositiveButton(getString(R.string.btn_save), (d, w) -> {
                    String val = input.getText() != null ? input.getText().toString().trim() : "";
                    if (!val.isEmpty()) {
                        onSave.accept(val);
                    }
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create());
    }

    private void showAppAccessDialog() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colSurface);
        root.setPadding(dp(16), dp(14), dp(16), dp(12));

        TextView tvHint = new TextView(this);
        tvHint.setText(getString(R.string.dlg_app_access_hint));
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
                getString(R.string.label_control_mode),
                new String[]{
                        getString(R.string.opt_blocklist),
                        getString(R.string.opt_allowlist)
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
        etSearch.setHint(getString(R.string.hint_search_apps));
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

        Button btnOnlyChecked = makeCompactPillButton(getString(R.string.btn_only_selected_off), Style.OUTLINED);
        LinearLayout.LayoutParams ocLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ocLp.rightMargin = dp(6);
        filterRow.addView(btnOnlyChecked, ocLp);

        Button btnClearAll = makeCompactPillButton(getString(R.string.btn_clear_all), Style.DANGER);
        filterRow.addView(btnClearAll);

        Button btnKrPreset = makeCompactPillButton(getString(R.string.btn_kr_preset), Style.TONAL);
        LinearLayout.LayoutParams krLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        krLp.bottomMargin = dp(8);
        root.addView(btnKrPreset, krLp);
        btnKrPreset.setOnClickListener(v -> {
            if (AppAccessConfig.MODE_ALLOWLIST.equals(modeRef[0])) {
                Toast.makeText(this, getString(R.string.toast_preset_blocklist_only), Toast.LENGTH_SHORT).show();
                return;
            }
            int added = AppAccessConfig.addKoreaSensitivePreset(this);
            if (added <= 0) {
                Toast.makeText(this, getString(R.string.toast_preset_none_found), Toast.LENGTH_SHORT).show();
            } else {
                renderListRef[0].run();
                refreshUi();
                Toast.makeText(this, getString(R.string.toast_preset_added_fmt, added), Toast.LENGTH_SHORT).show();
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
        tvLoading.setText(getString(R.string.label_loading_apps));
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
            tvCount.setText(getString(allowMode ? R.string.app_count_allowed_fmt : R.string.app_count_blocked_fmt, selected.size(), allApps.size()));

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
                empty.setText(getString(R.string.label_no_apps));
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
                    tvCount.setText(getString(AppAccessConfig.MODE_ALLOWLIST.equals(modeRef[0]) ? R.string.app_count_allowed_fmt : R.string.app_count_blocked_fmt, cnt, allApps.size()));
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
            btnOnlyChecked.setText(getString(onlySelectedRef[0] ? R.string.btn_only_selected_on : R.string.btn_only_selected_off));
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
                .setTitle(getString(R.string.dlg_app_access_title))
                .setView(root)
                .setPositiveButton(getString(R.string.btn_close), (d, w) -> refreshUi())
                .create();
        appAccessDlg.setOnDismissListener(d -> iconExec.shutdownNow());
        showCentered(appAccessDlg);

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

    private static java.util.List<String> parseCsvPackages(String csv) {
        java.util.List<String> out = new ArrayList<>();
        if (csv == null) return out;
        for (String part : csv.split("[,\n]")) {
            String p = part.trim();
            if (!p.isEmpty() && !out.contains(p)) out.add(p);
        }
        return out;
    }

    private void showWebhookAppPickerDialog(final String[] webhookPkgsRef, final Runnable onChanged) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(8));
        root.setBackgroundColor(colSurface);

        TextView tvHint = new TextView(this);
        tvHint.setText(getString(R.string.dlg_webhook_apps_hint));
        tvHint.setTextSize(12.5f);
        tvHint.setTextColor(colTextSecondary);
        root.addView(tvHint);

        EditText etSearch = makeOutlinedInput(root, getString(R.string.hint_search_apps), false);

        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(8);
        filterRow.setLayoutParams(fLp);
        root.addView(filterRow);

        Button btnOnlyChecked = makeCompactPillButton(getString(R.string.btn_only_selected_off), Style.OUTLINED);
        LinearLayout.LayoutParams ocLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ocLp.rightMargin = dp(6);
        btnOnlyChecked.setLayoutParams(ocLp);
        filterRow.addView(btnOnlyChecked);

        Button btnClearAll = makeCompactPillButton(getString(R.string.btn_reset), Style.OUTLINED);
        LinearLayout.LayoutParams caLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        caLp.leftMargin = dp(6);
        btnClearAll.setLayoutParams(caLp);
        filterRow.addView(btnClearAll);

        TextView tvCount = new TextView(this);
        tvCount.setTextSize(12f);
        tvCount.setTextColor(colTextSecondary);
        tvCount.setPadding(dp(2), dp(8), dp(2), dp(4));
        root.addView(tvCount);

        ScrollView sv = new ScrollView(this);
        LinearLayout listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listContainer);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(340));
        sv.setLayoutParams(svLp);
        root.addView(sv);

        final java.util.LinkedHashSet<String> selected = new java.util.LinkedHashSet<>(parseCsvPackages(webhookPkgsRef[0]));
        final boolean[] onlySelectedRef = new boolean[]{false};
        final List<String[]> allApps = new ArrayList<>();
        final java.util.concurrent.ExecutorService iconExec = java.util.concurrent.Executors.newFixedThreadPool(2);

        Runnable syncOut = () -> {
            StringBuilder sb = new StringBuilder();
            for (String p : selected) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(p);
            }
            webhookPkgsRef[0] = sb.toString();
            if (onChanged != null) onChanged.run();
        };

        final Runnable[] renderListRef = new Runnable[1];
        renderListRef[0] = () -> {
            String q = etSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
            tvCount.setText(getString(R.string.app_count_allowed_fmt, selected.size(), allApps.size()));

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
            filtered.sort((a, b) -> {
                boolean sa = selected.contains(a[1]);
                boolean sb = selected.contains(b[1]);
                if (sa != sb) return sa ? -1 : 1;
                return a[0].compareToIgnoreCase(b[0]);
            });

            if (filtered.isEmpty()) {
                TextView empty = new TextView(this);
                empty.setText(getString(R.string.label_no_apps));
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
                    if (isChecked) selected.add(pkg);
                    else selected.remove(pkg);
                    tvName.setTypeface(Typeface.create("sans-serif-medium", isChecked ? Typeface.BOLD : Typeface.NORMAL));
                    tvCount.setText(getString(R.string.app_count_allowed_fmt, selected.size(), allApps.size()));
                    syncOut.run();
                });

                row.addView(txtCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(sw);
                row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
                listContainer.addView(row);
            }
        };

        btnOnlyChecked.setOnClickListener(v -> {
            onlySelectedRef[0] = !onlySelectedRef[0];
            btnOnlyChecked.setText(getString(onlySelectedRef[0] ? R.string.btn_only_selected_on : R.string.btn_only_selected_off));
            renderListRef[0].run();
        });

        btnClearAll.setOnClickListener(v -> {
            selected.clear();
            syncOut.run();
            renderListRef[0].run();
        });

        etSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                renderListRef[0].run();
            }
        });

        AlertDialog whAppDlg = new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.dlg_webhook_apps_title))
                .setView(root)
                .setPositiveButton(getString(R.string.btn_close), (d, w) -> syncOut.run())
                .create();
        whAppDlg.setOnDismissListener(d -> iconExec.shutdownNow());
        showCentered(whAppDlg);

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
        }, "a11ymcp-load-wh-apps").start();
    }

    private void showSingleAppPickerDialog(final String currentPkg, final boolean allowAll, final java.util.function.Consumer<String> onPicked) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(8));
        root.setBackgroundColor(colSurface);

        EditText etSearch = makeOutlinedInput(root, getString(R.string.hint_search_apps), false);

        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qLp.topMargin = dp(8);
        quickRow.setLayoutParams(qLp);
        root.addView(quickRow);

        ScrollView sv = new ScrollView(this);
        LinearLayout listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listContainer);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(340));
        svLp.topMargin = dp(8);
        sv.setLayoutParams(svLp);
        root.addView(sv);

        final List<String[]> allApps = new ArrayList<>();
        final java.util.concurrent.ExecutorService iconExec = java.util.concurrent.Executors.newFixedThreadPool(2);
        final AlertDialog[] dlgRef = new AlertDialog[1];

        if (allowAll) {
            Button btnAll = makeCompactPillButton(getString(R.string.local_llm_all_apps_clear_selection), Style.OUTLINED);
            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            aLp.rightMargin = dp(6);
            btnAll.setLayoutParams(aLp);
            btnAll.setOnClickListener(v -> {
                if (onPicked != null) onPicked.accept("");
                if (dlgRef[0] != null) dlgRef[0].dismiss();
            });
            quickRow.addView(btnAll);
        }

        Button btnManual = makeCompactPillButton(getString(R.string.local_llm_enter_manually), Style.TONAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnManual.setLayoutParams(mLp);
        btnManual.setOnClickListener(v -> {
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            LinearLayout mBox = new LinearLayout(this);
            mBox.setOrientation(LinearLayout.VERTICAL);
            mBox.setPadding(dp(18), dp(10), dp(18), dp(4));
            EditText etMan = makeOutlinedInput(mBox, "com.example.app", false);
            etMan.setText(currentPkg != null ? currentPkg : "");
            AlertDialog mDlg = new AlertDialog.Builder(this,
                    isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                            : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle(getString(R.string.package_name_manual))
                    .setView(mBox)
                    .setPositiveButton(getString(R.string.btn_save), (d, w) -> {
                        if (onPicked != null) onPicked.accept(etMan.getText().toString().trim());
                    })
                    .setNegativeButton(getString(R.string.btn_cancel), null)
                    .create();
            showCentered(mDlg);
        });
        quickRow.addView(btnManual);

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            String q = etSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
            listContainer.removeAllViews();
            List<String[]> filtered = new ArrayList<>();
            for (String[] item : allApps) {
                if (!q.isEmpty()
                        && !item[0].toLowerCase(Locale.ROOT).contains(q)
                        && !item[1].toLowerCase(Locale.ROOT).contains(q)) {
                    continue;
                }
                filtered.add(item);
            }
            filtered.sort((a, b) -> {
                boolean sa = a[1].equals(currentPkg);
                boolean sb = b[1].equals(currentPkg);
                if (sa != sb) return sa ? -1 : 1;
                return a[0].compareToIgnoreCase(b[0]);
            });
            if (filtered.isEmpty()) {
                TextView empty = new TextView(this);
                empty.setText(getString(R.string.label_no_apps));
                empty.setTextSize(13f);
                empty.setTextColor(colTextSecondary);
                empty.setPadding(dp(4), dp(12), dp(4), dp(12));
                listContainer.addView(empty);
                return;
            }
            for (String[] item : filtered) {
                final String label = item[0];
                final String pkg = item[1];
                boolean isCur = pkg.equals(currentPkg);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(8), dp(8), dp(8), dp(8));
                if (isCur) {
                    GradientDrawable rBg = new GradientDrawable();
                    rBg.setCornerRadius(dp(10));
                    rBg.setColor(colTonalBg);
                    row.setBackground(rBg);
                }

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
                                        if (pkg.equals(ivIcon.getTag())) ivIcon.setImageDrawable(loaded);
                                    });
                                }
                            } catch (Throwable ignored) {}
                        });
                    }
                }
                row.addView(ivIcon, iconLp);

                LinearLayout txtCol = new LinearLayout(this);
                txtCol.setOrientation(LinearLayout.VERTICAL);
                TextView tvName = new TextView(this);
                tvName.setText(label);
                tvName.setTextSize(13.5f);
                tvName.setTextColor(isCur ? colPrimary : colTextPrimary);
                tvName.setTypeface(Typeface.create("sans-serif-medium", isCur ? Typeface.BOLD : Typeface.NORMAL));
                TextView tvPkg = new TextView(this);
                tvPkg.setText(pkg);
                tvPkg.setTextSize(11f);
                tvPkg.setTypeface(Typeface.MONOSPACE);
                tvPkg.setTextColor(colTextSecondary);
                txtCol.addView(tvName);
                txtCol.addView(tvPkg);
                row.addView(txtCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                if (isCur) {
                    TextView tvChk = new TextView(this);
                    tvChk.setText("✓");
                    tvChk.setTextSize(15f);
                    tvChk.setTypeface(Typeface.DEFAULT_BOLD);
                    tvChk.setTextColor(colPrimary);
                    row.addView(tvChk);
                }

                row.setOnClickListener(v -> {
                    if (onPicked != null) onPicked.accept(pkg);
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                });
                listContainer.addView(row);
            }
        };

        etSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) { renderRef[0].run(); }
        });

        dlgRef[0] = new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.app_select))
                .setView(root)
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create();
        dlgRef[0].setOnDismissListener(d -> iconExec.shutdownNow());
        showCentered(dlgRef[0]);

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
            } catch (Throwable ignored) {}
            runOnUiThread(() -> {
                allApps.clear();
                allApps.addAll(loaded);
                renderRef[0].run();
            });
        }, "a11ymcp-load-single-app").start();
    }

    private void showToolSettingsDialog() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(colSurface);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(14), dp(16), dp(16));
        sv.addView(container);

        TextView tvHint = new TextView(this);
        tvHint.setText(getString(R.string.dlg_tools_config_hint));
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

        Button btnAllOn = makeCompactPillButton(getString(R.string.btn_all_on), Style.TONAL);
        LinearLayout.LayoutParams halfLp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        halfLp1.rightMargin = dp(6);
        btnAllOn.setLayoutParams(halfLp1);
        bulkRow.addView(btnAllOn);

        Button btnAllOff = makeCompactPillButton(getString(R.string.btn_all_off), Style.OUTLINED);
        LinearLayout.LayoutParams halfLp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        halfLp2.leftMargin = dp(6);
        btnAllOff.setLayoutParams(halfLp2);
        bulkRow.addView(btnAllOff);

        Map<Integer, List<McpToolConfig.ToolInfo>> byCat = McpToolConfig.getToolsByCategory(this);
        for (Map.Entry<Integer, List<McpToolConfig.ToolInfo>> entry : byCat.entrySet()) {
            final int catRes = entry.getKey();
            String cat = getString(catRes);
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
            Button btnCatToggle = makeCompactPillButton(getString(R.string.btn_group_toggle), Style.OUTLINED);
            btnCatToggle.setOnClickListener(v -> {
                boolean anyOff = false;
                for (McpToolConfig.ToolInfo t : tools) {
                    if (!McpToolConfig.isToolEnabled(this, t.name)) {
                        anyOff = true;
                        break;
                    }
                }
                boolean target = anyOff;
                McpToolConfig.setCategoryEnabled(this, catRes, target);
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
                tvLabel.setText(getString(t.labelRes));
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
                if (t.descriptionRes != 0) {
                    tvDesc = new TextView(this);
                    tvDesc.setText(getString(t.descriptionRes));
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
                .setTitle(getString(R.string.dlg_tools_config_title))
                .setView(sv)
                .setPositiveButton(getString(R.string.btn_close), (d, w) -> refreshUi())
                .create();
        showCentered(dialog);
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

    private Button makeBalancedPillButton(String label, Style style, boolean primaryFullWidth) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(primaryFullWidth ? 14f : 13f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (primaryFullWidth) {
            b.setPadding(dp(16), dp(11), dp(16), dp(11));
            b.setMinHeight(dp(46));
            b.setMinimumHeight(dp(46));
        } else {
            b.setPadding(dp(10), dp(10), dp(10), dp(10));
            b.setMinHeight(dp(44));
            b.setMinimumHeight(dp(44));
        }
        b.setStateListAnimator(null);
        applyButtonStyle(b, style);
        return b;
    }

    private android.widget.ImageView makeExpandChevronIcon(boolean expanded) {
        android.widget.ImageView iv = new android.widget.ImageView(this);
        iv.setImageResource(R.drawable.ic_expand_more);
        iv.setColorFilter(colTextSecondary);
        iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        iv.setPadding(dp(4), dp(4), dp(4), dp(4));
        iv.setRotation(expanded ? 180f : 0f);
        return iv;
    }

    private Button makeCardActionButton(String label, Style style) {
        Button b = makeCompactPillButton(label, style);
        b.setTextSize(12f);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setPadding(dp(4), dp(6), dp(4), dp(6));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private void confirmDeleteScheduledTask(ScheduledTaskStore.Task t) {
        showCentered(new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.dlg_delete_sched_title))
                .setMessage(getString(R.string.dlg_delete_sched_msg, t.name))
                .setPositiveButton(getString(R.string.btn_delete), (d, w) -> {
                    ScheduledTaskScheduler.cancel(this, t.id);
                    ScheduledTaskStore.delete(this, t.id);
                    lastScheduledTasksSignature = null;
                    refreshUi();
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create());
    }

    private void confirmDeleteTrigger(NotificationTriggerStore.Trigger t) {
        showCentered(new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.dlg_delete_trigger_title))
                .setMessage(getString(R.string.dlg_delete_trigger_msg, t.name))
                .setPositiveButton(getString(R.string.btn_delete), (d, w) -> {
                    NotificationTriggerStore.delete(this, t.id);
                    lastNotificationTriggersSignature = null;
                    refreshUi();
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create());
    }

    private void confirmDeleteRoutine(AutomationStore.Routine r) {
        showCentered(new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.dlg_delete_routine_title))
                .setMessage(getString(R.string.dlg_delete_routine_msg, r.name))
                .setPositiveButton(getString(R.string.btn_delete), (d, w) -> {
                    AutomationStore.delete(this, r.id);
                    lastAutomationsSignature = null;
                    refreshUi();
                    Toast.makeText(this, getString(R.string.toast_deleted), Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create());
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
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        parent.addView(card);

        if (sectionTitle != null && !sectionTitle.isEmpty()) {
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
        }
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
        boolean effective = secure && !routineSecureBypass;
        Window win = getWindow();
        if (win != null) {
            if (effective) {
                win.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            } else {
                win.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            setRecentsScreenshotEnabled(!effective);
        }
    }

    private void refreshScheduledTasksCard() {
        if (tvScheduledTasksSummary == null || scheduledTasksContainer == null) return;
        List<ScheduledTaskStore.Task> tasks = ScheduledTaskStore.list(this);
        int enabledCnt = 0;
        String sq = etScheduledSearch != null && etScheduledSearch.getText() != null
                ? etScheduledSearch.getText().toString().trim().toLowerCase(Locale.getDefault())
                : "";
        List<ScheduledTaskStore.Task> filteredTasks = new ArrayList<>();
        for (ScheduledTaskStore.Task t : tasks) {
            if (sq.isEmpty()) {
                filteredTasks.add(t);
            } else {
                AutomationStore.Routine linkedR = (t.automationId != null && !t.automationId.isEmpty())
                        ? AutomationStore.getById(this, t.automationId) : null;
                boolean match = (t.name != null && t.name.toLowerCase(Locale.getDefault()).contains(sq))
                        || (t.id != null && t.id.toLowerCase(Locale.getDefault()).contains(sq))
                        || (t.automationId != null && t.automationId.toLowerCase(Locale.getDefault()).contains(sq))
                        || (linkedR != null && linkedR.name != null && linkedR.name.toLowerCase(Locale.getDefault()).contains(sq));
                if (match) filteredTasks.add(t);
            }
        }
        StringBuilder sig = new StringBuilder("n=").append(tasks.size()).append("|q=").append(sq).append('|');
        for (ScheduledTaskStore.Task t : filteredTasks) {
            if (t.enabled) enabledCnt++;
            sig.append(t.id).append(':').append(t.name).append(':').append(t.enabled ? 1 : 0).append(':')
                    .append(t.mode).append(':')
                    .append(t.nextRunMs).append(':').append(t.lastRunMs).append(':')
                    .append(t.lastStatus).append(';');
        }
        setTextIfChanged(tvScheduledTasksSummary,
                getString(R.string.sched_summary_fmt, enabledCnt, tasks.size()));
        String curSig = sig.toString();
        if (curSig.equals(lastScheduledTasksSignature)) return;
        lastScheduledTasksSignature = curSig;

        scheduledTasksContainer.removeAllViews();
        if (filteredTasks.isEmpty()) {
            TextView empty = makeBodyText(scheduledTasksContainer, 12.5f, false);
            empty.setText(getString(tasks.isEmpty() ? R.string.sched_empty : R.string.sched_no_match));
            empty.setTextColor(colTextSecondary);
            return;
        }
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM/dd HH:mm", Locale.getDefault());
        for (ScheduledTaskStore.Task t : filteredTasks) {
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

            boolean isExpanded = expandedScheduledTaskIds.contains(t.id);

            LinearLayout titleCol = new LinearLayout(this);
            titleCol.setOrientation(LinearLayout.VERTICAL);

            String badge = "webhook".equals(t.mode)
                    ? "[Webhook]"
                    : ("automation".equals(t.mode) ? getString(R.string.badge_routine)
                    : ("script".equals(t.mode) ? getString(R.string.badge_script)
                    : getString(R.string.badge_batch_fmt, t.batchSteps != null ? t.batchSteps.length() : 0)));
            TextView tvTitle = new TextView(this);
            tvTitle.setText(t.name + "  " + badge);
            tvTitle.setTextSize(13.5f);
            tvTitle.setTextColor(colTextPrimary);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvTitle.setMaxLines(2);
            tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titleCol.addView(tvTitle);

            if (t.automationId != null && !t.automationId.isEmpty()) {
                TextView tvTargetId = new TextView(this);
                tvTargetId.setText("→ " + t.automationId);
                tvTargetId.setTextSize(10.5f);
                tvTargetId.setTypeface(Typeface.MONOSPACE);
                tvTargetId.setTextColor(colTextSecondary);
                tvTargetId.setSingleLine(true);
                tvTargetId.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams tidLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                tidLp.topMargin = dp(2);
                titleCol.addView(tvTargetId, tidLp);
            }

            LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tcLp.rightMargin = dp(6);
            topRow.addView(titleCol, tcLp);

            final android.widget.ImageView ivChevron = makeExpandChevronIcon(isExpanded);
            LinearLayout.LayoutParams chevLp = new LinearLayout.LayoutParams(dp(28), dp(28));
            chevLp.rightMargin = dp(4);
            topRow.addView(ivChevron, chevLp);

            Switch sw = new Switch(this);
            styleMaterialSwitch(sw);
            sw.setChecked(t.enabled);
            sw.setOnCheckedChangeListener((bv, isChecked) -> {
                long nowMs = System.currentTimeMillis();
                ScheduledTaskStore.Task cur = ScheduledTaskStore.getById(this, t.id);
                if (cur == null) cur = t;
                cur.enabled = isChecked;
                boolean rearmedOnce = false;
                if (isChecked && "once".equals(cur.scheduleType) && cur.runAtMs <= nowMs) {
                    ScheduledTaskStore.rearmOnceRunAtMs(cur, nowMs);
                    rearmedOnce = true;
                }
                cur.nextRunMs = ScheduledTaskStore.computeNextRunMs(cur, nowMs);
                ScheduledTaskStore.update(this, cur);
                ScheduledTaskScheduler.schedule(this, cur);
                if (rearmedOnce && cur.nextRunMs > 0L) {
                    Toast.makeText(this,
                            getString(R.string.toast_sched_once_rearmed, sdf.format(new java.util.Date(cur.nextRunMs))),
                            Toast.LENGTH_SHORT).show();
                }
                lastScheduledTasksSignature = null;
                refreshUi();
            });
            topRow.addView(sw);

            android.widget.ImageButton btnTaskMore = makeMoreOverflowButton(v -> {
                android.widget.PopupMenu popup = createThemedPopupMenu(v);
                popup.getMenu().add(0, 0, 0, getString(R.string.btn_edit));
                popup.getMenu().add(0, 3, 1, getString(R.string.menu_copy_schedule_id));
                popup.getMenu().add(0, 1, 2, getString(R.string.menu_share_a11ymcp));
                popup.getMenu().add(0, 2, 3, makeDangerMenuTitle(getString(R.string.btn_delete)));
                popup.setOnMenuItemClickListener(item -> {
                    if (item.getItemId() == 0) {
                        showEditScheduledTaskDialog(t);
                        return true;
                    } else if (item.getItemId() == 3) {
                        copyText("schedule_id", t.id);
                        return true;
                    } else if (item.getItemId() == 1) {
                        showShareSingleTaskDialog(t);
                        return true;
                    } else if (item.getItemId() == 2) {
                        confirmDeleteScheduledTask(t);
                        return true;
                    }
                    return false;
                });
                popup.show();
            });
            LinearLayout.LayoutParams tmLp = new LinearLayout.LayoutParams(dp(32), dp(32));
            tmLp.leftMargin = dp(4);
            topRow.addView(btnTaskMore, tmLp);
            row.addView(topRow);

            String schedDesc;
            if ("once".equals(t.scheduleType)) {
                schedDesc = getString(R.string.sched_once_fmt, t.runAtMs > 0 ? sdf.format(new java.util.Date(t.runAtMs)) : "-");
            } else if ("interval_min".equals(t.scheduleType)) {
                schedDesc = getString(R.string.sched_interval_fmt, Math.max(1, t.intervalMinutes));
            } else if ("weekly".equals(t.scheduleType)) {
                schedDesc = getString(R.string.sched_weekly_fmt, t.daysOfWeek.toString(), t.hour, t.minute);
            } else {
                schedDesc = getString(R.string.sched_daily_fmt, t.hour, t.minute);
            }
            String nextStr = t.nextRunMs > 0 ? getString(R.string.sched_next_fmt, sdf.format(new java.util.Date(t.nextRunMs))) : getString(R.string.sched_disabled);
            String displayStatus = (t.lastStatus == null || "대기 중".equals(t.lastStatus)) ? getString(R.string.state_idle) : t.lastStatus;
            try {
                java.util.regex.Matcher msM = java.util.regex.Pattern.compile("(\\d+)ms").matcher(displayStatus);
                StringBuffer sbMs = new StringBuffer();
                while (msM.find()) {
                    long valMs = Long.parseLong(msM.group(1));
                    msM.appendReplacement(sbMs, String.format(Locale.US, "%.1fs", valMs / 1000.0));
                }
                msM.appendTail(sbMs);
                displayStatus = sbMs.toString();
            } catch (Throwable ignored) {}
            String fullMeta = getString(R.string.sched_meta_fmt, schedDesc, nextStr, displayStatus);
            int nlIdx = fullMeta.indexOf('\n');
            String briefLine = nlIdx >= 0 ? fullMeta.substring(0, nlIdx) : fullMeta;
            String statusLine = nlIdx >= 0 ? fullMeta.substring(nlIdx + 1) : "";

            TextView tvBrief = new TextView(this);
            tvBrief.setText(briefLine);
            tvBrief.setTextSize(11.5f);
            tvBrief.setTextColor(colTextSecondary);
            tvBrief.setSingleLine(true);
            tvBrief.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tvBrief.setPadding(0, dp(4), 0, 0);
            row.addView(tvBrief);

            final LinearLayout detailBox = new LinearLayout(this);
            detailBox.setOrientation(LinearLayout.VERTICAL);
            detailBox.setVisibility(isExpanded ? View.VISIBLE : View.GONE);

            if (!statusLine.isEmpty()) {
                TextView tvStatusLine = new TextView(this);
                tvStatusLine.setText(statusLine);
                tvStatusLine.setTextSize(11.5f);
                tvStatusLine.setTextColor(colTextSecondary);
                tvStatusLine.setPadding(0, dp(2), 0, dp(6));
                detailBox.addView(tvStatusLine);
            }

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            boolean hasTargetRoutine = "automation".equals(t.mode) && t.automationId != null && !t.automationId.isEmpty();
            boolean hasInlineScript = "script".equals(t.mode);

            Button btnRunNow = makeCardActionButton(getString(R.string.btn_run), Style.FILLED);
            LinearLayout.LayoutParams runLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            runLp.rightMargin = dp(5);
            btnRunNow.setLayoutParams(runLp);
            btnRunNow.setOnClickListener(v -> {
                btnRunNow.setEnabled(false);
                Toast.makeText(this, getString(R.string.toast_sched_running, t.name), Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    org.json.JSONObject out = ScheduledTaskExecutor.runTaskById(this, t.id, true);
                    runOnUiThread(() -> {
                        btnRunNow.setEnabled(true);
                        lastScheduledTasksSignature = null;
                        refreshUi();
                        Toast.makeText(this,
                                t.name + ": " + out.optString("status", getString(out.optBoolean("ok", false) ? R.string.status_done : R.string.status_failed)),
                                Toast.LENGTH_SHORT).show();
                    });
                }, "sched-run-now").start();
            });
            btnRow.addView(btnRunNow);

            Button btnSchedEdit = makeCardActionButton(getString(R.string.btn_edit_short), Style.OUTLINED);
            LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            editLp.rightMargin = dp(5);
            btnSchedEdit.setLayoutParams(editLp);
            btnSchedEdit.setOnClickListener(v -> showEditScheduledTaskDialog(t));
            btnRow.addView(btnSchedEdit);

            if (hasTargetRoutine) {
                Button btnGotoTarget = makeCardActionButton(getString(R.string.btn_goto_target), Style.TONAL);
                LinearLayout.LayoutParams gotoLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.55f);
                gotoLp.rightMargin = dp(5);
                btnGotoTarget.setLayoutParams(gotoLp);
                btnGotoTarget.setOnClickListener(v -> navigateToRoutineAndHighlight(t.automationId));
                btnRow.addView(btnGotoTarget);
            } else if (hasInlineScript) {
                Button btnScript = makeCardActionButton(getString(R.string.btn_script), Style.TONAL);
                LinearLayout.LayoutParams scriptLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.25f);
                scriptLp.rightMargin = dp(5);
                btnScript.setLayoutParams(scriptLp);
                btnScript.setOnClickListener(v -> showScheduledTaskScriptDialog(t));
                btnRow.addView(btnScript);
            }

            Button btnSchedDelete = makeCardActionButton(getString(R.string.btn_delete), Style.DANGER);
            btnSchedDelete.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            btnSchedDelete.setOnClickListener(v -> confirmDeleteScheduledTask(t));
            btnRow.addView(btnSchedDelete);
            detailBox.addView(btnRow);
            row.addView(detailBox);

            View.OnClickListener toggleExpand = v -> {
                boolean now = !expandedScheduledTaskIds.contains(t.id);
                if (now) expandedScheduledTaskIds.add(t.id);
                else expandedScheduledTaskIds.remove(t.id);
                detailBox.setVisibility(now ? View.VISIBLE : View.GONE);
                ivChevron.animate().rotation(now ? 180f : 0f).setDuration(150L).start();
            };
            row.setOnClickListener(toggleExpand);
            titleCol.setOnClickListener(toggleExpand);
            tvTitle.setOnClickListener(toggleExpand);
            ivChevron.setOnClickListener(toggleExpand);
            tvBrief.setOnClickListener(toggleExpand);

            if (schedDragController == null) {
                schedDragController = new CardDragReorderController(scheduledTasksContainer, ids -> {
                    ScheduledTaskStore.reorder(this, ids);
                    lastScheduledTasksSignature = null;
                });
            }
            schedDragController.bindCard(row, t.id, row, titleCol, tvTitle, ivChevron, tvBrief, detailBox);
            scheduledTasksContainer.addView(row);
        }
    }

    private void refreshNotificationTriggersCard() {
        if (tvNotificationTriggersSummary == null || notificationTriggersContainer == null) return;
        List<NotificationTriggerStore.Trigger> list = NotificationTriggerStore.list(this);
        int enabledCnt = 0;
        for (NotificationTriggerStore.Trigger item : list) {
            if (item != null && item.enabled) enabledCnt++;
        }
        setTextIfChanged(tvNotificationTriggersSummary, getString(R.string.triggers_summary_fmt, enabledCnt, list.size()));

        String tq = etTriggerSearch != null && etTriggerSearch.getText() != null
                ? etTriggerSearch.getText().toString().trim().toLowerCase(Locale.getDefault())
                : "";
        List<NotificationTriggerStore.Trigger> filteredTrigs = new ArrayList<>();
        for (NotificationTriggerStore.Trigger t : list) {
            if (tq.isEmpty()) {
                filteredTrigs.add(t);
            } else {
                AutomationStore.Routine linkedR = (t.automationId != null && !t.automationId.isEmpty())
                        ? AutomationStore.getById(this, t.automationId) : null;
                String cSum = formatTriggerConditionSummary(t);
                String tLbl = getTriggerTypeLabel(t.getEffectiveType());
                boolean match = (t.name != null && t.name.toLowerCase(Locale.getDefault()).contains(tq))
                        || (t.id != null && t.id.toLowerCase(Locale.getDefault()).contains(tq))
                        || (t.description != null && t.description.toLowerCase(Locale.getDefault()).contains(tq))
                        || (t.automationId != null && t.automationId.toLowerCase(Locale.getDefault()).contains(tq))
                        || (linkedR != null && linkedR.name != null && linkedR.name.toLowerCase(Locale.getDefault()).contains(tq))
                        || (cSum != null && cSum.toLowerCase(Locale.getDefault()).contains(tq))
                        || (tLbl != null && tLbl.toLowerCase(Locale.getDefault()).contains(tq));
                if (match) filteredTrigs.add(t);
            }
        }
        StringBuilder sig = new StringBuilder("n=").append(list.size()).append("|q=").append(tq).append('|');
        for (NotificationTriggerStore.Trigger t : filteredTrigs) {
            sig.append(t.id).append(':').append(t.name).append(':').append(t.getEffectiveType())
                    .append(':').append(t.automationId).append(':').append(t.enabled).append(':')
                    .append(t.oneShot).append(':').append(t.cooldownSec).append(':')
                    .append(t.oncePerDay).append(':').append(t.activeDays).append(':')
                    .append(t.timeStart).append('-').append(t.timeEnd).append(':')
                    .append(t.requireCharging).append(':').append(t.requireWifiSsid).append(':')
                    .append(t.getConfig().toString()).append(':')
                    .append(t.triggerCount).append(':').append(t.lastTriggeredMs).append(';');
        }
        String curSig = sig.toString();
        if (curSig.equals(lastNotificationTriggersSignature)) return;
        lastNotificationTriggersSignature = curSig;

        notificationTriggersContainer.removeAllViews();
        if (filteredTrigs.isEmpty()) {
            TextView empty = makeBodyText(notificationTriggersContainer, 12.5f, false);
            empty.setText(getString(list.isEmpty() ? R.string.triggers_empty : R.string.triggers_no_match));
            empty.setTextColor(colTextSecondary);
            return;
        }
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM/dd HH:mm", Locale.getDefault());
        for (NotificationTriggerStore.Trigger t : filteredTrigs) {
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

            boolean isTrigExpanded = expandedTriggerIds.contains(t.id);

            LinearLayout topRow = new LinearLayout(this);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            String typeTag = "[" + getTriggerTypeLabel(t.getEffectiveType()) + "] ";
            String modeBadge = t.oneShot ? ("  " + getString(R.string.badge_one_shot)) : "";
            TextView tvTitle = new TextView(this);
            tvTitle.setText(typeTag + t.name + modeBadge);
            tvTitle.setTextSize(13.5f);
            tvTitle.setTextColor(colTextPrimary);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvTitle.setMaxLines(2);
            tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams ttlLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            ttlLp.rightMargin = dp(6);
            topRow.addView(tvTitle, ttlLp);

            final android.widget.ImageView ivTrigChevron = makeExpandChevronIcon(isTrigExpanded);
            LinearLayout.LayoutParams tchLp = new LinearLayout.LayoutParams(dp(28), dp(28));
            tchLp.rightMargin = dp(4);
            topRow.addView(ivTrigChevron, tchLp);

            Switch sw = new Switch(this);
            styleMaterialSwitch(sw);
            sw.setChecked(t.enabled);
            sw.setOnCheckedChangeListener((bv, isChecked) -> {
                NotificationTriggerStore.setEnabled(this, t.id, isChecked);
                lastNotificationTriggersSignature = null;
                refreshUi();
            });
            topRow.addView(sw);

            android.widget.ImageButton btnMore = makeMoreOverflowButton(v -> {
                android.widget.PopupMenu popup = createThemedPopupMenu(v);
                popup.getMenu().add(0, 1, 0, getString(R.string.btn_edit_short));
                if (t.automationId != null && !t.automationId.isEmpty()) {
                    popup.getMenu().add(0, 4, 1, getString(R.string.btn_goto_target));
                }
                popup.getMenu().add(0, 6, 2, getString(R.string.menu_copy_trigger_id));
                if (NotificationTriggerStore.TYPE_WEBHOOK.equals(t.getEffectiveType())) {
                    popup.getMenu().add(0, 5, 3, getString(R.string.menu_copy_webhook_url));
                }
                popup.getMenu().add(0, 3, 4, getString(R.string.menu_share_a11ymcp));
                popup.getMenu().add(0, 2, 5, makeDangerMenuTitle(getString(R.string.btn_delete)));
                popup.setOnMenuItemClickListener(item -> {
                    if (item.getItemId() == 1) {
                        showEditTriggerDialog(t);
                        return true;
                    } else if (item.getItemId() == 4) {
                        navigateToRoutineAndHighlight(t.automationId);
                        return true;
                    } else if (item.getItemId() == 6) {
                        copyText("trigger_id", t.id);
                        return true;
                    } else if (item.getItemId() == 5) {
                        copyWebhookTriggerUrl(t);
                        return true;
                    } else if (item.getItemId() == 3) {
                        showShareSingleTriggerDialog(t);
                        return true;
                    } else if (item.getItemId() == 2) {
                        confirmDeleteTrigger(t);
                        return true;
                    }
                    return false;
                });
                popup.show();
            });
            LinearLayout.LayoutParams tmLp = new LinearLayout.LayoutParams(dp(32), dp(32));
            tmLp.leftMargin = dp(4);
            topRow.addView(btnMore, tmLp);
            row.addView(topRow);

            AutomationStore.Routine linked = AutomationStore.getById(this, t.automationId);
            String routineName = linked != null ? linked.name : t.automationId;
            String condSummary = formatTriggerConditionSummary(t);
            String guardSummary = formatTriggerGuardsSummary(t);
            String lastStr = t.lastTriggeredMs > 0 ? sdf.format(new Date(t.lastTriggeredMs)) : "-";

            TextView tvTrigStatus = new TextView(this);
            tvTrigStatus.setText(t.triggerCount + "x · " + lastStr + " · " + condSummary);
            tvTrigStatus.setTextSize(11.5f);
            tvTrigStatus.setTextColor(colTextSecondary);
            tvTrigStatus.setSingleLine(true);
            tvTrigStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tvTrigStatus.setPadding(0, dp(3), 0, 0);
            row.addView(tvTrigStatus);

            final LinearLayout trigDetailBox = new LinearLayout(this);
            trigDetailBox.setOrientation(LinearLayout.VERTICAL);
            trigDetailBox.setVisibility(isTrigExpanded ? View.VISIBLE : View.GONE);

            if (t.description != null && !t.description.isEmpty()) {
                TextView tvDesc = new TextView(this);
                tvDesc.setText(t.description);
                tvDesc.setTextSize(12f);
                tvDesc.setTextColor(colTextSecondary);
                tvDesc.setPadding(0, dp(4), 0, 0);
                trigDetailBox.addView(tvDesc);
            }

            StringBuilder detailMeta = new StringBuilder();
            detailMeta.append("→ ").append(routineName);
            if (!condSummary.isEmpty()) {
                detailMeta.append(" · ").append(condSummary);
            }
            if (!guardSummary.isEmpty()) {
                detailMeta.append('\n').append(guardSummary);
            }

            TextView tvMeta = new TextView(this);
            tvMeta.setText(detailMeta.toString());
            tvMeta.setTextSize(11.5f);
            tvMeta.setTextColor(colTextSecondary);
            tvMeta.setPadding(0, dp(3), 0, 0);
            trigDetailBox.addView(tvMeta);

            LinearLayout trigBtnRow = new LinearLayout(this);
            trigBtnRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams tbRowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tbRowLp.topMargin = dp(6);

            boolean trigHasTarget = t.automationId != null && !t.automationId.isEmpty();
            Button btnTrigEdit = makeCardActionButton(getString(R.string.btn_edit_short), Style.OUTLINED);
            LinearLayout.LayoutParams teLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            teLp.rightMargin = dp(5);
            btnTrigEdit.setLayoutParams(teLp);
            btnTrigEdit.setOnClickListener(v -> showEditTriggerDialog(t));
            trigBtnRow.addView(btnTrigEdit);

            if (trigHasTarget) {
                Button btnTrigGoto = makeCardActionButton(getString(R.string.btn_goto_target), Style.TONAL);
                LinearLayout.LayoutParams tgLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.45f);
                tgLp.rightMargin = dp(5);
                btnTrigGoto.setLayoutParams(tgLp);
                btnTrigGoto.setOnClickListener(v -> navigateToRoutineAndHighlight(t.automationId));
                trigBtnRow.addView(btnTrigGoto);
            }

            Button btnTrigDelete = makeCardActionButton(getString(R.string.btn_delete), Style.DANGER);
            btnTrigDelete.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            btnTrigDelete.setOnClickListener(v -> confirmDeleteTrigger(t));
            trigBtnRow.addView(btnTrigDelete);

            trigDetailBox.addView(trigBtnRow, tbRowLp);
            row.addView(trigDetailBox);

            View.OnClickListener toggleTrigExpand = v -> {
                boolean now = trigDetailBox.getVisibility() != View.VISIBLE;
                if (now) expandedTriggerIds.add(t.id);
                else expandedTriggerIds.remove(t.id);
                trigDetailBox.setVisibility(now ? View.VISIBLE : View.GONE);
                ivTrigChevron.animate().rotation(now ? 180f : 0f).setDuration(150L).start();
            };
            row.setOnClickListener(toggleTrigExpand);
            topRow.setOnClickListener(toggleTrigExpand);
            tvTitle.setOnClickListener(toggleTrigExpand);
            ivTrigChevron.setOnClickListener(toggleTrigExpand);
            tvTrigStatus.setOnClickListener(toggleTrigExpand);
            trigDetailBox.setOnClickListener(toggleTrigExpand);

            if (trigDragController == null) {
                trigDragController = new CardDragReorderController(notificationTriggersContainer, ids -> {
                    NotificationTriggerStore.reorder(this, ids);
                    lastNotificationTriggersSignature = null;
                });
            }
            trigDragController.bindCard(row, t.id, row, topRow, tvTitle, ivTrigChevron, tvTrigStatus, trigDetailBox);
            notificationTriggersContainer.addView(row);
        }
    }

    private void refreshAutomationsCard() {
        if (tvAutomationsSummary == null || automationsContainer == null) return;
        List<AutomationStore.Routine> list = AutomationStore.list(this);
        boolean running = ScriptRunner.isRunning();
        int runningCount = ScriptRunner.getRunningCount();
        String activeId = ScriptRunner.getActiveRunId() != null ? ScriptRunner.getActiveRunId() : "";
        String activeRoutineId = ScriptRunner.getActiveRoutineId();
        if (btnAutomationsStop != null) {
            btnAutomationsStop.setEnabled(running);
            btnAutomationsStop.setAlpha(running ? 1.0f : 0.42f);
            applyButtonStyle(btnAutomationsStop, running ? Style.DANGER : Style.OUTLINED);
        }

        if (btnFilterAllRoutines != null && btnFilterRunningRoutines != null) {
            applyButtonStyle(btnFilterAllRoutines, filterRunningRoutinesOnly ? Style.OUTLINED : Style.FILLED);
            applyButtonStyle(btnFilterRunningRoutines, filterRunningRoutinesOnly ? Style.FILLED : Style.OUTLINED);
        }

        String q = etAutomationSearch != null && etAutomationSearch.getText() != null
                ? etAutomationSearch.getText().toString().trim().toLowerCase(Locale.getDefault())
                : "";
        List<AutomationStore.Routine> filtered = new ArrayList<>();
        for (AutomationStore.Routine r : list) {
            if (filterRunningRoutinesOnly && !(running && r.id != null && r.id.equals(activeRoutineId))) {
                continue;
            }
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
                .append("|ro=").append(filterRunningRoutinesOnly ? "1" : "0")
                .append("|run=").append(running ? activeId : "0")
                .append("|rid=").append(activeRoutineId)
                .append("|hl=").append(highlightedRoutineId != null ? highlightedRoutineId : "").append('|');
        for (AutomationStore.Routine r : filtered) {
            sig.append(r.id).append(':').append(r.updatedMs).append(':')
                    .append(r.displayMode).append(':').append(r.favorite ? '1' : '0').append(':')
                    .append(r.lastRunMs).append(':').append(r.lastStatus).append(';');
        }
        String statusStr = running
                ? getString(R.string.state_running_cnt_fmt, runningCount)
                : getString(R.string.state_idle_cnt);
        setTextIfChanged(tvAutomationsSummary,
                getString(R.string.routines_summary_fmt, list.size(), q.isEmpty() ? "" : getString(R.string.routines_search_cnt_fmt, filtered.size()), statusStr));
        String curSig = sig.toString();
        if (curSig.equals(lastAutomationsSignature)) return;
        lastAutomationsSignature = curSig;

        automationsContainer.removeAllViews();
        routineRowViews.clear();
        if (filtered.isEmpty()) {
            TextView empty = makeBodyText(automationsContainer, 12.5f, false);
            int emptyRes = list.isEmpty()
                    ? R.string.routines_empty
                    : (filterRunningRoutinesOnly ? R.string.routines_no_running : R.string.routines_no_match);
            empty.setText(getString(emptyRes));
            empty.setTextColor(colTextSecondary);
            return;
        }
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM/dd HH:mm", Locale.getDefault());
        if (routineDragController == null) {
            routineDragController = new CardDragReorderController(automationsContainer, ids -> {
                AutomationStore.reorder(this, ids);
                lastAutomationsSignature = null;
            });
        }
        for (AutomationStore.Routine r : filtered) {
            LinearLayout row = buildRoutineCardRow(r, running, activeRoutineId, sdf, true, routineDragController);
            automationsContainer.addView(row);
        }
    }

    private void refreshFavoriteRoutinesCard() {
        if (tvFavoritesSummary == null || favoritesContainer == null) return;
        List<AutomationStore.Routine> all = AutomationStore.list(this);
        List<AutomationStore.Routine> favs = AutomationStore.listFavorites(this);
        boolean running = ScriptRunner.isRunning();
        String activeId = ScriptRunner.getActiveRunId() != null ? ScriptRunner.getActiveRunId() : "";
        String activeRoutineId = ScriptRunner.getActiveRoutineId();

        String q = etFavoriteSearch != null && etFavoriteSearch.getText() != null
                ? etFavoriteSearch.getText().toString().trim().toLowerCase(Locale.getDefault())
                : "";
        List<AutomationStore.Routine> filtered = new ArrayList<>();
        for (AutomationStore.Routine r : favs) {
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
        setTextIfChanged(tvFavoritesSummary, getString(R.string.favorites_summary_fmt, favs.size(), all.size()));

        StringBuilder sig = new StringBuilder("fav=").append(favs.size())
                .append("|q=").append(q)
                .append("|run=").append(running ? activeId : "0")
                .append("|rid=").append(activeRoutineId).append('|');
        for (AutomationStore.Routine r : filtered) {
            sig.append(r.id).append(':').append(r.updatedMs).append(':')
                    .append(r.displayMode).append(':').append(r.lastRunMs).append(':').append(r.lastStatus).append(';');
        }
        String curSig = sig.toString();
        if (curSig.equals(lastFavoritesSignature)) return;
        lastFavoritesSignature = curSig;

        favoritesContainer.removeAllViews();
        if (filtered.isEmpty()) {
            TextView empty = makeBodyText(favoritesContainer, 12.5f, false);
            empty.setText(getString(favs.isEmpty() ? R.string.favorites_empty : R.string.favorites_no_match));
            empty.setTextColor(colTextSecondary);
            return;
        }
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM/dd HH:mm", Locale.getDefault());
        if (favDragController == null) {
            favDragController = new CardDragReorderController(favoritesContainer, ids -> {
                AutomationStore.setFavoriteOrder(this, ids);
                lastFavoritesSignature = null;
            });
        }
        for (AutomationStore.Routine r : filtered) {
            favoritesContainer.addView(buildRoutineCardRow(r, running, activeRoutineId, sdf, false, favDragController));
        }
    }

    private LinearLayout buildRoutineCardRow(
            AutomationStore.Routine r,
            boolean running,
            String activeRoutineId,
            java.text.SimpleDateFormat sdf,
            boolean trackHighlightRow,
            CardDragReorderController dragController) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            boolean isHighlighted = r.id != null && r.id.equals(highlightedRoutineId);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(10));
            if (isHighlighted) {
                int tint = android.graphics.Color.argb(
                        isDark ? 36 : 24,
                        android.graphics.Color.red(colPrimary),
                        android.graphics.Color.green(colPrimary),
                        android.graphics.Color.blue(colPrimary));
                bg.setColor(tint);
                bg.setStroke(dp(2), colPrimary);
            } else {
                bg.setColor(colBg);
            }
            row.setBackground(bg);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(6);
            row.setLayoutParams(rLp);
            if (trackHighlightRow && r.id != null && !r.id.isEmpty()) {
                routineRowViews.put(r.id, row);
            }

            boolean isRoutineExpanded = expandedRoutineDescs.contains(r.id) || isHighlighted;

            LinearLayout titleRow = new LinearLayout(this);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout autoTitleCol = new LinearLayout(this);
            autoTitleCol.setOrientation(LinearLayout.VERTICAL);

            TextView tvTitle = new TextView(this);
            tvTitle.setText(r.name);
            tvTitle.setTextSize(14f);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvTitle.setTextColor(colTextPrimary);
            tvTitle.setMaxLines(2);
            tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            autoTitleCol.addView(tvTitle);

            TextView tvId = null;
            if (r.id != null && !r.id.isEmpty()) {
                tvId = new TextView(this);
                tvId.setText(r.id);
                tvId.setTextSize(10.5f);
                tvId.setTypeface(Typeface.MONOSPACE);
                tvId.setTextColor(colTextSecondary);
                tvId.setSingleLine(true);
                tvId.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams idLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                idLp.topMargin = dp(2);
                autoTitleCol.addView(tvId, idLp);
            }
            LinearLayout.LayoutParams atcLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            atcLp.rightMargin = dp(6);
            titleRow.addView(autoTitleCol, atcLp);

            final android.widget.ImageView ivRoutineChevron = makeExpandChevronIcon(isRoutineExpanded);
            LinearLayout.LayoutParams rchLp = new LinearLayout.LayoutParams(dp(28), dp(28));
            rchLp.leftMargin = dp(2);
            titleRow.addView(ivRoutineChevron, rchLp);

            android.widget.ImageView ivFav = new android.widget.ImageView(this);
            ivFav.setImageResource(r.favorite ? R.drawable.ic_star_filled : R.drawable.ic_star_outline);
            ivFav.setColorFilter(r.favorite ? 0xFFFBBF24 : colTextSecondary);
            ivFav.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
            ivFav.setPadding(dp(5), dp(5), dp(5), dp(5));
            ivFav.setOnClickListener(v -> {
                boolean nextFav = !r.favorite;
                AutomationStore.setFavorite(this, r.id, nextFav);
                lastAutomationsSignature = null;
                lastFavoritesSignature = null;
                lastFavoritesSignature = null;
                refreshUi();
                Toast.makeText(this,
                        getString(nextFav ? R.string.toast_fav_added : R.string.toast_fav_removed),
                        Toast.LENGTH_SHORT).show();
            });
            LinearLayout.LayoutParams favLp = new LinearLayout.LayoutParams(dp(30), dp(30));
            favLp.leftMargin = dp(2);
            titleRow.addView(ivFav, favLp);

            android.widget.ImageButton btnMore = makeMoreOverflowButton(v -> {
                android.widget.PopupMenu popup = createThemedPopupMenu(v);
                android.view.Menu menu = popup.getMenu();
                menu.add(0, 1, 0, getString(R.string.menu_view_script));
                if (!McpToolConfig.isLiteFlavor(this)) {
                    String dispBadge = "default".equals(r.displayMode)
                            ? getString(R.string.badge_disp_default)
                            : getRoutineDisplayBadge(r.displayMode);
                    menu.add(0, 2, 1, getString(R.string.menu_change_display_fmt, dispBadge));
                }
                menu.add(0, 3, 2, getString(R.string.menu_home_shortcut));
                if (r.id != null && !r.id.isEmpty()) {
                    menu.add(0, 6, 3, getString(R.string.menu_copy_routine_id));
                }
                menu.add(0, 4, 4, getString(R.string.menu_share_a11ymcp));
                menu.add(0, 7, 5, getString(R.string.menu_share_to_store));
                menu.add(0, 5, 6, makeDangerMenuTitle(getString(R.string.btn_delete)));
                popup.setOnMenuItemClickListener(item -> {
                    int id = item.getItemId();
                    if (id == 1) {
                        showAutomationDetailDialog(r, 1);
                        return true;
                    } else if (id == 2) {
                        showRoutineDisplayModeDialog(r);
                        return true;
                    } else if (id == 3) {
                        pinAutomationShortcut(r);
                        return true;
                    } else if (id == 6) {
                        copyText("routine_id", r.id);
                        return true;
                    } else if (id == 4) {
                        showShareSingleRoutineDialog(r);
                        return true;
                    } else if (id == 7) {
                        RoutineStoreUiHelper.showSubmitRoutineDialog(this, isDark, r);
                        return true;
                    } else if (id == 5) {
                        confirmDeleteRoutine(r);
                        return true;
                    }
                    return false;
                });
                popup.show();
            });
            LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(dp(32), dp(32));
            moreLp.leftMargin = dp(4);
            titleRow.addView(btnMore, moreLp);
            row.addView(titleRow);

            final LinearLayout routineDetailBox = new LinearLayout(this);
            routineDetailBox.setOrientation(LinearLayout.VERTICAL);
            routineDetailBox.setVisibility(isRoutineExpanded ? View.VISIBLE : View.GONE);
            LinearLayout.LayoutParams rdbLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rdbLp.topMargin = dp(4);

            if (r.description != null && !r.description.isEmpty()) {
                TextView tvDesc = new TextView(this);
                tvDesc.setText(r.description);
                tvDesc.setTextSize(12f);
                tvDesc.setTextColor(colTextSecondary);
                routineDetailBox.addView(tvDesc);
            }

            StringBuilder meta = new StringBuilder();
            if (!r.tags.isEmpty()) {
                meta.append("#").append(String.join(" #", r.tags)).append(" · ");
            }
            meta.append((r.lastStatus == null || "대기 중".equals(r.lastStatus)) ? getString(R.string.state_idle) : r.lastStatus);
            if (r.lastRunMs > 0) {
                meta.append(" · ").append(formatDurationSec(r.lastDurationMs)).append(" · ").append(sdf.format(new Date(r.lastRunMs)));
            }
            if (!McpToolConfig.isLiteFlavor(this) && !"default".equals(r.displayMode)) {
                meta.append(" · ").append(getRoutineDisplayBadge(r.displayMode));
            }
            TextView tvMeta = new TextView(this);
            tvMeta.setText(meta.toString());
            tvMeta.setTextSize(11.5f);
            tvMeta.setTextColor(colTextSecondary);
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mLp.topMargin = dp(2);
            routineDetailBox.addView(tvMeta, mLp);
            row.addView(routineDetailBox, rdbLp);

            View.OnClickListener toggleRoutineExpand = v -> {
                boolean now = routineDetailBox.getVisibility() != View.VISIBLE;
                if (now) expandedRoutineDescs.add(r.id);
                else expandedRoutineDescs.remove(r.id);
                routineDetailBox.setVisibility(now ? View.VISIBLE : View.GONE);
                ivRoutineChevron.animate().rotation(now ? 180f : 0f).setDuration(150L).start();
            };
            row.setOnClickListener(toggleRoutineExpand);
            titleRow.setOnClickListener(toggleRoutineExpand);
            autoTitleCol.setOnClickListener(toggleRoutineExpand);
            tvTitle.setOnClickListener(toggleRoutineExpand);
            if (tvId != null) tvId.setOnClickListener(toggleRoutineExpand);
            ivRoutineChevron.setOnClickListener(toggleRoutineExpand);
            routineDetailBox.setOnClickListener(toggleRoutineExpand);
            if (dragController != null) {
                dragController.bindCard(row, r.id, row, titleRow, autoTitleCol, tvTitle, tvId, ivRoutineChevron, routineDetailBox);
            }

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams bRowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bRowLp.topMargin = dp(6);

            boolean isThisRunning = running && r.id != null && r.id.equals(activeRoutineId);
            Button btnRun = makeCardActionButton(getString(isThisRunning ? R.string.btn_stop : R.string.btn_run), isThisRunning ? Style.DANGER : Style.FILLED);
            btnRun.setOnClickListener(v -> {
                if (isThisRunning) {
                    confirmStopRunningRoutine(r.name);
                    return;
                } else {
                    Intent svc = new Intent(this, McpBridgeService.class);
                    svc.setAction(McpBridgeService.ACTION_RUN_AUTOMATION);
                    svc.putExtra(McpBridgeService.EXTRA_AUTOMATION_ID, r.id);
                    startForegroundService(svc);
                    Toast.makeText(this, getString(R.string.toast_routine_started, r.name), Toast.LENGTH_SHORT).show();
                }
                lastAutomationsSignature = null;
                lastFavoritesSignature = null;
                handler.postDelayed(this::refreshUi, 400L);
            });

            Button btnEdit = makeCardActionButton(getString(R.string.btn_edit_short), Style.OUTLINED);
            btnEdit.setOnClickListener(v -> showEditRoutineDialog(r));

            Button btnLog = makeCardActionButton(getString(R.string.btn_logs), Style.TONAL);
            btnLog.setOnClickListener(v -> showAutomationDetailDialog(r, 0));

            Button btnDelete = makeCardActionButton(getString(R.string.btn_delete), Style.DANGER);
            btnDelete.setOnClickListener(v -> confirmDeleteRoutine(r));

            LinearLayout.LayoutParams runLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            runLp.rightMargin = dp(5);
            LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            editLp.rightMargin = dp(5);
            LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            logLp.rightMargin = dp(5);
            btnRow.addView(btnRun, runLp);
            btnRow.addView(btnEdit, editLp);
            btnRow.addView(btnLog, logLp);
            btnRow.addView(btnDelete, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(btnRow, bRowLp);

            return row;
    }

    private String formatDurationSec(long ms) {
        if (ms < 0) ms = 0;
        return String.format(Locale.US, "%.1fs", ms / 1000.0);
    }

    private String getRoutineDisplayBadge(String mode) {
        if ("virtual".equals(mode)) return getString(R.string.badge_disp_virtual);
        if ("desktop".equals(mode)) return getString(R.string.badge_disp_desktop);
        if ("main".equals(mode)) return getString(R.string.badge_disp_main);
        if ("headless".equals(mode)) return getString(R.string.badge_disp_headless);
        if ("headless_desktop".equals(mode)) return getString(R.string.badge_disp_headless_desktop);
        return "";
    }

    private android.widget.ImageButton makeMoreOverflowButton(View.OnClickListener onClick) {
        android.widget.ImageButton btn = new android.widget.ImageButton(this);
        android.util.TypedValue outValue = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true);
        btn.setBackgroundResource(outValue.resourceId);
        btn.setImageResource(R.drawable.ic_more_vert);
        btn.setColorFilter(colTextSecondary);
        btn.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        btn.setPadding(dp(6), dp(6), dp(6), dp(6));
        btn.setContentDescription(getString(R.string.cd_more_options));
        btn.setOnClickListener(onClick);
        return btn;
    }

    private android.widget.PopupMenu createThemedPopupMenu(View anchor) {
        android.content.Context themedCtx = new android.view.ContextThemeWrapper(
                this, isDark ? android.R.style.Theme_DeviceDefault : android.R.style.Theme_DeviceDefault_Light);
        return new android.widget.PopupMenu(themedCtx, anchor, Gravity.END);
    }

    private CharSequence makeDangerMenuTitle(CharSequence text) {
        android.text.SpannableString s = new android.text.SpannableString(text);
        s.setSpan(new android.text.style.ForegroundColorSpan(isDark ? 0xFFF87171 : 0xFFDC2626),
                0, s.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    private void showEditRoutineDialog(AutomationStore.Routine r) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(8));

        EditText etName = makeOutlinedInput(box, getString(R.string.hint_routine_name), false);
        etName.setText(r.name != null ? r.name : "");
        if (etName.getText() != null) etName.setSelection(etName.getText().length());

        EditText etDesc = makeOutlinedInput(box, getString(R.string.hint_routine_desc), false);
        etDesc.setSingleLine(false);
        etDesc.setMinLines(6);
        etDesc.setMaxLines(Integer.MAX_VALUE);
        etDesc.setGravity(Gravity.TOP | Gravity.START);
        etDesc.setText(r.description != null ? r.description : "");
        etDesc.setSelection(0);

        scroll.addView(box);

        showCentered(new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.dlg_edit_routine_title))
                .setView(scroll)
                .setPositiveButton(getString(R.string.btn_save), (d, w) -> {
                    String newName = etName.getText() != null ? etName.getText().toString().trim() : "";
                    String newDesc = etDesc.getText() != null ? etDesc.getText().toString().trim() : "";
                    if (newName.isEmpty()) {
                        Toast.makeText(this, getString(R.string.toast_name_required), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    AutomationStore.updateMeta(this, r.id, newName, newDesc);
                    lastAutomationsSignature = null;
                    refreshUi();
                    Toast.makeText(this, getString(R.string.toast_routine_updated), Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create());
    }

    private void toggleShizukuFromHeader() {
        String tok = ShizukuBridge.getShizukuAuthToken(this);
        if (tok == null || tok.trim().isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_shizuku_token_empty), Toast.LENGTH_LONG).show();
            return;
        }
        final boolean isRunning = ShizukuBridge.isAvailable();
        final String act = isRunning ? "stop" : "start";
        final String actLabel = getString(isRunning ? R.string.btn_stop : R.string.btn_run);
        Toast.makeText(this, getString(R.string.toast_shizuku_toggling, actLabel), Toast.LENGTH_SHORT).show();
        if (btnHeaderShizuku != null) btnHeaderShizuku.setEnabled(false);
        new Thread(() -> {
            boolean ok = false;
            String err = "unknown";
            try {
                org.json.JSONObject out = ShizukuBridge.controlShizuku(
                        getApplicationContext(), act, isRunning ? 0 : 5000, !isRunning, "");
                ok = out != null && out.optBoolean("ok", false);
                err = out != null ? out.optString("error", "") : "unknown";
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : "error";
            }
            final boolean finalOk = ok;
            final String finalErr = err;
            runOnUiThread(() -> {
                if (btnHeaderShizuku != null) btnHeaderShizuku.setEnabled(true);
                String msg = finalOk
                        ? getString(R.string.toast_shizuku_toggled, actLabel)
                        : (finalErr.isEmpty() || "unknown".equals(finalErr) || finalErr.contains("timeout")
                            ? getString(R.string.toast_shizuku_token_invalid, actLabel)
                            : getString(R.string.toast_shizuku_toggle_fail, actLabel, finalErr));
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                ShizukuToggleWidgetProvider.requestUpdateAll(this);
                refreshUi();
            });
        }, "header-shizuku-toggle").start();
    }

    private String getTriggerTypeLabel(String type) {
        String norm = NotificationTriggerStore.normalizeType(type);
        if (NotificationTriggerStore.TYPE_APP_FOREGROUND.equals(norm)) return getString(R.string.trig_type_app);
        if (NotificationTriggerStore.TYPE_SCREEN.equals(norm)) return getString(R.string.trig_type_screen);
        if (NotificationTriggerStore.TYPE_POWER.equals(norm)) return getString(R.string.trig_type_power);
        if (NotificationTriggerStore.TYPE_BATTERY.equals(norm)) return getString(R.string.trig_type_battery);
        if (NotificationTriggerStore.TYPE_WIFI.equals(norm)) return getString(R.string.trig_type_wifi);
        if (NotificationTriggerStore.TYPE_BLUETOOTH.equals(norm)) return getString(R.string.trig_type_bluetooth);
        if (NotificationTriggerStore.TYPE_WEBHOOK.equals(norm)) return getString(R.string.trig_type_webhook);
        if (NotificationTriggerStore.TYPE_BROADCAST.equals(norm)) return getString(R.string.trig_type_broadcast);
        if (NotificationTriggerStore.TYPE_CALL.equals(norm)) return getString(R.string.trig_type_call);
        if (NotificationTriggerStore.TYPE_FILE_WATCH.equals(norm)) return getString(R.string.trig_type_file_watch);
        if (NotificationTriggerStore.TYPE_QUICK_TILE.equals(norm)) return getString(R.string.trig_type_quick_tile);
        if (NotificationTriggerStore.TYPE_LOCATION.equals(norm)) return getString(R.string.trig_type_location);
        return getString(R.string.trig_type_notification);
    }

    private String formatTriggerConditionSummary(NotificationTriggerStore.Trigger t) {
        String type = t.getEffectiveType();
        org.json.JSONObject cfg = t.getConfig();
        if (NotificationTriggerStore.TYPE_APP_FOREGROUND.equals(type)) {
            String ev = cfg.optString("event", "enter");
            String pkg = cfg.optString("package_name", t.packageName);
            return ev + ":" + (pkg.isEmpty() ? "*" : pkg);
        }
        if (NotificationTriggerStore.TYPE_SCREEN.equals(type)) {
            return "screen:" + cfg.optString("screen_event", "unlock");
        }
        if (NotificationTriggerStore.TYPE_POWER.equals(type)) {
            return "power:" + cfg.optString("power_event", "connected");
        }
        if (NotificationTriggerStore.TYPE_BATTERY.equals(type)) {
            String op = "gte".equals(cfg.optString("battery_op", "lte")) ? ">=" : "<=";
            return "battery " + op + " " + cfg.optInt("battery_level", 20) + "%";
        }
        if (NotificationTriggerStore.TYPE_WIFI.equals(type)) {
            String ev = cfg.optString("wifi_event", "connected");
            String ssid = cfg.optString("ssid", "*");
            return "wifi " + ev + " (" + (ssid.isEmpty() ? "*" : ssid) + ")";
        }
        if (NotificationTriggerStore.TYPE_BLUETOOTH.equals(type)) {
            String ev = cfg.optString("bt_event", "connected");
            String dev = cfg.optString("device_name", "");
            return "bt " + ev + (dev.isEmpty() ? "" : " (" + dev + ")");
        }
        if (NotificationTriggerStore.TYPE_WEBHOOK.equals(type)) {
            return "/webhook/" + t.id;
        }
        if (NotificationTriggerStore.TYPE_BROADCAST.equals(type)) {
            return cfg.optString("broadcast_action", "*");
        }
        if (NotificationTriggerStore.TYPE_CALL.equals(type)) {
            String ev = cfg.optString("call_event", "ringing");
            String ph = cfg.optString("phone_filter", "");
            return "call:" + ev + (ph.isEmpty() ? "" : " (" + ph + ")");
        }
        if (NotificationTriggerStore.TYPE_FILE_WATCH.equals(type)) {
            String path = cfg.optString("watch_path", "");
            String pat = cfg.optString("file_pattern", "");
            return path + (pat.isEmpty() ? "" : " [" + pat + "]");
        }
        if (NotificationTriggerStore.TYPE_QUICK_TILE.equals(type)) {
            return "QS Tile #" + cfg.optInt("tile_slot", 1);
        }
        if (NotificationTriggerStore.TYPE_LOCATION.equals(type)) {
            String ev = "exit".equals(cfg.optString("location_event", "enter"))
                    ? getString(R.string.trig_mode_loc_exit)
                    : getString(R.string.trig_mode_loc_enter);
            String pname = cfg.optString("place_name", "").trim();
            int rad = cfg.optInt("radius_m", 150);
            if (!pname.isEmpty()) {
                return ev + " · " + pname + " (" + rad + "m)";
            }
            return ev + String.format(Locale.US, " (%.4f, %.4f · %dm)",
                    cfg.optDouble("latitude", 0.0), cfg.optDouble("longitude", 0.0), rad);
        }
        String pkg = (t.packageName != null && !t.packageName.isEmpty()) ? t.packageName : "*";
        StringBuilder sb = new StringBuilder(pkg);
        if (t.titleFilter != null && !t.titleFilter.isEmpty()) sb.append(" title:").append(t.titleFilter);
        if (t.textFilter != null && !t.textFilter.isEmpty()) sb.append(" text:").append(t.textFilter);
        return sb.toString();
    }

    private String formatTriggerGuardsSummary(NotificationTriggerStore.Trigger t) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (t.cooldownSec > 0) parts.add(t.cooldownSec + "s");
        if (t.oncePerDay) parts.add(getString(R.string.guard_once_per_day_short));
        if (t.activeDays != null && !t.activeDays.isEmpty()) parts.add("D:" + t.activeDays);
        if (t.timeStart != null && !t.timeStart.isEmpty() && t.timeEnd != null && !t.timeEnd.isEmpty()) {
            parts.add(t.timeStart + "~" + t.timeEnd);
        }
        if (t.requireCharging) parts.add(getString(R.string.guard_charging_short));
        if (t.requireWifiSsid != null && !t.requireWifiSsid.isEmpty()) {
            parts.add("Wi-Fi:" + t.requireWifiSsid);
        }
        return android.text.TextUtils.join(" · ", parts);
    }

    private void copyWebhookTriggerUrl(NotificationTriggerStore.Trigger t) {
        if (t == null) return;
        String base = resolveBaseUrl(TsnetBridge.getStatus());
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String sec = t.getConfig().optString("webhook_secret", "").trim();
        String url = base + "/webhook/" + t.id + (sec.isEmpty() ? "" : ("?token=" + sec));
        copyText("webhook_url", url);
    }

    private android.app.Dialog createFullScreenEditorDialog(
            String title,
            LinearLayout[] bodyHolder,
            Button[] btnSaveHolder,
            Button[] btnCancelHolder) {
        final android.app.Dialog dlg = new android.app.Dialog(this,
                isDark ? android.R.style.Theme_DeviceDefault_NoActionBar
                        : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(colBg);

        // Full-bleed scrollable card body (glides smoothly under floating top & bottom fade gradients)
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        sv.setVerticalScrollBarEnabled(true);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(68), dp(14), dp(92));
        sv.addView(body, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        bodyHolder[0] = body;

        // Floating top app bar with smooth fade-out gradient (matches main screen)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        int[] topFade = isDark
                ? new int[]{0xFF111318, 0xF2111318, 0xCC111318, 0x55111318, 0x00111318}
                : new int[]{0xFFF5F7FA, 0xF2F5F7FA, 0xCCF5F7FA, 0x55F5F7FA, 0x00F5F7FA};
        topBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, topFade));
        topBar.setPadding(dp(16), dp(12), dp(12), dp(20));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(17.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(colTextPrimary);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.rightMargin = dp(12);
        topBar.addView(tvTitle, titleLp);

        TextView btnClose = new TextView(this);
        btnClose.setText("✕");
        btnClose.setTextSize(16f);
        btnClose.setTextColor(colTextPrimary);
        btnClose.setGravity(Gravity.CENTER);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setShape(GradientDrawable.OVAL);
        closeBg.setColor(colSurface);
        closeBg.setStroke(dp(1), colOutline);
        btnClose.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), closeBg, closeBg));
        btnClose.setOnClickListener(v -> dlg.dismiss());
        topBar.addView(btnClose, new LinearLayout.LayoutParams(dp(36), dp(36)));

        android.widget.FrameLayout.LayoutParams topLp = new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        root.addView(topBar, topLp);

        // Floating bottom action bar with smooth fade-up gradient
        LinearLayout botBar = new LinearLayout(this);
        botBar.setOrientation(LinearLayout.HORIZONTAL);
        botBar.setGravity(Gravity.CENTER_VERTICAL);
        int[] botFade = isDark
                ? new int[]{0x00111318, 0x55111318, 0xCC111318, 0xF2111318, 0xFF111318}
                : new int[]{0x00F5F7FA, 0x55F5F7FA, 0xCCF5F7FA, 0xF2F5F7FA, 0xFFF5F7FA};
        botBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, botFade));
        botBar.setPadding(dp(14), dp(22), dp(14), dp(14));

        Button btnCancel = makeMaterialButton(botBar, getString(R.string.btn_cancel), Style.OUTLINED);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cancelLp.topMargin = 0;
        cancelLp.rightMargin = dp(8);
        btnCancel.setLayoutParams(cancelLp);
        btnCancel.setOnClickListener(v -> dlg.dismiss());

        Button btnSave = makeMaterialButton(botBar, getString(R.string.btn_save), Style.FILLED);
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        saveLp.topMargin = 0;
        btnSave.setLayoutParams(saveLp);

        android.widget.FrameLayout.LayoutParams botLp = new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
        botLp.gravity = Gravity.BOTTOM;
        root.addView(botBar, botLp);

        btnCancelHolder[0] = btnCancel;
        btnSaveHolder[0] = btnSave;

        dlg.setContentView(root);
        android.view.Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT);
            win.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            win.setStatusBarColor(colBg);
            win.setNavigationBarColor(colBg);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                View dec = win.getDecorView();
                int flags = dec.getSystemUiVisibility();
                if (!isDark) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                }
                dec.setSystemUiVisibility(flags);
            }
        }
        return dlg;
    }

    private TextView makeSelectorBox(LinearLayout parent, String initialText) {
        TextView tv = new TextView(this);
        tv.setText(initialText);
        tv.setTextSize(14f);
        tv.setTextColor(colTextPrimary);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(colSurfaceAlt);
        bg.setStroke(dp(1), colOutline);
        tv.setBackground(bg);
        parent.addView(tv);
        return tv;
    }

    private Switch makeEditorSwitchRow(LinearLayout parent, String label, boolean checked) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(13.5f);
        tv.setTextColor(colTextPrimary);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        styleMaterialSwitch(sw);
        sw.setChecked(checked);
        row.addView(sw);
        parent.addView(row);
        return sw;
    }

    private void showRoutinePickerDialog(
            final List<AutomationStore.Routine> routines,
            final int selectedIdx,
            final java.util.function.IntConsumer onSelected) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));

        EditText etSearch = makeOutlinedInput(box, getString(R.string.hint_search_routine), false);
        etSearch.setSingleLine(true);
        LinearLayout.LayoutParams sLp = (LinearLayout.LayoutParams) etSearch.getLayoutParams();
        sLp.topMargin = dp(2);
        sLp.bottomMargin = dp(8);
        etSearch.setLayoutParams(sLp);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(true);
        int maxListH = (int) (getResources().getDisplayMetrics().heightPixels * 0.45f);
        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        box.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, maxListH));

        final AlertDialog pickerDlg = new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.label_target_routine))
                .setView(box)
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create();

        Runnable renderList = () -> {
            String q = etSearch.getText() != null ? etSearch.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
            listBox.removeAllViews();
            int shown = 0;
            for (int i = 0; i < routines.size(); i++) {
                AutomationStore.Routine r = routines.get(i);
                String rName = r.name != null ? r.name : r.id;
                if (!q.isEmpty() && !rName.toLowerCase(Locale.ROOT).contains(q)
                        && (r.id == null || !r.id.toLowerCase(Locale.ROOT).contains(q))) {
                    continue;
                }
                final int idx = i;
                boolean isSel = (i == selectedIdx);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(12), dp(10));
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(10));
                bg.setColor(isSel ? colTonalBg : android.graphics.Color.TRANSPARENT);
                row.setBackground(bg);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rLp.bottomMargin = dp(4);
                row.setLayoutParams(rLp);

                TextView tv = new TextView(this);
                tv.setText(rName);
                tv.setTextSize(13.5f);
                tv.setTextColor(isSel ? colPrimary : colTextPrimary);
                tv.setTypeface(isSel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                tv.setSingleLine(true);
                tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                if (isSel) {
                    TextView chk = new TextView(this);
                    chk.setText("✓");
                    chk.setTextSize(14f);
                    chk.setTypeface(Typeface.DEFAULT_BOLD);
                    chk.setTextColor(colPrimary);
                    LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    cLp.leftMargin = dp(8);
                    row.addView(chk, cLp);
                }

                row.setOnClickListener(v -> {
                    onSelected.accept(idx);
                    pickerDlg.dismiss();
                });
                listBox.addView(row);
                shown++;
            }
            if (shown == 0) {
                TextView empty = makeBodyText(listBox, 12.5f, false);
                empty.setTextColor(colTextSecondary);
                empty.setPadding(dp(8), dp(16), dp(8), dp(16));
                empty.setText("—");
            }
        };

        etSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderList.run(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        renderList.run();
        showCentered(pickerDlg);
    }

    private String summarizeWhenItem(org.json.JSONObject item) {
        if (item == null) return "";
        String tKey = NotificationTriggerStore.normalizeType(item.optString("type", NotificationTriggerStore.TYPE_NOTIFICATION));
        org.json.JSONObject cfg = item.optJSONObject("config");
        if (cfg == null) cfg = new org.json.JSONObject();
        if (NotificationTriggerStore.TYPE_NOTIFICATION.equals(tKey)) {
            String pkg = cfg.optString("package_name", "").trim();
            String ttl = cfg.optString("title", "").trim();
            String txt = cfg.optString("text", "").trim();
            boolean rx = cfg.optBoolean("use_regex", false);
            boolean orM = "or".equalsIgnoreCase(cfg.optString("match_mode", "and"));
            StringBuilder sb = new StringBuilder();
            if (!pkg.isEmpty()) sb.append(pkg);
            if (!ttl.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(getString(R.string.trig_sum_noti_title_prefix)).append(ttl);
            }
            if (!txt.isEmpty()) {
                if (sb.length() > 0) sb.append(orM && !ttl.isEmpty() ? " OR " : " · ");
                sb.append(getString(R.string.trig_sum_noti_text_prefix)).append(txt);
            }
            if (rx) sb.append(" [Regex]");
            return sb.length() > 0 ? sb.toString() : getString(R.string.trig_sum_all_noti);
        } else if (NotificationTriggerStore.TYPE_APP_FOREGROUND.equals(tKey)) {
            String ev = "exit".equals(cfg.optString("event", "enter")) ? getString(R.string.trig_sum_app_exit) : getString(R.string.trig_sum_app_enter);
            String pkg = cfg.optString("package_name", "").trim();
            return (pkg.isEmpty() ? getString(R.string.trig_sum_all_apps) : pkg) + " (" + ev + ")";
        } else if (NotificationTriggerStore.TYPE_SCREEN.equals(tKey)) {
            String ev = cfg.optString("screen_event", "unlock");
            return "on".equals(ev) ? getString(R.string.trig_mode_screen_on) : ("off".equals(ev) ? getString(R.string.trig_mode_screen_off) : getString(R.string.trig_mode_screen_unlock));
        } else if (NotificationTriggerStore.TYPE_POWER.equals(tKey)) {
            return "disconnected".equals(cfg.optString("power_event", "connected")) ? getString(R.string.trig_mode_power_off) : getString(R.string.trig_mode_power_on);
        } else if (NotificationTriggerStore.TYPE_BATTERY.equals(tKey)) {
            String op = "gte".equals(cfg.optString("battery_op", "lte")) ? getString(R.string.trig_sum_bat_gte) : getString(R.string.trig_sum_bat_lte);
            return cfg.optInt("battery_level", 20) + "% " + op;
        } else if (NotificationTriggerStore.TYPE_WIFI.equals(tKey)) {
            String ev = "disconnected".equals(cfg.optString("wifi_event", "connected")) ? getString(R.string.trig_mode_disconnected) : getString(R.string.trig_mode_connected);
            String ssid = cfg.optString("ssid", "").trim();
            return (ssid.isEmpty() ? getString(R.string.trig_sum_any_wifi) : ssid) + " " + ev;
        } else if (NotificationTriggerStore.TYPE_BLUETOOTH.equals(tKey)) {
            String ev = "disconnected".equals(cfg.optString("bt_event", "connected")) ? getString(R.string.trig_mode_disconnected) : getString(R.string.trig_mode_connected);
            String dn = cfg.optString("device_name", "").trim();
            return (dn.isEmpty() ? getString(R.string.trig_sum_any_bt) : dn) + " " + ev;
        } else if (NotificationTriggerStore.TYPE_WEBHOOK.equals(tKey)) {
            return getString(R.string.trig_sum_webhook);
        } else if (NotificationTriggerStore.TYPE_BROADCAST.equals(tKey)) {
            String act = cfg.optString("broadcast_action", "").trim();
            return act.isEmpty() ? getString(R.string.trig_sum_broadcast) : act;
        } else if (NotificationTriggerStore.TYPE_CALL.equals(tKey)) {
            String ev = cfg.optString("call_event", "ringing");
            String ph = cfg.optString("phone_filter", "").trim();
            return ev + (ph.isEmpty() ? "" : (" · " + ph));
        } else if (NotificationTriggerStore.TYPE_FILE_WATCH.equals(tKey)) {
            String wp = cfg.optString("watch_path", "").trim();
            String fp = cfg.optString("file_pattern", "").trim();
            return wp + (fp.isEmpty() ? "" : (" (" + fp + ")"));
        } else if (NotificationTriggerStore.TYPE_QUICK_TILE.equals(tKey)) {
            return getString(R.string.trig_sum_tile_fmt, Math.max(1, Math.min(3, cfg.optInt("tile_slot", 1))));
        } else if (NotificationTriggerStore.TYPE_LOCATION.equals(tKey)) {
            String ev = "exit".equals(cfg.optString("location_event", "enter"))
                    ? getString(R.string.trig_mode_loc_exit)
                    : getString(R.string.trig_mode_loc_enter);
            String pname = cfg.optString("place_name", "").trim();
            int rad = cfg.optInt("radius_m", 150);
            if (!pname.isEmpty()) return ev + " · " + pname + " (" + rad + "m)";
            return ev + String.format(Locale.US, " · %.4f, %.4f (%dm)",
                    cfg.optDouble("latitude", 0.0), cfg.optDouble("longitude", 0.0), rad);
        }
        return tKey;
    }

    private String getCondTypeLabel(String type) {
        if ("time".equals(type)) return getString(R.string.cond_type_time);
        if ("days".equals(type)) return getString(R.string.cond_type_days);
        if ("battery".equals(type)) return getString(R.string.cond_type_battery);
        if ("charging".equals(type)) return getString(R.string.cond_type_charging);
        if ("wifi".equals(type)) return "Wi-Fi";
        if ("screen".equals(type)) return getString(R.string.cond_type_screen);
        if ("cooldown".equals(type)) return getString(R.string.cond_type_cooldown);
        if ("once_per_day".equals(type)) return getString(R.string.cond_type_once_day);
        return type;
    }

    private String summarizeCondItem(org.json.JSONObject c) {
        if (c == null) return "";
        String t = c.optString("type", "");
        if ("time".equals(t)) {
            return c.optString("start", "09:00") + " ~ " + c.optString("end", "18:00");
        } else if ("days".equals(t)) {
            String[] dn = new String[]{
                    "", getString(R.string.dow_mon), getString(R.string.dow_tue), getString(R.string.dow_wed),
                    getString(R.string.dow_thu), getString(R.string.dow_fri), getString(R.string.dow_sat), getString(R.string.dow_sun)
            };
            StringBuilder sb = new StringBuilder();
            for (String tok : c.optString("days", "").split(",")) {
                try {
                    int d = Integer.parseInt(tok.trim());
                    if (d >= 1 && d <= 7) {
                        if (sb.length() > 0) sb.append('·');
                        sb.append(dn[d]);
                    }
                } catch (Exception ignored) {}
            }
            return sb.length() > 0 ? sb.toString() : getString(R.string.cond_sum_every_day);
        } else if ("battery".equals(t)) {
            return c.optInt("level", 20) + "% " + ("gte".equals(c.optString("op", "lte"))
                    ? getString(R.string.cond_sum_bat_gte) : getString(R.string.cond_sum_bat_lte));
        } else if ("charging".equals(t)) {
            return "not_charging".equals(c.optString("state", "charging"))
                    ? getString(R.string.cond_sum_not_charging) : getString(R.string.cond_sum_charging);
        } else if ("wifi".equals(t)) {
            String st = "disconnected".equals(c.optString("state", "connected"))
                    ? getString(R.string.cond_sum_wifi_disconnected) : getString(R.string.cond_sum_wifi_connected);
            String ssid = c.optString("ssid", "").trim();
            return (ssid.isEmpty() ? getString(R.string.cond_sum_any_wifi) : ssid) + " " + st;
        } else if ("screen".equals(t)) {
            return "off".equals(c.optString("state", "on"))
                    ? getString(R.string.cond_sum_screen_off) : getString(R.string.cond_sum_screen_on);
        } else if ("cooldown".equals(t)) {
            return getString(R.string.cond_sum_cooldown_fmt, c.optLong("sec", 60L));
        } else if ("once_per_day".equals(t)) {
            return getString(R.string.cond_sum_once_per_day);
        }
        return t;
    }

    private void showEditWhenItemDialog(
            org.json.JSONObject existingItem,
            java.util.function.Consumer<org.json.JSONObject> onDone) {
        final boolean isLite = McpToolConfig.isLiteFlavor(this);
        final java.util.List<String> typeKeys = new java.util.ArrayList<>();
        final java.util.List<String> typeLabels = new java.util.ArrayList<>();
        for (String tk : NotificationTriggerStore.ALL_TYPES) {
            if (isLite && (NotificationTriggerStore.TYPE_BLUETOOTH.equals(tk)
                    || NotificationTriggerStore.TYPE_CALL.equals(tk)
                    || NotificationTriggerStore.TYPE_FILE_WATCH.equals(tk))) {
                continue;
            }
            typeKeys.add(tk);
            typeLabels.add(getTriggerTypeLabel(tk));
        }

        LinearLayout[] bodyHolder = new LinearLayout[1];
        Button[] btnSaveHolder = new Button[1];
        Button[] btnCancelHolder = new Button[1];
        final android.app.Dialog dlg = createFullScreenEditorDialog(
                getString(R.string.ha_dlg_when_item),
                bodyHolder, btnSaveHolder, btnCancelHolder);
        LinearLayout body = bodyHolder[0];

        // Card 1: Trigger Source (3-column chip grid)
        LinearLayout cardSource = makeCard(body, getString(R.string.card_editor_source));
        final int[] selTypeIdx = new int[]{0};
        final org.json.JSONObject initCfg = (existingItem != null && existingItem.optJSONObject("config") != null)
                ? existingItem.optJSONObject("config") : new org.json.JSONObject();
        if (existingItem != null) {
            int idx = typeKeys.indexOf(NotificationTriggerStore.normalizeType(existingItem.optString("type", "")));
            if (idx >= 0) selTypeIdx[0] = idx;
        }
        final java.util.List<TextView> typeChips = new java.util.ArrayList<>();
        final int cols = 3;
        for (int r = 0; r < typeKeys.size(); r += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = (r == 0) ? dp(4) : dp(6);
            row.setLayoutParams(rowLp);
            for (int c = 0; c < cols; c++) {
                int idx = r + c;
                if (idx < typeKeys.size()) {
                    TextView chip = new TextView(this);
                    chip.setText(typeLabels.get(idx));
                    chip.setTextSize(12.5f);
                    chip.setTypeface(Typeface.DEFAULT_BOLD);
                    chip.setGravity(Gravity.CENTER);
                    chip.setSingleLine(true);
                    chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    chip.setPadding(dp(6), dp(9), dp(6), dp(9));
                    LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    if (c < cols - 1) cLp.rightMargin = dp(6);
                    chip.setLayoutParams(cLp);
                    typeChips.add(chip);
                    row.addView(chip);
                } else {
                    View spacer = new View(this);
                    LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, dp(1), 1f);
                    if (c < cols - 1) sLp.rightMargin = dp(6);
                    row.addView(spacer, sLp);
                }
            }
            cardSource.addView(row);
        }

        // Card 2: Trigger Condition
        LinearLayout cardCond = makeCard(body, getString(R.string.card_editor_condition));
        final TextView tvCfgHint = makeBodyText(cardCond, 12f, false);
        tvCfgHint.setTextColor(colTextSecondary);
        tvCfgHint.setVisibility(View.GONE);

        final LinearLayout modeSegRow = new LinearLayout(this);
        modeSegRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        msLp.topMargin = dp(4);
        modeSegRow.setLayoutParams(msLp);
        modeSegRow.setVisibility(View.GONE);
        cardCond.addView(modeSegRow);

        final EditText etCfg1 = makeOutlinedInput(cardCond, "", false);
        etCfg1.setSingleLine(true);
        final EditText etCfg2 = makeOutlinedInput(cardCond, "", false);
        etCfg2.setSingleLine(true);
        final EditText etCfg3 = makeOutlinedInput(cardCond, "", false);
        etCfg3.setSingleLine(true);

        final LinearLayout locationExtras = new LinearLayout(this);
        locationExtras.setOrientation(LinearLayout.VERTICAL);
        locationExtras.setVisibility(View.GONE);

        Button btnOpenMapPicker = makeCompactPillButton(getString(R.string.btn_trig_open_map_picker), Style.FILLED);
        LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mpLp.topMargin = dp(8);
        locationExtras.addView(btnOpenMapPicker, mpLp);

        Button btnFetchCurrentLoc = makeCompactPillButton(getString(R.string.btn_trig_fetch_location), Style.TONAL);
        LinearLayout.LayoutParams flLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        flLp.topMargin = dp(6);
        locationExtras.addView(btnFetchCurrentLoc, flLp);
        btnFetchCurrentLoc.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }, 4012);
                Toast.makeText(this, getString(R.string.toast_loc_bg_hint), Toast.LENGTH_LONG).show();
                return;
            }
            Toast.makeText(this, getString(R.string.toast_loc_fetching), Toast.LENGTH_SHORT).show();
            btnFetchCurrentLoc.setEnabled(false);
            new Thread(() -> {
                try {
                    org.json.JSONObject loc = DeviceControlHelper.getLocation(this, 6000);
                    handler.post(() -> {
                        btnFetchCurrentLoc.setEnabled(true);
                        if (loc != null && loc.optBoolean("ok", false)) {
                            double lat = loc.optDouble("latitude", 0.0);
                            double lng = loc.optDouble("longitude", 0.0);
                            etCfg2.setText(String.format(Locale.US, "%.6f, %.6f", lat, lng));
                            Toast.makeText(this, getString(R.string.toast_loc_fetched), Toast.LENGTH_SHORT).show();
                        } else {
                            String err = loc != null ? loc.optString("error", "unknown") : "unknown";
                            Toast.makeText(this, getString(R.string.toast_loc_fetch_fail, err), Toast.LENGTH_LONG).show();
                        }
                    });
                } catch (Throwable ex) {
                    handler.post(() -> {
                        btnFetchCurrentLoc.setEnabled(true);
                        Toast.makeText(this, getString(R.string.toast_loc_fetch_fail, String.valueOf(ex.getMessage())), Toast.LENGTH_LONG).show();
                    });
                }
            }, "fetch-loc-ui").start();
        });
        cardCond.addView(locationExtras);

        final LinearLayout notiExtras = new LinearLayout(this);
        notiExtras.setOrientation(LinearLayout.VERTICAL);
        cardCond.addView(notiExtras);

        final Switch swUseRegex = makeEditorSwitchRow(
                notiExtras, getString(R.string.label_use_regex), initCfg.optBoolean("use_regex", false));

        // Notification title/text AND vs OR toggle
        final String[] notiMatchMode = new String[]{"or".equalsIgnoreCase(initCfg.optString("match_mode", "and")) ? "or" : "and"};
        LinearLayout notiModeRow = new LinearLayout(this);
        notiModeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams nmLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nmLp.topMargin = dp(8);
        notiModeRow.setLayoutParams(nmLp);
        final TextView pillNotiAnd = new TextView(this);
        final TextView pillNotiOr = new TextView(this);
        pillNotiAnd.setText(getString(R.string.ha_noti_match_and));
        pillNotiOr.setText(getString(R.string.ha_noti_match_or));
        for (TextView tv : new TextView[]{pillNotiAnd, pillNotiOr}) {
            tv.setTextSize(12f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(6), dp(8), dp(6), dp(8));
        }
        LinearLayout.LayoutParams naLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        naLp.rightMargin = dp(6);
        notiModeRow.addView(pillNotiAnd, naLp);
        notiModeRow.addView(pillNotiOr, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        notiExtras.addView(notiModeRow);

        Runnable refreshNotiModePills = () -> {
            boolean isOr = "or".equals(notiMatchMode[0]);
            GradientDrawable bA = new GradientDrawable(); bA.setCornerRadius(dp(999));
            GradientDrawable bO = new GradientDrawable(); bO.setCornerRadius(dp(999));
            if (!isOr) {
                bA.setColor(colPrimary); pillNotiAnd.setTextColor(colOnPrimary);
                bO.setColor(colSurfaceAlt); bO.setStroke(dp(1), colOutline); pillNotiOr.setTextColor(colTextSecondary);
            } else {
                bO.setColor(colPrimary); pillNotiOr.setTextColor(colOnPrimary);
                bA.setColor(colSurfaceAlt); bA.setStroke(dp(1), colOutline); pillNotiAnd.setTextColor(colTextSecondary);
            }
            pillNotiAnd.setBackground(bA);
            pillNotiOr.setBackground(bO);
        };
        pillNotiAnd.setOnClickListener(v -> { notiMatchMode[0] = "and"; refreshNotiModePills.run(); });
        pillNotiOr.setOnClickListener(v -> { notiMatchMode[0] = "or"; refreshNotiModePills.run(); });
        refreshNotiModePills.run();

        Runnable updateRegexHints = () -> {
            if (NotificationTriggerStore.TYPE_NOTIFICATION.equals(typeKeys.get(selTypeIdx[0]))) {
                boolean rx = swUseRegex.isChecked();
                etCfg2.setHint(getString(rx ? R.string.hint_trig_noti_title_regex : R.string.hint_trig_noti_title));
                etCfg3.setHint(getString(rx ? R.string.hint_trig_noti_text_regex : R.string.hint_trig_noti_text));
            }
        };
        swUseRegex.setOnCheckedChangeListener((b, checked) -> updateRegexHints.run());

        final String[] selectedModeVal = new String[]{""};
        java.util.function.BiConsumer<String[], String[]> populateModePills = (vals, labels) -> {
            modeSegRow.removeAllViews();
            if (vals == null || vals.length == 0) {
                modeSegRow.setVisibility(View.GONE);
                selectedModeVal[0] = "";
                return;
            }
            modeSegRow.setVisibility(View.VISIBLE);
            final java.util.List<TextView> pills = new java.util.ArrayList<>();
            Runnable refreshPills = () -> {
                for (int i = 0; i < pills.size(); i++) {
                    boolean act = vals[i].equals(selectedModeVal[0]);
                    GradientDrawable bg = new GradientDrawable();
                    bg.setCornerRadius(dp(999));
                    if (act) {
                        bg.setColor(colPrimary); pills.get(i).setTextColor(colOnPrimary);
                    } else {
                        bg.setColor(colSurfaceAlt); bg.setStroke(dp(1), colOutline); pills.get(i).setTextColor(colTextSecondary);
                    }
                    pills.get(i).setBackground(bg);
                }
            };
            for (int i = 0; i < vals.length; i++) {
                final String val = vals[i];
                TextView pill = new TextView(this);
                pill.setText(labels[i]);
                pill.setTextSize(12f);
                pill.setTypeface(Typeface.DEFAULT_BOLD);
                pill.setGravity(Gravity.CENTER);
                pill.setSingleLine(true);
                pill.setPadding(dp(6), dp(8), dp(6), dp(8));
                LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (i < vals.length - 1) pLp.rightMargin = dp(6);
                pill.setLayoutParams(pLp);
                pill.setOnClickListener(v -> { selectedModeVal[0] = val; refreshPills.run(); });
                pills.add(pill);
                modeSegRow.addView(pill);
            }
            refreshPills.run();
        };

        btnOpenMapPicker.setOnClickListener(v -> {
            double curLatVal = Double.NaN;
            double curLngVal = Double.NaN;
            String rawC = etCfg2.getText() != null ? etCfg2.getText().toString().trim() : "";
            String[] pts = rawC.replace(";", ",").split("[,\\s]+");
            if (pts.length >= 2) {
                try {
                    curLatVal = Double.parseDouble(pts[0].trim());
                    curLngVal = Double.parseDouble(pts[1].trim());
                } catch (Exception ignored) {}
            }
            int curRadVal = 200;
            try { curRadVal = Integer.parseInt(etCfg3.getText().toString().trim()); } catch (Exception ignored) {}
            String curEvVal = "exit".equals(selectedModeVal[0]) ? "exit" : "enter";
            String curPlaceVal = etCfg1.getText() != null ? etCfg1.getText().toString().trim() : "";
            LocationGeofencePickerDialog.show(
                    this,
                    isDark,
                    curLatVal,
                    curLngVal,
                    curRadVal,
                    curEvVal,
                    curPlaceVal,
                    res -> {
                        if (res == null) return;
                        if (res.placeName != null && !res.placeName.isEmpty()) {
                            etCfg1.setText(res.placeName);
                        }
                        etCfg2.setText(String.format(Locale.US, "%.6f, %.6f", res.latitude, res.longitude));
                        etCfg3.setText(String.valueOf(res.radiusMeters));
                        selectedModeVal[0] = "exit".equals(res.locationEvent) ? "exit" : "enter";
                        populateModePills.accept(
                                new String[]{"enter", "exit"},
                                new String[]{getString(R.string.trig_mode_loc_enter), getString(R.string.trig_mode_loc_exit)});
                    });
        });

        Runnable bindTypeFields = () -> {
            for (int i = 0; i < typeChips.size(); i++) {
                boolean act = (i == selTypeIdx[0]);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(12));
                if (act) {
                    bg.setColor(colPrimary); typeChips.get(i).setTextColor(colOnPrimary);
                } else {
                    bg.setColor(colSurfaceAlt); bg.setStroke(dp(1), colOutline); typeChips.get(i).setTextColor(colTextSecondary);
                }
                typeChips.get(i).setBackground(bg);
            }
            String tKey = typeKeys.get(selTypeIdx[0]);
            modeSegRow.setVisibility(View.GONE);
            etCfg1.setVisibility(View.GONE);
            etCfg2.setVisibility(View.GONE);
            etCfg3.setVisibility(View.GONE);
            etCfg1.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
            etCfg2.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
            etCfg3.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
            etCfg1.setFocusable(true);
            etCfg1.setFocusableInTouchMode(true);
            etCfg1.setCursorVisible(true);
            etCfg1.setOnClickListener(null);
            notiExtras.setVisibility(View.GONE);
            locationExtras.setVisibility(View.GONE);
            tvCfgHint.setVisibility(View.GONE);
            selectedModeVal[0] = "";

            if (NotificationTriggerStore.TYPE_NOTIFICATION.equals(tKey)) {
                etCfg1.setVisibility(View.VISIBLE); etCfg1.setHint(getString(R.string.hint_trig_noti_pkg) + "  ▾");
                etCfg1.setFocusable(false); etCfg1.setFocusableInTouchMode(false); etCfg1.setCursorVisible(false);
                etCfg1.setOnClickListener(v -> showSingleAppPickerDialog(
                        etCfg1.getText() != null ? etCfg1.getText().toString().trim() : "",
                        true,
                        picked -> etCfg1.setText(picked)));
                etCfg2.setVisibility(View.VISIBLE); etCfg3.setVisibility(View.VISIBLE);
                notiExtras.setVisibility(View.VISIBLE);
                etCfg1.setText(initCfg.optString("package_name", ""));
                etCfg2.setText(initCfg.optString("title", ""));
                etCfg3.setText(initCfg.optString("text", ""));
                updateRegexHints.run();
            } else if (NotificationTriggerStore.TYPE_APP_FOREGROUND.equals(tKey)) {
                selectedModeVal[0] = "exit".equals(initCfg.optString("event", "enter")) ? "exit" : "enter";
                populateModePills.accept(new String[]{"enter", "exit"}, new String[]{getString(R.string.trig_mode_app_enter), getString(R.string.trig_mode_app_exit)});
                etCfg1.setVisibility(View.VISIBLE); etCfg1.setHint(getString(R.string.hint_trig_app_pkg) + "  ▾");
                etCfg1.setFocusable(false); etCfg1.setFocusableInTouchMode(false); etCfg1.setCursorVisible(false);
                etCfg1.setOnClickListener(v -> showSingleAppPickerDialog(
                        etCfg1.getText() != null ? etCfg1.getText().toString().trim() : "",
                        false,
                        picked -> etCfg1.setText(picked)));
                etCfg1.setText(initCfg.optString("package_name", ""));
            } else if (NotificationTriggerStore.TYPE_SCREEN.equals(tKey)) {
                String cur = initCfg.optString("screen_event", "unlock");
                selectedModeVal[0] = ("on".equals(cur) || "off".equals(cur)) ? cur : "unlock";
                populateModePills.accept(new String[]{"unlock", "on", "off"}, new String[]{getString(R.string.trig_mode_screen_unlock), getString(R.string.trig_mode_screen_on), getString(R.string.trig_mode_screen_off)});
            } else if (NotificationTriggerStore.TYPE_POWER.equals(tKey)) {
                selectedModeVal[0] = "disconnected".equals(initCfg.optString("power_event", "connected")) ? "disconnected" : "connected";
                populateModePills.accept(new String[]{"connected", "disconnected"}, new String[]{getString(R.string.trig_mode_power_on), getString(R.string.trig_mode_power_off)});
            } else if (NotificationTriggerStore.TYPE_BATTERY.equals(tKey)) {
                selectedModeVal[0] = "gte".equals(initCfg.optString("battery_op", "lte")) ? "gte" : "lte";
                populateModePills.accept(new String[]{"lte", "gte"}, new String[]{getString(R.string.trig_mode_bat_lte), getString(R.string.trig_mode_bat_gte)});
                etCfg1.setVisibility(View.VISIBLE); etCfg1.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
                etCfg1.setHint(getString(R.string.hint_trig_battery_pct));
                etCfg1.setText(String.valueOf(initCfg.optInt("battery_level", 20)));
            } else if (NotificationTriggerStore.TYPE_WIFI.equals(tKey)) {
                selectedModeVal[0] = "disconnected".equals(initCfg.optString("wifi_event", "connected")) ? "disconnected" : "connected";
                populateModePills.accept(new String[]{"connected", "disconnected"}, new String[]{getString(R.string.trig_mode_connected), getString(R.string.trig_mode_disconnected)});
                etCfg1.setVisibility(View.VISIBLE); etCfg1.setHint(getString(R.string.hint_trig_wifi_ssid));
                etCfg1.setText(initCfg.optString("ssid", ""));
            } else if (NotificationTriggerStore.TYPE_BLUETOOTH.equals(tKey)) {
                selectedModeVal[0] = "disconnected".equals(initCfg.optString("bt_event", "connected")) ? "disconnected" : "connected";
                populateModePills.accept(new String[]{"connected", "disconnected"}, new String[]{getString(R.string.trig_mode_connected), getString(R.string.trig_mode_disconnected)});
                etCfg1.setVisibility(View.VISIBLE); etCfg1.setHint(getString(R.string.hint_trig_bt_name));
                etCfg1.setText(initCfg.optString("device_name", ""));
                etCfg2.setVisibility(View.VISIBLE); etCfg2.setHint(getString(R.string.hint_trig_bt_mac));
                etCfg2.setText(initCfg.optString("mac", ""));
            } else if (NotificationTriggerStore.TYPE_WEBHOOK.equals(tKey)) {
                tvCfgHint.setText(getString(R.string.hint_trig_webhook_info));
                tvCfgHint.setVisibility(View.VISIBLE);
                etCfg1.setVisibility(View.VISIBLE); etCfg1.setHint(getString(R.string.hint_trig_webhook_secret));
                etCfg1.setText(initCfg.optString("webhook_secret", ""));
            } else if (NotificationTriggerStore.TYPE_BROADCAST.equals(tKey)) {
                etCfg1.setVisibility(View.VISIBLE); etCfg1.setHint(getString(R.string.hint_trig_bcast_action));
                etCfg1.setText(initCfg.optString("broadcast_action", ""));
                etCfg2.setVisibility(View.VISIBLE); etCfg2.setHint(getString(R.string.hint_trig_bcast_key));
                etCfg2.setText(initCfg.optString("extra_key", ""));
                etCfg3.setVisibility(View.VISIBLE); etCfg3.setHint(getString(R.string.hint_trig_bcast_val));
                etCfg3.setText(initCfg.optString("extra_value", ""));
            } else if (NotificationTriggerStore.TYPE_CALL.equals(tKey)) {
                String cur = initCfg.optString("call_event", "ringing");
                selectedModeVal[0] = ("offhook".equals(cur) || "missed".equals(cur) || "idle".equals(cur)) ? cur : "ringing";
                populateModePills.accept(new String[]{"ringing", "offhook", "missed", "idle"}, new String[]{getString(R.string.trig_mode_call_ring), getString(R.string.trig_mode_call_active), getString(R.string.trig_mode_call_missed), getString(R.string.trig_mode_call_ended)});
                etCfg1.setVisibility(View.VISIBLE); etCfg1.setHint(getString(R.string.hint_trig_call_phone));
                etCfg1.setText(initCfg.optString("phone_filter", ""));
            } else if (NotificationTriggerStore.TYPE_FILE_WATCH.equals(tKey)) {
                etCfg1.setVisibility(View.VISIBLE); etCfg1.setHint(getString(R.string.hint_trig_watch_path));
                etCfg1.setText(initCfg.optString("watch_path", "/sdcard/Pictures/Screenshots"));
                etCfg2.setVisibility(View.VISIBLE); etCfg2.setHint(getString(R.string.hint_trig_file_pat));
                etCfg2.setText(initCfg.optString("file_pattern", ""));
            } else if (NotificationTriggerStore.TYPE_QUICK_TILE.equals(tKey)) {
                int slot = Math.max(1, Math.min(3, initCfg.optInt("tile_slot", 1)));
                selectedModeVal[0] = String.valueOf(slot);
                populateModePills.accept(new String[]{"1", "2", "3"}, new String[]{getString(R.string.trig_mode_tile_fmt, 1), getString(R.string.trig_mode_tile_fmt, 2), getString(R.string.trig_mode_tile_fmt, 3)});
            } else if (NotificationTriggerStore.TYPE_LOCATION.equals(tKey)) {
                selectedModeVal[0] = "exit".equals(initCfg.optString("location_event", "enter")) ? "exit" : "enter";
                populateModePills.accept(
                        new String[]{"enter", "exit"},
                        new String[]{getString(R.string.trig_mode_loc_enter), getString(R.string.trig_mode_loc_exit)});
                tvCfgHint.setText(getString(R.string.hint_trig_loc_info));
                tvCfgHint.setVisibility(View.VISIBLE);
                etCfg1.setVisibility(View.VISIBLE);
                etCfg1.setHint(getString(R.string.hint_trig_loc_name));
                etCfg1.setText(initCfg.optString("place_name", ""));
                etCfg2.setVisibility(View.VISIBLE);
                etCfg2.setHint(getString(R.string.hint_trig_loc_coords));
                double initLat = initCfg.optDouble("latitude", Double.NaN);
                double initLng = initCfg.optDouble("longitude", Double.NaN);
                etCfg2.setText((!Double.isNaN(initLat) && !Double.isNaN(initLng))
                        ? String.format(Locale.US, "%.6f, %.6f", initLat, initLng)
                        : "");
                etCfg3.setVisibility(View.VISIBLE);
                etCfg3.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
                etCfg3.setHint(getString(R.string.hint_trig_loc_radius));
                etCfg3.setText(String.valueOf(initCfg.optInt("radius_m", 150)));
                locationExtras.setVisibility(View.VISIBLE);
            }
        };

        for (int i = 0; i < typeChips.size(); i++) {
            final int idx = i;
            typeChips.get(i).setOnClickListener(v -> { selTypeIdx[0] = idx; bindTypeFields.run(); });
        }
        bindTypeFields.run();

        btnSaveHolder[0].setOnClickListener(v -> {
            try {
                String tKey = typeKeys.get(selTypeIdx[0]);
                String c1 = etCfg1.getText() != null ? etCfg1.getText().toString().trim() : "";
                String c2 = etCfg2.getText() != null ? etCfg2.getText().toString().trim() : "";
                String c3 = etCfg3.getText() != null ? etCfg3.getText().toString().trim() : "";
                String modeVal = selectedModeVal[0];
                org.json.JSONObject cfg = new org.json.JSONObject();
                if (NotificationTriggerStore.TYPE_NOTIFICATION.equals(tKey)) {
                    boolean rx = swUseRegex.isChecked();
                    if (rx) {
                        for (String pat : new String[]{c2, c3}) {
                            if (!pat.isEmpty()) {
                                try { java.util.regex.Pattern.compile(pat); }
                                catch (java.util.regex.PatternSyntaxException pse) {
                                    Toast.makeText(this, getString(R.string.toast_invalid_regex, pse.getDescription()), Toast.LENGTH_LONG).show();
                                    return;
                                }
                            }
                        }
                    }
                    cfg.put("package_name", c1);
                    cfg.put("title", c2);
                    cfg.put("text", c3);
                    cfg.put("use_regex", rx);
                    cfg.put("match_mode", notiMatchMode[0]);
                } else if (NotificationTriggerStore.TYPE_APP_FOREGROUND.equals(tKey)) {
                    cfg.put("event", modeVal); cfg.put("package_name", c1);
                } else if (NotificationTriggerStore.TYPE_SCREEN.equals(tKey)) {
                    cfg.put("screen_event", modeVal);
                } else if (NotificationTriggerStore.TYPE_POWER.equals(tKey)) {
                    cfg.put("power_event", modeVal);
                } else if (NotificationTriggerStore.TYPE_BATTERY.equals(tKey)) {
                    cfg.put("battery_op", modeVal);
                    int pct = 20; try { pct = Math.max(1, Math.min(100, Integer.parseInt(c1))); } catch (Exception ignored) {}
                    cfg.put("battery_level", pct);
                } else if (NotificationTriggerStore.TYPE_WIFI.equals(tKey)) {
                    cfg.put("wifi_event", modeVal); cfg.put("ssid", c1);
                } else if (NotificationTriggerStore.TYPE_BLUETOOTH.equals(tKey)) {
                    cfg.put("bt_event", modeVal); cfg.put("device_name", c1); cfg.put("mac", c2);
                } else if (NotificationTriggerStore.TYPE_WEBHOOK.equals(tKey)) {
                    cfg.put("webhook_secret", c1);
                } else if (NotificationTriggerStore.TYPE_BROADCAST.equals(tKey)) {
                    cfg.put("broadcast_action", c1); cfg.put("extra_key", c2); cfg.put("extra_value", c3);
                } else if (NotificationTriggerStore.TYPE_CALL.equals(tKey)) {
                    cfg.put("call_event", modeVal); cfg.put("phone_filter", c1);
                } else if (NotificationTriggerStore.TYPE_FILE_WATCH.equals(tKey)) {
                    cfg.put("watch_path", c1); cfg.put("file_pattern", c2);
                } else if (NotificationTriggerStore.TYPE_QUICK_TILE.equals(tKey)) {
                    int slot = 1; try { slot = Integer.parseInt(modeVal); } catch (Exception ignored) {}
                    cfg.put("tile_slot", slot);
                } else if (NotificationTriggerStore.TYPE_LOCATION.equals(tKey)) {
                    String[] parts = c2.replace(";", ",").split("[,\\s]+");
                    double lat = Double.NaN;
                    double lng = Double.NaN;
                    if (parts.length >= 2) {
                        try {
                            lat = Double.parseDouble(parts[0].trim());
                            lng = Double.parseDouble(parts[1].trim());
                        } catch (Exception ignored) {}
                    }
                    if (Double.isNaN(lat) || Double.isNaN(lng) || Math.abs(lat) > 90.0 || Math.abs(lng) > 180.0) {
                        Toast.makeText(this, getString(R.string.toast_loc_invalid_coords), Toast.LENGTH_LONG).show();
                        return;
                    }
                    int rad = 150;
                    try { rad = Math.max(30, Math.min(50000, Integer.parseInt(c3))); } catch (Exception ignored) {}
                    cfg.put("location_event", "exit".equals(modeVal) ? "exit" : "enter");
                    cfg.put("place_name", c1);
                    cfg.put("latitude", lat);
                    cfg.put("longitude", lng);
                    cfg.put("radius_m", rad);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                            && checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                        Toast.makeText(this, getString(R.string.toast_loc_bg_hint), Toast.LENGTH_LONG).show();
                    }
                }
                org.json.JSONObject out = new org.json.JSONObject();
                out.put("type", tKey);
                out.put("config", cfg);
                onDone.accept(out);
                dlg.dismiss();
            } catch (Throwable e) {
                Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_SHORT).show();
            }
        });
        dlg.show();
    }

    private void showEditConditionItemDialog(
            org.json.JSONObject existingCond,
            java.util.function.Consumer<org.json.JSONObject> onDone) {
        final String[] condKeys = new String[]{"time", "days", "battery", "charging", "wifi", "screen", "cooldown", "once_per_day"};
        final String[] condLabels = new String[]{getString(R.string.cond_type_time), getString(R.string.cond_type_days), getString(R.string.cond_type_battery), getString(R.string.cond_type_charging), getString(R.string.cond_type_wifi), getString(R.string.cond_type_screen), getString(R.string.cond_type_cooldown), getString(R.string.cond_type_once_day)};
        final int[] selIdx = new int[]{0};
        if (existingCond != null) {
            String cur = existingCond.optString("type", "time");
            for (int i = 0; i < condKeys.length; i++) {
                if (condKeys[i].equals(cur)) { selIdx[0] = i; break; }
            }
        }

        LinearLayout[] bodyHolder = new LinearLayout[1];
        Button[] btnSaveHolder = new Button[1];
        Button[] btnCancelHolder = new Button[1];
        final android.app.Dialog dlg = createFullScreenEditorDialog(
                getString(R.string.ha_dlg_cond_item),
                bodyHolder, btnSaveHolder, btnCancelHolder);
        LinearLayout body = bodyHolder[0];

        // Card 1: Condition Type (4x2 chip grid)
        LinearLayout cardType = makeCard(body, getString(R.string.ha_card_and_if));
        final TextView[] chips = new TextView[condKeys.length];
        for (int r = 0; r < condKeys.length; r += 4) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = (r == 0) ? dp(4) : dp(6);
            row.setLayoutParams(rLp);
            for (int c = 0; c < 4; c++) {
                int idx = r + c;
                TextView ch = new TextView(this);
                ch.setText(condLabels[idx]);
                ch.setTextSize(12f);
                ch.setTypeface(Typeface.DEFAULT_BOLD);
                ch.setGravity(Gravity.CENTER);
                ch.setSingleLine(true);
                ch.setPadding(dp(4), dp(9), dp(4), dp(9));
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (c < 3) cLp.rightMargin = dp(6);
                ch.setLayoutParams(cLp);
                chips[idx] = ch;
                row.addView(ch);
            }
            cardType.addView(row);
        }

        // Card 2: Condition Details
        LinearLayout cardVal = makeCard(body, getString(R.string.card_editor_condition));
        final LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText etStart = makeOutlinedInput(timeRow, getString(R.string.hint_guard_time_start), false);
        etStart.setSingleLine(true);
        LinearLayout.LayoutParams tsLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tsLp.topMargin = 0; tsLp.rightMargin = dp(6);
        etStart.setLayoutParams(tsLp);
        EditText etEnd = makeOutlinedInput(timeRow, getString(R.string.hint_guard_time_end), false);
        etEnd.setSingleLine(true);
        LinearLayout.LayoutParams teLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        teLp.topMargin = 0;
        etEnd.setLayoutParams(teLp);
        etStart.setText(existingCond != null ? existingCond.optString("start", "09:00") : "09:00");
        etEnd.setText(existingCond != null ? existingCond.optString("end", "18:00") : "18:00");
        cardVal.addView(timeRow);

        // 7-day chips
        final boolean[] daySel = new boolean[7];
        if (existingCond != null && !existingCond.optString("days", "").isEmpty()) {
            for (String tok : existingCond.optString("days", "").split(",")) {
                try { int d = Integer.parseInt(tok.trim()); if (d >= 1 && d <= 7) daySel[d - 1] = true; } catch (Exception ignored) {}
            }
        } else {
            for (int i = 0; i < 5; i++) daySel[i] = true;
        }
        final LinearLayout dayRow = new LinearLayout(this);
        dayRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] dayLabels = new String[]{getString(R.string.day_mon), getString(R.string.day_tue), getString(R.string.day_wed), getString(R.string.day_thu), getString(R.string.day_fri), getString(R.string.day_sat), getString(R.string.day_sun)};
        final TextView[] dayChips = new TextView[7];
        Runnable refreshDays = () -> {
            for (int i = 0; i < 7; i++) {
                GradientDrawable bg = new GradientDrawable(); bg.setCornerRadius(dp(10));
                if (daySel[i]) { bg.setColor(colPrimary); dayChips[i].setTextColor(colOnPrimary); }
                else { bg.setColor(colSurfaceAlt); bg.setStroke(dp(1), colOutline); dayChips[i].setTextColor(colTextSecondary); }
                dayChips[i].setBackground(bg);
            }
        };
        for (int i = 0; i < 7; i++) {
            final int di = i;
            TextView dc = new TextView(this);
            dc.setText(dayLabels[i]); dc.setTextSize(12.5f); dc.setTypeface(Typeface.DEFAULT_BOLD);
            dc.setGravity(Gravity.CENTER); dc.setPadding(0, dp(8), 0, dp(8));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < 6) dlp.rightMargin = dp(4);
            dc.setLayoutParams(dlp);
            dc.setOnClickListener(v -> { daySel[di] = !daySel[di]; refreshDays.run(); });
            dayChips[i] = dc; dayRow.addView(dc);
        }
        refreshDays.run();
        cardVal.addView(dayRow);

        // Dual state toggle pills (reused for battery op, charging, wifi, screen)
        final LinearLayout statePillRow = new LinearLayout(this);
        statePillRow.setOrientation(LinearLayout.HORIZONTAL);
        cardVal.addView(statePillRow);
        final String[] stateVal = new String[]{""};

        final EditText etSingle = makeOutlinedInput(cardVal, "", false);
        etSingle.setSingleLine(true);

        final TextView tvNoInput = makeBodyText(cardVal, 12.5f, false);
        tvNoInput.setTextColor(colTextSecondary);
        tvNoInput.setText(getString(R.string.cond_once_per_day_desc));

        java.util.function.BiConsumer<String[], String[]> setupDualPills = (vals, labels) -> {
            statePillRow.removeAllViews();
            final TextView[] ps = new TextView[vals.length];
            Runnable rf = () -> {
                for (int i = 0; i < vals.length; i++) {
                    boolean act = vals[i].equals(stateVal[0]);
                    GradientDrawable bg = new GradientDrawable(); bg.setCornerRadius(dp(999));
                    if (act) { bg.setColor(colPrimary); ps[i].setTextColor(colOnPrimary); }
                    else { bg.setColor(colSurfaceAlt); bg.setStroke(dp(1), colOutline); ps[i].setTextColor(colTextSecondary); }
                    ps[i].setBackground(bg);
                }
            };
            for (int i = 0; i < vals.length; i++) {
                final String v0 = vals[i];
                TextView p0 = new TextView(this);
                p0.setText(labels[i]); p0.setTextSize(12.5f); p0.setTypeface(Typeface.DEFAULT_BOLD);
                p0.setGravity(Gravity.CENTER); p0.setPadding(dp(8), dp(9), dp(8), dp(9));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (i < vals.length - 1) lp.rightMargin = dp(6);
                p0.setLayoutParams(lp);
                p0.setOnClickListener(v -> { stateVal[0] = v0; rf.run(); });
                ps[i] = p0; statePillRow.addView(p0);
            }
            rf.run();
        };

        Runnable bindCond = () -> {
            for (int i = 0; i < chips.length; i++) {
                boolean act = (i == selIdx[0]);
                GradientDrawable bg = new GradientDrawable(); bg.setCornerRadius(dp(12));
                if (act) { bg.setColor(colPrimary); chips[i].setTextColor(colOnPrimary); }
                else { bg.setColor(colSurfaceAlt); bg.setStroke(dp(1), colOutline); chips[i].setTextColor(colTextSecondary); }
                chips[i].setBackground(bg);
            }
            String ck = condKeys[selIdx[0]];
            timeRow.setVisibility(View.GONE);
            dayRow.setVisibility(View.GONE);
            statePillRow.setVisibility(View.GONE);
            etSingle.setVisibility(View.GONE);
            tvNoInput.setVisibility(View.GONE);
            etSingle.setInputType(android.text.InputType.TYPE_CLASS_TEXT);

            if ("time".equals(ck)) {
                timeRow.setVisibility(View.VISIBLE);
            } else if ("days".equals(ck)) {
                dayRow.setVisibility(View.VISIBLE);
            } else if ("battery".equals(ck)) {
                statePillRow.setVisibility(View.VISIBLE);
                stateVal[0] = (existingCond != null && "gte".equals(existingCond.optString("op", "lte"))) ? "gte" : "lte";
                setupDualPills.accept(new String[]{"lte", "gte"}, new String[]{getString(R.string.trig_mode_bat_lte), getString(R.string.trig_mode_bat_gte)});
                etSingle.setVisibility(View.VISIBLE);
                etSingle.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
                etSingle.setHint(getString(R.string.hint_trig_battery_pct));
                etSingle.setText(String.valueOf(existingCond != null ? existingCond.optInt("level", 30) : 30));
            } else if ("charging".equals(ck)) {
                statePillRow.setVisibility(View.VISIBLE);
                stateVal[0] = (existingCond != null && "not_charging".equals(existingCond.optString("state", "charging"))) ? "not_charging" : "charging";
                setupDualPills.accept(new String[]{"charging", "not_charging"}, new String[]{getString(R.string.cond_charging_on), getString(R.string.cond_charging_off)});
            } else if ("wifi".equals(ck)) {
                statePillRow.setVisibility(View.VISIBLE);
                stateVal[0] = (existingCond != null && "disconnected".equals(existingCond.optString("state", "connected"))) ? "disconnected" : "connected";
                setupDualPills.accept(new String[]{"connected", "disconnected"}, new String[]{getString(R.string.cond_wifi_on), getString(R.string.cond_wifi_off)});
                etSingle.setVisibility(View.VISIBLE);
                etSingle.setHint(getString(R.string.hint_trig_wifi_ssid));
                etSingle.setText(existingCond != null ? existingCond.optString("ssid", "") : "");
            } else if ("screen".equals(ck)) {
                statePillRow.setVisibility(View.VISIBLE);
                stateVal[0] = (existingCond != null && "off".equals(existingCond.optString("state", "on"))) ? "off" : "on";
                setupDualPills.accept(new String[]{"on", "off"}, new String[]{getString(R.string.trig_mode_screen_on), getString(R.string.trig_mode_screen_off)});
            } else if ("cooldown".equals(ck)) {
                etSingle.setVisibility(View.VISIBLE);
                etSingle.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
                etSingle.setHint(getString(R.string.hint_guard_cooldown));
                etSingle.setText(String.valueOf(existingCond != null ? existingCond.optLong("sec", 60L) : 60L));
            } else if ("once_per_day".equals(ck)) {
                tvNoInput.setVisibility(View.VISIBLE);
            }
        };
        for (int i = 0; i < chips.length; i++) {
            final int idx = i;
            chips[i].setOnClickListener(v -> { selIdx[0] = idx; bindCond.run(); });
        }
        bindCond.run();

        btnSaveHolder[0].setOnClickListener(v -> {
            try {
                String ck = condKeys[selIdx[0]];
                org.json.JSONObject out = new org.json.JSONObject();
                out.put("type", ck);
                if ("time".equals(ck)) {
                    out.put("start", etStart.getText() != null ? etStart.getText().toString().trim() : "09:00");
                    out.put("end", etEnd.getText() != null ? etEnd.getText().toString().trim() : "18:00");
                } else if ("days".equals(ck)) {
                    StringBuilder dsb = new StringBuilder();
                    for (int i = 0; i < 7; i++) {
                        if (daySel[i]) { if (dsb.length() > 0) dsb.append(','); dsb.append(i + 1); }
                    }
                    out.put("days", dsb.toString());
                } else if ("battery".equals(ck)) {
                    out.put("op", stateVal[0]);
                    int lv = 30; try { lv = Math.max(1, Math.min(100, Integer.parseInt(etSingle.getText().toString().trim()))); } catch (Exception ignored) {}
                    out.put("level", lv);
                } else if ("charging".equals(ck)) {
                    out.put("state", stateVal[0]);
                } else if ("wifi".equals(ck)) {
                    out.put("state", stateVal[0]);
                    out.put("ssid", etSingle.getText() != null ? etSingle.getText().toString().trim() : "");
                } else if ("screen".equals(ck)) {
                    out.put("state", stateVal[0]);
                } else if ("cooldown".equals(ck)) {
                    long sec = 60L; try { sec = Math.max(1L, Long.parseLong(etSingle.getText().toString().trim())); } catch (Exception ignored) {}
                    out.put("sec", sec);
                }
                onDone.accept(out);
                dlg.dismiss();
            } catch (Throwable e) {
                Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_SHORT).show();
            }
        });
        dlg.show();
    }

    private void showEditTriggerDialog(NotificationTriggerStore.Trigger existing) {
        final List<AutomationStore.Routine> routines = AutomationStore.list(this);
        if (routines.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_no_routines_for_trigger), Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean isCreate = (existing == null);
        final java.util.List<org.json.JSONObject> whenItems = new java.util.ArrayList<>();
        final java.util.List<org.json.JSONObject> condItems = new java.util.ArrayList<>();
        final String[] condMode = new String[]{"and"};
        if (!isCreate) {
            org.json.JSONArray wArr = existing.getEffectiveTriggers();
            for (int i = 0; i < wArr.length(); i++) {
                org.json.JSONObject o = wArr.optJSONObject(i);
                if (o != null) {
                    try { whenItems.add(new org.json.JSONObject(o.toString())); } catch (Exception ignored) {}
                }
            }
            org.json.JSONArray cArr = existing.getEffectiveConditions();
            for (int i = 0; i < cArr.length(); i++) {
                org.json.JSONObject o = cArr.optJSONObject(i);
                if (o != null) {
                    try { condItems.add(new org.json.JSONObject(o.toString())); } catch (Exception ignored) {}
                }
            }
            condMode[0] = "or".equalsIgnoreCase(existing.conditionMode) ? "or" : "and";
        } else {
            try {
                org.json.JSONObject def = new org.json.JSONObject();
                def.put("type", NotificationTriggerStore.TYPE_NOTIFICATION);
                def.put("config", new org.json.JSONObject());
                whenItems.add(def);
            } catch (Exception ignored) {}
        }

        LinearLayout[] bodyHolder = new LinearLayout[1];
        Button[] btnSaveHolder = new Button[1];
        Button[] btnCancelHolder = new Button[1];
        final android.app.Dialog dlg = createFullScreenEditorDialog(
                getString(isCreate ? R.string.dlg_add_trigger_title : R.string.dlg_edit_trigger_title),
                bodyHolder, btnSaveHolder, btnCancelHolder);
        LinearLayout body = bodyHolder[0];

        // --- Card 1: Basic Info ---
        LinearLayout cardBasic = makeCard(body, getString(R.string.card_editor_basic));
        EditText etName = makeOutlinedInput(cardBasic, getString(R.string.hint_routine_name), false);
        etName.setSingleLine(true);
        if (!isCreate && existing.name != null) etName.setText(existing.name);

        // --- Card 2: WHEN (Multiple Triggers · OR) ---
        LinearLayout cardWhen = makeCard(body, getString(R.string.ha_card_when));
        TextView tvWhenDesc = makeBodyText(cardWhen, 12f, false);
        tvWhenDesc.setText(getString(R.string.ha_when_desc));
        tvWhenDesc.setTextColor(colTextSecondary);

        final LinearLayout whenListBox = new LinearLayout(this);
        whenListBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wlLp.topMargin = dp(8);
        cardWhen.addView(whenListBox, wlLp);

        final Runnable[] renderWhenHolder = new Runnable[1];
        renderWhenHolder[0] = () -> {
            whenListBox.removeAllViews();
            if (whenItems.isEmpty()) {
                TextView emp = makeBodyText(whenListBox, 12f, false);
                emp.setText(getString(R.string.ha_empty_when));
                emp.setTextColor(colTextSecondary);
                return;
            }
            for (int i = 0; i < whenItems.size(); i++) {
                final int idx = i;
                org.json.JSONObject item = whenItems.get(i);
                String tKey = NotificationTriggerStore.normalizeType(item.optString("type", NotificationTriggerStore.TYPE_NOTIFICATION));
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(9), dp(8), dp(9));
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(12));
                bg.setColor(colSurfaceAlt);
                bg.setStroke(dp(1), colOutline);
                row.setBackground(bg);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rLp.topMargin = dp(6);
                row.setLayoutParams(rLp);

                TextView badge = new TextView(this);
                badge.setText(getTriggerTypeLabel(tKey));
                badge.setTextSize(11f);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setTextColor(colPrimary);
                badge.setPadding(dp(8), dp(3), dp(8), dp(3));
                GradientDrawable bBg = new GradientDrawable();
                bBg.setCornerRadius(dp(999));
                bBg.setColor(colTonalBg);
                badge.setBackground(bBg);
                row.addView(badge);

                TextView tvSum = new TextView(this);
                tvSum.setText(summarizeWhenItem(item));
                tvSum.setTextSize(12.5f);
                tvSum.setTextColor(colTextPrimary);
                tvSum.setSingleLine(true);
                tvSum.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                sLp.leftMargin = dp(8);
                row.addView(tvSum, sLp);

                TextView btnDel = new TextView(this);
                btnDel.setText("✕");
                btnDel.setTextSize(13f);
                btnDel.setTextColor(colTextSecondary);
                btnDel.setGravity(Gravity.CENTER);
                btnDel.setPadding(dp(8), dp(4), dp(8), dp(4));
                btnDel.setOnClickListener(v -> {
                    whenItems.remove(idx);
                    renderWhenHolder[0].run();
                });
                row.addView(btnDel);

                row.setOnClickListener(v -> showEditWhenItemDialog(item, updated -> {
                    whenItems.set(idx, updated);
                    renderWhenHolder[0].run();
                }));
                whenListBox.addView(row);
            }
        };
        renderWhenHolder[0].run();

        Button btnAddWhen = makeCompactPillButton(getString(R.string.ha_btn_add_when), Style.TONAL);
        LinearLayout.LayoutParams awLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        awLp.topMargin = dp(8);
        btnAddWhen.setLayoutParams(awLp);
        btnAddWhen.setOnClickListener(v -> showEditWhenItemDialog(null, created -> {
            whenItems.add(created);
            renderWhenHolder[0].run();
        }));
        cardWhen.addView(btnAddWhen);

        // --- Card 3: AND IF (Multiple State Conditions · AND / OR) ---
        LinearLayout cardConds = makeCard(body, getString(R.string.ha_card_and_if));
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = dp(4);
        modeRow.setLayoutParams(mrLp);
        final TextView pillAnd = new TextView(this);
        final TextView pillOr = new TextView(this);
        pillAnd.setText(getString(R.string.ha_cond_and));
        pillOr.setText(getString(R.string.ha_cond_or));
        for (TextView tv : new TextView[]{pillAnd, pillOr}) {
            tv.setTextSize(12f); tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER); tv.setPadding(dp(6), dp(8), dp(6), dp(8));
        }
        LinearLayout.LayoutParams paLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        paLp.rightMargin = dp(6);
        modeRow.addView(pillAnd, paLp);
        modeRow.addView(pillOr, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        cardConds.addView(modeRow);

        Runnable refreshCondMode = () -> {
            boolean isOr = "or".equals(condMode[0]);
            GradientDrawable bA = new GradientDrawable(); bA.setCornerRadius(dp(999));
            GradientDrawable bO = new GradientDrawable(); bO.setCornerRadius(dp(999));
            if (!isOr) {
                bA.setColor(colPrimary); pillAnd.setTextColor(colOnPrimary);
                bO.setColor(colSurfaceAlt); bO.setStroke(dp(1), colOutline); pillOr.setTextColor(colTextSecondary);
            } else {
                bO.setColor(colPrimary); pillOr.setTextColor(colOnPrimary);
                bA.setColor(colSurfaceAlt); bA.setStroke(dp(1), colOutline); pillAnd.setTextColor(colTextSecondary);
            }
            pillAnd.setBackground(bA);
            pillOr.setBackground(bO);
        };
        pillAnd.setOnClickListener(v -> { condMode[0] = "and"; refreshCondMode.run(); });
        pillOr.setOnClickListener(v -> { condMode[0] = "or"; refreshCondMode.run(); });
        refreshCondMode.run();

        final LinearLayout condListBox = new LinearLayout(this);
        condListBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clLp.topMargin = dp(8);
        cardConds.addView(condListBox, clLp);

        final Runnable[] renderCondHolder = new Runnable[1];
        renderCondHolder[0] = () -> {
            condListBox.removeAllViews();
            if (condItems.isEmpty()) {
                TextView emp = makeBodyText(condListBox, 12f, false);
                emp.setText(getString(R.string.ha_empty_cond));
                emp.setTextColor(colTextSecondary);
                return;
            }
            for (int i = 0; i < condItems.size(); i++) {
                final int idx = i;
                org.json.JSONObject cObj = condItems.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(9), dp(8), dp(9));
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(12));
                bg.setColor(colSurfaceAlt);
                bg.setStroke(dp(1), colOutline);
                row.setBackground(bg);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rLp.topMargin = dp(6);
                row.setLayoutParams(rLp);

                TextView badge = new TextView(this);
                badge.setText(getCondTypeLabel(cObj.optString("type", "")));
                badge.setTextSize(11f);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setTextColor(colPrimary);
                badge.setPadding(dp(8), dp(3), dp(8), dp(3));
                GradientDrawable bBg = new GradientDrawable();
                bBg.setCornerRadius(dp(999));
                bBg.setColor(colTonalBg);
                badge.setBackground(bBg);
                row.addView(badge);

                TextView tvSum = new TextView(this);
                tvSum.setText(summarizeCondItem(cObj));
                tvSum.setTextSize(12.5f);
                tvSum.setTextColor(colTextPrimary);
                tvSum.setSingleLine(true);
                tvSum.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                sLp.leftMargin = dp(8);
                row.addView(tvSum, sLp);

                TextView btnDel = new TextView(this);
                btnDel.setText("✕");
                btnDel.setTextSize(13f);
                btnDel.setTextColor(colTextSecondary);
                btnDel.setGravity(Gravity.CENTER);
                btnDel.setPadding(dp(8), dp(4), dp(8), dp(4));
                btnDel.setOnClickListener(v -> {
                    condItems.remove(idx);
                    renderCondHolder[0].run();
                });
                row.addView(btnDel);

                row.setOnClickListener(v -> showEditConditionItemDialog(cObj, updated -> {
                    condItems.set(idx, updated);
                    renderCondHolder[0].run();
                }));
                condListBox.addView(row);
            }
        };
        renderCondHolder[0].run();

        Button btnAddCond = makeCompactPillButton(getString(R.string.ha_btn_add_cond), Style.OUTLINED);
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        acLp.topMargin = dp(8);
        btnAddCond.setLayoutParams(acLp);
        btnAddCond.setOnClickListener(v -> showEditConditionItemDialog(null, created -> {
            condItems.add(created);
            renderCondHolder[0].run();
        }));
        cardConds.addView(btnAddCond);

        // --- Card 4: THEN DO (Target Routine) ---
        LinearLayout cardThen = makeCard(body, getString(R.string.ha_card_then_do));
        final int[] selRoutIdx = new int[]{0};
        final String[] routNames = new String[routines.size()];
        for (int i = 0; i < routines.size(); i++) {
            routNames[i] = routines.get(i).name;
            if (!isCreate && routines.get(i).id.equals(existing.automationId)) {
                selRoutIdx[0] = i;
            }
        }
        LinearLayout routRow = new LinearLayout(this);
        routRow.setOrientation(LinearLayout.HORIZONTAL);
        routRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rrLp.topMargin = dp(4);
        routRow.setLayoutParams(rrLp);

        final TextView tvRoutinePicker = makeSelectorBox(routRow, routNames[selRoutIdx[0]] + "  ▾");
        tvRoutinePicker.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        tvRoutinePicker.setOnClickListener(v -> showRoutinePickerDialog(routines, selRoutIdx[0], which -> {
            selRoutIdx[0] = which;
            tvRoutinePicker.setText(routNames[which] + "  ▾");
        }));

        Button btnGoTarget = makeCompactPillButton(getString(R.string.btn_go_target_short), Style.TONAL);
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        goLp.leftMargin = dp(8);
        btnGoTarget.setLayoutParams(goLp);
        btnGoTarget.setOnClickListener(v -> {
            AutomationStore.Routine target = routines.get(selRoutIdx[0]);
            showAutomationDetailDialog(target, 0);
        });
        routRow.addView(btnGoTarget);
        cardThen.addView(routRow);

        Switch swOneShot = makeEditorSwitchRow(cardThen, getString(R.string.cb_guard_one_shot), !isCreate && existing.oneShot);

        btnSaveHolder[0].setOnClickListener(v -> {
            try {
                String newName = etName.getText() != null ? etName.getText().toString().trim() : "";
                if (newName.isEmpty()) {
                    Toast.makeText(this, getString(R.string.toast_name_required), Toast.LENGTH_SHORT).show();
                    return;
                }
                if (whenItems.isEmpty()) {
                    Toast.makeText(this, getString(R.string.ha_toast_need_when), Toast.LENGTH_SHORT).show();
                    return;
                }
                AutomationStore.Routine selRoutine = routines.get(selRoutIdx[0]);
                org.json.JSONObject spec = new org.json.JSONObject();
                if (!isCreate) spec.put("id", existing.id);
                spec.put("name", newName);
                spec.put("automation_id", selRoutine.id);
                spec.put("enabled", isCreate || existing.enabled);
                spec.put("one_shot", swOneShot.isChecked());

                org.json.JSONArray trArr = new org.json.JSONArray();
                for (org.json.JSONObject it : whenItems) trArr.put(it);
                spec.put("triggers", trArr);
                spec.put("condition_mode", condMode[0]);

                org.json.JSONArray cArr = new org.json.JSONArray();
                for (org.json.JSONObject co : condItems) cArr.put(co);
                spec.put("conditions", cArr);

                NotificationTriggerStore.saveUnifiedTrigger(this, spec);
                lastNotificationTriggersSignature = null;
                refreshUi();
                dlg.dismiss();
                Toast.makeText(this, getString(R.string.toast_trigger_updated), Toast.LENGTH_SHORT).show();
            } catch (Throwable e) {
                Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_SHORT).show();
            }
        });

        dlg.show();
    }

    private void showEditScheduledTaskDialog(ScheduledTaskStore.Task existing) {
        final boolean isCreate = (existing == null);
        final List<AutomationStore.Routine> routines = AutomationStore.list(this);
        final boolean isRoutineMode = isCreate || "automation".equals(existing.mode);
        if (isRoutineMode && routines.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_no_routines_for_sched), Toast.LENGTH_SHORT).show();
            return;
        }

        LinearLayout[] bodyHolder = new LinearLayout[1];
        Button[] btnSaveHolder = new Button[1];
        Button[] btnCancelHolder = new Button[1];
        final android.app.Dialog dlg = createFullScreenEditorDialog(
                getString(isCreate ? R.string.dlg_add_sched_title : R.string.dlg_edit_sched_title),
                bodyHolder, btnSaveHolder, btnCancelHolder);
        LinearLayout body = bodyHolder[0];

        // --- Card 1: Basic Info ---
        LinearLayout cardBasic = makeCard(body, getString(R.string.card_editor_basic));
        EditText etName = makeOutlinedInput(cardBasic, getString(R.string.hint_routine_name), false);
        etName.setSingleLine(true);
        if (!isCreate && existing.name != null) etName.setText(existing.name);

        final int[] selRoutIdx = new int[]{0};
        if (isRoutineMode) {
            TextView tvRoutLbl = makeBodyText(cardBasic, 12.5f, true);
            tvRoutLbl.setText(getString(R.string.label_target_routine));
            LinearLayout.LayoutParams rlLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlLp.topMargin = dp(12);
            tvRoutLbl.setLayoutParams(rlLp);

            final String[] routNames = new String[routines.size()];
            for (int i = 0; i < routines.size(); i++) {
                routNames[i] = routines.get(i).name;
                if (!isCreate && routines.get(i).id.equals(existing.automationId)) {
                    selRoutIdx[0] = i;
                }
            }
            LinearLayout routRow = new LinearLayout(this);
            routRow.setOrientation(LinearLayout.HORIZONTAL);
            routRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rrLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rrLp.topMargin = dp(6);
            routRow.setLayoutParams(rrLp);

            final TextView tvRoutinePicker = makeSelectorBox(routRow, routNames[selRoutIdx[0]] + "  ▾");
            tvRoutinePicker.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            tvRoutinePicker.setOnClickListener(v -> showRoutinePickerDialog(routines, selRoutIdx[0], which -> {
                selRoutIdx[0] = which;
                tvRoutinePicker.setText(routNames[which] + "  ▾");
            }));

            Button btnGoTarget = makeCompactPillButton(getString(R.string.btn_go_target_short), Style.TONAL);
            LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            goLp.leftMargin = dp(8);
            btnGoTarget.setLayoutParams(goLp);
            btnGoTarget.setOnClickListener(v -> {
                AutomationStore.Routine target = routines.get(selRoutIdx[0]);
                showAutomationDetailDialog(target, 0);
            });
            routRow.addView(btnGoTarget);
            cardBasic.addView(routRow);
        }

        // --- Card 2: Schedule ---
        LinearLayout cardSched = makeCard(body, getString(R.string.card_editor_schedule));
        final String[] schedTypes = new String[]{"daily", "weekly", "interval_min", "once"};
        final String[] schedLabels = new String[]{
                getString(R.string.sched_type_daily),
                getString(R.string.sched_type_weekly),
                getString(R.string.sched_type_interval),
                getString(R.string.sched_type_once)
        };
        final int[] selSchedIdx = new int[]{0};
        if (!isCreate && existing.scheduleType != null) {
            for (int i = 0; i < schedTypes.length; i++) {
                if (schedTypes[i].equals(existing.scheduleType)) {
                    selSchedIdx[0] = i;
                    break;
                }
            }
        }

        LinearLayout schedTypeRow = new LinearLayout(this);
        schedTypeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(4);
        schedTypeRow.setLayoutParams(stLp);
        final TextView[] schedChips = new TextView[schedTypes.length];
        for (int i = 0; i < schedTypes.length; i++) {
            TextView chip = new TextView(this);
            chip.setText(schedLabels[i]);
            chip.setTextSize(12.5f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setPadding(dp(4), dp(9), dp(4), dp(9));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < schedTypes.length - 1) cLp.rightMargin = dp(6);
            chip.setLayoutParams(cLp);
            schedChips[i] = chip;
            schedTypeRow.addView(chip);
        }
        cardSched.addView(schedTypeRow);

        // Weekly day chips container
        final LinearLayout weeklyBox = new LinearLayout(this);
        weeklyBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wbLp.topMargin = dp(12);
        weeklyBox.setLayoutParams(wbLp);
        TextView tvDaysLbl = makeBodyText(weeklyBox, 12f, true);
        tvDaysLbl.setText(getString(R.string.label_sched_days));

        final boolean[] daySelected = new boolean[7];
        if (!isCreate && existing.daysOfWeek != null && !existing.daysOfWeek.isEmpty()) {
            for (Integer d : existing.daysOfWeek) {
                if (d != null && d >= 1 && d <= 7) daySelected[d - 1] = true;
            }
        } else {
            for (int i = 0; i < 5; i++) daySelected[i] = true; // Mon-Fri default
        }
        String[] dayLabels = new String[]{getString(R.string.day_mon), getString(R.string.day_tue), getString(R.string.day_wed), getString(R.string.day_thu), getString(R.string.day_fri), getString(R.string.day_sat), getString(R.string.day_sun)};
        LinearLayout dayRow = new LinearLayout(this);
        dayRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        drLp.topMargin = dp(6);
        dayRow.setLayoutParams(drLp);
        final TextView[] dayChips = new TextView[7];
        Runnable refreshDayChips = () -> {
            for (int i = 0; i < 7; i++) {
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(10));
                if (daySelected[i]) {
                    bg.setColor(colPrimary);
                    dayChips[i].setTextColor(colOnPrimary);
                } else {
                    bg.setColor(colSurfaceAlt);
                    bg.setStroke(dp(1), colOutline);
                    dayChips[i].setTextColor(colTextSecondary);
                }
                dayChips[i].setBackground(bg);
            }
        };
        for (int i = 0; i < 7; i++) {
            final int di = i;
            TextView dc = new TextView(this);
            dc.setText(dayLabels[i]);
            dc.setTextSize(12.5f);
            dc.setTypeface(Typeface.DEFAULT_BOLD);
            dc.setGravity(Gravity.CENTER);
            dc.setPadding(0, dp(8), 0, dp(8));
            LinearLayout.LayoutParams dcLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < 6) dcLp.rightMargin = dp(4);
            dc.setLayoutParams(dcLp);
            dc.setOnClickListener(v -> {
                daySelected[di] = !daySelected[di];
                refreshDayChips.run();
            });
            dayChips[i] = dc;
            dayRow.addView(dc);
        }
        refreshDayChips.run();
        weeklyBox.addView(dayRow);
        cardSched.addView(weeklyBox);

        // Time box (Hour / Minute aligned 50:50)
        final LinearLayout timeBox = new LinearLayout(this);
        timeBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tbLp.topMargin = dp(12);
        timeBox.setLayoutParams(tbLp);
        TextView tvTimeLbl = makeBodyText(timeBox, 12f, true);
        tvTimeLbl.setText(getString(R.string.label_sched_time));

        java.util.Calendar nowCal = java.util.Calendar.getInstance();
        int initHour = !isCreate ? existing.hour : nowCal.get(java.util.Calendar.HOUR_OF_DAY);
        int initMin = !isCreate ? existing.minute : nowCal.get(java.util.Calendar.MINUTE);
        if (!isCreate && "once".equals(existing.scheduleType) && existing.runAtMs > 0L) {
            java.util.Calendar onceCal = java.util.Calendar.getInstance();
            onceCal.setTimeInMillis(existing.runAtMs);
            initHour = onceCal.get(java.util.Calendar.HOUR_OF_DAY);
            initMin = onceCal.get(java.util.Calendar.MINUTE);
        }
        final int[] pickedHour = new int[]{initHour};
        final int[] pickedMin = new int[]{initMin};

        LinearLayout clockCard = new LinearLayout(this);
        clockCard.setOrientation(LinearLayout.HORIZONTAL);
        clockCard.setGravity(Gravity.CENTER_VERTICAL);
        clockCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable clkBg = new GradientDrawable();
        clkBg.setCornerRadius(dp(14));
        clkBg.setColor(colSurfaceAlt);
        clkBg.setStroke(dp(1), colOutline);
        clockCard.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), clkBg, clkBg));
        LinearLayout.LayoutParams clkLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clkLp.topMargin = dp(6);
        clockCard.setLayoutParams(clkLp);

        LinearLayout clkLeft = new LinearLayout(this);
        clkLeft.setOrientation(LinearLayout.HORIZONTAL);
        clkLeft.setGravity(Gravity.BOTTOM);
        clockCard.addView(clkLeft, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvAmPm = new TextView(this);
        tvAmPm.setTextSize(13f);
        tvAmPm.setTypeface(Typeface.DEFAULT_BOLD);
        tvAmPm.setTextColor(colPrimary);
        LinearLayout.LayoutParams apLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        apLp.rightMargin = dp(8);
        apLp.bottomMargin = dp(3);
        clkLeft.addView(tvAmPm, apLp);

        TextView tvClockDigits = new TextView(this);
        tvClockDigits.setTextSize(28f);
        tvClockDigits.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvClockDigits.setTextColor(colTextPrimary);
        clkLeft.addView(tvClockDigits);

        TextView tvClockHint = new TextView(this);
        tvClockHint.setText(getString(R.string.sched_change_time));
        tvClockHint.setTextSize(12f);
        tvClockHint.setTypeface(Typeface.DEFAULT_BOLD);
        tvClockHint.setTextColor(colPrimary);
        tvClockHint.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable chBg = new GradientDrawable();
        chBg.setCornerRadius(dp(999));
        chBg.setColor(colTonalBg);
        tvClockHint.setBackground(chBg);
        clockCard.addView(tvClockHint);

        Runnable syncClockUi = () -> {
            int h = pickedHour[0];
            int m = pickedMin[0];
            boolean pm = h >= 12;
            int h12 = h % 12;
            if (h12 == 0) h12 = 12;
            tvAmPm.setText(pm ? getString(R.string.sched_pm) : getString(R.string.sched_am));
            tvClockDigits.setText(String.format(Locale.US, "%d:%02d", h12, m));
        };
        syncClockUi.run();

        clockCard.setOnClickListener(v -> {
            android.app.TimePickerDialog tp = new android.app.TimePickerDialog(
                    this,
                    isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                            : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert,
                    (view, hourOfDay, minuteOfHour) -> {
                        pickedHour[0] = hourOfDay;
                        pickedMin[0] = minuteOfHour;
                        syncClockUi.run();
                    },
                    pickedHour[0],
                    pickedMin[0],
                    false);
            tp.show();
        });

        timeBox.addView(clockCard);
        final TextView tvOnceHint = new TextView(this);
        tvOnceHint.setText(getString(R.string.sched_once_hint));
        tvOnceHint.setTextSize(11.5f);
        tvOnceHint.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams ohLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ohLp.topMargin = dp(6);
        timeBox.addView(tvOnceHint, ohLp);
        cardSched.addView(timeBox);

        // Interval box
        final LinearLayout intervalBox = new LinearLayout(this);
        intervalBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ibLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ibLp.topMargin = dp(8);
        intervalBox.setLayoutParams(ibLp);
        EditText etInterval = makeOutlinedInput(intervalBox, getString(R.string.hint_sched_interval), false);
        etInterval.setSingleLine(true);
        etInterval.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        etInterval.setText(String.valueOf(!isCreate && existing.intervalMinutes > 0 ? existing.intervalMinutes : 30));
        cardSched.addView(intervalBox);

        Runnable bindSchedUi = () -> {
            for (int i = 0; i < schedChips.length; i++) {
                boolean act = (i == selSchedIdx[0]);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(999));
                if (act) {
                    bg.setColor(colPrimary);
                    schedChips[i].setTextColor(colOnPrimary);
                } else {
                    bg.setColor(colSurfaceAlt);
                    bg.setStroke(dp(1), colOutline);
                    schedChips[i].setTextColor(colTextSecondary);
                }
                schedChips[i].setBackground(bg);
            }
            String st = schedTypes[selSchedIdx[0]];
            weeklyBox.setVisibility("weekly".equals(st) ? View.VISIBLE : View.GONE);
            timeBox.setVisibility("interval_min".equals(st) ? View.GONE : View.VISIBLE);
            tvOnceHint.setVisibility("once".equals(st) ? View.VISIBLE : View.GONE);
            intervalBox.setVisibility("interval_min".equals(st) ? View.VISIBLE : View.GONE);
        };
        for (int i = 0; i < schedChips.length; i++) {
            final int idx = i;
            schedChips[i].setOnClickListener(v -> {
                selSchedIdx[0] = idx;
                bindSchedUi.run();
            });
        }
        bindSchedUi.run();

        btnSaveHolder[0].setOnClickListener(v -> {
            try {
                String newName = etName.getText() != null ? etName.getText().toString().trim() : "";
                if (newName.isEmpty()) {
                    Toast.makeText(this, getString(R.string.toast_name_required), Toast.LENGTH_SHORT).show();
                    return;
                }
                String st = schedTypes[selSchedIdx[0]];
                int hour = 9;
                int minute = 0;
                int intervalMin = 30;
                java.util.List<Integer> days = new java.util.ArrayList<>();

                if ("interval_min".equals(st)) {
                    try {
                        intervalMin = Integer.parseInt(etInterval.getText() != null ? etInterval.getText().toString().trim() : "30");
                    } catch (Exception ignored) {
                        intervalMin = 0;
                    }
                    if (intervalMin < 1) {
                        Toast.makeText(this, getString(R.string.toast_sched_invalid_time), Toast.LENGTH_SHORT).show();
                        return;
                    }
                } else {
                    hour = pickedHour[0];
                    minute = pickedMin[0];
                    if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
                        Toast.makeText(this, getString(R.string.toast_sched_invalid_time), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if ("weekly".equals(st)) {
                        for (int i = 0; i < 7; i++) {
                            if (daySelected[i]) days.add(i + 1);
                        }
                        if (days.isEmpty()) {
                            Toast.makeText(this, getString(R.string.toast_sched_select_day), Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }
                }

                ScheduledTaskStore.Task task = isCreate ? new ScheduledTaskStore.Task() : existing;
                if (isCreate) {
                    task.id = ScheduledTaskStore.newTaskId();
                    task.enabled = true;
                    task.mode = "automation";
                }
                task.name = newName;
                if (isRoutineMode) {
                    task.mode = "automation";
                    task.automationId = routines.get(selRoutIdx[0]).id;
                }
                task.scheduleType = st;
                task.hour = hour;
                task.minute = minute;
                task.daysOfWeek = days;
                task.intervalMinutes = intervalMin;
                if ("once".equals(st)) {
                    java.util.Calendar cal = java.util.Calendar.getInstance();
                    cal.set(java.util.Calendar.HOUR_OF_DAY, hour);
                    cal.set(java.util.Calendar.MINUTE, minute);
                    cal.set(java.util.Calendar.SECOND, 0);
                    cal.set(java.util.Calendar.MILLISECOND, 0);
                    if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
                        cal.add(java.util.Calendar.DAY_OF_YEAR, 1);
                    }
                    task.runAtMs = cal.getTimeInMillis();
                    if (!task.enabled) {
                        task.enabled = true;
                    }
                } else {
                    task.runAtMs = 0L;
                }
                task.nextRunMs = ScheduledTaskStore.computeNextRunMs(task, System.currentTimeMillis());

                if (isCreate) {
                    ScheduledTaskStore.add(this, task);
                } else {
                    ScheduledTaskStore.update(this, task);
                }
                ScheduledTaskScheduler.schedule(this, task);
                lastScheduledTasksSignature = null;
                refreshUi();
                dlg.dismiss();
                Toast.makeText(this, getString(R.string.toast_sched_saved), Toast.LENGTH_SHORT).show();
            } catch (Throwable e) {
                Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_SHORT).show();
            }
        });

        dlg.show();
    }

    private void showRenameTaskDialog(ScheduledTaskStore.Task t) {
        showSessionRenameDialog(getString(R.string.dlg_rename_task_title), t.name, newName -> {
            if (newName.isEmpty()) {
                Toast.makeText(this, getString(R.string.toast_name_required), Toast.LENGTH_SHORT).show();
                return;
            }
            ScheduledTaskStore.rename(this, t.id, newName);
            lastScheduledTasksSignature = null;
            refreshUi();
        });
    }

    private void showRoutineDisplayModeDialog(AutomationStore.Routine r) {
        final String[] modes = new String[]{"default", "virtual", "desktop", "main", "headless", "headless_desktop"};
        final String[] labels = new String[]{
                getString(R.string.opt_routine_disp_default),
                getString(R.string.opt_routine_disp_virtual),
                getString(R.string.opt_routine_disp_desktop),
                getString(R.string.opt_routine_disp_main),
                getString(R.string.opt_routine_disp_headless),
                getString(R.string.opt_routine_disp_headless_desktop)
        };
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(r.displayMode)) {
                checked = i;
                break;
            }
        }
        AlertDialog dlg = new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(r.name + " · " + getString(R.string.dlg_routine_display_title))
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    AutomationStore.setDisplayMode(this, r.id, modes[which]);
                    lastAutomationsSignature = null;
                    refreshUi();
                    Toast.makeText(this, getString(R.string.toast_routine_display_set, labels[which]), Toast.LENGTH_SHORT).show();
                    d.dismiss();
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create();
        showCentered(dlg);
    }

    private void showCentered(AlertDialog dlg) {
        if (dlg == null) return;
        dlg.show();
        Window win = dlg.getWindow();
        if (win != null) {
            win.setGravity(Gravity.CENTER);
        }
    }

    private String buildRoutineLogText(AutomationStore.Routine r) {
        StringBuilder logSb = new StringBuilder();
        logSb.append(getString(R.string.dlg_log_status_fmt,
                (r.lastStatus == null || "대기 중".equals(r.lastStatus)) ? getString(R.string.state_idle) : r.lastStatus,
                formatDurationSec(r.lastDurationMs)));
        if (r.runHistory != null && !r.runHistory.isEmpty()) {
            SimpleDateFormat sdfRun = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
            for (int idx = 0; idx < r.runHistory.size(); idx++) {
                AutomationStore.RunRecord rec = r.runHistory.get(idx);
                if (rec == null) continue;
                String tsStr = rec.runMs > 0 ? sdfRun.format(new Date(rec.runMs)) : "-";
                logSb.append("\n[").append(idx + 1).append("] ")
                        .append(tsStr).append(" · ")
                        .append(rec.status != null && !rec.status.isEmpty() ? rec.status : "-")
                        .append(" (").append(formatDurationSec(rec.durationMs)).append(")\n");
                if (rec.logs == null || rec.logs.isEmpty()) {
                    logSb.append("  ").append(getString(R.string.dlg_none)).append('\n');
                } else {
                    for (String line : rec.logs) {
                        logSb.append("• ").append(line).append('\n');
                    }
                }
            }
        } else {
            logSb.append(getString(R.string.dlg_log_recent_header));
            if (r.lastLogs == null || r.lastLogs.isEmpty()) {
                logSb.append(getString(R.string.dlg_none));
            } else {
                for (String line : r.lastLogs) {
                    logSb.append("• ").append(line).append('\n');
                }
            }
        }
        return logSb.toString();
    }

    private void shareRoutineDebugLog(AutomationStore.Routine r, String logText) {
        final String safeName = AutomationBackupHelper.sanitizeFileName(r != null ? r.name : "", r != null ? r.id : "routine");
        final String routineName = r != null && r.name != null ? r.name : "routine";
        final String routineId = r != null && r.id != null ? r.id : "";
        final String body = logText != null ? logText : "";
        new Thread(() -> {
            try {
                SimpleDateFormat sdfFile = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
                SimpleDateFormat sdfNow = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
                String appVer = "";
                try {
                    android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
                    if (pi != null && pi.versionName != null) appVer = pi.versionName;
                } catch (Throwable ignored) {
                }
                StringBuilder outSb = new StringBuilder();
                outSb.append("# A11yMCP Routine Debug Log\n");
                outSb.append("Routine: ").append(routineName);
                if (!routineId.isEmpty()) outSb.append(" (").append(routineId).append(")");
                outSb.append("\nExported: ").append(sdfNow.format(new Date()));
                if (!appVer.isEmpty()) outSb.append(" · App ").append(appVer);
                outSb.append("\n\n").append(body).append("\n");

                String fileName = "log_" + safeName + "_" + sdfFile.format(new Date()) + ".txt";
                java.io.File outFile = ApkFileProvider.createExportFile(this, fileName);
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile)) {
                    fos.write(outSb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                Uri uri = ApkFileProvider.getExportUri(this, outFile.getName());
                runOnUiThread(() -> {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("text/plain");
                    share.putExtra(Intent.EXTRA_SUBJECT, routineName + " Debug Log");
                    share.putExtra(Intent.EXTRA_STREAM, uri);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(share, getString(R.string.chooser_share_routine_log)));
                });
            } catch (Throwable e) {
                runOnUiThread(() -> Toast.makeText(this,
                        String.valueOf(e.getMessage()),
                        Toast.LENGTH_SHORT).show());
            }
        }, "routine-log-share").start();
    }

    private void showAutomationDetailDialog(AutomationStore.Routine r, int initialTab) {
        final boolean isScriptMode = (initialTab == 1);
        android.app.Dialog dlg = new android.app.Dialog(this,
                isDark ? android.R.style.Theme_DeviceDefault_NoActionBar
                        : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colBg);
        root.setFitsSystemWindows(true);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));

        // Top header bar: title + mode badge on left, 36dp circular close button on right
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams topBarLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boolean hasDesc = r.description != null && !r.description.trim().isEmpty();
        topBarLp.bottomMargin = hasDesc ? dp(6) : dp(12);

        LinearLayout titleWrap = new LinearLayout(this);
        titleWrap.setOrientation(LinearLayout.VERTICAL);
        TextView tvTitle = new TextView(this);
        tvTitle.setText(r.name);
        tvTitle.setTextSize(17.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvTitle.setTextColor(colTextPrimary);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleWrap.addView(tvTitle);

        TextView tvModeBadge = new TextView(this);
        tvModeBadge.setText(isScriptMode ? getString(R.string.btn_script) : getString(R.string.btn_logs));
        tvModeBadge.setTextSize(11.5f);
        tvModeBadge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvModeBadge.setTextColor(colPrimary);
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mbLp.topMargin = dp(2);
        titleWrap.addView(tvModeBadge, mbLp);

        LinearLayout.LayoutParams twLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        twLp.rightMargin = dp(12);
        topBar.addView(titleWrap, twLp);

        TextView btnTopClose = new TextView(this);
        btnTopClose.setText("✕");
        btnTopClose.setTextSize(16f);
        btnTopClose.setTextColor(colTextPrimary);
        btnTopClose.setGravity(Gravity.CENTER);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setShape(GradientDrawable.OVAL);
        closeBg.setColor(colSurface);
        closeBg.setStroke(dp(1), colOutline);
        btnTopClose.setBackground(new RippleDrawable(ColorStateList.valueOf(colRipple), closeBg, closeBg));
        btnTopClose.setOnClickListener(v -> dlg.dismiss());
        topBar.addView(btnTopClose, new LinearLayout.LayoutParams(dp(36), dp(36)));
        root.addView(topBar, topBarLp);

        if (hasDesc) {
            TextView tvDesc = new TextView(this);
            tvDesc.setText(r.description.trim());
            tvDesc.setTextSize(12.5f);
            tvDesc.setTextColor(colTextSecondary);
            tvDesc.setLineSpacing(dp(2), 1f);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dLp.bottomMargin = dp(10);
            root.addView(tvDesc, dLp);
        }

        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams botLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        botLp.topMargin = dp(10);

        if (isScriptMode) {
            // Script-only view
            LinearLayout scriptPane = new LinearLayout(this);
            scriptPane.setOrientation(LinearLayout.VERTICAL);
            SimpleDateFormat sdfFull = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
            String updatedStr = r.updatedMs > 0 ? sdfFull.format(new Date(r.updatedMs)) : "-";
            String metaStr = getString(R.string.dlg_script_meta_fmt, formatTimeoutLabel(r.timeoutSec), updatedStr);
            String rawCode = r.code != null ? r.code : "";
            LinearLayout scriptHeader = buildScriptMetaHeader(metaStr);
            scriptPane.addView(scriptHeader);
            View codeBox = buildCodeScrollBox(rawCode, scriptHeader, false);
            scriptPane.addView(codeBox, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            root.addView(scriptPane, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

            Button btnCopy = makeMaterialButton(bottomRow, getString(R.string.btn_copy), Style.OUTLINED);
            LinearLayout.LayoutParams bHalf = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            bHalf.rightMargin = dp(8);
            btnCopy.setLayoutParams(bHalf);
            btnCopy.setOnClickListener(v -> copyText(getString(R.string.copy_label_script_fmt, r.name), rawCode));

            Button btnClose = makeMaterialButton(bottomRow, getString(R.string.btn_close), Style.FILLED);
            btnClose.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            btnClose.setOnClickListener(v -> dlg.dismiss());
        } else {
            // Log-only view with Clear / Copy / Share actions
            final String[] curLogText = new String[]{buildRoutineLogText(r)};
            android.widget.FrameLayout logContainer = new android.widget.FrameLayout(this);
            logContainer.addView(buildCodeScrollBox(curLogText[0], null, true),
                    new android.widget.FrameLayout.LayoutParams(
                            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                            android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
            root.addView(logContainer, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

            Button btnClear = makeMaterialButton(bottomRow, getString(R.string.btn_clear_logs), Style.DANGER);
            LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            b1.rightMargin = dp(6);
            btnClear.setLayoutParams(b1);
            btnClear.setOnClickListener(v -> {
                boolean hasLogs = (r.runHistory != null && !r.runHistory.isEmpty())
                        || (r.lastLogs != null && !r.lastLogs.isEmpty())
                        || r.lastRunMs > 0L;
                if (!hasLogs) {
                    Toast.makeText(this, getString(R.string.toast_logs_empty), Toast.LENGTH_SHORT).show();
                    return;
                }
                showCentered(new AlertDialog.Builder(this,
                        isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setTitle(getString(R.string.dlg_clear_logs_title))
                        .setMessage(getString(R.string.dlg_clear_logs_msg))
                        .setPositiveButton(getString(R.string.btn_clear_logs), (cd, w) -> {
                            AutomationStore.clearLogs(this, r.id);
                            r.lastRunMs = 0L;
                            r.lastDurationMs = 0L;
                            r.lastStatus = getString(R.string.common_idle_waiting);
                            if (r.lastLogs != null) r.lastLogs.clear();
                            if (r.runHistory != null) r.runHistory.clear();
                            curLogText[0] = buildRoutineLogText(r);
                            logContainer.removeAllViews();
                            logContainer.addView(buildCodeScrollBox(curLogText[0], null, true),
                                    new android.widget.FrameLayout.LayoutParams(
                                            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                                            android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
                            lastAutomationsSignature = null;
                            lastFavoritesSignature = null;
                            refreshUi();
                            Toast.makeText(this, getString(R.string.toast_logs_cleared), Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton(getString(R.string.btn_cancel), null)
                        .create());
            });

            Button btnCopy = makeMaterialButton(bottomRow, getString(R.string.btn_copy), Style.OUTLINED);
            LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            b2.rightMargin = dp(6);
            btnCopy.setLayoutParams(b2);
            btnCopy.setOnClickListener(v -> copyText(getString(R.string.copy_label_log_fmt, r.name), curLogText[0]));

            Button btnShare = makeMaterialButton(bottomRow, getString(R.string.btn_share_short), Style.FILLED);
            btnShare.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            btnShare.setOnClickListener(v -> shareRoutineDebugLog(r, curLogText[0]));
        }

        root.addView(bottomRow, botLp);

        dlg.setContentView(root);
        dlg.show();
        Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    private void showScheduledTaskScriptDialog(ScheduledTaskStore.Task t) {
        String title = t.name != null ? t.name : getString(R.string.dlg_default_task_name);
        if ("automation".equals(t.mode)) {
            AutomationStore.Routine linked = AutomationStore.getById(this, t.automationId);
            if (linked == null) {
                showCentered(new AlertDialog.Builder(this,
                        isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setTitle(getString(R.string.dlg_title_script_fmt, title))
                        .setMessage(getString(R.string.dlg_linked_routine_deleted_fmt, t.automationId != null && !t.automationId.isEmpty() ? t.automationId : "-"))
                        .setPositiveButton(getString(R.string.btn_close), null)
                        .create());
                return;
            }
            SimpleDateFormat sdfFull = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
            String updatedStr = linked.updatedMs > 0 ? sdfFull.format(new Date(linked.updatedMs)) : "-";
            String meta = getString(R.string.dlg_linked_routine_meta_fmt, linked.name, formatTimeoutLabel(linked.timeoutSec), updatedStr);
            showScriptPreviewDialog(title + " · " + linked.name, meta, linked.code != null ? linked.code : "");
            return;
        }
        String meta = getString(R.string.dlg_inline_script_meta);
        showScriptPreviewDialog(getString(R.string.dlg_title_script_fmt, title), meta, t.scriptCode != null ? t.scriptCode : "");
    }

    private void showScriptPreviewDialog(String title, String metaText, String rawCode) {
        android.app.Dialog dlg = new android.app.Dialog(this,
                isDark ? android.R.style.Theme_DeviceDefault_NoActionBar
                        : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colBg);
        root.setFitsSystemWindows(true);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(17f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvTitle.setTextColor(colTextPrimary);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tLp.bottomMargin = dp(8);
        root.addView(tvTitle, tLp);

        LinearLayout header = buildScriptMetaHeader(metaText);
        root.addView(header);
        View codeBox = buildCodeScrollBox(rawCode != null ? rawCode : "", header, false);
        root.addView(codeBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams botLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        botLp.topMargin = dp(10);
        Button btnCopy = makeMaterialButton(bottomRow, getString(R.string.btn_copy), Style.OUTLINED);
        LinearLayout.LayoutParams bHalf = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bHalf.rightMargin = dp(8);
        btnCopy.setLayoutParams(bHalf);
        btnCopy.setOnClickListener(v -> copyText(title, rawCode != null ? rawCode : ""));
        Button btnClose = makeMaterialButton(bottomRow, getString(R.string.btn_close), Style.FILLED);
        btnClose.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btnClose.setOnClickListener(v -> dlg.dismiss());
        root.addView(bottomRow, botLp);

        dlg.setContentView(root);
        dlg.show();
        Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        }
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

    private void confirmStopRunningRoutine(String routineName) {
        ScriptRunner.stopCurrent("stopped_by_user");
        Toast.makeText(this, getString(R.string.toast_stop_routine_req), Toast.LENGTH_SHORT).show();
        lastAutomationsSignature = null;
        handler.postDelayed(this::refreshUi, 250L);
    }

    private String formatTimeoutLabel(int timeoutSec) {
        return timeoutSec <= 0
                ? getString(R.string.timeout_unlimited)
                : getString(R.string.timeout_sec_fmt, timeoutSec);
    }

    private View buildCodeScrollBox(String rawCode, LinearLayout headerWithLineNumberToggle, boolean wrapLines) {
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

        TextView tv = new TextView(this);
        tv.setText(safeCode.isEmpty() ? getString(R.string.dlg_no_code) : safeCode);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(colTextPrimary);
        tv.setTextIsSelectable(true);
        tv.setHorizontallyScrolling(!wrapLines);
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));

        if (wrapLines) {
            vScroll.addView(tv, new ScrollView.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        } else {
            HorizontalScrollView hScroll = new HorizontalScrollView(this);
            hScroll.setFillViewport(true);
            hScroll.addView(tv, new HorizontalScrollView.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            vScroll.addView(hScroll, new ScrollView.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        box.addView(vScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        if (headerWithLineNumberToggle != null && !safeCode.isEmpty()) {
            android.widget.CheckBox cbLine = new android.widget.CheckBox(this);
            cbLine.setText(getString(R.string.cb_line_numbers));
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
            Toast.makeText(this, getString(R.string.toast_shortcut_android8), Toast.LENGTH_SHORT).show();
            return;
        }
        android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            Toast.makeText(this, getString(R.string.toast_shortcut_unsupported), Toast.LENGTH_SHORT).show();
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
        Toast.makeText(this, getString(R.string.toast_shortcut_requested, r.name), Toast.LENGTH_SHORT).show();
    }

    private void copyText(String label, String value) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, value));
            Toast.makeText(this, getString(R.string.toast_copied, label), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean isIgnoringBatteryOptimizationsSafe() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void requestBatteryOptimizationExemption() {
        if (isIgnoringBatteryOptimizationsSafe()) {
            Toast.makeText(this, R.string.toast_battery_opt_already_ignored, Toast.LENGTH_SHORT).show();
            return;
        }
        // 3-step fallback chain: 1) one-tap system dialog, 2) app battery detail, 3) full list
        try {
            Intent i1 = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i1);
            return;
        } catch (Throwable ignored) {
        }
        try {
            Intent i2 = new Intent("android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL",
                    Uri.parse("package:" + getPackageName()));
            startActivity(i2);
            return;
        } catch (Throwable ignored) {
        }
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (Throwable t) {
            Toast.makeText(this, R.string.toast_battery_opt_open_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private String buildOAuthConnectionPrompt(String baseUrl, String otp) {
        return getString(R.string.prompt_oauth_body,
                "https://raw.githubusercontent.com/djjproject/a11ymcp/refs/heads/master/docs/AI_GUIDE.md", baseUrl, otp);
    }

    private String buildMcpConnectionPrompt(String baseUrl, String otp) {
        return getString(R.string.prompt_mcp_body,
                "https://raw.githubusercontent.com/djjproject/a11ymcp/refs/heads/master/docs/AI_GUIDE.md", baseUrl, otp);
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
        boolean hasTitle = title != null && !title.isEmpty();
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (hasTitle) {
            boxLp.topMargin = dp(10);
        }
        parent.addView(box, boxLp);

        if (hasTitle) {
            TextView tvTitle = new TextView(this);
            tvTitle.setText(title);
            tvTitle.setTextSize(12.5f);
            tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvTitle.setTextColor(colTextSecondary);
            tvTitle.setPadding(dp(2), 0, dp(2), dp(5));
            box.addView(tvTitle);
        }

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
        final int filter = logFilterMode;
        final String filterTag = filter == 1 ? "server" : (filter == 2 ? "sched" : (filter == 3 ? "trigger" : "all"));
        new Thread(() -> {
            java.io.File cacheFile = ApkFileProvider.getExportedLogsFile(this);
            long bytes = McpHttpServer.exportLogsForFilterToFile(this, filter, cacheFile);
            if (bytes <= 0L) {
                runOnUiThread(() -> Toast.makeText(this, getString(R.string.toast_no_logs_export), Toast.LENGTH_SHORT).show());
                return;
            }
            String fileName = "a11ymcp_logs_" + filterTag + "_"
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
                        ? getString(R.string.toast_log_saved_fmt, fileName)
                        : getString(R.string.toast_log_ready);
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                try {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("text/plain");
                    share.putExtra(Intent.EXTRA_STREAM, ApkFileProvider.getLogExportUri(this));
                    share.putExtra(Intent.EXTRA_SUBJECT, fileName);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(share, getString(R.string.chooser_share_log)));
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

    private void showImportSourceDialog(boolean allowReplace) {
        final String[] opts = new String[]{
                getString(R.string.opt_import_file),
                getString(R.string.opt_import_clipboard)
        };
        showCentered(new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.dlg_import_source_title))
                .setItems(opts, (d, which) -> {
                    if (which == 0) {
                        pendingImportAllowReplace = allowReplace;
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("*/*");
                        startActivityForResult(intent, REQ_OPEN_IMPORT_FILE);
                    } else {
                        importFromClipboard(allowReplace);
                    }
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create());
    }

    private String formatLinkedTaskLabel(ScheduledTaskStore.Task t) {
        String state = getString(t.enabled ? R.string.tag_state_on : R.string.tag_state_off);
        return "⏰ [" + getString(R.string.tag_linked_task) + "] " + t.name + " (" + state + ")";
    }

    private String formatLinkedTriggerLabel(NotificationTriggerStore.Trigger tr) {
        String state = getString(tr.enabled ? R.string.tag_state_on : R.string.tag_state_off);
        return "⚡ [" + getString(R.string.tag_linked_trigger) + "] " + tr.name + " (" + state + ")";
    }

    private void showShareSingleRoutineDialog(AutomationStore.Routine r) {
        try {
            java.util.List<ScheduledTaskStore.Task> linkedTasks = AutomationBackupHelper.findLinkedTasks(this, r.id);
            java.util.List<NotificationTriggerStore.Trigger> linkedTriggers = AutomationBackupHelper.findLinkedTriggers(this, r.id);
            if (linkedTasks.isEmpty() && linkedTriggers.isEmpty()) {
                String json = AutomationBackupHelper.exportSingleRoutine(this, r.id);
                String fileName = AutomationBackupHelper.makeSingleRoutineFileName(r);
                showShareSingleDialog(r.name, fileName, json);
                return;
            }
            int totalExtra = linkedTasks.size() + linkedTriggers.size();
            String[] labels = new String[totalExtra];
            boolean[] checked = new boolean[totalExtra];
            int idx = 0;
            for (ScheduledTaskStore.Task t : linkedTasks) {
                labels[idx] = formatLinkedTaskLabel(t);
                checked[idx] = true;
                idx++;
            }
            for (NotificationTriggerStore.Trigger tr : linkedTriggers) {
                labels[idx] = formatLinkedTriggerLabel(tr);
                checked[idx] = true;
                idx++;
            }
            showCentered(new AlertDialog.Builder(this,
                    isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                            : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle(r.name + " · " + getString(R.string.dlg_share_linked_title))
                    .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                    .setPositiveButton(getString(R.string.btn_share_next), (d, w) -> {
                        try {
                            java.util.List<AutomationStore.Routine> selR = java.util.Collections.singletonList(r);
                            java.util.List<ScheduledTaskStore.Task> selT = new java.util.ArrayList<>();
                            java.util.List<NotificationTriggerStore.Trigger> selTr = new java.util.ArrayList<>();
                            int ci = 0;
                            for (ScheduledTaskStore.Task t : linkedTasks) {
                                if (checked[ci++]) selT.add(t);
                            }
                            for (NotificationTriggerStore.Trigger tr : linkedTriggers) {
                                if (checked[ci++]) selTr.add(tr);
                            }
                            int extra = selT.size() + selTr.size();
                            String json = AutomationBackupHelper.exportBundle(this, selR, selT, selTr);
                            String fileName = AutomationBackupHelper.makeBundleFileName("routine", r.name, r.id, extra);
                            String title = extra > 0 ? (r.name + " (+" + extra + ")") : r.name;
                            showShareSingleDialog(title, fileName, json);
                        } catch (Throwable e) {
                            Toast.makeText(this, getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())), Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton(getString(R.string.btn_cancel), null)
                    .create());
        } catch (Throwable e) {
            Toast.makeText(this, getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())), Toast.LENGTH_SHORT).show();
        }
    }

    private void showShareSingleTaskDialog(ScheduledTaskStore.Task t) {
        try {
            AutomationStore.Routine linkedRoutine = (t.automationId != null && !t.automationId.isEmpty())
                    ? AutomationStore.getById(this, t.automationId)
                    : null;
            if (linkedRoutine == null) {
                String json = AutomationBackupHelper.exportSingleTask(this, t.id);
                String fileName = AutomationBackupHelper.makeSingleTaskFileName(t);
                showShareSingleDialog(t.name, fileName, json);
                return;
            }
            java.util.List<ScheduledTaskStore.Task> otherTasks = new java.util.ArrayList<>();
            for (ScheduledTaskStore.Task ot : AutomationBackupHelper.findLinkedTasks(this, linkedRoutine.id)) {
                if (!t.id.equals(ot.id)) otherTasks.add(ot);
            }
            java.util.List<NotificationTriggerStore.Trigger> linkedTriggers =
                    AutomationBackupHelper.findLinkedTriggers(this, linkedRoutine.id);
            int totalExtra = 1 + otherTasks.size() + linkedTriggers.size();
            String[] labels = new String[totalExtra];
            boolean[] checked = new boolean[totalExtra];
            labels[0] = "🤖 [" + getString(R.string.tag_linked_routine) + "] " + linkedRoutine.name;
            checked[0] = true;
            int idx = 1;
            for (ScheduledTaskStore.Task ot : otherTasks) {
                labels[idx] = formatLinkedTaskLabel(ot);
                checked[idx] = false;
                idx++;
            }
            for (NotificationTriggerStore.Trigger tr : linkedTriggers) {
                labels[idx] = formatLinkedTriggerLabel(tr);
                checked[idx] = false;
                idx++;
            }
            showCentered(new AlertDialog.Builder(this,
                    isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                            : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle(t.name + " · " + getString(R.string.dlg_share_linked_title))
                    .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                    .setPositiveButton(getString(R.string.btn_share_next), (d, w) -> {
                        try {
                            java.util.List<AutomationStore.Routine> selR = new java.util.ArrayList<>();
                            if (checked[0]) selR.add(linkedRoutine);
                            java.util.List<ScheduledTaskStore.Task> selT = new java.util.ArrayList<>();
                            selT.add(t);
                            java.util.List<NotificationTriggerStore.Trigger> selTr = new java.util.ArrayList<>();
                            int ci = 1;
                            for (ScheduledTaskStore.Task ot : otherTasks) {
                                if (checked[ci++]) selT.add(ot);
                            }
                            for (NotificationTriggerStore.Trigger tr : linkedTriggers) {
                                if (checked[ci++]) selTr.add(tr);
                            }
                            int extra = selR.size() + (selT.size() - 1) + selTr.size();
                            String json = AutomationBackupHelper.exportBundle(this, selR, selT, selTr);
                            String fileName = AutomationBackupHelper.makeBundleFileName("task", t.name, t.id, extra);
                            String title = extra > 0 ? (t.name + " (+" + extra + ")") : t.name;
                            showShareSingleDialog(title, fileName, json);
                        } catch (Throwable e) {
                            Toast.makeText(this, getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())), Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton(getString(R.string.btn_cancel), null)
                    .create());
        } catch (Throwable e) {
            Toast.makeText(this, getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())), Toast.LENGTH_SHORT).show();
        }
    }

    private void showShareSingleTriggerDialog(NotificationTriggerStore.Trigger tr) {
        try {
            AutomationStore.Routine linkedRoutine = (tr.automationId != null && !tr.automationId.isEmpty())
                    ? AutomationStore.getById(this, tr.automationId)
                    : null;
            if (linkedRoutine == null) {
                String json = AutomationBackupHelper.exportSingleTrigger(this, tr.id);
                String fileName = AutomationBackupHelper.makeSingleTriggerFileName(tr);
                showShareSingleDialog(tr.name, fileName, json);
                return;
            }
            java.util.List<ScheduledTaskStore.Task> linkedTasks =
                    AutomationBackupHelper.findLinkedTasks(this, linkedRoutine.id);
            java.util.List<NotificationTriggerStore.Trigger> otherTriggers = new java.util.ArrayList<>();
            for (NotificationTriggerStore.Trigger otr : AutomationBackupHelper.findLinkedTriggers(this, linkedRoutine.id)) {
                if (!tr.id.equals(otr.id)) otherTriggers.add(otr);
            }
            int totalExtra = 1 + linkedTasks.size() + otherTriggers.size();
            String[] labels = new String[totalExtra];
            boolean[] checked = new boolean[totalExtra];
            labels[0] = "🤖 [" + getString(R.string.tag_linked_routine) + "] " + linkedRoutine.name;
            checked[0] = true;
            int idx = 1;
            for (ScheduledTaskStore.Task t : linkedTasks) {
                labels[idx] = formatLinkedTaskLabel(t);
                checked[idx] = false;
                idx++;
            }
            for (NotificationTriggerStore.Trigger otr : otherTriggers) {
                labels[idx] = formatLinkedTriggerLabel(otr);
                checked[idx] = false;
                idx++;
            }
            showCentered(new AlertDialog.Builder(this,
                    isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                            : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle(tr.name + " · " + getString(R.string.dlg_share_linked_title))
                    .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                    .setPositiveButton(getString(R.string.btn_share_next), (d, w) -> {
                        try {
                            java.util.List<AutomationStore.Routine> selR = new java.util.ArrayList<>();
                            if (checked[0]) selR.add(linkedRoutine);
                            java.util.List<ScheduledTaskStore.Task> selT = new java.util.ArrayList<>();
                            java.util.List<NotificationTriggerStore.Trigger> selTr = new java.util.ArrayList<>();
                            selTr.add(tr);
                            int ci = 1;
                            for (ScheduledTaskStore.Task t : linkedTasks) {
                                if (checked[ci++]) selT.add(t);
                            }
                            for (NotificationTriggerStore.Trigger otr : otherTriggers) {
                                if (checked[ci++]) selTr.add(otr);
                            }
                            int extra = selR.size() + selT.size() + (selTr.size() - 1);
                            String json = AutomationBackupHelper.exportBundle(this, selR, selT, selTr);
                            String fileName = AutomationBackupHelper.makeBundleFileName("trigger", tr.name, tr.id, extra);
                            String title = extra > 0 ? (tr.name + " (+" + extra + ")") : tr.name;
                            showShareSingleDialog(title, fileName, json);
                        } catch (Throwable e) {
                            Toast.makeText(this, getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())), Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton(getString(R.string.btn_cancel), null)
                    .create());
        } catch (Throwable e) {
            Toast.makeText(this, getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())), Toast.LENGTH_SHORT).show();
        }
    }

    void navigateToRoutineAndHighlight(String routineId) {
        if (routineId == null || routineId.isEmpty() || AutomationStore.getById(this, routineId) == null) {
            Toast.makeText(this, getString(R.string.toast_target_routine_not_found), Toast.LENGTH_SHORT).show();
            return;
        }
        if (etAutomationSearch != null && etAutomationSearch.getText() != null
                && etAutomationSearch.getText().length() > 0) {
            etAutomationSearch.setText("");
        }
        filterRunningRoutinesOnly = false;
        highlightedRoutineId = routineId;
        expandedRoutineDescs.add(routineId);
        lastAutomationsSignature = null;
        refreshAutomationsCard();
        if (currentPage != 9) {
            pendingBackReturnPage = currentPage;
        }
        if (pager != null) {
            pager.goToPage(9, true);
            updatePageSelection(9);
        }
        Runnable scrollAction = () -> {
            View targetView = routineRowViews.get(routineId);
            if (svAutomations != null && targetView != null) {
                int y = 0;
                View v = targetView;
                while (v != null && v != svAutomations) {
                    y += v.getTop();
                    android.view.ViewParent parent = v.getParent();
                    v = (parent instanceof View) ? (View) parent : null;
                }
                int chromeTop = (topHeaderHeight > 0 ? topHeaderHeight : dp(70))
                        + (topSubTabHeight > 0 ? topSubTabHeight : dp(56));
                svAutomations.smoothScrollTo(0, Math.max(0, y - chromeTop - dp(12)));
            }
        };
        handler.postDelayed(scrollAction, 120L);
        handler.postDelayed(() -> {
            if (routineId.equals(highlightedRoutineId)) {
                highlightedRoutineId = null;
                lastAutomationsSignature = null;
                refreshAutomationsCard();
            }
        }, 2200L);
    }

    private void showResetAllAutomationDialog() {
        int rCnt = AutomationStore.list(this).size();
        int tCnt = ScheduledTaskStore.list(this).size();
        int trCnt = NotificationTriggerStore.list(this).size();
        int vCnt = ScriptVarStore.count(this);
        showCentered(new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.dlg_reset_all_automation_title))
                .setMessage(getString(R.string.dlg_reset_all_automation_msg_fmt, rCnt, tCnt, trCnt, vCnt))
                .setPositiveButton(getString(R.string.btn_confirm_reset_all), (d, w) -> {
                    ScriptRunner.stopCurrent("automation_reset_all");
                    for (ScheduledTaskStore.Task oldTask : ScheduledTaskStore.list(this)) {
                        ScheduledTaskScheduler.cancel(this, oldTask.id);
                    }
                    AutomationStore.replaceAll(this, java.util.Collections.emptyList());
                    ScheduledTaskStore.replaceAll(this, java.util.Collections.emptyList());
                    NotificationTriggerStore.replaceAll(this, java.util.Collections.emptyList());
                    ScriptVarStore.clearAll(this);
                    ScheduledTaskScheduler.syncAll(this);
                    highlightedRoutineId = null;
                    lastAutomationsSignature = null;
                    lastScheduledTasksSignature = null;
                    lastNotificationTriggersSignature = null;
                    refreshUi();
                    Toast.makeText(this, getString(R.string.toast_reset_all_automation_done), Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create());
    }

    private void showShareSingleDialog(String title, String fileName, String jsonText) {
        final String[] opts = new String[]{
                getString(R.string.opt_share_a11ymcp_file),
                getString(R.string.opt_save_a11ymcp_file),
                getString(R.string.opt_copy_json_text)
        };
        showCentered(new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(title + " · " + getString(R.string.dlg_share_single_title))
                .setItems(opts, (d, which) -> {
                    if (which == 0) {
                        new Thread(() -> {
                            try {
                                java.io.File f = ApkFileProvider.createExportFile(this, fileName);
                                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(f)) {
                                    fos.write(jsonText.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                                }
                                Uri uri = ApkFileProvider.getExportUri(this, f.getName());
                                runOnUiThread(() -> {
                                    Intent share = new Intent(Intent.ACTION_SEND);
                                    share.setType("application/octet-stream");
                                    share.putExtra(Intent.EXTRA_STREAM, uri);
                                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                    startActivity(Intent.createChooser(share, getString(R.string.chooser_share_a11ymcp)));
                                });
                            } catch (Throwable e) {
                                runOnUiThread(() -> Toast.makeText(this,
                                        getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())),
                                        Toast.LENGTH_SHORT).show());
                            }
                        }, "share-a11ymcp").start();
                    } else if (which == 1) {
                        pendingSingleExportJson = jsonText;
                        pendingSingleExportFileName = fileName;
                        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("application/octet-stream");
                        intent.putExtra(Intent.EXTRA_TITLE, fileName);
                        startActivityForResult(intent, REQ_CREATE_SINGLE_EXPORT);
                    } else {
                        copyText(fileName, jsonText);
                    }
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create());
    }

    private void importFromClipboard(boolean allowReplace) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            CharSequence clipText = null;
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                clipText = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            }
            String raw = clipText != null ? clipText.toString().trim() : "";
            if (raw.isEmpty()) {
                Toast.makeText(this, getString(R.string.toast_clipboard_empty), Toast.LENGTH_SHORT).show();
                return;
            }
            AutomationBackupHelper.ParsedBundle bundle = AutomationBackupHelper.parseBytes(
                    raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            showImportConfirmDialog(bundle, allowReplace);
        } catch (Throwable e) {
            Toast.makeText(this, getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())), Toast.LENGTH_SHORT).show();
        }
    }


    private volatile boolean provisionInFlight = false;

    private void handleProvisionIntent(Intent intent) {
        if (intent == null) return;
        String b64 = intent.getStringExtra("provision_b64");
        String filePath = intent.getStringExtra("provision_file");
        if ((b64 == null || b64.trim().isEmpty()) && (filePath == null || filePath.trim().isEmpty())) {
            return;
        }
        provisionInFlight = true;
        intent.removeExtra("provision_b64");
        intent.removeExtra("provision_file");

        new Thread(() -> {
            org.json.JSONObject result = new org.json.JSONObject();
            try {
                // Security gate: require matching SHA-256 written to Settings.Global by ADB/WebUSB shell UID.
                // Third-party apps cannot write Settings.Global (SecurityException), preventing spoofed intents.
                String payloadForHash = (b64 != null && !b64.trim().isEmpty()) ? b64.trim() : filePath.trim();
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                byte[] digest = md.digest(payloadForHash.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                StringBuilder hexSb = new StringBuilder(64);
                for (byte db : digest) hexSb.append(String.format(Locale.US, "%02x", db & 0xff));
                String actualHash = hexSb.toString();

                String expectedHash = android.provider.Settings.Global.getString(
                        getContentResolver(), "a11ymcp_provision_sha256");
                if (expectedHash == null) expectedHash = "";
                expectedHash = expectedHash.trim().toLowerCase(Locale.US);

                SharedPreferences provPrefs = getSharedPreferences("a11y_mcp_provision", MODE_PRIVATE);
                java.util.Set<String> consumed = new java.util.HashSet<>(
                        provPrefs.getStringSet("consumed_hashes", new java.util.HashSet<>()));

                if (expectedHash.isEmpty() || !OtpAuthManager.constantTimeEquals(expectedHash, actualHash)) {
                    result.put("ok", false);
                    result.put("error", "unauthorized_provision_hash");
                    android.util.Log.i("A11yMCPProvision", "RESULT:" + result.toString());
                    runOnUiThread(() -> Toast.makeText(MainActivity.this,
                            getString(R.string.security_adb_hash_failed), Toast.LENGTH_LONG).show());
                    return;
                }
                if (consumed.contains(actualHash)) {
                    result.put("ok", false);
                    result.put("error", "provision_hash_already_used");
                    android.util.Log.i("A11yMCPProvision", "RESULT:" + result.toString());
                    return;
                }
                consumed.add(actualHash);
                provPrefs.edit()
                        .putStringSet("consumed_hashes", consumed)
                        .putBoolean("provisioned", true)
                        .putLong("last_provision_ms", System.currentTimeMillis())
                        .apply();
                result.put("auth_verified", "adb_settings_global_sha256");

                String jsonStr;
                if (b64 != null && !b64.trim().isEmpty()) {
                    byte[] raw = android.util.Base64.decode(b64.trim(), android.util.Base64.DEFAULT);
                    jsonStr = new String(raw, java.nio.charset.StandardCharsets.UTF_8);
                } else {
                    java.io.File pf = new java.io.File(filePath.trim());
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    try (java.io.FileInputStream fis = new java.io.FileInputStream(pf)) {
                        byte[] buf = new byte[4096];
                        int n;
                        while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
                    }
                    jsonStr = new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
                }
                org.json.JSONObject cfg = new org.json.JSONObject(jsonStr);
                Context appCtx = getApplicationContext();
                SharedPreferences prefs = uiPrefs != null ? uiPrefs : getSharedPreferences(UI_PREFS, MODE_PRIVATE);
                SharedPreferences.Editor ed = prefs.edit();
                boolean isLite = McpToolConfig.isLiteFlavor(appCtx);

                // 1) Display & Virtual Display settings
                if (!isLite && cfg.has("display_mode")) {
                    String dm = cfg.optString("display_mode", "virtual").trim().toLowerCase(Locale.US);
                    if ("virtual".equals(dm) || "desktop".equals(dm) || "main".equals(dm)) {
                        ShizukuBridge.setLaunchMode(appCtx, dm);
                        result.put("display_mode", dm);
                    }
                }
                if (!isLite && cfg.has("vd_isolate_focus")) {
                    ShizukuBridge.setVdIsolateFocus(appCtx, cfg.optBoolean("vd_isolate_focus", true));
                }
                if (!isLite && cfg.has("vd_screen_off_run")) {
                    ShizukuBridge.setVdScreenOffRun(appCtx, cfg.optBoolean("vd_screen_off_run", false));
                }
                if (!isLite && cfg.has("vd_window_mode")) {
                    ShizukuBridge.setVdWindowMode(appCtx, cfg.optString("vd_window_mode", ShizukuBridge.VD_WIN_ON).trim().toLowerCase(Locale.US));
                } else if (!isLite && cfg.has("vd_show_window")) {
                    ShizukuBridge.setVdShowWindow(appCtx, cfg.optBoolean("vd_show_window", true));
                }
                if (!isLite && cfg.has("vd_drift_recovery")) {
                    ShizukuBridge.setVdDriftRecoveryEnabled(appCtx, cfg.optBoolean("vd_drift_recovery", true));
                }
                if (cfg.has("screen_lease_enabled")) {
                    ScreenLeaseManager.setEnabled(appCtx, cfg.optBoolean("screen_lease_enabled", true));
                }
                if (cfg.has("edge_lighting_enabled")) {
                    EdgeLightingOverlay.setEnabled(appCtx, cfg.optBoolean("edge_lighting_enabled", true));
                }
                if (cfg.has("edge_lighting_black")) {
                    EdgeLightingOverlay.setBlackModeEnabled(appCtx, cfg.optBoolean("edge_lighting_black", false));
                }
                if (cfg.has("completion_sound")) {
                    CompletionCueHelper.setSoundStyle(appCtx, cfg.optString("completion_sound", CompletionCueHelper.STYLE_GLASS).trim().toLowerCase(Locale.US));
                }
                if (cfg.has("tool_mode")) {
                    String tm = cfg.optString("tool_mode", "default").trim().toLowerCase(Locale.US);
                    if ("gateway".equals(tm)) {
                        McpToolConfig.setGatewayModeEnabled(appCtx, true);
                    } else if ("fast".equals(tm) || "phone_use".equals(tm)) {
                        McpToolConfig.setGatewayModeEnabled(appCtx, false);
                        McpToolConfig.setPhoneUseFastModeEnabled(appCtx, true);
                    } else {
                        McpToolConfig.setGatewayModeEnabled(appCtx, false);
                        McpToolConfig.setPhoneUseFastModeEnabled(appCtx, false);
                    }
                    result.put("tool_mode", tm);
                }

                // 2) Safety & Auth settings
                if (cfg.has("risk_guard_enabled")) {
                    RiskGuard.setEnabled(appCtx, cfg.optBoolean("risk_guard_enabled", true));
                }
                if (cfg.has("sensitive_action_guard")) {
                    SensitiveActionGuard.setEnabled(appCtx, cfg.optBoolean("sensitive_action_guard", false));
                }
                if (cfg.has("secure_screen_enabled")) {
                    ed.putBoolean(PREF_SECURE_SCREEN, cfg.optBoolean("secure_screen_enabled", false));
                }
                if (cfg.has("apply_guards_to_routines")) {
                    RiskGuard.setApplyGuardsToRoutines(appCtx, cfg.optBoolean("apply_guards_to_routines", false));
                }
                if (!isLite && cfg.has("shizuku_auth_token")) {
                    String szTok = cfg.optString("shizuku_auth_token", "").trim();
                    if (!szTok.isEmpty()) {
                        ShizukuBridge.setShizukuAuthToken(appCtx, szTok);
                        result.put("shizuku_token_saved", true);
                    }
                }
                if (cfg.has("disconnect_alert")) {
                    McpBridgeService.setDisconnectAlertEnabled(appCtx, cfg.optBoolean("disconnect_alert", true));
                }
                if (cfg.has("remote_paused")) {
                    McpBridgeService.setPaused(appCtx, cfg.optBoolean("remote_paused", false));
                }
                OtpAuthManager authMgr = OtpAuthManager.getInstance(appCtx);
                if (cfg.has("auth_always_enabled")) {
                    authMgr.setAuthAlwaysEnabled(cfg.optBoolean("auth_always_enabled", false));
                }
                if (cfg.has("session_unlimited")) {
                    authMgr.setSessionUnlimited(cfg.optBoolean("session_unlimited", false));
                }

                // 3) MCP Port & Start Server
                int port = McpBridgeService.getServerPort(appCtx);
                if (cfg.has("port")) {
                    int p = cfg.optInt("port", port);
                    if (p >= 1024 && p <= 65535) {
                        port = p;
                        ed.putInt("mcp_port", port);
                    }
                }
                boolean startServer = cfg.optBoolean("start_server", true);
                if (startServer) {
                    Intent srvIntent = new Intent(appCtx, McpBridgeService.class);
                    srvIntent.setAction(McpBridgeService.ACTION_START);
                    srvIntent.putExtra(McpBridgeService.EXTRA_MCP_PORT, port);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        appCtx.startForegroundService(srvIntent);
                    } else {
                        appCtx.startService(srvIntent);
                    }
                }

                // 4) Tailscale Hostname / Auth Key / Funnel (unattended)
                String tsHost = cfg.optString("tsnet_hostname", "").trim();
                String tsKey = cfg.optString("tsnet_auth_key", "").trim();
                boolean tsFunnel = cfg.optBoolean("tsnet_funnel", true);
                boolean tsStart = cfg.optBoolean("tsnet_start", !tsKey.isEmpty());
                if (!tsHost.isEmpty()) {
                    ed.putString("hostname", tsHost);
                    ed.putString("ts_hostname", tsHost);
                    result.put("tsnet_hostname", tsHost);
                }
                if (!tsKey.isEmpty()) {
                    ed.putString("auth_key", tsKey);
                }
                if (cfg.has("tsnet_funnel")) {
                    ed.putBoolean("use_funnel", tsFunnel);
                }
                ed.apply();

                if (!isLite && tsStart && !tsHost.isEmpty()) {
                    if (!tsKey.isEmpty()) {
                        try {
                            TsnetBridge.ensureLoaded();
                            TsnetBridge.Status curSt = TsnetBridge.getStatus();
                            if (curSt == null || !"Running".equalsIgnoreCase(curSt.state)) {
                                TsnetBridge.resetNodeState(appCtx);
                            }
                        } catch (Throwable ignored) {}
                    }
                    Intent tsIntent = new Intent(appCtx, McpBridgeService.class);
                    tsIntent.setAction(McpBridgeService.ACTION_START_TSNET);
                    tsIntent.putExtra(McpBridgeService.EXTRA_HOSTNAME, tsHost);
                    tsIntent.putExtra(McpBridgeService.EXTRA_AUTH_KEY, tsKey);
                    tsIntent.putExtra(McpBridgeService.EXTRA_USE_FUNNEL, tsFunnel);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        appCtx.startForegroundService(tsIntent);
                    } else {
                        appCtx.startService(tsIntent);
                    }
                    result.put("tsnet_started", true);
                }

                // 5) Optional preset routines array
                int importedRoutines = 0;
                org.json.JSONArray rArr = cfg.optJSONArray("routines");
                if (rArr != null) {
                    for (int i = 0; i < rArr.length(); i++) {
                        org.json.JSONObject rObj = rArr.optJSONObject(i);
                        if (rObj == null) continue;
                        String rCode = rObj.optString("code", "");
                        if (rCode.trim().isEmpty()) continue;
                        org.json.JSONArray tags = rObj.optJSONArray("tags");
                        if (tags == null) tags = new org.json.JSONArray();
                        AutomationStore.saveRoutine(
                                appCtx,
                                rObj.optString("id", ""),
                                rObj.optString("name", "Preset Routine"),
                                rObj.optString("description", ""),
                                rCode,
                                rObj.optInt("timeout_sec", 0),
                                tags,
                                rObj.optString("display_mode", "default"));
                        importedRoutines++;
                    }
                }
                result.put("imported_routines", importedRoutines);

                // 6) Generate 8-digit pairing OTP & mint OAuth/Bearer token
                String clientName = cfg.optString("client_name", "WebUSB-OAuth2").trim();
                if (clientName.isEmpty()) clientName = "WebUSB-OAuth2";
                boolean genOtp = cfg.optBoolean("generate_otp", true);
                boolean mintTok = cfg.optBoolean("mint_token", true);
                String otp = "";
                if (genOtp || mintTok) {
                    otp = authMgr.generatePairingOtp();
                    result.put("otp", otp);
                }
                if (mintTok && !otp.isEmpty()) {
                    String minted = authMgr.exchangeOtpForToken(otp, clientName);
                    if (minted != null && !minted.isEmpty()) {
                        result.put("bearer_token", minted);
                        result.put("token_type", "Bearer");
                        result.put("unlimited", authMgr.isSessionUnlimited());
                    }
                    if (genOtp) {
                        result.put("otp", authMgr.generatePairingOtp());
                    }
                }

                // 7) Ensure libtsnet.so is loaded and wait briefly for Tailscale Funnel URL if started
                if (!isLite && tsStart && !tsHost.isEmpty()) {
                    try { TsnetBridge.ensureLoaded(); } catch (Throwable ignored) {}
                    for (int wi = 0; wi < 40; wi++) {
                        try { Thread.sleep(500); } catch (InterruptedException ignored) { break; }
                        TsnetBridge.Status st = TsnetBridge.getStatus();
                        String cand = resolveBaseUrl(st);
                        if (cand != null && cand.startsWith("https://")) {
                            result.put("tsnet_ready", true);
                            break;
                        }
                    }
                    TsnetBridge.Status finSt = TsnetBridge.getStatus();
                    result.put("tsnet_status_raw", finSt != null ? (finSt.state + (finSt.error != null && !finSt.error.isEmpty() ? ": " + finSt.error : "")) : "null");
                    if (finSt != null && finSt.authUrl != null && !finSt.authUrl.trim().isEmpty()) {
                        result.put("tsnet_auth_url", finSt.authUrl.trim());
                    }
                }

                // 7b) Report Shizuku status (and request permission popup as fallback if daemon is up)
                boolean szAvail = !isLite && ShizukuBridge.isAvailable();
                boolean szPerm = szAvail && ShizukuBridge.hasPermission();
                result.put("shizuku_available", szAvail);
                result.put("shizuku_permission", szPerm);
                if (szAvail && !szPerm) {
                    runOnUiThread(() -> {
                        try { ShizukuBridge.requestPermission(101); } catch (Throwable ignored) {}
                    });
                }

                // 8) Include base URL & OAuth 2.0 metadata endpoints
                String baseUrl = resolveBaseUrl(TsnetBridge.getStatus());
                if (baseUrl == null || baseUrl.trim().isEmpty()) {
                    baseUrl = "http://127.0.0.1:" + port;
                }
                result.put("ok", true);
                result.put("port", port);
                result.put("flavor", isLite ? "lite" : "full");
                result.put("base_url", baseUrl);
                result.put("mcp_url", baseUrl + "/mcp");
                result.put("oauth_metadata_url", baseUrl + "/.well-known/oauth-authorization-server");
                result.put("verify_url", baseUrl + "/verify");

                android.util.Log.i("A11yMCPProvision", "RESULT:" + result.toString());
                final String finalTsHost = tsHost;
                final String finalTsKey = tsKey;
                runOnUiThread(() -> {
                    if (etHostname != null && !finalTsHost.isEmpty()) etHostname.setText(finalTsHost);
                    if (etAuthKey != null && !finalTsKey.isEmpty()) etAuthKey.setText(finalTsKey);
                    Toast.makeText(MainActivity.this,
                            getString(R.string.preset_applied_fmt, result.optInt("imported_routines", 0)),
                            Toast.LENGTH_LONG).show();
                    refreshUi();
                });
            } catch (Throwable e) {
                try {
                    result.put("ok", false);
                    result.put("error", String.valueOf(e.getMessage()));
                } catch (Exception ignored) {}
                android.util.Log.i("A11yMCPProvision", "RESULT:" + result.toString());
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        getString(R.string.preset_error_fmt, e.getMessage()),
                        Toast.LENGTH_LONG).show());
            } finally {
                provisionInFlight = false;
            }
        }, "adb-provision").start();
    }

    private void handleIncomingViewIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action)) {
            Uri uri = intent.getData();
            if (uri == null) return;
            intent.setData(null);
            importIncomingUriAsync(uri);
            return;
        }
        if (Intent.ACTION_SEND.equals(action)) {
            Uri streamUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (streamUri == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
                streamUri = intent.getClipData().getItemAt(0).getUri();
            }
            CharSequence sharedCs = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            String sharedText = sharedCs != null ? sharedCs.toString() : null;
            intent.removeExtra(Intent.EXTRA_STREAM);
            intent.removeExtra(Intent.EXTRA_TEXT);
            intent.setAction(null);
            if (streamUri != null) {
                importIncomingUriAsync(streamUri);
            } else if (sharedText != null && !sharedText.trim().isEmpty()) {
                importIncomingTextAsync(sharedText);
            }
        }
    }

    private void importIncomingUriAsync(Uri uri) {
        new Thread(() -> {
            try {
                byte[] raw = readUriBytes(uri, AutomationBackupHelper.MAX_INPUT_BYTES);
                AutomationBackupHelper.ParsedBundle bundle = AutomationBackupHelper.parseBytes(raw);
                runOnUiThread(() -> {
                    navigateToBundleTab(bundle);
                    showImportConfirmDialog(bundle, false);
                });
            } catch (Throwable e) {
                runOnUiThread(() -> Toast.makeText(this,
                        getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())),
                        Toast.LENGTH_SHORT).show());
            }
        }, "open-a11ymcp-uri").start();
    }

    private void importIncomingTextAsync(String rawText) {
        new Thread(() -> {
            try {
                String trimmed = rawText.trim();
                AutomationBackupHelper.ParsedBundle bundle;
                try {
                    bundle = AutomationBackupHelper.parseBytes(trimmed.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } catch (Throwable firstErr) {
                    int sIdx = trimmed.indexOf('{');
                    int eIdx = trimmed.lastIndexOf('}');
                    if (sIdx >= 0 && eIdx > sIdx) {
                        String slice = trimmed.substring(sIdx, eIdx + 1);
                        bundle = AutomationBackupHelper.parseBytes(slice.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    } else {
                        throw firstErr;
                    }
                }
                final AutomationBackupHelper.ParsedBundle parsed = bundle;
                runOnUiThread(() -> {
                    navigateToBundleTab(parsed);
                    showImportConfirmDialog(parsed, false);
                });
            } catch (Throwable e) {
                runOnUiThread(() -> Toast.makeText(this,
                        getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())),
                        Toast.LENGTH_SHORT).show());
            }
        }, "open-a11ymcp-text").start();
    }

    private void navigateToBundleTab(AutomationBackupHelper.ParsedBundle bundle) {
        if (bundle == null || pager == null) return;
        if (bundle.routines.isEmpty() && !bundle.scheduledTasks.isEmpty() && bundle.notificationTriggers.isEmpty()) {
            pager.goToPage(10, true);
        } else if (bundle.routines.isEmpty() && bundle.scheduledTasks.isEmpty() && !bundle.notificationTriggers.isEmpty()) {
            pager.goToPage(11, true);
        } else if (!bundle.routines.isEmpty()) {
            pager.goToPage(9, true);
        }
    }

    private void showImportConfirmDialog(AutomationBackupHelper.ParsedBundle bundle, boolean allowReplace) {
        final boolean replace = allowReplace && bundle.isFullZip && "replace".equals(restoreModeTag);
        String modeLabel = getString(replace ? R.string.opt_restore_replace : R.string.opt_restore_merge);
        String exportedAt = (bundle.exportedAt != null && !bundle.exportedAt.isEmpty()) ? bundle.exportedAt : "-";
        int varsCnt = bundle.scriptVars != null ? bundle.scriptVars.length() : 0;
        String msg = getString(
                R.string.dlg_import_confirm_msg_fmt,
                exportedAt,
                bundle.routines.size(),
                bundle.scheduledTasks.size(),
                bundle.notificationTriggers.size(),
                varsCnt,
                modeLabel);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        TextView tvMsg = new TextView(this);
        tvMsg.setText(msg);
        tvMsg.setTextSize(13.5f);
        tvMsg.setTextColor(colTextPrimary);
        box.addView(tvMsg);

        java.util.Set<String> bundleRoutineIds = new java.util.HashSet<>();
        for (AutomationStore.Routine br : bundle.routines) {
            if (br != null && br.id != null) bundleRoutineIds.add(br.id);
        }
        java.util.Set<String> missingTargetIds = new java.util.HashSet<>();
        for (ScheduledTaskStore.Task bt : bundle.scheduledTasks) {
            if (bt != null && bt.automationId != null && !bt.automationId.isEmpty()
                    && !bundleRoutineIds.contains(bt.automationId)
                    && AutomationStore.getById(this, bt.automationId) == null) {
                missingTargetIds.add(bt.automationId);
            }
        }
        for (NotificationTriggerStore.Trigger btr : bundle.notificationTriggers) {
            if (btr != null && btr.automationId != null && !btr.automationId.isEmpty()
                    && !bundleRoutineIds.contains(btr.automationId)
                    && AutomationStore.getById(this, btr.automationId) == null) {
                missingTargetIds.add(btr.automationId);
            }
        }
        if (!missingTargetIds.isEmpty()) {
            TextView tvWarn = new TextView(this);
            tvWarn.setText(getString(R.string.warn_missing_target_routine_fmt, missingTargetIds.size()));
            tvWarn.setTextSize(12.5f);
            tvWarn.setTextColor(0xFFE65100);
            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            wLp.topMargin = dp(8);
            box.addView(tvWarn, wLp);
        }

        final android.widget.CheckBox cbDup = new android.widget.CheckBox(this);
        if (!replace) {
            cbDup.setText(getString(R.string.cb_duplicate_on_conflict));
            cbDup.setTextSize(12.5f);
            cbDup.setTextColor(colTextSecondary);
            cbDup.setButtonTintList(ColorStateList.valueOf(colPrimary));
            cbDup.setChecked(false);
            LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cbLp.topMargin = dp(8);
            box.addView(cbDup, cbLp);
        }

        showCentered(new AlertDialog.Builder(this,
                isDark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                        : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(getString(R.string.dlg_import_confirm_title))
                .setView(box)
                .setPositiveButton(getString(R.string.btn_apply_import), (d, w) -> {
                    boolean dupOnConflict = !replace && cbDup.isChecked();
                    AutomationBackupHelper.ImportResult res =
                            AutomationBackupHelper.importBundle(this, bundle, replace, dupOnConflict);
                    lastAutomationsSignature = null;
                    lastScheduledTasksSignature = null;
                    lastNotificationTriggersSignature = null;
                    refreshUi();
                    Toast.makeText(this,
                            getString(R.string.toast_import_done_fmt,
                                    res.routinesAdded, res.routinesUpdated,
                                    res.tasksAdded, res.tasksUpdated,
                                    res.triggersAdded, res.triggersUpdated,
                                    res.varsCount),
                            Toast.LENGTH_LONG).show();
                })
                .setNegativeButton(getString(R.string.btn_cancel), null)
                .create());
    }

    private byte[] readUriBytes(Uri uri, int maxBytes) throws Exception {
        try (java.io.InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) throw new java.io.IOException("Cannot open input stream");
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = is.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) {
                    throw new IllegalArgumentException("File exceeds 10MB limit");
                }
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (requestCode == REQ_CREATE_BACKUP_ZIP) {
            final boolean incVars = backupIncludeVars;
            new Thread(() -> {
                try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
                    if (os == null) throw new java.io.IOException("Cannot open output stream");
                    AutomationBackupHelper.writeFullBackupZip(this, os, incVars);
                    runOnUiThread(() -> Toast.makeText(this, getString(R.string.toast_backup_saved), Toast.LENGTH_SHORT).show());
                } catch (Throwable e) {
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())),
                            Toast.LENGTH_SHORT).show());
                }
            }, "save-backup-zip").start();
        } else if (requestCode == REQ_CREATE_SINGLE_EXPORT) {
            final String json = pendingSingleExportJson;
            pendingSingleExportJson = null;
            pendingSingleExportFileName = null;
            if (json == null) return;
            new Thread(() -> {
                try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
                    if (os == null) throw new java.io.IOException("Cannot open output stream");
                    os.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    os.flush();
                    runOnUiThread(() -> Toast.makeText(this, getString(R.string.toast_single_saved), Toast.LENGTH_SHORT).show());
                } catch (Throwable e) {
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())),
                            Toast.LENGTH_SHORT).show());
                }
            }, "save-single-a11ymcp").start();
        } else if (requestCode == REQ_CREATE_LLM_DATASET) {
            new Thread(() -> {
                try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
                    if (os == null) throw new java.io.IOException("Cannot open output stream");
                    AiTraceRecorder.DatasetExportStats res = AiTraceRecorder.writeTrainingDatasetJsonl(this, os);
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.local_llm_dataset_save_complete_fmt, res.exportedSessions, res.totalSamples),
                            Toast.LENGTH_LONG).show());
                } catch (Throwable e) {
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.local_llm_dataset_save_failed_fmt, e.getMessage()),
                            Toast.LENGTH_SHORT).show());
                }
            }, "save-llm-dataset").start();
        } else if (requestCode == REQ_PICK_LLM_GGUF) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                if (tvLocalLlmDownloadStatus != null) {
                    tvLocalLlmDownloadStatus.setVisibility(View.VISIBLE);
                    tvLocalLlmDownloadStatus.setText(R.string.gguf_importing);
                }
                if (pbLocalLlmDownload != null) {
                    pbLocalLlmDownload.setVisibility(View.VISIBLE);
                    pbLocalLlmDownload.setProgress(0);
                }
                LocalLlmManager.importModelFromUriAsync(this, data.getData(), new LocalLlmManager.DownloadListener() {
                    @Override
                    public void onProgress(String fn, long d, long tot, int pct) {
                        runOnUiThread(() -> {
                            if (pbLocalLlmDownload != null && pct >= 0) pbLocalLlmDownload.setProgress(pct);
                        });
                    }
                    @Override
                    public void onComplete(String fn, java.io.File file) {
                        runOnUiThread(() -> {
                            hideLocalLlmDownloadBar();
                            Toast.makeText(MainActivity.this, getString(R.string.local_llm_import_complete_fmt, fn), Toast.LENGTH_SHORT).show();
                            refreshLocalLlmUi();
                        });
                    }
                    @Override
                    public void onError(String fn, String err) {
                        runOnUiThread(() -> {
                            hideLocalLlmDownloadBar();
                            Toast.makeText(MainActivity.this, getString(R.string.local_llm_import_failed_fmt, err), Toast.LENGTH_LONG).show();
                        });
                    }
                });
            }
        } else if (requestCode == REQ_OPEN_IMPORT_FILE) {
            final boolean allowReplace = pendingImportAllowReplace;
            new Thread(() -> {
                try {
                    byte[] raw = readUriBytes(uri, AutomationBackupHelper.MAX_INPUT_BYTES);
                    AutomationBackupHelper.ParsedBundle bundle = AutomationBackupHelper.parseBytes(raw);
                    runOnUiThread(() -> showImportConfirmDialog(bundle, allowReplace));
                } catch (Throwable e) {
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.toast_backup_failed_fmt, String.valueOf(e.getMessage())),
                            Toast.LENGTH_SHORT).show());
                }
            }, "open-import-file").start();
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private boolean isAnyDragReordering() {
        return (favDragController != null && favDragController.isDragging())
                || (routineDragController != null && routineDragController.isDragging())
                || (schedDragController != null && schedDragController.isDragging())
                || (trigDragController != null && trigDragController.isDragging());
    }

    private interface ReorderCommitListener {
        void onCommit(List<String> orderedIds);
    }

    private final class CardDragReorderController {
        private final LinearLayout container;
        private final ReorderCommitListener onCommit;
        private View draggingRow = null;
        private android.graphics.drawable.Drawable savedBg = null;
        private float dragStartRawY = 0f;
        private float lastRawY = 0f;
        private boolean orderChanged = false;
        private ScrollView ancestorScroll = null;
        private final List<View> visualOrder = new ArrayList<>();
        private final java.util.Map<View, Integer> origTops = new java.util.HashMap<>();
        private final java.util.Map<View, Integer> slotHeights = new java.util.HashMap<>();
        private int baseTop = 0;

        private final Runnable autoScrollTick = new Runnable() {
            @Override
            public void run() {
                if (draggingRow == null || ancestorScroll == null) return;
                int[] loc = new int[2];
                ancestorScroll.getLocationOnScreen(loc);
                int topEdge = loc[1] + dp(72);
                int botEdge = loc[1] + ancestorScroll.getHeight() - dp(72);
                int delta = 0;
                if (lastRawY < topEdge) {
                    delta = -dp(10);
                } else if (lastRawY > botEdge) {
                    delta = dp(10);
                }
                if (delta != 0) {
                    int prevY = ancestorScroll.getScrollY();
                    ancestorScroll.scrollBy(0, delta);
                    int actualDelta = ancestorScroll.getScrollY() - prevY;
                    if (actualDelta != 0) {
                        dragStartRawY -= actualDelta;
                        draggingRow.setTranslationY(lastRawY - dragStartRawY);
                        updateVisualOrder(draggingRow);
                    }
                }
                handler.postDelayed(this, 16L);
            }
        };

        CardDragReorderController(LinearLayout container, ReorderCommitListener onCommit) {
            this.container = container;
            this.onCommit = onCommit;
            if (container != null) {
                container.setClipChildren(false);
                container.setClipToPadding(false);
            }
        }

        boolean isDragging() {
            return draggingRow != null;
        }

        void bindCard(final View row, final String itemId, View... targets) {
            if (row == null || itemId == null || itemId.isEmpty()) return;
            row.setTag(TAG_DRAG_ITEM_ID, itemId);
            View.OnLongClickListener longClick = v -> beginDrag(row);
            View.OnTouchListener touch = (v, ev) -> handleTouch(row, ev);
            for (View t : targets) {
                if (t == null) continue;
                t.setLongClickable(true);
                t.setOnLongClickListener(longClick);
                t.setOnTouchListener(touch);
            }
        }

        private boolean beginDrag(View row) {
            if (draggingRow != null || container == null || container.getChildCount() <= 1) {
                return false;
            }
            if (container.indexOfChild(row) < 0) return false;
            draggingRow = row;
            dragStartRawY = lastRawY;
            orderChanged = false;
            ancestorScroll = findAncestorScrollView(container);

            visualOrder.clear();
            origTops.clear();
            slotHeights.clear();
            int count = container.getChildCount();
            baseTop = container.getChildAt(0).getTop();
            for (int i = 0; i < count; i++) {
                View ch = container.getChildAt(i);
                visualOrder.add(ch);
                origTops.put(ch, ch.getTop());
                int step;
                if (i + 1 < count) {
                    step = container.getChildAt(i + 1).getTop() - ch.getTop();
                } else {
                    int topMargin = 0;
                    if (ch.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                        topMargin = ((android.view.ViewGroup.MarginLayoutParams) ch.getLayoutParams()).topMargin;
                    }
                    step = ch.getHeight() + topMargin;
                }
                slotHeights.put(ch, Math.max(1, step));
            }

            disallowParentIntercept(row, true);
            try {
                row.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            } catch (Throwable ignored) {
            }
            savedBg = row.getBackground();
            GradientDrawable activeBg = new GradientDrawable();
            activeBg.setCornerRadius(dp(10));
            int tint = android.graphics.Color.argb(
                    isDark ? 36 : 22,
                    android.graphics.Color.red(colPrimary),
                    android.graphics.Color.green(colPrimary),
                    android.graphics.Color.blue(colPrimary));
            activeBg.setColor(tint);
            activeBg.setStroke(dp(2), colPrimary);
            row.setBackground(activeBg);
            row.setElevation(dp(6));
            row.setZ(dp(12));
            row.animate().alpha(0.96f).setDuration(110L).start();
            handler.removeCallbacks(autoScrollTick);
            if (ancestorScroll != null) {
                handler.postDelayed(autoScrollTick, 16L);
            }
            return true;
        }

        private boolean handleTouch(View row, MotionEvent ev) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                lastRawY = ev.getRawY();
                return false;
            }
            if (draggingRow != row) {
                if (action == MotionEvent.ACTION_MOVE) {
                    lastRawY = ev.getRawY();
                }
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                lastRawY = ev.getRawY();
                row.setTranslationY(lastRawY - dragStartRawY);
                updateVisualOrder(row);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                finishDrag(row);
                return true;
            }
            return false;
        }

        private int computeTargetTopForIndex(int targetIdx) {
            int y = baseTop;
            for (int i = 0; i < targetIdx && i < visualOrder.size(); i++) {
                Integer sh = slotHeights.get(visualOrder.get(i));
                y += (sh != null ? sh : visualOrder.get(i).getHeight());
            }
            return y;
        }

        private void updateVisualOrder(View row) {
            int curIdx = visualOrder.indexOf(row);
            if (curIdx < 0) return;
            Integer rowOrigTop = origTops.get(row);
            if (rowOrigTop == null) return;
            float dragTop = rowOrigTop + row.getTranslationY();
            float dragMid = dragTop + row.getHeight() * 0.5f;

            boolean swapped = false;
            while (curIdx > 0) {
                View prev = visualOrder.get(curIdx - 1);
                int prevTargetTop = computeTargetTopForIndex(curIdx - 1);
                float prevMid = prevTargetTop + prev.getHeight() * 0.5f;
                if (dragMid < prevMid) {
                    visualOrder.set(curIdx - 1, row);
                    visualOrder.set(curIdx, prev);
                    curIdx--;
                    swapped = true;
                } else {
                    break;
                }
            }
            while (curIdx < visualOrder.size() - 1) {
                View next = visualOrder.get(curIdx + 1);
                int nextTargetTop = computeTargetTopForIndex(curIdx + 1);
                float nextMid = nextTargetTop + next.getHeight() * 0.5f;
                if (dragMid > nextMid) {
                    visualOrder.set(curIdx + 1, row);
                    visualOrder.set(curIdx, next);
                    curIdx++;
                    swapped = true;
                } else {
                    break;
                }
            }
            if (swapped) {
                orderChanged = true;
                int y = baseTop;
                for (int i = 0; i < visualOrder.size(); i++) {
                    View ch = visualOrder.get(i);
                    if (ch != row) {
                        Integer oTop = origTops.get(ch);
                        float targetTrans = y - (oTop != null ? oTop : ch.getTop());
                        ch.animate().translationY(targetTrans).setDuration(130L).start();
                    }
                    Integer sh = slotHeights.get(ch);
                    y += (sh != null ? sh : ch.getHeight());
                }
                try {
                    row.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                } catch (Throwable ignored) {
                }
            }
        }

        private void finishDrag(View row) {
            handler.removeCallbacks(autoScrollTick);
            final android.graphics.drawable.Drawable restoreBg = savedBg;
            final boolean committed = orderChanged;
            final List<View> finalOrder = new ArrayList<>(visualOrder);
            int finalIdx = finalOrder.indexOf(row);
            Integer oTop = origTops.get(row);
            float settleTransY = (finalIdx >= 0 && oTop != null)
                    ? (computeTargetTopForIndex(finalIdx) - oTop)
                    : 0f;

            draggingRow = null;
            savedBg = null;
            orderChanged = false;
            disallowParentIntercept(row, false);

            row.animate()
                    .translationY(settleTransY)
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(130L)
                    .withEndAction(() -> {
                        row.setElevation(0f);
                        row.setZ(0f);
                        if (restoreBg != null) {
                            row.setBackground(restoreBg);
                        }
                        if (committed && !finalOrder.isEmpty()) {
                            container.removeAllViews();
                            List<String> ids = new ArrayList<>();
                            for (View ch : finalOrder) {
                                ch.animate().cancel();
                                ch.setTranslationY(0f);
                                container.addView(ch);
                                Object tag = ch.getTag(TAG_DRAG_ITEM_ID);
                                if (tag instanceof String && !((String) tag).isEmpty()) {
                                    ids.add((String) tag);
                                }
                            }
                            if (onCommit != null && !ids.isEmpty()) {
                                onCommit.onCommit(ids);
                            }
                        } else {
                            for (View ch : finalOrder) {
                                ch.animate().cancel();
                                ch.setTranslationY(0f);
                            }
                        }
                        visualOrder.clear();
                        origTops.clear();
                        slotHeights.clear();
                    })
                    .start();
        }

        private void disallowParentIntercept(View v, boolean disallow) {
            android.view.ViewParent parent = v.getParent();
            while (parent != null) {
                parent.requestDisallowInterceptTouchEvent(disallow);
                parent = parent.getParent();
            }
        }

        private ScrollView findAncestorScrollView(View v) {
            android.view.ViewParent parent = v.getParent();
            while (parent != null) {
                if (parent instanceof ScrollView) return (ScrollView) parent;
                parent = parent.getParent();
            }
            return null;
        }
    }
}
