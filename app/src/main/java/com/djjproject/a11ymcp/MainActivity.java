package com.djjproject.a11ymcp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {
    private static final String UI_PREFS = "a11y_mcp_ui";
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

    private TextView tvStatus;
    private TextView tvTsnet;
    private TextView tvTotp;
    private TextView tvPairing;
    private TextView tvSessions;
    private TextView tvLogs;
    private Button btnVdPip;
    private Button btnLaunchModeToggle;
    private Button btnToolSettings;
    private Button btnServerToggle;
    private Button btnTsnetToggle;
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

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(colBg);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(28));
        scroll.addView(root);

        // Material 3 Top Header
        TextView title = new TextView(this);
        title.setText("A11y MCP");
        title.setTextSize(26f);
        title.setTextColor(colTextPrimary);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Accessibility · Shizuku VirtualDisplay · Tailscale");
        subtitle.setTextSize(13f);
        subtitle.setTextColor(colTextSecondary);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2);
        subLp.bottomMargin = dp(16);
        subtitle.setLayoutParams(subLp);
        root.addView(subtitle);

        // Card 1: Status & Primary Controls
        LinearLayout cardControl = makeCard(root, "상태 및 제어");
        tvStatus = makeBodyText(cardControl, 13.5f, false);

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

        btnVdPip = makeMaterialButton(cardControl, "가상 디스플레이 (PiP) 열기", Style.TONAL);
        btnVdPip.setOnClickListener(v -> {
            if (!ShizukuBridge.hasPermission()) {
                Toast.makeText(this, "먼저 Shizuku 권한을 승인해주세요", Toast.LENGTH_SHORT).show();
                return;
            }
            VirtualDisplayOverlay.open(this, "", ShizukuBridge.isDesktopVirtualDisplay(this));
        });

        btnLaunchModeToggle = makeMaterialButton(
                cardControl,
                "가상 디스플레이 (1440x3120 PiP)\n(탭하여 데스크탑 디스플레이로 변경)",
                Style.OUTLINED);
        btnLaunchModeToggle.setOnClickListener(v -> {
            String cur = ShizukuBridge.getLaunchMode(this);
            String next;
            String msg;
            if (ShizukuBridge.MODE_VIRTUAL.equals(cur)) {
                next = ShizukuBridge.MODE_DESKTOP;
                msg = "데스크탑 디스플레이 (1920x1080 PiP)";
            } else if (ShizukuBridge.MODE_DESKTOP.equals(cur)) {
                next = ShizukuBridge.MODE_MAIN;
                msg = "자체 디스플레이 (Display 0)";
            } else {
                next = ShizukuBridge.MODE_VIRTUAL;
                msg = "가상 디스플레이 (1440x3120 PiP)";
            }
            ShizukuBridge.setLaunchMode(this, next);
            if (VirtualDisplayOverlay.isOpen() || ShizukuBridge.getVirtualDisplayId() > 0) {
                VirtualDisplayOverlay.close(this);
            }
            Toast.makeText(this, "앱 실행 디스플레이: " + msg, Toast.LENGTH_SHORT).show();
            refreshUi();
        });

        btnToolSettings = makeMaterialButton(
                cardControl,
                "MCP 기능 ON/OFF 설정",
                Style.TONAL);
        btnToolSettings.setOnClickListener(v -> showToolSettingsDialog());

        // Card 2: Permissions
        LinearLayout cardPerms = makeCard(root, "권한 설정");
        Button btnA11y = makeMaterialButton(cardPerms, "접근성 설정 열기", Style.OUTLINED);
        btnA11y.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        Button btnNoti = makeMaterialButton(cardPerms, "알림 접근 설정 열기", Style.OUTLINED);
        btnNoti.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        Button btnShizuku = makeMaterialButton(cardPerms, "Shizuku 권한 요청", Style.OUTLINED);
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

        // Card 3: Built-in Tailscale Funnel (tsnet)
        LinearLayout cardTsnet = makeCard(root, "내장 Tailscale Funnel (tsnet)");
        tvTsnet = makeBodyText(cardTsnet, 13f, true);

        etHostname = makeOutlinedInput(cardTsnet, "Tailscale 노드 이름 (예: a11y-mcp)", false);
        etHostname.setText(uiPrefs.getString("hostname", "a11y-mcp"));

        etAuthKey = makeOutlinedInput(cardTsnet, "Tailscale Auth Key (비우면 로그인 URL 생성)", true);
        etAuthKey.setText(uiPrefs.getString("auth_key", ""));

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
                uiPrefs.edit().putString("hostname", host).putString("auth_key", key).apply();
                svc.setAction(McpBridgeService.ACTION_START_TSNET);
                svc.putExtra(McpBridgeService.EXTRA_HOSTNAME, host);
                svc.putExtra(McpBridgeService.EXTRA_AUTH_KEY, key);
                svc.putExtra(McpBridgeService.EXTRA_USE_FUNNEL, true);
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

        TextView tvFunnelGuide = makeBodyText(cardTsnet, 11.5f, true);
        tvFunnelGuide.setTextColor(colTextSecondary);
        tvFunnelGuide.setText(
                "\n[Funnel 오류 시 관리자 콘솔 1회 설정]\n"
                        + "1) DNS: login.tailscale.com/admin/dns → Enable HTTPS\n"
                        + "2) ACL: login.tailscale.com/admin/acls → nodeAttrs에 funnel 추가\n"
                        + "3) 저장 후 Funnel 중지 → 다시 시작"
        );
        Button btnCopyAcl = makeMaterialButton(cardTsnet, "Funnel ACL JSON 복사", Style.OUTLINED);
        btnCopyAcl.setOnClickListener(v -> copyText(
                "funnel_acl",
                "\"nodeAttrs\": [\n  {\n    \"target\": [\"autogroup:member\"],\n    \"attr\": [\"funnel\"]\n  }\n]"
        ));

        // Card 4: Auth (TOTP / Pairing / Sessions)
        LinearLayout cardAuth = makeCard(root, "인증 (TOTP · 페어링 · 세션)");
        tvTotp = makeBodyText(cardAuth, 13.5f, true);

        Button btnCopyUri = makeMaterialButton(cardAuth, "otpauth:// URI 복사", Style.TONAL);
        btnCopyUri.setOnClickListener(v -> copyText("otpauth", auth.getOtpAuthUri()));

        Button btnRotateTotp = makeMaterialButton(cardAuth, "TOTP 시크릿 재발급", Style.OUTLINED);
        btnRotateTotp.setOnClickListener(v -> {
            auth.rotateTotpSecret();
            auth.revokeAllSessions();
            refreshUi();
            Toast.makeText(this, "새 TOTP 시크릿 발급 및 기존 세션 만료", Toast.LENGTH_SHORT).show();
        });

        tvPairing = makeBodyText(cardAuth, 13.5f, true);
        Button btnPairOtp = makeMaterialButton(cardAuth, "1회용 페어링 OTP 생성 (5분 유효)", Style.TONAL);
        btnPairOtp.setOnClickListener(v -> {
            String code = auth.generatePairingOtp();
            copyText("pairing_otp", code);
            refreshUi();
        });

        tvSessions = makeBodyText(cardAuth, 13.5f, false);
        Button btnRevoke = makeMaterialButton(cardAuth, "활성 세션 모두 만료", Style.DANGER);
        btnRevoke.setOnClickListener(v -> {
            auth.revokeAllSessions();
            refreshUi();
            Toast.makeText(this, "모든 Bearer 세션이 만료되었습니다", Toast.LENGTH_SHORT).show();
        });

        // Card 5: Recent Logs
        LinearLayout cardLogs = makeCard(root, "최근 요청 로그");
        tvLogs = makeBodyText(cardLogs, 11.5f, true);
        tvLogs.setTextColor(colTextSecondary);

        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresher);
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
            modeLabel = "가상 디스플레이 (1440x3120 PiP)";
            btnLabel = "가상 디스플레이 (1440x3120 PiP)\n(탭하여 데스크탑 디스플레이로 변경)";
        }
        setTextIfChanged(tvStatus,
                "• 접근성 서비스: " + (a11yOk ? "연결됨 (ON)" : "비활성 (설정에서 켜주세요)")
                        + "\n• 알림 읽기 권한: " + (notiOk ? "연결됨 (ON)" : "비활성 (설정에서 켜주세요)")
                        + "\n• Shizuku: " + (!shizukuAvail ? "미실행" : (shizukuPerm ? "연결됨 (권한 OK)" : "실행 중 (권한 필요)"))
                        + (vdId > 0 ? " / VD=" + vdId : "")
                        + "\n• 앱 실행 디스플레이: " + modeLabel
                        + "\n• MCP HTTP 서버: " + (srvOk ? "실행 중 (127.0.0.1:" + McpHttpServer.DEFAULT_PORT + ")" : "중지됨")
        );
        btnLaunchModeToggle.setText(btnLabel);
        btnToolSettings.setText("MCP 기능 ON/OFF 설정 ("
                + McpToolConfig.getEnabledCount(this) + "/" + McpToolConfig.getTotalCount() + " 활성)");
        btnServerToggle.setText(srvOk ? "MCP 서버 중지" : "MCP 서버 시작 (127.0.0.1:8765)");
        applyButtonStyle(btnServerToggle, srvOk ? Style.DANGER : Style.FILLED);

        TsnetBridge.Status ts = TsnetBridge.getStatus();
        StringBuilder tsb = new StringBuilder("• 상태: ").append(ts.state);
        if (!ts.funnelUrl.isEmpty()) tsb.append("\n• Funnel URL: ").append(ts.funnelUrl);
        if (!ts.authUrl.isEmpty()) tsb.append("\n• 로그인 URL: ").append(ts.authUrl);
        if (!ts.error.isEmpty()) tsb.append("\n• 오류: ").append(ts.error);
        setTextIfChanged(tvTsnet, tsb.toString());
        btnTsnetToggle.setText(ts.running ? "내장 Tailscale Funnel 중지" : "내장 Tailscale Funnel 시작");
        applyButtonStyle(btnTsnetToggle, ts.running ? Style.DANGER : Style.FILLED);
        btnOpenAuthUrl.setText(!ts.authUrl.isEmpty() ? "Tailscale 로그인 URL 열기 / 복사" : "Funnel URL 복사");

        setTextIfChanged(tvTotp,
                "• 현재 TOTP: " + auth.getCurrentTotpCode() + " (" + auth.getTotpSecondsRemaining() + "초 남음)\n"
                        + "• Secret: " + auth.getTotpSecretBase32()
        );

        String pair = auth.getActivePairingOtp();
        setTextIfChanged(tvPairing,
                "\n• 1회용 페어링 OTP: "
                        + (pair != null
                        ? pair + " (" + auth.getPairingSecondsRemaining() + "초 남음)"
                        : "없음 (버튼을 눌러 생성)")
        );

        setTextIfChanged(tvSessions, "\n• 활성 Bearer 세션: " + auth.getActiveSessionCount() + "개");

        List<String> logs = McpBridgeService.getRecentLogs();
        StringBuilder sb = new StringBuilder();
        if (logs.isEmpty()) {
            sb.append("(로그 없음)");
        } else {
            for (String l : logs) {
                sb.append(l).append('\n');
            }
        }
        setTextIfChanged(tvLogs, sb.toString().trim());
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
        final List<String> allToolNames = new ArrayList<>();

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

        Map<String, List<McpToolConfig.ToolInfo>> byCat = McpToolConfig.getToolsByCategory();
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

                Switch sw = new Switch(this);
                sw.setChecked(McpToolConfig.isToolEnabled(this, t.name));
                sw.setOnCheckedChangeListener((btn, isChecked) -> {
                    McpToolConfig.setToolEnabled(this, t.name, isChecked);
                    refreshUi();
                });

                row.addView(labelCol);
                row.addView(sw);
                row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
                container.addView(row);

                catSwitches.add(sw);
                allSwitches.add(sw);
                allToolNames.add(t.name);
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

    private static void setTextIfChanged(TextView tv, String text) {
        if (!text.equals(tv.getText().toString())) {
            tv.setText(text);
        }
    }

    private void copyText(String label, String value) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, value));
            Toast.makeText(this, "클립보드에 복사됨: " + label, Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
