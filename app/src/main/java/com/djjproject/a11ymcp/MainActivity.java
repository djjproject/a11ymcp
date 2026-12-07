package com.djjproject.a11ymcp;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

public class MainActivity extends Activity {
    private static final String UI_PREFS = "a11y_mcp_ui";
    private OtpAuthManager auth;
    private SharedPreferences uiPrefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView tvStatus;
    private TextView tvTsnet;
    private TextView tvTotp;
    private TextView tvPairing;
    private TextView tvSessions;
    private TextView tvLogs;
    private Button btnVdPip;
    private Button btnLaunchModeToggle;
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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        auth = OtpAuthManager.getInstance(this);
        uiPrefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Android A11y MCP + Tailscale");
        title.setTextSize(20f);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        tvStatus = makeText(root, 14f);
        Button btnA11y = makeButton(root, "접근성 설정 열기");
        btnA11y.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        Button btnNoti = makeButton(root, "알림 접근 설정 열기");
        btnNoti.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));

        Button btnShizuku = makeButton(root, "Shizuku 권한 요청");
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

        btnVdPip = makeButton(root, "가상 디스플레이 (PiP) 열기");
        btnVdPip.setOnClickListener(v -> {
            if (!ShizukuBridge.hasPermission()) {
                Toast.makeText(this, "먼저 Shizuku 권한을 승인해주세요", Toast.LENGTH_SHORT).show();
                return;
            }
            startActivity(new Intent(this, VirtualDisplayActivity.class));
        });

        btnLaunchModeToggle = makeButton(root, "가상 디스플레이 (1440x3120 PiP)\n(탭하여 데스크탑 디스플레이로 변경)");
        btnLaunchModeToggle.setAllCaps(false);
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
            if (ShizukuBridge.getVirtualDisplayId() > 0) {
                ShizukuBridge.destroyVirtualDisplay(getApplicationContext());
            }
            Toast.makeText(this, "앱 실행 디스플레이: " + msg, Toast.LENGTH_SHORT).show();
            refreshUi();
        });

        btnServerToggle = makeButton(root, "MCP 서버 시작 (127.0.0.1:8765)");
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

        tvTsnet = makeText(root, 14f);
        tvTsnet.setTypeface(Typeface.MONOSPACE);

        etHostname = new EditText(this);
        etHostname.setHint("Tailscale 노드 이름 (예: a11y-mcp)");
        etHostname.setText(uiPrefs.getString("hostname", "a11y-mcp"));
        root.addView(etHostname);

        etAuthKey = new EditText(this);
        etAuthKey.setHint("Tailscale Auth Key (비우면 로그인 URL 생성)");
        etAuthKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etAuthKey.setText(uiPrefs.getString("auth_key", ""));
        root.addView(etAuthKey);

        btnTsnetToggle = makeButton(root, "내장 Tailscale Funnel 시작");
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

        btnOpenAuthUrl = makeButton(root, "Tailscale 로그인 URL 열기 / 복사");
        btnOpenAuthUrl.setOnClickListener(v -> {
            TsnetBridge.Status st = TsnetBridge.getStatus();
            String url = !st.authUrl.isEmpty() ? st.authUrl : st.funnelUrl;
            if (url.isEmpty()) {
                Toast.makeText(this, "생성된 Tailscale URL이 아직 없습니다", Toast.LENGTH_SHORT).show();
                return;
            }
            copyText("tailscale_url", url);
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        });

        TextView tvFunnelGuide = makeText(root, 12f);
        tvFunnelGuide.setTypeface(Typeface.MONOSPACE);
        tvFunnelGuide.setText(
                "\n[Funnel 오류 시 관리자 콘솔 1회 설정]\n"
                        + "1) DNS: login.tailscale.com/admin/dns\n"
                        + "   → HTTPS Certificates: Enable HTTPS\n"
                        + "2) ACL: login.tailscale.com/admin/acls\n"
                        + "   → JSON editor에 아래 nodeAttrs 추가 후 Save:\n"
                        + "   \"nodeAttrs\": [{\"target\": [\"autogroup:member\"], \"attr\": [\"funnel\"]}]\n"
                        + "3) 저장 후 Funnel 중지 → 다시 시작"
        );
        Button btnCopyAcl = makeButton(root, "Funnel ACL JSON 복사");
        btnCopyAcl.setOnClickListener(v -> copyText(
                "funnel_acl",
                "\"nodeAttrs\": [\n  {\n    \"target\": [\"autogroup:member\"],\n    \"attr\": [\"funnel\"]\n  }\n]"
        ));

        tvTotp = makeText(root, 15f);
        tvTotp.setTypeface(Typeface.MONOSPACE);

        Button btnCopyUri = makeButton(root, "otpauth:// URI 복사 (Authenticator 등록용)");
        btnCopyUri.setOnClickListener(v -> copyText("otpauth", auth.getOtpAuthUri()));

        Button btnRotateTotp = makeButton(root, "TOTP 시크릿 재발급");
        btnRotateTotp.setOnClickListener(v -> {
            auth.rotateTotpSecret();
            auth.revokeAllSessions();
            refreshUi();
            Toast.makeText(this, "새 TOTP 시크릿 발급 및 기존 세션 만료", Toast.LENGTH_SHORT).show();
        });

        tvPairing = makeText(root, 15f);
        tvPairing.setTypeface(Typeface.MONOSPACE);

        Button btnPairOtp = makeButton(root, "1회용 페어링 OTP 생성 (5분 유효)");
        btnPairOtp.setOnClickListener(v -> {
            String code = auth.generatePairingOtp();
            copyText("pairing_otp", code);
            refreshUi();
        });

        tvSessions = makeText(root, 14f);
        Button btnRevoke = makeButton(root, "활성 세션 모두 만료");
        btnRevoke.setOnClickListener(v -> {
            auth.revokeAllSessions();
            refreshUi();
            Toast.makeText(this, "모든 Bearer 세션이 만료되었습니다", Toast.LENGTH_SHORT).show();
        });

        tvLogs = makeText(root, 12f);
        tvLogs.setTypeface(Typeface.MONOSPACE);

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
                "\n• 접근성 서비스: " + (a11yOk ? "연결됨 (ON)" : "비활성 (설정에서 켜주세요)")
                        + "\n• 알림 읽기 권한: " + (notiOk ? "연결됨 (ON)" : "비활성 (설정에서 켜주세요)")
                        + "\n• Shizuku: " + (!shizukuAvail ? "미실행" : (shizukuPerm ? "연결됨 (권한 OK)" : "실행 중 (권한 필요)"))
                        + (vdId > 0 ? " / VD=" + vdId : "")
                        + "\n• 앱 실행 디스플레이: " + modeLabel
                        + "\n• MCP HTTP 서버: " + (srvOk ? "실행 중 (127.0.0.1:" + McpHttpServer.DEFAULT_PORT + ")" : "중지됨")
        );
        btnLaunchModeToggle.setText(btnLabel);
        btnServerToggle.setText(srvOk ? "MCP 서버 중지" : "MCP 서버 시작 (127.0.0.1:8765)");

        TsnetBridge.Status ts = TsnetBridge.getStatus();
        StringBuilder tsb = new StringBuilder("\n[내장 Tailscale Funnel (tsnet)]\n");
        tsb.append("• 상태: ").append(ts.state);
        if (!ts.funnelUrl.isEmpty()) tsb.append("\n• Funnel URL: ").append(ts.funnelUrl);
        if (!ts.authUrl.isEmpty()) tsb.append("\n• 로그인 URL: ").append(ts.authUrl);
        if (!ts.error.isEmpty()) tsb.append("\n• 오류: ").append(ts.error);
        setTextIfChanged(tvTsnet, tsb.toString());
        btnTsnetToggle.setText(ts.running ? "내장 Tailscale Funnel 중지" : "내장 Tailscale Funnel 시작");
        btnOpenAuthUrl.setText(!ts.authUrl.isEmpty() ? "Tailscale 로그인 URL 열기/복사" : "Funnel URL 열기/복사");

        setTextIfChanged(tvTotp,
                "\n[TOTP (Google Authenticator 호환)]\n"
                        + "• 현재 코드: " + auth.getCurrentTotpCode() + " (" + auth.getTotpSecondsRemaining() + "초 남음)\n"
                        + "• Secret: " + auth.getTotpSecretBase32()
        );

        String pair = auth.getActivePairingOtp();
        setTextIfChanged(tvPairing,
                "\n[1회용 페어링 OTP]\n"
                        + (pair != null
                        ? "• 활성 OTP: " + pair + " (" + auth.getPairingSecondsRemaining() + "초 남음)"
                        : "• 활성 OTP 없음 (버튼을 눌러 생성)")
        );

        setTextIfChanged(tvSessions, "\n• 활성 Bearer 세션: " + auth.getActiveSessionCount() + "개");

        List<String> logs = McpBridgeService.getRecentLogs();
        StringBuilder sb = new StringBuilder("\n[최근 요청 로그]\n");
        if (logs.isEmpty()) {
            sb.append("(로그 없음)");
        } else {
            for (String l : logs) {
                sb.append(l).append('\n');
            }
        }
        setTextIfChanged(tvLogs, sb.toString());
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

    private TextView makeText(LinearLayout parent, float sp) {
        TextView tv = new TextView(this);
        tv.setTextSize(sp);
        tv.setTextIsSelectable(true);
        parent.addView(tv);
        return tv;
    }

    private Button makeButton(LinearLayout parent, String label) {
        Button b = new Button(this);
        b.setText(label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        parent.addView(b);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
