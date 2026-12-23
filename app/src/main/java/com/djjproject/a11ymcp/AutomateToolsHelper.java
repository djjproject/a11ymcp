package com.djjproject.a11ymcp;

import android.Manifest;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.telephony.SmsManager;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Extended Automate-inspired tools: force-stop, wake screen, HITL overlay dialogs,
 * contacts, SMS send, call/end-call, media control, alarm/timer, flashlight,
 * connectivity/rotation toggles, file read/write/list, and broadcast intents.
 */
public class AutomateToolsHelper {
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    public static JSONObject forceStopApp(Context ctx, String pkg) throws Exception {
        JSONObject res = new JSONObject();
        if (pkg == null || pkg.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "package_name is required");
            return res;
        }
        String cleanPkg = pkg.trim();
        if (!ShizukuBridge.hasPermission()) {
            res.put("ok", false);
            res.put("error", "Shizuku permission required for force-stop");
            return res;
        }
        String out = ShizukuBridge.execShell(ctx, "am force-stop " + shellQuote(cleanPkg));
        JSONObject jo = new JSONObject(out);
        res.put("ok", jo.optInt("exit", -1) == 0);
        res.put("package_name", cleanPkg);
        if (jo.optInt("exit", -1) != 0) {
            res.put("error", jo.optString("stderr", jo.optString("stdout", "")));
        }
        return res;
    }

    public static JSONObject wakeScreen(Context ctx) throws Exception {
        return wakeScreen(ctx, false);
    }

    @SuppressWarnings("deprecation")
    public static JSONObject wakeScreen(Context ctx, boolean dismissKeyguard) throws Exception {
        JSONObject res = new JSONObject();
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        if (pm == null) {
            res.put("ok", false);
            res.put("error", "PowerManager unavailable");
            return res;
        }
        String method = "already_awake";
        boolean shizukuOk = !McpToolConfig.isLiteFlavor(ctx) && ShizukuBridge.hasPermission();
        if (!pm.isInteractive()) {
            method = "wakelock";
            if (shizukuOk) {
                // Samsung One UI intercepts background ACQUIRE_CAUSES_WAKEUP as Edge Lighting or ignores it in Deep Doze;
                // KEYCODE_WAKEUP (224) via Shizuku reliably wakes the display.
                ShizukuBridge.execShell(ctx, "input keyevent 224");
                method = "shizuku_keycode_wakeup";
                for (int i = 0; i < 12; i++) {
                    if (pm.isInteractive()) break;
                    try { Thread.sleep(50L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
                }
            }

            if (!pm.isInteractive()) {
                PowerManager.WakeLock wl = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                | PowerManager.ON_AFTER_RELEASE,
                        "a11ymcp:wake_screen");
                wl.setReferenceCounted(false);
                // Hold briefly via timeout instead of immediate release() so PowerManager completes display wake in Doze.
                wl.acquire(1500L);
                method = shizukuOk ? "shizuku_and_wakelock" : "wakelock";
                for (int i = 0; i < 16; i++) {
                    if (pm.isInteractive()) break;
                    try { Thread.sleep(50L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
                }
            }

            if (!pm.isInteractive() && shizukuOk) {
                ShizukuBridge.execShell(ctx, "input keyevent 224");
                try { Thread.sleep(250L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }

            if (!pm.isInteractive()) {
                try {
                    Intent wakeIntent = new Intent(ctx, WakeActivity.class);
                    wakeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                    ctx.startActivity(wakeIntent);
                    method = "wake_activity_fallback";
                    long deadlineNs = System.nanoTime() + 800_000_000L;
                    while (!pm.isInteractive() && System.nanoTime() < deadlineNs) {
                        try { Thread.sleep(40L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        boolean awake = pm.isInteractive();
        android.app.KeyguardManager km = (android.app.KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        boolean keyguardLocked = km != null && km.isKeyguardLocked();
        boolean keyguardSecure = km != null && km.isKeyguardSecure();
        boolean dismissAttempted = false;
        String dismissMethod = "";

        if (awake && dismissKeyguard && keyguardLocked) {
            if (keyguardSecure) {
                res.put("dismiss_skipped", "secure_keyguard");
            } else {
                dismissAttempted = true;
                if (shizukuOk) {
                    ShizukuBridge.execShell(ctx, "wm dismiss-keyguard");
                    dismissMethod = "wm_dismiss_keyguard";
                    for (int i = 0; i < 10; i++) {
                        if (!km.isKeyguardLocked()) break;
                        try { Thread.sleep(50L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
                    }
                }
                if (km.isKeyguardLocked()) {
                    android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
                    int cx = Math.max(100, dm.widthPixels / 2);
                    int yStart = Math.max(200, (int) (dm.heightPixels * 0.82f));
                    int yEnd = Math.max(50, (int) (dm.heightPixels * 0.22f));
                    McpAccessibilityService svc = McpAccessibilityService.getInstance();
                    if (shizukuOk) {
                        EdgeLightingOverlay.setTouchPassthrough(true);
                        try {
                            ShizukuBridge.execShell(ctx, "input swipe " + cx + " " + yStart + " " + cx + " " + yEnd + " 300");
                        } finally {
                            EdgeLightingOverlay.setTouchPassthrough(false);
                        }
                        dismissMethod = dismissMethod.isEmpty() ? "shizuku_swipe" : (dismissMethod + "+shizuku_swipe");
                    } else if (svc != null) {
                        svc.swipe(cx, yStart, cx, yEnd, 300L);
                        dismissMethod = "a11y_swipe";
                    }
                    for (int i = 0; i < 12; i++) {
                        if (!km.isKeyguardLocked()) break;
                        try { Thread.sleep(50L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
                    }
                }
                keyguardLocked = km.isKeyguardLocked();
            }
        }

        res.put("ok", awake);
        res.put("interactive", awake);
        res.put("method", method);
        res.put("keyguard_locked", keyguardLocked);
        res.put("keyguard_secure", keyguardSecure);
        res.put("credential_required", km != null && km.isDeviceLocked());
        if (dismissKeyguard) {
            res.put("dismiss_attempted", dismissAttempted);
            if (!dismissMethod.isEmpty()) {
                res.put("dismiss_method", dismissMethod);
            }
        }
        if (!awake) {
            res.put("error", "Screen did not become interactive");
        }
        return res;
    }

    private static Context themedOverlayContext(Context ctx) {
        int nightFlags = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        boolean dark = (nightFlags == Configuration.UI_MODE_NIGHT_YES);
        int theme = dark
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
        return new ContextThemeWrapper(ctx.getApplicationContext(), theme);
    }

    private static boolean ensureOverlayPermission(Context ctx) {
        if (Settings.canDrawOverlays(ctx)) return true;
        if (ShizukuBridge.hasPermission()) {
            ShizukuBridge.execShell(ctx, "appops set " + ctx.getPackageName() + " SYSTEM_ALERT_WINDOW allow");
            try { Thread.sleep(150L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        return Settings.canDrawOverlays(ctx);
    }

    private static void attachOverlayWindowType(AlertDialog dialog) {
        Window win = dialog.getWindow();
        if (win != null) {
            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            win.setType(type);
            win.setGravity(android.view.Gravity.CENTER);
        }
    }

    public static JSONObject bringAppToFront(Context ctx, String tab) throws Exception {
        JSONObject res = new JSONObject();
        if (ctx == null) {
            res.put("ok", false);
            res.put("error", "context is null");
            return res;
        }
        String normTab = (tab == null || tab.trim().isEmpty())
                ? "current"
                : tab.trim().toLowerCase(Locale.US);
        Intent intent = new Intent(ctx, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        if (!"current".equals(normTab)) {
            intent.putExtra(MainActivity.EXTRA_RETURN_TAB, normTab);
        }
        ctx.startActivity(intent);
        res.put("ok", true);
        res.put("tab", normTab);
        return res;
    }

    private static void maybeBringToFront(Context ctx, boolean bringToFront) {
        if (!bringToFront || ctx == null) return;
        try {
            bringAppToFront(ctx, "current");
            Thread.sleep(250L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Throwable ignored) {
        }
    }

    public static JSONObject dialogConfirm(
            Context ctx, String title, String message, String positiveLabel, String negativeLabel, long timeoutMs, boolean bringToFront) throws Exception {
        JSONObject res = new JSONObject();
        if (!ensureOverlayPermission(ctx)) {
            res.put("ok", false);
            res.put("error", "SYSTEM_ALERT_WINDOW permission required for overlay dialog");
            return res;
        }
        maybeBringToFront(ctx, bringToFront);
        long waitMs = Math.max(5_000L, Math.min(120_000L, timeoutMs > 0 ? timeoutMs : 60_000L));
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> choiceRef = new AtomicReference<>("timeout");
        AtomicReference<AlertDialog> dlgRef = new AtomicReference<>(null);

        mainHandler.post(() -> {
            try {
                AlertDialog dlg = new AlertDialog.Builder(themedOverlayContext(ctx))
                        .setTitle(title != null && !title.isEmpty() ? title : "확인")
                        .setMessage(message != null ? message : "")
                        .setPositiveButton(positiveLabel != null && !positiveLabel.isEmpty() ? positiveLabel : "확인", (d, w) -> {
                            choiceRef.set("yes");
                            latch.countDown();
                        })
                        .setNegativeButton(negativeLabel != null && !negativeLabel.isEmpty() ? negativeLabel : "취소", (d, w) -> {
                            choiceRef.set("no");
                            latch.countDown();
                        })
                        .setOnCancelListener(d -> {
                            choiceRef.set("canceled");
                            latch.countDown();
                        })
                        .create();
                attachOverlayWindowType(dlg);
                dlgRef.set(dlg);
                dlg.show();
            } catch (Throwable t) {
                choiceRef.set("error:" + t.getMessage());
                latch.countDown();
            }
        });

        boolean completed = latch.await(waitMs, TimeUnit.MILLISECONDS);
        if (!completed) {
            mainHandler.post(() -> {
                AlertDialog d = dlgRef.get();
                if (d != null && d.isShowing()) {
                    try { d.dismiss(); } catch (Throwable ignored) {}
                }
            });
        }
        String choice = choiceRef.get();
        if (choice.startsWith("error:")) {
            res.put("ok", false);
            res.put("error", choice.substring(6));
            return res;
        }
        res.put("ok", true);
        res.put("confirmed", "yes".equals(choice));
        res.put("result", choice);
        return res;
    }

    public static JSONObject dialogInput(
            Context ctx, String title, String message, String hint, String defaultText, long timeoutMs, boolean bringToFront) throws Exception {
        return dialogInput(ctx, title, message, hint, defaultText, timeoutMs, bringToFront, "text", 0, 0);
    }

    public static JSONObject dialogInput(
            Context ctx,
            String title,
            String message,
            String hint,
            String defaultText,
            long timeoutMs,
            boolean bringToFront,
            String inputType,
            int minLines,
            int maxLines) throws Exception {
        JSONObject res = new JSONObject();
        if (!ensureOverlayPermission(ctx)) {
            res.put("ok", false);
            res.put("error", "SYSTEM_ALERT_WINDOW permission required for overlay dialog");
            return res;
        }
        maybeBringToFront(ctx, bringToFront);
        final String normType = inputType != null ? inputType.trim().toLowerCase(Locale.ROOT) : "text";
        long waitMs = Math.max(5_000L, Math.min(120_000L, timeoutMs > 0 ? timeoutMs : 60_000L));
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> statusRef = new AtomicReference<>("timeout");
        AtomicReference<String> valueRef = new AtomicReference<>("");
        AtomicReference<AlertDialog> dlgRef = new AtomicReference<>(null);

        mainHandler.post(() -> {
            try {
                Context themed = themedOverlayContext(ctx);
                FrameLayout box = new FrameLayout(themed);
                int pad = Math.round(20 * themed.getResources().getDisplayMetrics().density);
                box.setPadding(pad, pad / 2, pad, 0);
                EditText et = new EditText(themed);
                switch (normType) {
                    case "multiline":
                    case "textarea": {
                        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                        et.setSingleLine(false);
                        if (minLines > 0) {
                            et.setMinLines(Math.max(1, Math.min(20, minLines)));
                        }
                        if (maxLines > 0) {
                            et.setMaxLines(Math.max(minLines > 0 ? minLines : 1, maxLines));
                        } else {
                            et.setMaxLines(Integer.MAX_VALUE);
                        }
                        et.setGravity(Gravity.TOP | Gravity.START);
                        et.setVerticalScrollBarEnabled(true);
                        break;
                    }
                    case "number":
                    case "integer":
                    case "digits":
                        et.setInputType(InputType.TYPE_CLASS_NUMBER);
                        et.setSingleLine(true);
                        break;
                    case "decimal":
                    case "float":
                    case "signed_number":
                        et.setInputType(InputType.TYPE_CLASS_NUMBER
                                | InputType.TYPE_NUMBER_FLAG_DECIMAL
                                | InputType.TYPE_NUMBER_FLAG_SIGNED);
                        et.setSingleLine(true);
                        break;
                    case "phone":
                        et.setInputType(InputType.TYPE_CLASS_PHONE);
                        et.setSingleLine(true);
                        break;
                    case "password":
                        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                        et.setSingleLine(true);
                        break;
                    case "number_password":
                    case "pin":
                        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
                        et.setSingleLine(true);
                        break;
                    case "email":
                        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
                        et.setSingleLine(true);
                        break;
                    case "uri":
                    case "url":
                        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
                        et.setSingleLine(true);
                        break;
                    case "text":
                    case "single_line":
                    default:
                        et.setInputType(InputType.TYPE_CLASS_TEXT);
                        et.setSingleLine(true);
                        et.setMaxLines(1);
                        break;
                }
                if (hint != null && !hint.isEmpty()) et.setHint(hint);
                if (defaultText != null && !defaultText.isEmpty()) {
                    et.setText(defaultText);
                    et.setSelection(defaultText.length());
                }
                box.addView(et);

                AlertDialog dlg = new AlertDialog.Builder(themed)
                        .setTitle(title != null && !title.isEmpty() ? title : "입력")
                        .setMessage(message != null && !message.isEmpty() ? message : null)
                        .setView(box)
                        .setPositiveButton("확인", (d, w) -> {
                            valueRef.set(et.getText().toString());
                            statusRef.set("submitted");
                            latch.countDown();
                        })
                        .setNegativeButton("취소", (d, w) -> {
                            statusRef.set("canceled");
                            latch.countDown();
                        })
                        .setOnCancelListener(d -> {
                            statusRef.set("canceled");
                            latch.countDown();
                        })
                        .create();
                attachOverlayWindowType(dlg);
                dlgRef.set(dlg);
                dlg.show();
            } catch (Throwable t) {
                statusRef.set("error:" + t.getMessage());
                latch.countDown();
            }
        });

        boolean completed = latch.await(waitMs, TimeUnit.MILLISECONDS);
        if (!completed) {
            mainHandler.post(() -> {
                AlertDialog d = dlgRef.get();
                if (d != null && d.isShowing()) {
                    try { d.dismiss(); } catch (Throwable ignored) {}
                }
            });
        }
        String status = statusRef.get();
        if (status.startsWith("error:")) {
            res.put("ok", false);
            res.put("error", status.substring(6));
            return res;
        }
        res.put("ok", true);
        res.put("status", status);
        res.put("submitted", "submitted".equals(status));
        res.put("text", valueRef.get());
        return res;
    }

    public static JSONObject dialogChoice(Context ctx, String title, JSONArray itemsArr, long timeoutMs, boolean bringToFront) throws Exception {
        JSONObject res = new JSONObject();
        if (itemsArr == null || itemsArr.length() == 0) {
            res.put("ok", false);
            res.put("error", "items array is required");
            return res;
        }
        if (!ensureOverlayPermission(ctx)) {
            res.put("ok", false);
            res.put("error", "SYSTEM_ALERT_WINDOW permission required for overlay dialog");
            return res;
        }
        maybeBringToFront(ctx, bringToFront);
        final String[] items = new String[itemsArr.length()];
        for (int i = 0; i < itemsArr.length(); i++) {
            items[i] = itemsArr.optString(i, "");
        }
        long waitMs = Math.max(5_000L, Math.min(120_000L, timeoutMs > 0 ? timeoutMs : 60_000L));
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> statusRef = new AtomicReference<>("timeout");
        AtomicReference<Integer> indexRef = new AtomicReference<>(-1);
        AtomicReference<AlertDialog> dlgRef = new AtomicReference<>(null);

        mainHandler.post(() -> {
            try {
                AlertDialog dlg = new AlertDialog.Builder(themedOverlayContext(ctx))
                        .setTitle(title != null && !title.isEmpty() ? title : "선택")
                        .setItems(items, (d, which) -> {
                            indexRef.set(which);
                            statusRef.set("selected");
                            latch.countDown();
                        })
                        .setNegativeButton("취소", (d, w) -> {
                            statusRef.set("canceled");
                            latch.countDown();
                        })
                        .setOnCancelListener(d -> {
                            statusRef.set("canceled");
                            latch.countDown();
                        })
                        .create();
                attachOverlayWindowType(dlg);
                dlgRef.set(dlg);
                dlg.show();
            } catch (Throwable t) {
                statusRef.set("error:" + t.getMessage());
                latch.countDown();
            }
        });

        boolean completed = latch.await(waitMs, TimeUnit.MILLISECONDS);
        if (!completed) {
            mainHandler.post(() -> {
                AlertDialog d = dlgRef.get();
                if (d != null && d.isShowing()) {
                    try { d.dismiss(); } catch (Throwable ignored) {}
                }
            });
        }
        String status = statusRef.get();
        if (status.startsWith("error:")) {
            res.put("ok", false);
            res.put("error", status.substring(6));
            return res;
        }
        int idx = indexRef.get();
        res.put("ok", true);
        res.put("status", status);
        res.put("selected_index", idx);
        res.put("selected_item", idx >= 0 && idx < items.length ? items[idx] : "");
        return res;
    }

    public static JSONObject dialogDatetime(
            Context ctx, String mode, String title, String initialDate, String initialTime, long timeoutMs, boolean bringToFront) throws Exception {
        JSONObject res = new JSONObject();
        if (!ensureOverlayPermission(ctx)) {
            res.put("ok", false);
            res.put("error", "SYSTEM_ALERT_WINDOW permission required for overlay dialog");
            return res;
        }
        maybeBringToFront(ctx, bringToFront);
        String m = (mode != null && !mode.trim().isEmpty()) ? mode.trim().toLowerCase(Locale.US) : "date";
        if (!"date".equals(m) && !"time".equals(m) && !"datetime".equals(m)) {
            res.put("ok", false);
            res.put("error", "Invalid mode (date | time | datetime)");
            return res;
        }
        Calendar cal = Calendar.getInstance();
        int[] ymd = new int[] { cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH) };
        if (initialDate != null && initialDate.trim().matches("^\\d{4}-\\d{2}-\\d{2}$")) {
            String[] p = initialDate.trim().split("-");
            ymd[0] = Integer.parseInt(p[0]);
            ymd[1] = Math.max(0, Math.min(11, Integer.parseInt(p[1]) - 1));
            ymd[2] = Math.max(1, Math.min(31, Integer.parseInt(p[2])));
        }
        int[] hm = new int[] { cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE) };
        if (initialTime != null && initialTime.trim().matches("^\\d{2}:\\d{2}$")) {
            String[] p = initialTime.trim().split(":");
            hm[0] = Math.max(0, Math.min(23, Integer.parseInt(p[0])));
            hm[1] = Math.max(0, Math.min(59, Integer.parseInt(p[1])));
        }

        long waitMs = Math.max(5_000L, Math.min(180_000L, timeoutMs > 0 ? timeoutMs : 60_000L));
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> statusRef = new AtomicReference<>("timeout");
        AtomicReference<AlertDialog> dlgRef = new AtomicReference<>(null);
        AtomicReference<String> dateOut = new AtomicReference<>("");
        AtomicReference<String> timeOut = new AtomicReference<>("");

        Runnable showTimePicker = () -> {
            try {
                TimePickerDialog td = new TimePickerDialog(
                        themedOverlayContext(ctx),
                        (view, hourOfDay, minute) -> {
                            timeOut.set(String.format(Locale.US, "%02d:%02d", hourOfDay, minute));
                            statusRef.set("confirmed");
                            latch.countDown();
                        },
                        hm[0], hm[1], true);
                if (title != null && !title.isEmpty()) td.setTitle(title);
                td.setOnCancelListener(d -> {
                    statusRef.set("canceled");
                    latch.countDown();
                });
                attachOverlayWindowType(td);
                dlgRef.set(td);
                td.show();
            } catch (Throwable t) {
                statusRef.set("error:" + t.getMessage());
                latch.countDown();
            }
        };

        mainHandler.post(() -> {
            if ("time".equals(m)) {
                showTimePicker.run();
                return;
            }
            try {
                DatePickerDialog dd = new DatePickerDialog(
                        themedOverlayContext(ctx),
                        (view, year, month, dayOfMonth) -> {
                            dateOut.set(String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, dayOfMonth));
                            if ("datetime".equals(m)) {
                                showTimePicker.run();
                            } else {
                                statusRef.set("confirmed");
                                latch.countDown();
                            }
                        },
                        ymd[0], ymd[1], ymd[2]);
                if (title != null && !title.isEmpty()) dd.setTitle(title);
                dd.setOnCancelListener(d -> {
                    statusRef.set("canceled");
                    latch.countDown();
                });
                attachOverlayWindowType(dd);
                dlgRef.set(dd);
                dd.show();
            } catch (Throwable t) {
                statusRef.set("error:" + t.getMessage());
                latch.countDown();
            }
        });

        boolean completed = latch.await(waitMs, TimeUnit.MILLISECONDS);
        if (!completed) {
            mainHandler.post(() -> {
                AlertDialog d = dlgRef.get();
                if (d != null && d.isShowing()) {
                    try { d.dismiss(); } catch (Throwable ignored) {}
                }
            });
        }
        String st = statusRef.get();
        if (st.startsWith("error:")) {
            res.put("ok", false);
            res.put("error", st.substring(6));
            return res;
        }
        res.put("ok", true);
        res.put("confirmed", "confirmed".equals(st));
        res.put("status", st);
        if (!dateOut.get().isEmpty()) res.put("date", dateOut.get());
        if (!timeOut.get().isEmpty()) res.put("time", timeOut.get());
        return res;
    }

    public static JSONObject dialogWeb(
            Context ctx, String title, String html, String url, boolean waitClose, long timeoutMs, boolean bringToFront) throws Exception {
        JSONObject res = new JSONObject();
        if (!ensureOverlayPermission(ctx)) {
            res.put("ok", false);
            res.put("error", "SYSTEM_ALERT_WINDOW permission required for overlay dialog");
            return res;
        }
        maybeBringToFront(ctx, bringToFront);
        boolean hasHtml = html != null && !html.isEmpty();
        boolean hasUrl = url != null && !url.trim().isEmpty();
        if (!hasHtml && !hasUrl) {
            res.put("ok", false);
            res.put("error", "Either html or url is required");
            return res;
        }
        String cleanUrl = hasUrl ? url.trim() : "";
        if (hasUrl) {
            String low = cleanUrl.toLowerCase(Locale.US);
            if (!low.startsWith("http://") && !low.startsWith("https://")) {
                res.put("ok", false);
                res.put("error", "Only http:// and https:// URLs are allowed");
                return res;
            }
        }

        long waitMs = Math.max(5_000L, Math.min(180_000L, timeoutMs > 0 ? timeoutMs : 60_000L));
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> statusRef = new AtomicReference<>("shown");
        AtomicReference<AlertDialog> dlgRef = new AtomicReference<>(null);

        mainHandler.post(() -> {
            try {
                Context themed = themedOverlayContext(ctx);
                WebView wv = new WebView(themed);
                WebSettings ws = wv.getSettings();
                ws.setAllowFileAccess(false);
                ws.setAllowContentAccess(false);
                ws.setJavaScriptEnabled(true);
                ws.setDomStorageEnabled(true);
                wv.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        Uri u = request != null ? request.getUrl() : null;
                        String scheme = u != null && u.getScheme() != null ? u.getScheme().toLowerCase(Locale.US) : "";
                        return !"http".equals(scheme) && !"https".equals(scheme);
                    }
                });
                if (hasHtml) {
                    wv.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null);
                } else {
                    wv.loadUrl(cleanUrl);
                }
                int hPx = Math.round(ctx.getResources().getDisplayMetrics().heightPixels * 0.62f);
                wv.setLayoutParams(new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, hPx));

                AlertDialog dlg = new AlertDialog.Builder(themed)
                        .setTitle(title != null && !title.isEmpty() ? title : "A11yMCP")
                        .setView(wv)
                        .setPositiveButton("닫기", (d, w) -> {
                            statusRef.set("closed");
                            latch.countDown();
                        })
                        .setOnCancelListener(d -> {
                            statusRef.set("canceled");
                            latch.countDown();
                        })
                        .create();
                attachOverlayWindowType(dlg);
                dlgRef.set(dlg);
                dlg.show();
                if (!waitClose) {
                    latch.countDown();
                }
            } catch (Throwable t) {
                statusRef.set("error:" + t.getMessage());
                latch.countDown();
            }
        });

        boolean completed = latch.await(waitClose ? waitMs : 5_000L, TimeUnit.MILLISECONDS);
        if (waitClose && !completed) {
            mainHandler.post(() -> {
                AlertDialog d = dlgRef.get();
                if (d != null && d.isShowing()) {
                    try { d.dismiss(); } catch (Throwable ignored) {}
                }
            });
            statusRef.compareAndSet("shown", "timeout");
        }
        String st = statusRef.get();
        if (st.startsWith("error:")) {
            res.put("ok", false);
            res.put("error", st.substring(6));
            return res;
        }
        res.put("ok", true);
        res.put("status", st);
        return res;
    }

    public static JSONObject searchContacts(Context ctx, String query, int limit) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.READ_CONTACTS);
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "READ_CONTACTS permission not granted");
            return res;
        }
        String q = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
        int max = limit > 0 ? Math.min(limit, 200) : 50;
        String[] proj = new String[] {
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.RAW_CONTACT_ID
        };
        JSONArray arr = new JSONArray();
        try (Cursor c = ctx.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                proj,
                null,
                null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
            if (c != null) {
                while (c.moveToNext() && arr.length() < max) {
                    String name = c.getString(0) != null ? c.getString(0) : "";
                    String num = c.getString(1) != null ? c.getString(1) : "";
                    if (!q.isEmpty()
                            && !name.toLowerCase(Locale.ROOT).contains(q)
                            && !num.toLowerCase(Locale.ROOT).contains(q)) {
                        continue;
                    }
                    JSONObject o = new JSONObject();
                    o.put("contact_id", c.getLong(2));
                    o.put("raw_contact_id", c.getLong(3));
                    o.put("name", name);
                    o.put("number", num);
                    arr.put(o);
                }
            }
        }
        res.put("ok", true);
        res.put("count", arr.length());
        res.put("contacts", arr);
        return res;
    }

    @SuppressWarnings("deprecation")
    public static JSONObject sendSms(Context ctx, String address, String message) throws Exception {
        JSONObject res = new JSONObject();
        if (address == null || address.trim().isEmpty() || message == null || message.isEmpty()) {
            res.put("ok", false);
            res.put("error", "address and message are required");
            return res;
        }
        ensurePermission(ctx, Manifest.permission.SEND_SMS);
        if (ctx.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "SEND_SMS permission not granted");
            return res;
        }
        SmsManager sm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? ctx.getSystemService(SmsManager.class)
                : SmsManager.getDefault();
        if (sm == null) {
            res.put("ok", false);
            res.put("error", "SmsManager unavailable");
            return res;
        }
        ArrayList<String> parts = sm.divideMessage(message);
        if (parts.size() > 1) {
            sm.sendMultipartTextMessage(address.trim(), null, parts, null, null);
        } else {
            sm.sendTextMessage(address.trim(), null, message, null, null);
        }
        res.put("ok", true);
        res.put("address", address.trim());
        res.put("parts", parts.size());
        return res;
    }

    public static JSONObject makeCall(Context ctx, String number) throws Exception {
        JSONObject res = new JSONObject();
        if (number == null || number.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "number is required");
            return res;
        }
        ensurePermission(ctx, Manifest.permission.CALL_PHONE);
        if (ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "CALL_PHONE permission not granted");
            return res;
        }
        Intent intent = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number.trim())));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(intent);
        res.put("ok", true);
        res.put("number", number.trim());
        return res;
    }

    @SuppressWarnings("deprecation")
    public static JSONObject endCall(Context ctx) throws Exception {
        JSONObject res = new JSONObject();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            res.put("ok", false);
            res.put("error", "endCall requires Android 9+");
            return res;
        }
        ensurePermission(ctx, Manifest.permission.ANSWER_PHONE_CALLS);
        if (ctx.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "ANSWER_PHONE_CALLS permission not granted");
            return res;
        }
        TelecomManager tm = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
        if (tm == null) {
            res.put("ok", false);
            res.put("error", "TelecomManager unavailable");
            return res;
        }
        boolean ended = tm.endCall();
        res.put("ok", ended);
        return res;
    }

    public static JSONObject mediaControl(Context ctx, String action) throws Exception {
        JSONObject res = new JSONObject();
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) {
            res.put("ok", false);
            res.put("error", "AudioManager unavailable");
            return res;
        }
        String act = action != null ? action.trim().toLowerCase(Locale.ROOT) : "play_pause";
        int keyCode;
        switch (act) {
            case "play": keyCode = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case "pause": keyCode = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case "next": keyCode = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            case "previous":
            case "prev": keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            case "stop": keyCode = KeyEvent.KEYCODE_MEDIA_STOP; break;
            default: keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; break;
        }
        long now = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(now, now + 20, KeyEvent.ACTION_UP, keyCode, 0));
        res.put("ok", true);
        res.put("action", act);
        return res;
    }

    public static JSONObject setAlarm(Context ctx, int hour, int minute, String message, boolean skipUi) throws Exception {
        JSONObject res = new JSONObject();
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            res.put("ok", false);
            res.put("error", "hour (0..23) and minute (0..59) are required");
            return res;
        }
        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM);
        i.putExtra(AlarmClock.EXTRA_HOUR, hour);
        i.putExtra(AlarmClock.EXTRA_MINUTES, minute);
        if (message != null && !message.isEmpty()) {
            i.putExtra(AlarmClock.EXTRA_MESSAGE, message);
        }
        i.putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
        res.put("ok", true);
        res.put("hour", hour);
        res.put("minute", minute);
        return res;
    }

    public static JSONObject setTimer(Context ctx, int seconds, String message, boolean skipUi) throws Exception {
        JSONObject res = new JSONObject();
        if (seconds <= 0) {
            res.put("ok", false);
            res.put("error", "seconds > 0 is required");
            return res;
        }
        Intent i = new Intent(AlarmClock.ACTION_SET_TIMER);
        i.putExtra(AlarmClock.EXTRA_LENGTH, seconds);
        if (message != null && !message.isEmpty()) {
            i.putExtra(AlarmClock.EXTRA_MESSAGE, message);
        }
        i.putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
        res.put("ok", true);
        res.put("seconds", seconds);
        return res;
    }

    public static JSONObject setFlashlight(Context ctx, boolean enabled) throws Exception {
        JSONObject res = new JSONObject();
        CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) {
            res.put("ok", false);
            res.put("error", "CameraManager unavailable");
            return res;
        }
        String camId = null;
        for (String id : cm.getCameraIdList()) {
            CameraCharacteristics cc = cm.getCameraCharacteristics(id);
            Boolean hasFlash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
            if (Boolean.TRUE.equals(hasFlash) && facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                camId = id;
                break;
            }
        }
        if (camId == null) {
            res.put("ok", false);
            res.put("error", "No rear camera with flash found");
            return res;
        }
        cm.setTorchMode(camId, enabled);
        res.put("ok", true);
        res.put("enabled", enabled);
        return res;
    }

    public static JSONObject setConnectivity(Context ctx, String target, boolean enabled) throws Exception {
        JSONObject res = new JSONObject();
        String t = target != null ? target.trim().toLowerCase(Locale.ROOT) : "";
        if (!ShizukuBridge.hasPermission()) {
            res.put("ok", false);
            res.put("error", "Shizuku permission required for connectivity toggle");
            return res;
        }
        String cmd;
        switch (t) {
            case "wifi":
                cmd = "svc wifi " + (enabled ? "enable" : "disable");
                break;
            case "bluetooth":
            case "bt":
                cmd = "svc bluetooth " + (enabled ? "enable" : "disable");
                break;
            case "data":
            case "mobile_data":
                cmd = "svc data " + (enabled ? "enable" : "disable");
                break;
            case "dnd":
                cmd = "cmd notification set_dnd " + (enabled ? "priority" : "off");
                break;
            case "airplane":
                cmd = "cmd connectivity airplane-mode " + (enabled ? "enable" : "disable");
                break;
            case "nfc":
                cmd = "svc nfc " + (enabled ? "enable" : "disable");
                break;
            default:
                res.put("ok", false);
                res.put("error", "Unsupported target: " + t + " (use wifi|bluetooth|data|dnd|airplane|nfc)");
                return res;
        }
        JSONObject jo = new JSONObject(ShizukuBridge.execShell(ctx, cmd));
        res.put("ok", jo.optInt("exit", -1) == 0);
        res.put("target", t);
        res.put("enabled", enabled);
        if (jo.optInt("exit", -1) != 0) {
            res.put("error", jo.optString("stderr", jo.optString("stdout", "")));
        }
        return res;
    }

    public static JSONObject setRotation(Context ctx, String mode) throws Exception {
        JSONObject res = new JSONObject();
        String m = mode != null ? mode.trim().toLowerCase(Locale.ROOT) : "portrait";
        int accel;
        int userRot;
        switch (m) {
            case "auto":
                accel = 1;
                userRot = -1;
                break;
            case "landscape":
                accel = 0;
                userRot = 1;
                break;
            case "portrait":
            default:
                accel = 0;
                userRot = 0;
                break;
        }
        if (Settings.System.canWrite(ctx)) {
            Settings.System.putInt(ctx.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, accel);
            if (userRot >= 0) {
                Settings.System.putInt(ctx.getContentResolver(), Settings.System.USER_ROTATION, userRot);
            }
            res.put("ok", true);
        } else if (ShizukuBridge.hasPermission()) {
            String cmd = "settings put system accelerometer_rotation " + accel
                    + (userRot >= 0 ? " && settings put system user_rotation " + userRot : "");
            JSONObject jo = new JSONObject(ShizukuBridge.execShell(ctx, cmd));
            res.put("ok", jo.optInt("exit", -1) == 0);
        } else {
            res.put("ok", false);
            res.put("error", "WRITE_SETTINGS or Shizuku permission required");
            return res;
        }
        res.put("mode", m);
        return res;
    }

    public static JSONObject fileList(Context ctx, String path, int limit) throws Exception {
        JSONObject res = new JSONObject();
        String p = (path != null && !path.trim().isEmpty()) ? path.trim() : "/sdcard/Download";
        int max = limit > 0 ? Math.min(limit, 200) : 100;
        File dir = new File(p);
        File[] files = dir.listFiles();
        if (files != null) {
            Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            JSONArray arr = new JSONArray();
            for (int i = 0; i < Math.min(files.length, max); i++) {
                File f = files[i];
                JSONObject o = new JSONObject();
                o.put("name", f.getName());
                o.put("is_dir", f.isDirectory());
                o.put("size", f.length());
                o.put("modified_ms", f.lastModified());
                arr.put(o);
            }
            res.put("ok", true);
            res.put("path", p);
            res.put("entries", arr);
            return res;
        }
        if (ShizukuBridge.hasPermission()) {
            JSONObject jo = new JSONObject(ShizukuBridge.execShell(ctx, "ls -la " + shellQuote(p) + " | head -n " + (max + 2)));
            res.put("ok", jo.optInt("exit", -1) == 0);
            res.put("path", p);
            res.put("raw_listing", jo.optString("stdout", ""));
            if (jo.optInt("exit", -1) != 0) res.put("error", jo.optString("stderr", ""));
            return res;
        }
        res.put("ok", false);
        res.put("error", "Cannot list directory (permission denied or does not exist): " + p);
        return res;
    }

    public static JSONObject fileRead(Context ctx, String path, int maxBytes) throws Exception {
        JSONObject res = new JSONObject();
        if (path == null || path.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "path is required");
            return res;
        }
        String p = path.trim();
        int cap = maxBytes > 0 ? Math.min(maxBytes, 131_072) : 32_768;
        File f = new File(p);
        if (f.exists() && f.canRead()) {
            byte[] buf = new byte[(int) Math.min(f.length(), cap)];
            int read;
            try (FileInputStream fis = new FileInputStream(f)) {
                read = fis.read(buf);
            }
            res.put("ok", true);
            res.put("path", p);
            res.put("bytes", Math.max(0, read));
            res.put("truncated", f.length() > cap);
            res.put("content", read > 0 ? new String(buf, 0, read, StandardCharsets.UTF_8) : "");
            return res;
        }
        if (ShizukuBridge.hasPermission()) {
            JSONObject jo = new JSONObject(ShizukuBridge.execShell(ctx, "head -c " + cap + " " + shellQuote(p)));
            res.put("ok", jo.optInt("exit", -1) == 0);
            res.put("path", p);
            res.put("content", jo.optString("stdout", ""));
            if (jo.optInt("exit", -1) != 0) res.put("error", jo.optString("stderr", ""));
            return res;
        }
        res.put("ok", false);
        res.put("error", "Cannot read file: " + p);
        return res;
    }

    public static JSONObject fileWrite(Context ctx, String path, String content, boolean append) throws Exception {
        JSONObject res = new JSONObject();
        if (path == null || path.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "path is required");
            return res;
        }
        String p = path.trim();
        String data = content != null ? content : "";
        try {
            File f = new File(p);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (FileOutputStream fos = new FileOutputStream(f, append)) {
                fos.write(data.getBytes(StandardCharsets.UTF_8));
            }
            res.put("ok", true);
            res.put("path", p);
            res.put("bytes", data.getBytes(StandardCharsets.UTF_8).length);
            return res;
        } catch (Exception e) {
            if (ShizukuBridge.hasPermission()) {
                String op = append ? ">>" : ">";
                String b64 = android.util.Base64.encodeToString(data.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
                JSONObject jo = new JSONObject(ShizukuBridge.execShell(
                        ctx, "printf '%s' " + shellQuote(b64) + " | base64 -d " + op + " " + shellQuote(p)));
                res.put("ok", jo.optInt("exit", -1) == 0);
                res.put("path", p);
                if (jo.optInt("exit", -1) != 0) res.put("error", jo.optString("stderr", ""));
                return res;
            }
            res.put("ok", false);
            res.put("error", e.toString());
            return res;
        }
    }

    public static JSONObject sendBroadcast(Context ctx, String action, String pkg, JSONObject extras) throws Exception {
        JSONObject res = new JSONObject();
        if (action == null || action.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "action is required");
            return res;
        }
        String act = action.trim();
        if (ShizukuBridge.hasPermission()) {
            StringBuilder cmd = new StringBuilder("am broadcast -a ").append(shellQuote(act));
            if (pkg != null && !pkg.trim().isEmpty()) {
                cmd.append(" -p ").append(shellQuote(pkg.trim()));
            }
            if (extras != null) {
                Iterator<String> keys = extras.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    Object v = extras.opt(k);
                    if (v instanceof Boolean) {
                        cmd.append(" --ez ").append(shellQuote(k)).append(" ").append(v);
                    } else if (v instanceof Integer) {
                        cmd.append(" --ei ").append(shellQuote(k)).append(" ").append(v);
                    } else if (v instanceof Long) {
                        cmd.append(" --el ").append(shellQuote(k)).append(" ").append(v);
                    } else if (v != null) {
                        cmd.append(" --es ").append(shellQuote(k)).append(" ").append(shellQuote(v.toString()));
                    }
                }
            }
            JSONObject jo = new JSONObject(ShizukuBridge.execShell(ctx, cmd.toString()));
            res.put("ok", jo.optInt("exit", -1) == 0);
            res.put("stdout", jo.optString("stdout", "").trim());
            if (jo.optInt("exit", -1) != 0) res.put("error", jo.optString("stderr", ""));
            return res;
        }
        Intent intent = new Intent(act);
        if (pkg != null && !pkg.trim().isEmpty()) {
            intent.setPackage(pkg.trim());
        }
        if (extras != null) {
            Iterator<String> keys = extras.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object v = extras.opt(k);
                if (v instanceof Boolean) intent.putExtra(k, (Boolean) v);
                else if (v instanceof Integer) intent.putExtra(k, (Integer) v);
                else if (v instanceof Long) intent.putExtra(k, (Long) v);
                else if (v != null) intent.putExtra(k, v.toString());
            }
        }
        ctx.sendBroadcast(intent);
        res.put("ok", true);
        return res;
    }

    public static JSONObject getBluetoothDevices(Context ctx, boolean connectedOnly) throws Exception {
        return getBluetoothDevices(ctx, connectedOnly, false, 4000L);
    }

    public static JSONObject getBluetoothDevices(Context ctx, boolean connectedOnly, boolean scanNearby, long scanMs) throws Exception {
        JSONObject res = new JSONObject();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ensurePermission(ctx, Manifest.permission.BLUETOOTH_CONNECT);
            if (scanNearby) {
                ensurePermission(ctx, Manifest.permission.BLUETOOTH_SCAN);
            }
            if (ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                res.put("ok", false);
                res.put("error", "BLUETOOTH_CONNECT permission not granted");
                return res;
            }
        }
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            res.put("ok", false);
            res.put("error", "BluetoothAdapter unavailable");
            return res;
        }
        res.put("enabled", adapter.isEnabled());
        JSONArray arr = new JSONArray();
        java.util.Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded != null) {
            for (BluetoothDevice d : bonded) {
                boolean connected = false;
                try {
                    Object v = BluetoothDevice.class.getMethod("isConnected").invoke(d);
                    connected = Boolean.TRUE.equals(v);
                } catch (Throwable ignored) {
                }
                if (connectedOnly && !connected) continue;
                JSONObject o = new JSONObject();
                o.put("name", d.getName() != null ? d.getName() : "");
                o.put("address", d.getAddress() != null ? d.getAddress() : "");
                o.put("connected", connected);
                o.put("bond_state", d.getBondState());
                o.put("type", d.getType());
                arr.put(o);
            }
        }
        res.put("ok", true);
        res.put("count", arr.length());
        res.put("devices", arr);

        if (scanNearby && adapter.isEnabled()) {
            ensurePermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION);
            java.util.Map<String, JSONObject> foundMap = new java.util.concurrent.ConcurrentHashMap<>();
            android.content.BroadcastReceiver receiver = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (BluetoothDevice.ACTION_FOUND.equals(intent.getAction())) {
                        BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                        short rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE);
                        if (dev != null && dev.getAddress() != null) {
                            try {
                                JSONObject o = new JSONObject();
                                o.put("name", dev.getName() != null ? dev.getName() : "");
                                o.put("address", dev.getAddress());
                                o.put("rssi_dbm", rssi);
                                o.put("bond_state", dev.getBondState());
                                foundMap.put(dev.getAddress(), o);
                            } catch (Exception ignored) {
                            }
                        }
                    }
                }
            };
            android.content.IntentFilter filter = new android.content.IntentFilter(BluetoothDevice.ACTION_FOUND);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.getApplicationContext().registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
                } else {
                    ctx.getApplicationContext().registerReceiver(receiver, filter);
                }
                if (adapter.isDiscovering()) adapter.cancelDiscovery();
                adapter.startDiscovery();
                long wait = Math.max(1500L, Math.min(10_000L, scanMs > 0 ? scanMs : 4000L));
                Thread.sleep(wait);
            } catch (Throwable ignored) {
            } finally {
                try { adapter.cancelDiscovery(); } catch (Throwable ignored) {}
                try { ctx.getApplicationContext().unregisterReceiver(receiver); } catch (Throwable ignored) {}
            }
            JSONArray nearby = new JSONArray();
            for (JSONObject o : foundMap.values()) nearby.put(o);
            res.put("nearby_devices", nearby);
        }
        return res;
    }

    public static JSONObject bluetoothAction(Context ctx, String address, String action) throws Exception {
        JSONObject res = new JSONObject();
        if (address == null || address.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "address (MAC) is required");
            return res;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ensurePermission(ctx, Manifest.permission.BLUETOOTH_CONNECT);
            if (ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                res.put("ok", false);
                res.put("error", "BLUETOOTH_CONNECT permission not granted");
                return res;
            }
        }
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            res.put("ok", false);
            res.put("error", "Bluetooth is unavailable or disabled");
            return res;
        }
        String mac = address.trim().toUpperCase(Locale.US);
        String act = action != null ? action.trim().toLowerCase(Locale.ROOT) : "connect";
        BluetoothDevice device = adapter.getRemoteDevice(mac);
        res.put("address", mac);
        res.put("action", act);

        if ("pair".equals(act)) {
            boolean started = device.createBond();
            res.put("ok", started);
            return res;
        }
        if ("unpair".equals(act)) {
            try {
                Object v = BluetoothDevice.class.getMethod("removeBond").invoke(device);
                res.put("ok", Boolean.TRUE.equals(v));
            } catch (Throwable t) {
                res.put("ok", false);
                res.put("error", t.toString());
            }
            return res;
        }
        if ("connect".equals(act) || "disconnect".equals(act)) {
            boolean doConnect = "connect".equals(act);
            boolean a2dpOk = invokeBtProfile(ctx, adapter, BluetoothProfile.A2DP, device, doConnect);
            boolean hfpOk = invokeBtProfile(ctx, adapter, BluetoothProfile.HEADSET, device, doConnect);
            res.put("ok", a2dpOk || hfpOk);
            res.put("a2dp", a2dpOk);
            res.put("headset", hfpOk);
            if (!a2dpOk && !hfpOk) {
                res.put("error", "Profile " + act + " not permitted or unsupported on this Android version");
            }
            return res;
        }
        res.put("ok", false);
        res.put("error", "Unsupported action: " + act + " (use pair|unpair|connect|disconnect)");
        return res;
    }

    private static boolean invokeBtProfile(Context ctx, BluetoothAdapter adapter, int profile, BluetoothDevice device, boolean connect) {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Boolean> result = new AtomicReference<>(false);
        BluetoothProfile.ServiceListener sl = new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int p, BluetoothProfile proxy) {
                try {
                    String methodName = connect ? "connect" : "disconnect";
                    java.lang.reflect.Method m = proxy.getClass().getMethod(methodName, BluetoothDevice.class);
                    Object v = m.invoke(proxy, device);
                    result.set(Boolean.TRUE.equals(v));
                } catch (Throwable ignored) {
                } finally {
                    adapter.closeProfileProxy(p, proxy);
                    latch.countDown();
                }
            }

            @Override
            public void onServiceDisconnected(int p) {
                latch.countDown();
            }
        };
        if (!adapter.getProfileProxy(ctx.getApplicationContext(), sl, profile)) {
            return false;
        }
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        return Boolean.TRUE.equals(result.get());
    }

    private static void ensurePermission(Context ctx, String perm) {
        if (ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) return;
        if (ShizukuBridge.hasPermission()) {
            ShizukuBridge.execShell(ctx, "pm grant " + ctx.getPackageName() + " " + perm);
        }
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }
}
