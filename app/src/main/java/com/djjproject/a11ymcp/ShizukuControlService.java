package com.djjproject.a11ymcp;

import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.ImageReader;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Display;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Runs inside Shizuku's privileged shell (UID 2000) process via Shizuku.bindUserService.
 */
public class ShizukuControlService extends Binder {
    public static final String DESCRIPTOR = "com.djjproject.a11ymcp.IShizukuControl";
    public static final int TX_EXEC = IBinder.FIRST_CALL_TRANSACTION;
    public static final int TX_CREATE_VD = IBinder.FIRST_CALL_TRANSACTION + 1;
    public static final int TX_SET_SURFACE = IBinder.FIRST_CALL_TRANSACTION + 2;
    public static final int TX_DESTROY_VD = IBinder.FIRST_CALL_TRANSACTION + 3;
    public static final int TX_GET_VD_ID = IBinder.FIRST_CALL_TRANSACTION + 4;
    public static final int TX_MOVE_TO_MAIN = IBinder.FIRST_CALL_TRANSACTION + 5;
    public static final int TX_BACK_VD = IBinder.FIRST_CALL_TRANSACTION + 6;
    public static final int TX_KEY_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 7;
    public static final int TX_PINCH_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 8;
    public static final int TX_MOVE_TO_VD = IBinder.FIRST_CALL_TRANSACTION + 9;
    public static final int TX_SET_PLAY_AUDIO_OP = IBinder.FIRST_CALL_TRANSACTION + 10;
    public static final int TX_GET_PLAY_AUDIO_OP = IBinder.FIRST_CALL_TRANSACTION + 11;
    public static final int TX_GET_CLIPBOARD = IBinder.FIRST_CALL_TRANSACTION + 12;
    public static final int TX_SET_CLIPBOARD = IBinder.FIRST_CALL_TRANSACTION + 13;
    public static final int TX_TOUCH_DISPLAY = IBinder.FIRST_CALL_TRANSACTION + 14;
    public static final int TX_SET_ACTIVE_VD_PKG = IBinder.FIRST_CALL_TRANSACTION + 15;
    public static final int TX_CREATE_EXTRA_VD = IBinder.FIRST_CALL_TRANSACTION + 16;
    public static final int TX_LIST_VDS = IBinder.FIRST_CALL_TRANSACTION + 17;
    public static final int TX_DESTROY_EXTRA_VD = IBinder.FIRST_CALL_TRANSACTION + 18;
    public static final int TX_DESTROY_ALL_VDS = IBinder.FIRST_CALL_TRANSACTION + 19;
    public static final int TX_SET_EXTRA_VD_PKG = IBinder.FIRST_CALL_TRANSACTION + 20;
    public static final int TX_CAPTURE_EXTRA_VD_THUMB = IBinder.FIRST_CALL_TRANSACTION + 21;
    public static final int TX_MOVE_EXTRA_VD_TO_MAIN = IBinder.FIRST_CALL_TRANSACTION + 22;
    public static final int TX_TOUCH_EXTRA_VD_ACTIVITY = IBinder.FIRST_CALL_TRANSACTION + 23;
    public static final int TX_SET_EXTRA_VD_IDLE_TIMEOUT = IBinder.FIRST_CALL_TRANSACTION + 24;
    public static final int TX_SET_EXTRA_VD_SURFACE = IBinder.FIRST_CALL_TRANSACTION + 25;
    public static final int MAX_EXTRA_VDS = 3;
    // Shizuku UserService official destroy transaction (rikka.shizuku.ShizukuProvider.USER_SERVICE_TRANSACTION_destroy)
    public static final int TX_SHIZUKU_DESTROY = 16777114;

    private static final class ExtraVdSession {
        final int displayId;
        final VirtualDisplay virtualDisplay;
        final ImageReader imageReader;
        final Surface surface;
        final String label;
        final int width;
        final int height;
        final int dpi;
        final boolean desktopMode;
        final long createdMs;
        volatile long lastActivityMs;
        volatile String pkg = "";
        volatile int userId = -1;
        volatile String pulledOutPkg = "";
        volatile int pulledOutUserId = -1;
        volatile byte[] lastThumbJpeg = null;
        volatile long lastThumbMs = 0L;
        volatile long thumbRequestedMs = 0L;
        volatile int thumbMaxWidth = 240;
        volatile Surface previewSurface = null;

        ExtraVdSession(
                int displayId,
                VirtualDisplay virtualDisplay,
                ImageReader imageReader,
                Surface surface,
                String label,
                int width,
                int height,
                int dpi,
                boolean desktopMode) {
            this.displayId = displayId;
            this.virtualDisplay = virtualDisplay;
            this.imageReader = imageReader;
            this.surface = surface;
            this.label = label;
            this.width = width;
            this.height = height;
            this.dpi = dpi;
            this.desktopMode = desktopMode;
            this.createdMs = System.currentTimeMillis();
            this.lastActivityMs = this.createdMs;
        }
    }

    private final ConcurrentHashMap<Integer, ExtraVdSession> extraVds = new ConcurrentHashMap<>();
    private final AtomicInteger extraVdSeq = new AtomicInteger(1);
    private android.os.HandlerThread extraVdDrainThread = null;
    private android.os.Handler extraVdDrainHandler = null;
    private volatile int extraVdIdleTimeoutMin = 30;
    private volatile boolean extraVdIdleSweeperScheduled = false;
    private final Runnable extraVdIdleSweeper = new Runnable() {
        @Override
        public void run() {
            extraVdIdleSweeperScheduled = false;
            if (extraVds.isEmpty()) {
                return;
            }
            int timeoutMin = extraVdIdleTimeoutMin;
            if (timeoutMin > 0) {
                long limitMs = timeoutMin * 60_000L;
                long now = System.currentTimeMillis();
                java.util.List<Integer> toClose = new java.util.ArrayList<>();
                for (ExtraVdSession s : extraVds.values()) {
                    if (s == null) continue;
                    // Do not auto-close while the user has pulled its app out to main display
                    if (s.pulledOutPkg != null && !s.pulledOutPkg.isEmpty()) continue;
                    if ((now - s.lastActivityMs) >= limitMs) {
                        toClose.add(s.displayId);
                    }
                }
                for (Integer did : toClose) {
                    ExtraVdSession s = extraVds.get(did);
                    String pkgToRestore = (s != null) ? s.pkg : "";
                    if (destroyExtraVirtualDisplay(did)) {
                        if (pkgToRestore != null && !pkgToRestore.isEmpty()
                                && "ignore".equals(getPlayAudioOpMode(pkgToRestore))) {
                            setPlayAudioOpMode(pkgToRestore, "allow");
                        }
                        android.util.Log.i("ShizukuControl",
                                "Auto-closed idle extra VD #" + did + " after " + timeoutMin + "m");
                    }
                }
            }
            scheduleExtraVdIdleSweeperIfNeeded();
        }
    };

    private synchronized void scheduleExtraVdIdleSweeperIfNeeded() {
        if (extraVds.isEmpty() || extraVdIdleTimeoutMin <= 0 || extraVdIdleSweeperScheduled) {
            return;
        }
        android.os.Handler h = ensureExtraVdDrainHandler();
        if (h != null) {
            extraVdIdleSweeperScheduled = true;
            h.postDelayed(extraVdIdleSweeper, 30_000L);
        }
    }

    private synchronized android.os.Handler ensureExtraVdDrainHandler() {
        if (extraVdDrainThread == null || !extraVdDrainThread.isAlive()) {
            extraVdDrainThread = new android.os.HandlerThread("a11ymcp-vd-drain");
            extraVdDrainThread.setDaemon(true);
            extraVdDrainThread.start();
            extraVdDrainHandler = new android.os.Handler(extraVdDrainThread.getLooper());
        }
        return extraVdDrainHandler;
    }

    private synchronized void stopExtraVdDrainHandlerIfIdle() {
        if (extraVds.isEmpty() && extraVdDrainThread != null) {
            extraVdIdleSweeperScheduled = false;
            try {
                extraVdDrainThread.quitSafely();
            } catch (Throwable ignored) {
            }
            extraVdDrainThread = null;
            extraVdDrainHandler = null;
        }
    }

    private final Context ctx;
    private VirtualDisplay virtualDisplay;
    private Object activeVirtualDevice = null;
    private int virtualDisplayId = -1;
    private int vdWidth = 0;
    private int vdHeight = 0;
    private int vdDpi = 0;
    private boolean vdIsolateFocus = false;
    private boolean vdScreenOffRun = false;
    private String vdBackendRequested = "auto";
    private String vdBackendActive = "legacy";

    // Fast VD guard: IActivityController (exported=true NEW_TASK pre-intercept) + ITaskStackListener (~20ms recovery)
    private volatile String activeVdPkg = "";
    private volatile int activeVdUserId = -1;

    private static String parseSpecPkg(String spec) {
        if (spec == null) return "";
        String s = spec.trim();
        int colon = s.indexOf(':');
        if (colon > 0) {
            String left = s.substring(0, colon).trim();
            boolean digits = !left.isEmpty();
            for (int i = 0; i < left.length(); i++) {
                if (!Character.isDigit(left.charAt(i))) { digits = false; break; }
            }
            if (digits) return s.substring(colon + 1).trim();
        }
        return s;
    }

    private static int parseSpecUserId(String spec) {
        if (spec == null) return -1;
        String s = spec.trim();
        int colon = s.indexOf(':');
        if (colon > 0) {
            String left = s.substring(0, colon).trim();
            if (!left.isEmpty()) {
                try {
                    return Integer.parseInt(left);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return -1;
    }

    private static String encodeSpec(String pkg, int userId) {
        if (pkg == null || pkg.isEmpty()) return "";
        return userId >= 0 ? (userId + ":" + pkg) : pkg;
    }
    private final java.util.concurrent.ExecutorService vdFastExec =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "shizuku-vd-fast"));
    private final java.util.concurrent.ConcurrentHashMap<android.content.ComponentName, Boolean> exportedCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<android.content.ComponentName, Long> relaunchTokens =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<android.content.ComponentName> controllerBypass =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    private volatile Object registeredTaskStackListener = null;
    private volatile boolean activityControllerRegistered = false;
    private volatile long lastFastRecoverMs = 0L;

    public ShizukuControlService(Context context) {
        this.ctx = context;
        new Thread(this::killOtherShizukuInstances, "shizuku-reaper").start();
    }

    private void killOtherShizukuInstances() {
        int myPid = android.os.Process.myPid();
        try {
            String out = execShell("ps -A -o PID,NAME | grep 'com\\.djjproject\\.a11ymcp:shizuku$'");
            String stdout = new JSONObject(out).optString("stdout", "");
            for (String line : stdout.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                String[] parts = trimmed.split("\\s+");
                if (parts.length >= 1) {
                    try {
                        int pid = Integer.parseInt(parts[0]);
                        if (pid > 0 && pid != myPid) {
                            android.os.Process.killProcess(pid);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == INTERFACE_TRANSACTION) {
            reply.writeString(DESCRIPTOR);
            return true;
        }
        switch (code) {
            case TX_EXEC: {
                data.enforceInterface(DESCRIPTOR);
                String cmd = data.readString();
                String res = execShell(cmd);
                reply.writeNoException();
                reply.writeString(res);
                return true;
            }
            case TX_CREATE_VD: {
                data.enforceInterface(DESCRIPTOR);
                int w = data.readInt();
                int h = data.readInt();
                int dpi = data.readInt();
                Surface surface = data.readInt() != 0 ? Surface.CREATOR.createFromParcel(data) : null;
                boolean isolateFocus = data.dataAvail() > 0 && data.readInt() != 0;
                boolean screenOffRun = data.dataAvail() > 0 && data.readInt() != 0;
                String backendMode = data.dataAvail() > 0 ? data.readString() : "auto";
                if (backendMode == null || backendMode.isEmpty()) backendMode = "auto";
                String res = createVirtualDisplay(w, h, dpi, surface, isolateFocus, screenOffRun, backendMode);
                reply.writeNoException();
                reply.writeString(res);
                return true;
            }
            case TX_SET_SURFACE: {
                data.enforceInterface(DESCRIPTOR);
                Surface surface = data.readInt() != 0 ? Surface.CREATOR.createFromParcel(data) : null;
                boolean ok = setSurface(surface);
                reply.writeNoException();
                reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case TX_DESTROY_VD: {
                data.enforceInterface(DESCRIPTOR);
                destroyVirtualDisplay();
                reply.writeNoException();
                return true;
            }
            case TX_GET_VD_ID: {
                data.enforceInterface(DESCRIPTOR);
                reply.writeNoException();
                reply.writeInt(virtualDisplayId);
                return true;
            }
            case TX_MOVE_TO_MAIN: {
                data.enforceInterface(DESCRIPTOR);
                String pkg = data.readString();
                boolean destroyAfter = data.dataAvail() > 0 && data.readInt() != 0;
                String res = moveTopTaskToMain(pkg, destroyAfter);
                reply.writeNoException();
                reply.writeString(res);
                return true;
            }
            case TX_BACK_VD: {
                data.enforceInterface(DESCRIPTOR);
                int targetDid = data.dataAvail() > 0 ? data.readInt() : -1;
                boolean ok = sendBackToVirtualDisplay(targetDid);
                reply.writeNoException();
                reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case TX_KEY_DISPLAY: {
                data.enforceInterface(DESCRIPTOR);
                int dispId = data.readInt();
                int keyCode = data.readInt();
                boolean ok = sendKeyToDisplay(dispId, keyCode);
                reply.writeNoException();
                reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case TX_PINCH_DISPLAY: {
                data.enforceInterface(DESCRIPTOR);
                int dispId = data.readInt();
                float cx = data.readFloat();
                float cy = data.readFloat();
                float startHalf = data.readFloat();
                float endHalf = data.readFloat();
                long durMs = data.readLong();
                boolean ok = sendPinchToDisplay(dispId, cx, cy, startHalf, endHalf, durMs);
                reply.writeNoException();
                reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case TX_TOUCH_DISPLAY: {
                data.enforceInterface(DESCRIPTOR);
                int dispId = data.readInt();
                float x1 = data.readFloat();
                float y1 = data.readFloat();
                float x2 = data.readFloat();
                float y2 = data.readFloat();
                long durMs = data.readLong();
                boolean ok = sendTouchToDisplay(dispId, x1, y1, x2, y2, durMs);
                reply.writeNoException();
                reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case TX_SET_ACTIVE_VD_PKG: {
                data.enforceInterface(DESCRIPTOR);
                String spec = data.readString();
                activeVdPkg = parseSpecPkg(spec);
                activeVdUserId = parseSpecUserId(spec);
                reply.writeNoException();
                reply.writeInt(1);
                return true;
            }
            case TX_MOVE_TO_VD: {
                data.enforceInterface(DESCRIPTOR);
                String pkg = data.readString();
                int targetDisplayId = data.readInt();
                String res = moveTaskToDisplay(pkg, targetDisplayId);
                reply.writeNoException();
                reply.writeString(res);
                return true;
            }
            case TX_SET_PLAY_AUDIO_OP: {
                data.enforceInterface(DESCRIPTOR);
                String pkg = data.readString();
                String mode = data.readString();
                boolean ok = setPlayAudioOpMode(pkg, mode);
                reply.writeNoException();
                reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case TX_GET_PLAY_AUDIO_OP: {
                data.enforceInterface(DESCRIPTOR);
                String pkg = data.readString();
                String mode = getPlayAudioOpMode(pkg);
                reply.writeNoException();
                reply.writeString(mode);
                return true;
            }
            case TX_GET_CLIPBOARD: {
                data.enforceInterface(DESCRIPTOR);
                String jsonOut = getClipboardViaBinder();
                reply.writeNoException();
                reply.writeString(jsonOut);
                return true;
            }
            case TX_SET_CLIPBOARD: {
                data.enforceInterface(DESCRIPTOR);
                String text = data.readString();
                boolean ok = setClipboardViaBinder(text);
                reply.writeNoException();
                reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case TX_CREATE_EXTRA_VD: {
                data.enforceInterface(DESCRIPTOR);
                int w = data.readInt();
                int h = data.readInt();
                int dpi = data.readInt();
                String label = data.readString();
                boolean isolateFocus = data.dataAvail() > 0 && data.readInt() != 0;
                boolean screenOffRun = data.dataAvail() > 0 && data.readInt() != 0;
                boolean desktopMode = data.dataAvail() > 0 && data.readInt() != 0;
                int maxExtra = data.dataAvail() > 0 ? Math.max(1, Math.min(data.readInt(), 8)) : MAX_EXTRA_VDS;
                if (data.dataAvail() > 0) {
                    extraVdIdleTimeoutMin = Math.max(0, Math.min(data.readInt(), 240));
                }
                String res = createExtraVirtualDisplay(w, h, dpi, label, isolateFocus, screenOffRun, desktopMode, maxExtra);
                reply.writeNoException();
                reply.writeString(res);
                return true;
            }
            case TX_LIST_VDS: {
                data.enforceInterface(DESCRIPTOR);
                String res = listVirtualDisplaysJson();
                reply.writeNoException();
                reply.writeString(res);
                return true;
            }
            case TX_DESTROY_EXTRA_VD: {
                data.enforceInterface(DESCRIPTOR);
                int targetId = data.readInt();
                boolean ok = destroyExtraVirtualDisplay(targetId);
                reply.writeNoException();
                reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case TX_DESTROY_ALL_VDS: {
                data.enforceInterface(DESCRIPTOR);
                int closed = destroyAllVirtualDisplays();
                reply.writeNoException();
                reply.writeInt(closed);
                return true;
            }
            case TX_SET_EXTRA_VD_PKG: {
                data.enforceInterface(DESCRIPTOR);
                int targetId = data.readInt();
                String spec = data.readString();
                ExtraVdSession s = extraVds.get(targetId);
                if (s != null) {
                    s.pkg = parseSpecPkg(spec);
                    s.userId = parseSpecUserId(spec);
                    s.lastActivityMs = System.currentTimeMillis();
                    if (!s.pkg.isEmpty()) {
                        s.pulledOutPkg = "";
                        s.pulledOutUserId = -1;
                    }
                }
                reply.writeNoException();
                reply.writeInt(s != null ? 1 : 0);
                return true;
            }
            case TX_CAPTURE_EXTRA_VD_THUMB: {
                data.enforceInterface(DESCRIPTOR);
                int targetId = data.readInt();
                int maxW = data.dataAvail() > 0 ? data.readInt() : 240;
                byte[] jpeg = captureExtraVdThumbnail(targetId, maxW);
                reply.writeNoException();
                reply.writeByteArray(jpeg);
                return true;
            }
            case TX_MOVE_EXTRA_VD_TO_MAIN: {
                data.enforceInterface(DESCRIPTOR);
                int targetId = data.readInt();
                String pkgSpec = data.readString();
                String res = moveExtraVdTaskToMain(targetId, pkgSpec);
                reply.writeNoException();
                reply.writeString(res);
                return true;
            }
            case TX_TOUCH_EXTRA_VD_ACTIVITY: {
                data.enforceInterface(DESCRIPTOR);
                int targetId = data.readInt();
                ExtraVdSession s = extraVds.get(targetId);
                if (s != null) {
                    s.lastActivityMs = System.currentTimeMillis();
                }
                reply.writeNoException();
                reply.writeInt(s != null ? 1 : 0);
                return true;
            }
            case TX_SET_EXTRA_VD_IDLE_TIMEOUT: {
                data.enforceInterface(DESCRIPTOR);
                int minutes = data.readInt();
                extraVdIdleTimeoutMin = Math.max(0, Math.min(minutes, 240));
                scheduleExtraVdIdleSweeperIfNeeded();
                reply.writeNoException();
                reply.writeInt(extraVdIdleTimeoutMin);
                return true;
            }
            case TX_SET_EXTRA_VD_SURFACE: {
                data.enforceInterface(DESCRIPTOR);
                int targetId = data.readInt();
                Surface surf = data.readInt() != 0 ? Surface.CREATOR.createFromParcel(data) : null;
                boolean ok = setExtraVdSurface(targetId, surf);
                reply.writeNoException();
                reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case TX_SHIZUKU_DESTROY: {
                destroyAllVirtualDisplays();
                reply.writeNoException();
                new Thread(() -> {
                    try { Thread.sleep(100L); } catch (InterruptedException ignored) {}
                    System.exit(0);
                }, "shizuku-exit").start();
                return true;
            }
            default:
                return super.onTransact(code, data, reply, flags);
        }
    }

    private String execShell(String cmd) {
        JSONObject obj = new JSONObject();
        try {
            Process p = new ProcessBuilder("sh", "-c", cmd != null ? cmd : "").start();
            String stdout = readAll(p.getInputStream());
            String stderr = readAll(p.getErrorStream());
            int exit = p.waitFor();
            obj.put("ok", exit == 0);
            obj.put("exit", exit);
            obj.put("stdout", stdout);
            obj.put("stderr", stderr);
        } catch (Exception e) {
            try {
                obj.put("ok", false);
                obj.put("exit", -1);
                obj.put("stderr", e.toString());
            } catch (Exception ignored) {
            }
        }
        return obj.toString();
    }

    private String getPlayAudioOpMode(String packageName) {
        if (packageName == null) return "unknown";
        String pkg = packageName.trim().replaceAll("[^a-zA-Z0-9_.]", "");
        if (pkg.isEmpty()) return "unknown";
        try {
            int uid = ctx.getPackageManager().getPackageUid(pkg, 0);
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            IBinder appOpsBinder = (IBinder) smCls.getMethod("getService", String.class)
                    .invoke(null, Context.APP_OPS_SERVICE);
            Class<?> stubCls = Class.forName("com.android.internal.app.IAppOpsService$Stub");
            Object appOps = stubCls.getMethod("asInterface", IBinder.class).invoke(null, appOpsBinder);
            int mode = (Integer) appOps.getClass()
                    .getMethod("checkOperation", int.class, int.class, String.class)
                    .invoke(appOps, 28, uid, pkg);
            if (mode == 0) return "allow";
            if (mode == 1) return "ignore";
            if (mode == 2) return "deny";
            if (mode == 3) return "default";
        } catch (Throwable ignored) {
        }
        try {
            String out = execShell("cmd appops get " + pkg + " PLAY_AUDIO");
            String stdout = new JSONObject(out).optString("stdout", "");
            String parsed = BackgroundMuteManager.parseAppOpsModeOutput(stdout);
            if (!"unknown".equals(parsed)) {
                return parsed;
            }
        } catch (Throwable ignored) {
        }
        return "unknown";
    }

    private boolean setPlayAudioOpMode(String packageName, String mode) {
        if (packageName == null || mode == null) return false;
        if (!"allow".equals(mode) && !"ignore".equals(mode) && !"default".equals(mode)) {
            return false;
        }
        String pkg = packageName.trim().replaceAll("[^a-zA-Z0-9_.]", "");
        if (pkg.isEmpty()) return false;
        boolean unmuting = !"ignore".equals(mode);
        // Use MODE_ALLOWED (0) when unmuting so AudioService immediately unmutes active players.
        int modeInt = unmuting ? 0 : 1;
        String shellMode = unmuting ? "allow" : "ignore";
        try {
            int uid = ctx.getPackageManager().getPackageUid(pkg, 0);
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            IBinder appOpsBinder = (IBinder) smCls.getMethod("getService", String.class)
                    .invoke(null, Context.APP_OPS_SERVICE);
            Class<?> stubCls = Class.forName("com.android.internal.app.IAppOpsService$Stub");
            Object appOps = stubCls.getMethod("asInterface", IBinder.class).invoke(null, appOpsBinder);
            appOps.getClass().getMethod("setMode", int.class, int.class, String.class, int.class)
                    .invoke(appOps, 28, uid, pkg, modeInt);
            if (unmuting) {
                try {
                    appOps.getClass().getMethod("setUidMode", int.class, int.class, int.class)
                            .invoke(appOps, 28, uid, 0);
                } catch (Throwable ignored) {
                }
                int verify = (Integer) appOps.getClass()
                        .getMethod("checkOperation", int.class, int.class, String.class)
                        .invoke(appOps, 28, uid, pkg);
                if (verify != 1) {
                    return true;
                }
            } else {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            String out = execShell("cmd appops set " + pkg + " PLAY_AUDIO " + shellMode);
            boolean ok = new JSONObject(out).optInt("exit", -1) == 0;
            if (unmuting) {
                try {
                    execShell("cmd appops set --uid " + pkg + " PLAY_AUDIO allow");
                } catch (Throwable ignored) {
                }
            }
            return ok;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private synchronized String createVirtualDisplay(int width, int height, int dpi, Surface surface, boolean isolateFocus, boolean screenOffRun, String backendMode) {
        JSONObject obj = new JSONObject();
        try {
            String reqBackend = ("legacy".equals(backendMode) || "vdm".equals(backendMode)) ? backendMode : "auto";
            int reqW = Math.max(360, width);
            int reqH = Math.max(640, height);
            int reqDpi = Math.max(160, dpi);
            if (virtualDisplay != null && virtualDisplayId > 0
                    && vdWidth == reqW && vdHeight == reqH && vdDpi == reqDpi
                    && vdIsolateFocus == isolateFocus && vdScreenOffRun == screenOffRun
                    && vdBackendRequested.equals(reqBackend)) {
                try {
                    virtualDisplay.setSurface(null);
                } catch (Throwable ignored) {
                }
                virtualDisplay.setSurface(surface);
                try {
                    virtualDisplay.resize(reqW, reqH, reqDpi);
                } catch (Throwable ignored) {
                }
                obj.put("ok", true);
                obj.put("reused", true);
                obj.put("backend", vdBackendActive);
                obj.put("display_id", virtualDisplayId);
                obj.put("focus_isolation", configureFocusIsolation(virtualDisplayId, isolateFocus));
                obj.put("ime_policy", hideImeOnDisplay(virtualDisplayId));
                return obj.toString();
            }
            destroyVirtualDisplay();
            boolean desktopMode = width > height;
            if ("vdm".equals(reqBackend)) {
                if (android.os.Build.VERSION.SDK_INT < 34) {
                    obj.put("ok", false);
                    obj.put("backend", "vdm");
                    obj.put("error_code", "vdm_backend_unsupported");
                    obj.put("error", AppLanguage.wrap(ctx).getString(R.string.vdm_backend_unsupported_error));
                    return obj.toString();
                }
                String vdmErr = createViaVdm(reqW, reqH, reqDpi, surface, screenOffRun, desktopMode, isolateFocus, obj);
                if (vdmErr != null) {
                    destroyVirtualDisplay();
                    obj.put("ok", false);
                    obj.put("backend", "vdm");
                    obj.put("error_code", "virtual_display_creation_failed");
                    obj.put("error", AppLanguage.wrap(ctx).getString(R.string.vdm_create_failed_error_fmt, vdmErr));
                    return obj.toString();
                }
                vdBackendRequested = reqBackend;
                vdBackendActive = "vdm";
                vdWidth = reqW;
                vdHeight = reqH;
                vdDpi = reqDpi;
                vdIsolateFocus = isolateFocus;
                vdScreenOffRun = screenOffRun;
                obj.put("backend", vdBackendActive);
                obj.put("desktop_mode", desktopMode);
                obj.put("ok", virtualDisplayId > 0);
                obj.put("display_id", virtualDisplayId);
                return obj.toString();
            }
            // In "auto" mode, prefer Legacy DisplayManager first because Android 14-17 VDM displays
            // can strip VIRTUAL_DISPLAY_FLAG_PUBLIC and return roots_empty in AccessibilityService
            // (especially during screen-off / focus-isolated routines). Explicit "vdm" above still works,
            // and "auto" falls back to VDM below if Legacy creation fails.
            Context dmCtx = ctx;
            try {
                dmCtx = ctx.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY);
            } catch (Exception ignored) {
            }
            DisplayManager dm = (DisplayManager) dmCtx.getSystemService(Context.DISPLAY_SERVICE);
            if (dm == null) {
                obj.put("ok", false);
                obj.put("error", "DisplayManager unavailable");
                return obj.toString();
            }
            int baseFlags = desktopMode ? (1 | 8 | 64 | 128 | 512) : (1 | 8 | 64 | 128);
            int fallbackBase = 1 | 8 | 64 | 128;
            // AOSP DisplayManager hidden flag fallbacks (reflection may be blocked on Android 15/16):
            // TRUSTED (1<<10=1024) is required by DisplayManagerService for ALWAYS_UNLOCKED & OWN_DISPLAY_GROUP.
            int flagTrusted = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_TRUSTED", 1024);
            int flagOwnDisplayGroup = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP", 2048);
            int flagAlwaysUnlocked = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED", 4096);
            int flagOwnFocus = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_OWN_FOCUS", 16384);
            int flagStealDisabled = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED", 65536);

            java.util.List<Integer> baseCandidates = new java.util.ArrayList<>();
            if (isolateFocus) {
                if (android.os.Build.VERSION.SDK_INT >= 34) {
                    if (flagTrusted > 0 && flagStealDisabled > 0 && flagOwnFocus > 0) {
                        baseCandidates.add(baseFlags | flagTrusted | flagStealDisabled | flagOwnFocus);
                        if (desktopMode) {
                            baseCandidates.add(fallbackBase | flagTrusted | flagStealDisabled | flagOwnFocus);
                        }
                    }
                    if (flagTrusted > 0 && flagOwnFocus > 0) {
                        baseCandidates.add(baseFlags | flagTrusted | flagOwnFocus);
                    }
                    if (flagTrusted > 0) {
                        baseCandidates.add(baseFlags | flagTrusted);
                        if (desktopMode) {
                            baseCandidates.add(fallbackBase | flagTrusted);
                        }
                    }
                }
                // Android 13 and below lack OWN_FOCUS/STEAL_TOP_FOCUS_DISABLED: omit TRUSTED unless screenOffRun needs it
            } else {
                if (flagTrusted > 0) {
                    if (flagOwnFocus > 0) {
                        baseCandidates.add(baseFlags | flagTrusted | flagOwnFocus);
                    }
                    baseCandidates.add(baseFlags | flagTrusted);
                    if (desktopMode) {
                        baseCandidates.add(fallbackBase | flagTrusted);
                    }
                }
            }
            baseCandidates.add(baseFlags);
            if (desktopMode) {
                baseCandidates.add(fallbackBase);
            }
            baseCandidates.add(1 | 8);

            java.util.LinkedHashSet<Integer> candidateSet = new java.util.LinkedHashSet<>();
            if (screenOffRun) {
                // Always keep VIRTUAL_DISPLAY_FLAG_PUBLIC (1) so AccessibilityService.getWindowsOnAllDisplays()
                // can see windows and nodes on the virtual display (stripping bit 1 causes roots_empty on Android 13+).
                // Note: the "Public display can't be allowed to show content when locked" WM crash came from
                // calling setShouldShowWithInsecureKeyguard(displayId, true) on a PUBLIC display, which is now skipped.
                int trustedBoth = flagTrusted | flagAlwaysUnlocked | flagOwnDisplayGroup;
                int trustedUnlocked = flagTrusted | flagAlwaysUnlocked;
                int trustedGroup = flagTrusted | flagOwnDisplayGroup;
                for (int c : baseCandidates) {
                    candidateSet.add(c | trustedBoth);
                }
                for (int c : baseCandidates) {
                    candidateSet.add(c | trustedUnlocked);
                }
                for (int c : baseCandidates) {
                    candidateSet.add(c | trustedGroup);
                }
                for (int c : baseCandidates) {
                    candidateSet.add(c | flagOwnDisplayGroup);
                }
            }
            candidateSet.addAll(baseCandidates);
            java.util.List<Integer> candidates = new java.util.ArrayList<>(candidateSet);

            int usedFlags = 0;
            Exception lastErr = null;
            for (int f : candidates) {
                try {
                    virtualDisplay = dm.createVirtualDisplay(
                            "a11ymcp_vd",
                            reqW,
                            reqH,
                            reqDpi,
                            surface,
                            f);
                    if (virtualDisplay != null) {
                        usedFlags = f;
                        break;
                    }
                } catch (Exception e) {
                    lastErr = e;
                }
            }
            if (virtualDisplay == null) {
                if ("auto".equals(reqBackend) && android.os.Build.VERSION.SDK_INT >= 34) {
                    android.util.Log.w("ShizukuControl", "Legacy auto failed (" + lastErr + "), falling back to VDM");
                    String vdmErr = createViaVdm(reqW, reqH, reqDpi, surface, screenOffRun, desktopMode, isolateFocus, obj);
                    if (vdmErr == null && virtualDisplay != null && virtualDisplayId > 0) {
                        vdBackendRequested = reqBackend;
                        vdBackendActive = "vdm";
                        vdWidth = reqW;
                        vdHeight = reqH;
                        vdDpi = reqDpi;
                        vdIsolateFocus = isolateFocus;
                        vdScreenOffRun = screenOffRun;
                        obj.put("backend", vdBackendActive);
                        obj.put("desktop_mode", desktopMode);
                        obj.put("ok", true);
                        obj.put("display_id", virtualDisplayId);
                        return obj.toString();
                    }
                    destroyVirtualDisplay();
                }
                obj.put("ok", false);
                obj.put("error", lastErr != null ? lastErr.toString() : "createVirtualDisplay returned null");
                return obj.toString();
            }
            vdBackendRequested = reqBackend;
            vdBackendActive = "legacy";
            vdWidth = reqW;
            vdHeight = reqH;
            vdDpi = reqDpi;
            vdIsolateFocus = isolateFocus;
            vdScreenOffRun = screenOffRun;
            Display d = virtualDisplay.getDisplay();
            virtualDisplayId = d != null ? d.getDisplayId() : -1;
            if (virtualDisplayId > 0) {
                if (desktopMode) {
                    obj.put("desktop_config", configureDesktopDisplay(virtualDisplayId));
                }
                obj.put("focus_isolation", configureFocusIsolation(virtualDisplayId, isolateFocus));
                if (screenOffRun) {
                    if ((usedFlags & 1) == 0) {
                        obj.put("keyguard_allow", configureKeyguardAllowed(virtualDisplayId));
                    } else {
                        obj.put("keyguard_allow", "skipped_public_display");
                    }
                }
                if (android.os.Build.VERSION.SDK_INT >= 34 || !isolateFocus) {
                    obj.put("ime_policy", hideImeOnDisplay(virtualDisplayId));
                } else {
                    obj.put("ime_policy", "skipped_legacy_isolation");
                }
            }
            obj.put("backend", vdBackendActive);
            obj.put("used_flags", usedFlags);
            obj.put("screen_off_run", screenOffRun);
            obj.put("flag_trusted", flagTrusted);
            obj.put("flag_steal_disabled", flagStealDisabled);
            obj.put("flag_own_focus", flagOwnFocus);
            obj.put("flag_always_unlocked", flagAlwaysUnlocked);
            obj.put("flag_own_display_group", flagOwnDisplayGroup);
            if (virtualDisplayId > 0) {
                obj.put("task_listener", registerVdTaskStackListener());
                obj.put("activity_controller", registerVdActivityController());
            }
            android.util.Log.i("ShizukuControl", "createVirtualDisplay id=" + virtualDisplayId
                    + " usedFlags=" + usedFlags + " screenOffRun=" + screenOffRun
                    + " alwaysUnlocked=" + flagAlwaysUnlocked + " ownGroup=" + flagOwnDisplayGroup);
            obj.put("desktop_mode", desktopMode);
            obj.put("ok", virtualDisplayId > 0);
            obj.put("display_id", virtualDisplayId);
        } catch (Exception e) {
            try {
                obj.put("ok", false);
                obj.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return obj.toString();
    }

    private boolean sendTouchToDisplay(int displayId, float x1, float y1, float x2, float y2, long durationMs) {
        int targetDisplay = displayId >= 0 ? displayId : virtualDisplayId;
        if (targetDisplay < 0) return false;
        try {
            Object im = null;
            try {
                Class<?> img = Class.forName("android.hardware.input.InputManagerGlobal");
                im = img.getMethod("getInstance").invoke(null);
            } catch (Throwable ignored) {
                im = ctx.getSystemService(Context.INPUT_SERVICE);
            }
            if (im == null) return false;
            java.lang.reflect.Method inject = im.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            java.lang.reflect.Method setDisplay = InputEvent.class.getMethod("setDisplayId", int.class);

            MotionEvent.PointerProperties p0 = new MotionEvent.PointerProperties();
            p0.id = 0;
            p0.toolType = MotionEvent.TOOL_TYPE_FINGER;
            MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[] { p0 };

            MotionEvent.PointerCoords c0 = new MotionEvent.PointerCoords();
            c0.x = x1;
            c0.y = y1;
            c0.pressure = 1.0f;
            c0.size = 1.0f;
            MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[] { c0 };

            long downTime = SystemClock.uptimeMillis();
            MotionEvent evDown = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN,
                    1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            setDisplay.invoke(evDown, targetDisplay);
            boolean okDown = Boolean.TRUE.equals(inject.invoke(im, evDown, 0));
            evDown.recycle();
            if (!okDown) return false;

            boolean isTap = (Math.abs(x2 - x1) < 1f && Math.abs(y2 - y1) < 1f);
            long dur = isTap
                    ? Math.max(20L, Math.min(2000L, durationMs > 0 ? durationMs : 40L))
                    : Math.max(50L, Math.min(4000L, durationMs > 0 ? durationMs : 250L));
            if (isTap) {
                try { Thread.sleep(dur); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            } else {
                int steps = Math.max(4, Math.min(60, (int) (dur / 16L)));
                long stepSleep = Math.max(8L, dur / steps);
                for (int i = 1; i <= steps; i++) {
                    float t = i / (float) steps;
                    c0.x = x1 + (x2 - x1) * t;
                    c0.y = y1 + (y2 - y1) * t;
                    long now = SystemClock.uptimeMillis();
                    MotionEvent evMove = MotionEvent.obtain(downTime, now, MotionEvent.ACTION_MOVE,
                            1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
                    setDisplay.invoke(evMove, targetDisplay);
                    inject.invoke(im, evMove, 0);
                    evMove.recycle();
                    try { Thread.sleep(stepSleep); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                }
            }

            c0.x = x2;
            c0.y = y2;
            c0.pressure = 0.0f;
            long upTime = SystemClock.uptimeMillis();
            MotionEvent evUp = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP,
                    1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            setDisplay.invoke(evUp, targetDisplay);
            boolean okUp = Boolean.TRUE.equals(inject.invoke(im, evUp, 0));
            evUp.recycle();
            return okUp;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean sendPinchToDisplay(int displayId, float cx, float cy, float startHalf, float endHalf, long durationMs) {
        int targetDisplay = displayId >= 0 ? displayId : virtualDisplayId;
        if (targetDisplay < 0) return false;
        try {
            Object im = null;
            try {
                Class<?> img = Class.forName("android.hardware.input.InputManagerGlobal");
                im = img.getMethod("getInstance").invoke(null);
            } catch (Throwable ignored) {
                im = ctx.getSystemService(Context.INPUT_SERVICE);
            }
            if (im == null) return false;
            java.lang.reflect.Method inject = im.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            java.lang.reflect.Method setDisplay = InputEvent.class.getMethod("setDisplayId", int.class);

            MotionEvent.PointerProperties p0 = new MotionEvent.PointerProperties();
            p0.id = 0;
            p0.toolType = MotionEvent.TOOL_TYPE_FINGER;
            MotionEvent.PointerProperties p1 = new MotionEvent.PointerProperties();
            p1.id = 1;
            p1.toolType = MotionEvent.TOOL_TYPE_FINGER;
            MotionEvent.PointerProperties[] props1 = new MotionEvent.PointerProperties[] { p0 };
            MotionEvent.PointerProperties[] props2 = new MotionEvent.PointerProperties[] { p0, p1 };

            MotionEvent.PointerCoords c0 = new MotionEvent.PointerCoords();
            c0.pressure = 1.0f;
            c0.size = 1.0f;
            MotionEvent.PointerCoords c1 = new MotionEvent.PointerCoords();
            c1.pressure = 1.0f;
            c1.size = 1.0f;
            MotionEvent.PointerCoords[] coords1 = new MotionEvent.PointerCoords[] { c0 };
            MotionEvent.PointerCoords[] coords2 = new MotionEvent.PointerCoords[] { c0, c1 };

            long downTime = SystemClock.uptimeMillis();
            c0.x = cx - startHalf;
            c0.y = cy;
            c1.x = cx + startHalf;
            c1.y = cy;

            MotionEvent evDown = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 1, props1, coords1, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            setDisplay.invoke(evDown, targetDisplay);
            inject.invoke(im, evDown, 0);
            evDown.recycle();

            MotionEvent evP2Down = MotionEvent.obtain(downTime, downTime + 10, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, props2, coords2, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            setDisplay.invoke(evP2Down, targetDisplay);
            inject.invoke(im, evP2Down, 0);
            evP2Down.recycle();

            int steps = Math.max(8, (int) (Math.max(150L, Math.min(2000L, durationMs)) / 20L));
            long stepSleep = Math.max(10L, durationMs / steps);
            for (int i = 1; i <= steps; i++) {
                float t = i / (float) steps;
                float half = startHalf + (endHalf - startHalf) * t;
                c0.x = cx - half;
                c1.x = cx + half;
                long now = SystemClock.uptimeMillis();
                MotionEvent evMove = MotionEvent.obtain(downTime, now, MotionEvent.ACTION_MOVE, 2, props2, coords2, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
                setDisplay.invoke(evMove, targetDisplay);
                inject.invoke(im, evMove, 0);
                evMove.recycle();
                try { Thread.sleep(stepSleep); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }

            long upTime = SystemClock.uptimeMillis();
            MotionEvent evP2Up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, props2, coords2, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            setDisplay.invoke(evP2Up, targetDisplay);
            inject.invoke(im, evP2Up, 0);
            evP2Up.recycle();

            MotionEvent evUp = MotionEvent.obtain(downTime, upTime + 10, MotionEvent.ACTION_UP, 1, props1, coords1, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            setDisplay.invoke(evUp, targetDisplay);
            inject.invoke(im, evUp, 0);
            evUp.recycle();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean sendKeyToDisplay(int displayId, int keyCode) {
        int targetDisplay = displayId >= 0 ? displayId : virtualDisplayId;
        if (targetDisplay < 0) {
            return false;
        }
        try {
            Object im = null;
            try {
                Class<?> img = Class.forName("android.hardware.input.InputManagerGlobal");
                im = img.getMethod("getInstance").invoke(null);
            } catch (Throwable ignored) {
                im = ctx.getSystemService(Context.INPUT_SERVICE);
            }
            if (im != null) {
                java.lang.reflect.Method inject = im.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
                java.lang.reflect.Method setDisplay = InputEvent.class.getMethod("setDisplayId", int.class);
                long now = SystemClock.uptimeMillis();
                KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0);
                KeyEvent up = new KeyEvent(now, now + 20, KeyEvent.ACTION_UP, keyCode, 0);
                setDisplay.invoke(down, targetDisplay);
                setDisplay.invoke(up, targetDisplay);
                boolean okDown = Boolean.TRUE.equals(inject.invoke(im, down, 0));
                boolean okUp = Boolean.TRUE.equals(inject.invoke(im, up, 0));
                if (okDown && okUp) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            String cmd = targetDisplay > 0
                    ? "input -d " + targetDisplay + " keyevent " + keyCode
                    : "input keyevent " + keyCode;
            String out = execShell(cmd);
            return new JSONObject(out).optInt("exit", -1) == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean sendBackToVirtualDisplay(int requestedDisplayId) {
        int targetDid = requestedDisplayId > 0 ? requestedDisplayId : virtualDisplayId;
        if (targetDid <= 0) {
            return false;
        }
        // 1. Primary: inject KEYCODE_BACK with explicit displayId via InputManagerGlobal / InputManager
        try {
            Object im = null;
            try {
                Class<?> img = Class.forName("android.hardware.input.InputManagerGlobal");
                im = img.getMethod("getInstance").invoke(null);
            } catch (Throwable ignored) {
                im = ctx.getSystemService(Context.INPUT_SERVICE);
            }
            if (im != null) {
                java.lang.reflect.Method inject = im.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
                java.lang.reflect.Method setDisplay = InputEvent.class.getMethod("setDisplayId", int.class);
                long now = SystemClock.uptimeMillis();
                KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0);
                KeyEvent up = new KeyEvent(now, now + 20, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0);
                setDisplay.invoke(down, targetDid);
                setDisplay.invoke(up, targetDid);
                boolean okDown = Boolean.TRUE.equals(inject.invoke(im, down, 0));
                boolean okUp = Boolean.TRUE.equals(inject.invoke(im, up, 0));
                if (okDown && okUp) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        // 2. Fallback: shell input -d <targetDid> keyevent 4
        try {
            String out = execShell("input -d " + targetDid + " keyevent " + KeyEvent.KEYCODE_BACK);
            if (new JSONObject(out).optInt("exit", -1) == 0) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        // 3. Fallback: edge-swipe only if device is using gesture navigation (navigation_mode == 2)
        try {
            int navMode = Settings.Secure.getInt(ctx.getContentResolver(), "navigation_mode", 0);
            if (navMode == 2) {
                ExtraVdSession ex = extraVds.get(targetDid);
                int h = (ex != null && ex.height > 0) ? ex.height : vdHeight;
                int midY = h > 0 ? h / 2 : 780;
                String out = execShell("input -d " + targetDid + " swipe 8 " + midY + " 280 " + midY + " 180");
                return new JSONObject(out).optInt("exit", -1) == 0;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static int getStaticIntField(Class<?> cls, String name, int defVal) {
        try {
            java.lang.reflect.Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable ignored) {
            return defVal;
        }
    }

    private static String configureDesktopDisplay(int displayId) {
        StringBuilder sb = new StringBuilder();
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object iwm = wmg.getMethod("getWindowManagerService").invoke(null);
            if (iwm == null) {
                return "iwm_null";
            }
            try {
                // 5 = WindowConfiguration.WINDOWING_MODE_FREEFORM
                iwm.getClass().getMethod("setDisplayWindowingMode", int.class, int.class).invoke(iwm, displayId, 5);
                sb.append("winMode=5;");
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                sb.append("winModeErr=").append(cause.getClass().getSimpleName()).append(";");
            }
            try {
                iwm.getClass().getMethod("setShouldShowSystemDecors", int.class, boolean.class).invoke(iwm, displayId, true);
                sb.append("sysDecors=true;");
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                sb.append("sysDecorsErr=").append(cause.getClass().getSimpleName()).append(";");
            }
            try {
                iwm.getClass().getMethod("setIsHomeSupported", int.class, boolean.class).invoke(iwm, displayId, true);
                sb.append("home=true;");
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                sb.append("homeErr=").append(cause.getClass().getSimpleName()).append(";");
            }
        } catch (Throwable t) {
            sb.append("err:").append(t.getClass().getSimpleName());
        }
        String res = sb.toString();
        android.util.Log.i("ShizukuControl", "configureDesktopDisplay(" + displayId + ") -> " + res);
        return res;
    }

    private static String configureKeyguardAllowed(int displayId) {
        StringBuilder sb = new StringBuilder();
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object iwm = wmg.getMethod("getWindowManagerService").invoke(null);
            if (iwm == null) return "iwm_null";
            try {
                iwm.getClass().getMethod("setShouldShowWithInsecureKeyguard", int.class, boolean.class)
                        .invoke(iwm, displayId, true);
                sb.append("insecureKeyguard=true;");
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                sb.append("insecureKeyguardErr=").append(cause.getClass().getSimpleName()).append(";");
            }
        } catch (Throwable t) {
            sb.append("err:").append(t.getClass().getSimpleName());
        }
        String res = sb.toString();
        android.util.Log.i("ShizukuControl", "configureKeyguardAllowed(" + displayId + ") -> " + res);
        return res;
    }

    private static String configureFocusIsolation(int displayId, boolean isolate) {
        StringBuilder sb = new StringBuilder();
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object iwm = wmg.getMethod("getWindowManagerService").invoke(null);
            if (iwm == null) {
                return "iwm_null";
            }
            try {
                iwm.getClass().getMethod("setDontMoveToTop", int.class, boolean.class)
                        .invoke(iwm, displayId, isolate);
                sb.append("dontMoveToTop=").append(isolate).append(";");
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                sb.append("dontMoveErr=").append(cause.getClass().getSimpleName()).append(";");
            }
            try {
                iwm.getClass().getMethod("setCanStealTopFocus", int.class, boolean.class)
                        .invoke(iwm, displayId, !isolate);
                sb.append("canStealTopFocus=").append(!isolate).append(";");
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                sb.append("canStealErr=").append(cause.getClass().getSimpleName()).append(";");
            }
        } catch (Throwable t) {
            sb.append("err:").append(t.getClass().getSimpleName());
        }
        String res = sb.toString();
        android.util.Log.i("ShizukuControl", "configureFocusIsolation(" + displayId + "," + isolate + ") -> " + res);
        return res;
    }

    private static void ensureMainDisplayIme() {
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object iwm = wmg.getMethod("getWindowManagerService").invoke(null);
            if (iwm == null) return;
            try {
                // 0 = WindowManager.DISPLAY_IME_POLICY_LOCAL
                iwm.getClass().getMethod("setDisplayImePolicy", int.class, int.class).invoke(iwm, 0, 0);
            } catch (Throwable ignored) {
            }
            try {
                iwm.getClass().getMethod("setShouldShowIme", int.class, boolean.class).invoke(iwm, 0, true);
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    private static String hideImeOnDisplay(int displayId) {
        StringBuilder sb = new StringBuilder();
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object iwm = wmg.getMethod("getWindowManagerService").invoke(null);
            if (iwm == null) {
                return "iwm_null";
            }
            try {
                // 2 = WindowManager.DISPLAY_IME_POLICY_HIDE
                iwm.getClass().getMethod("setDisplayImePolicy", int.class, int.class).invoke(iwm, displayId, 2);
                sb.append("policy=2;");
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                sb.append("policyErr=").append(cause.getClass().getSimpleName()).append(":").append(cause.getMessage()).append(";");
            }
            try {
                iwm.getClass().getMethod("setShouldShowIme", int.class, boolean.class).invoke(iwm, displayId, false);
                sb.append("shouldShow=false;");
            } catch (Throwable t) {
                Throwable cause = t.getCause() != null ? t.getCause() : t;
                sb.append("shouldShowErr=").append(cause.getClass().getSimpleName()).append(";");
            }
        } catch (Throwable t) {
            sb.append("err:").append(t.getClass().getSimpleName()).append(":").append(t.getMessage());
        }
        String res = sb.toString();
        android.util.Log.i("ShizukuControl", "hideImeOnDisplay(" + displayId + ") -> " + res);
        return res;
    }

    private synchronized boolean setSurface(Surface surface) {
        if (virtualDisplay == null) return false;
        if (surface != null) {
            try {
                virtualDisplay.setSurface(null);
            } catch (Throwable ignored) {
            }
        }
        virtualDisplay.setSurface(surface);
        if (surface != null && vdWidth > 0 && vdHeight > 0 && vdDpi > 0) {
            try {
                virtualDisplay.resize(vdWidth, vdHeight, vdDpi);
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    private static final String SHELL_CDM_MAC = "02:a1:10:00:00:01";
    private static final String SHELL_CDM_PROFILE = "android.app.role.COMPANION_DEVICE_APP_STREAMING";

    private int parseShellCompanionAssociationId(String listStdout) {
        if (listStdout == null || listStdout.isEmpty()) return 0;
        for (String line : listStdout.split("\n")) {
            if (!line.contains("mPackageName='com.android.shell'")) continue;
            if (line.contains("mRevoked=true")) continue;
            if (!line.contains(SHELL_CDM_PROFILE)) continue;
            int idx = line.indexOf("mId=");
            if (idx < 0) continue;
            int start = idx + 4;
            int end = start;
            while (end < line.length() && Character.isDigit(line.charAt(end))) end++;
            if (end > start) {
                try {
                    int id = Integer.parseInt(line.substring(start, end));
                    if (id > 0) return id;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return 0;
    }

    private int ensureShellCompanionAssociationId() {
        try {
            String out = new JSONObject(execShell("cmd companiondevice list 0")).optString("stdout", "");
            int existing = parseShellCompanionAssociationId(out);
            if (existing > 0) return existing;
            execShell("cmd companiondevice associate 0 com.android.shell " + SHELL_CDM_MAC + " " + SHELL_CDM_PROFILE + " true");
            String out2 = new JSONObject(execShell("cmd companiondevice list 0")).optString("stdout", "");
            int created = parseShellCompanionAssociationId(out2);
            if (created > 0) return created;
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private String createViaVdm(int reqW, int reqH, int reqDpi, Surface surface, boolean screenOffRun, boolean desktopMode, boolean isolateFocus, JSONObject obj) {
        try {
            Context vdmCtx = ctx;
            try {
                vdmCtx = ctx.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY);
            } catch (Exception ignored) {
            }
            final android.content.AttributionSource shellAttr =
                    android.os.Build.VERSION.SDK_INT >= 31
                            ? new android.content.AttributionSource.Builder(android.os.Process.myUid())
                                    .setPackageName("com.android.shell")
                                    .build()
                            : null;
            Context safeVdmCtx = new android.content.ContextWrapper(vdmCtx) {
                @Override
                public Context getApplicationContext() {
                    return this;
                }

                @Override
                public String getPackageName() {
                    return "com.android.shell";
                }

                @Override
                public String getOpPackageName() {
                    return "com.android.shell";
                }

                @Override
                public android.content.AttributionSource getAttributionSource() {
                    return shellAttr != null ? shellAttr : super.getAttributionSource();
                }
            };
            Object vdm = null;
            String ctorErr = "";
            try {
                Class<?> smCls = Class.forName("android.os.ServiceManager");
                IBinder vdmBinder = (IBinder) smCls.getMethod("getService", String.class).invoke(null, "virtualdevice");
                if (vdmBinder != null) {
                    Class<?> stubCls = Class.forName("android.companion.virtual.IVirtualDeviceManager$Stub");
                    Object ivdm = stubCls.getMethod("asInterface", IBinder.class).invoke(null, vdmBinder);
                    Class<?> vdmCls = Class.forName("android.companion.virtual.VirtualDeviceManager");
                    for (java.lang.reflect.Constructor<?> c : vdmCls.getDeclaredConstructors()) {
                        Class<?>[] pt = c.getParameterTypes();
                        if (pt.length == 2 && pt[1].isAssignableFrom(Context.class) && pt[0].isInstance(ivdm)) {
                            c.setAccessible(true);
                            vdm = c.newInstance(ivdm, safeVdmCtx);
                            break;
                        }
                    }
                    if (vdm == null) {
                        ctorErr = "no matching ctor on " + vdmCls.getName() + " count=" + vdmCls.getDeclaredConstructors().length;
                    }
                } else {
                    ctorErr = "vdmBinder null";
                }
            } catch (Throwable tCtor) {
                Throwable cc = tCtor.getCause() != null ? tCtor.getCause() : tCtor;
                ctorErr = cc.toString();
            }
            if (vdm == null) {
                android.util.Log.w("ShizukuControl", "VDM direct ctor failed: " + ctorErr);
                vdm = ctx.getSystemService("virtualdevice");
            }
            if (vdm == null) {
                vdm = vdmCtx.getSystemService("virtualdevice");
            }
            if (vdm == null) {
                return "VirtualDeviceManager unavailable";
            }
            Class<?> paramsBuilderCls = Class.forName("android.companion.virtual.VirtualDeviceParams$Builder");
            Object pb = paramsBuilderCls.getDeclaredConstructor().newInstance();
            try {
                paramsBuilderCls.getMethod("setName", String.class).invoke(pb, "A11yMCP-VD");
            } catch (Throwable ignored) {
            }
            if (screenOffRun) {
                try {
                    paramsBuilderCls.getMethod("setLockState", int.class).invoke(pb, 1);
                } catch (Throwable ignored) {
                }
            }
            try {
                paramsBuilderCls.getMethod("setDefaultActivityPolicy", int.class).invoke(pb, 0);
            } catch (Throwable ignored) {
            }
            Object params = paramsBuilderCls.getMethod("build").invoke(pb);
            Class<?> paramsCls = Class.forName("android.companion.virtual.VirtualDeviceParams");
            int associationId = ensureShellCompanionAssociationId();
            android.util.Log.i("ShizukuControl", "createViaVdm trying assocId=" + associationId
                    + " vdmPkg=" + safeVdmCtx.getPackageName()
                    + " ctorErr=" + ctorErr);
            Object vdev = vdm.getClass().getMethod("createVirtualDevice", int.class, paramsCls).invoke(vdm, associationId, params);
            if (vdev == null) {
                return "createVirtualDevice returned null (associationId=" + associationId + ")";
            }
            activeVirtualDevice = vdev;

            Class<?> cfgBuilderCls = Class.forName("android.hardware.display.VirtualDisplayConfig$Builder");
            int flagTrusted = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_TRUSTED", 1024);
            int flagOwnGroup = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP", 2048);
            int flagAlwaysUnlocked = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED", 4096);
            int flagOwnFocus = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_OWN_FOCUS", 16384);
            int flagStealDisabled = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED", 65536);
            int baseVdmFlags = 1 | 8 | 64 | 128;
            if (desktopMode) baseVdmFlags |= 512;
            int focusFlags = isolateFocus ? (flagOwnFocus | flagStealDisabled) : 0;
            // Always keep VIRTUAL_DISPLAY_FLAG_PUBLIC (1) so AccessibilityService can track VD windows.
            // Skip setShouldShowWithInsecureKeyguard(true) for PUBLIC displays below to avoid WM crash.
            java.util.LinkedHashSet<Integer> attemptSet = new java.util.LinkedHashSet<>();
            if (screenOffRun) {
                if (focusFlags != 0) {
                    attemptSet.add(baseVdmFlags | flagTrusted | flagAlwaysUnlocked | flagOwnGroup | focusFlags);
                    attemptSet.add(baseVdmFlags | flagTrusted | flagAlwaysUnlocked | flagOwnGroup | flagOwnFocus);
                }
                attemptSet.add(baseVdmFlags | flagTrusted | flagAlwaysUnlocked | flagOwnGroup);
                attemptSet.add(baseVdmFlags | flagTrusted | flagAlwaysUnlocked);
                attemptSet.add(baseVdmFlags | flagTrusted | flagOwnGroup);
                attemptSet.add(baseVdmFlags | flagTrusted);
                attemptSet.add(baseVdmFlags);
            } else {
                if (focusFlags != 0) {
                    attemptSet.add(baseVdmFlags | flagTrusted | flagOwnGroup | focusFlags);
                    attemptSet.add(baseVdmFlags | flagTrusted | flagOwnGroup | flagOwnFocus);
                    attemptSet.add(baseVdmFlags | flagTrusted | focusFlags);
                    attemptSet.add(baseVdmFlags | flagTrusted | flagOwnFocus);
                }
                attemptSet.add(baseVdmFlags | flagTrusted | flagOwnGroup);
                attemptSet.add(baseVdmFlags | flagTrusted);
                attemptSet.add(baseVdmFlags);
            }
            int[] vdmFlagAttempts = new int[attemptSet.size()];
            int idxAttempt = 0;
            for (int fVal : attemptSet) vdmFlagAttempts[idxAttempt++] = fVal;
            Class<?> cfgCls = Class.forName("android.hardware.display.VirtualDisplayConfig");
            java.util.concurrent.Executor directExec = Runnable::run;
            Object vdObj = null;
            int usedVdmFlags = baseVdmFlags;
            Throwable lastVdmErr = null;
            for (int fAttempt : vdmFlagAttempts) {
                try {
                    Object cbAttempt = cfgBuilderCls.getDeclaredConstructor(String.class, int.class, int.class, int.class)
                            .newInstance("a11ymcp_vd", reqW, reqH, reqDpi);
                    if (surface != null) {
                        cfgBuilderCls.getMethod("setSurface", Surface.class).invoke(cbAttempt, surface);
                    }
                    try {
                        cfgBuilderCls.getMethod("setFlags", int.class).invoke(cbAttempt, fAttempt);
                    } catch (Throwable ignored) {
                    }
                    Object cfgAttempt = cfgBuilderCls.getMethod("build").invoke(cbAttempt);
                    vdObj = vdev.getClass().getMethod(
                            "createVirtualDisplay",
                            cfgCls,
                            java.util.concurrent.Executor.class,
                            VirtualDisplay.Callback.class)
                            .invoke(vdev, cfgAttempt, directExec, null);
                    if (vdObj instanceof VirtualDisplay) {
                        usedVdmFlags = fAttempt;
                        break;
                    }
                } catch (Throwable tAttempt) {
                    lastVdmErr = tAttempt;
                }
            }
            if (!(vdObj instanceof VirtualDisplay) && lastVdmErr != null) {
                throw lastVdmErr;
            }
            obj.put("association_id", associationId);
            obj.put("used_flags", usedVdmFlags);
            obj.put("always_unlocked_granted", (usedVdmFlags & flagAlwaysUnlocked) != 0);
            if (!(vdObj instanceof VirtualDisplay)) {
                return "VirtualDevice.createVirtualDisplay returned null";
            }
            virtualDisplay = (VirtualDisplay) vdObj;
            Display d = virtualDisplay.getDisplay();
            virtualDisplayId = d != null ? d.getDisplayId() : -1;
            if (virtualDisplayId <= 0) {
                return "Invalid VirtualDisplay ID";
            }
            android.util.Log.i("ShizukuControl", "createViaVdm id=" + virtualDisplayId
                    + " assocId=" + associationId + " usedFlags=" + usedVdmFlags
                    + " isolateFocus=" + isolateFocus + " screenOffRun=" + screenOffRun);
            if (desktopMode) {
                obj.put("desktop_config", configureDesktopDisplay(virtualDisplayId));
            }
            obj.put("focus_isolation", configureFocusIsolation(virtualDisplayId, isolateFocus));
            if (screenOffRun) {
                if ((usedVdmFlags & 1) == 0) {
                    obj.put("keyguard_allow", configureKeyguardAllowed(virtualDisplayId));
                } else {
                    obj.put("keyguard_allow", "skipped_public_display");
                }
            }
            obj.put("ime_policy", hideImeOnDisplay(virtualDisplayId));
            obj.put("task_listener", registerVdTaskStackListener());
            obj.put("activity_controller", registerVdActivityController());
            return null;
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            return cause.toString();
        }
    }

    private void cleanupOrphanedSplitTasksOnDisplay(int displayId) {
        if (displayId <= 0) return;
        try {
            Class<?> atmCls = Class.forName("android.app.ActivityTaskManager");
            Object iatm = atmCls.getMethod("getService").invoke(null);
            if (iatm == null) return;
            Object rawList = iatm.getClass()
                    .getMethod("getAllRootTaskInfosOnDisplay", int.class)
                    .invoke(iatm, displayId);
            if (!(rawList instanceof java.util.List)) return;

            java.util.Map<String, java.util.List<StackTarget>> byPkg = new java.util.HashMap<>();
            for (Object info : (java.util.List<?>) rawList) {
                if (info == null) continue;
                int taskId = -1;
                try {
                    taskId = info.getClass().getField("taskId").getInt(info);
                } catch (Throwable ignored) {
                    try {
                        taskId = info.getClass().getField("stackId").getInt(info);
                    } catch (Throwable ignored2) {
                    }
                }
                if (taskId <= 0) continue;
                android.content.ComponentName baseCn = null;
                for (String cf : new String[]{"baseActivity", "realActivity", "topActivity"}) {
                    try {
                        Object cn = info.getClass().getField(cf).get(info);
                        if (cn instanceof android.content.ComponentName) {
                            baseCn = (android.content.ComponentName) cn;
                            break;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (baseCn == null) continue;
                String pkg = baseCn.getPackageName();
                if (pkg == null || pkg.isEmpty()
                        || "com.android.systemui".equals(pkg)
                        || "com.djjproject.a11ymcp".equals(pkg)) {
                    continue;
                }
                StackTarget st = new StackTarget();
                st.stackId = taskId;
                st.taskId = taskId;
                st.userId = extractRootTaskUserId(info);
                st.topComponent = baseCn.flattenToShortString();
                String groupKey = (st.userId >= 0 ? (st.userId + ":") : "") + pkg;
                byPkg.computeIfAbsent(groupKey, k -> new java.util.ArrayList<>()).add(st);
            }

            java.lang.reflect.Method removeTaskMethod = null;
            try {
                removeTaskMethod = iatm.getClass().getMethod("removeTask", int.class);
            } catch (Throwable ignored) {
            }

            for (java.util.Map.Entry<String, java.util.List<StackTarget>> entry : byPkg.entrySet()) {
                java.util.List<StackTarget> list = entry.getValue();
                if (list.size() < 2) continue;
                String pkg = entry.getKey();
                java.util.Collections.sort(list, (a, b) -> Integer.compare(a.taskId, b.taskId));
                String launcherComp = "";
                try {
                    android.content.Intent li = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                    if (li != null && li.getComponent() != null) {
                        launcherComp = li.getComponent().flattenToShortString();
                    }
                } catch (Throwable ignored) {
                }
                StackTarget primary = list.get(0);
                if (!launcherComp.isEmpty()) {
                    for (StackTarget st : list) {
                        if (launcherComp.equals(st.topComponent)) {
                            primary = st;
                            break;
                        }
                    }
                }
                for (StackTarget st : list) {
                    if (st.taskId == primary.taskId) continue;
                    if (primary.topComponent.equals(st.topComponent)) continue;
                    boolean removed = false;
                    if (removeTaskMethod != null) {
                        try {
                            removed = Boolean.TRUE.equals(removeTaskMethod.invoke(iatm, st.taskId));
                        } catch (Throwable ignored) {
                        }
                    }
                    if (!removed) {
                        try {
                            JSONObject rm = new JSONObject(execShell("am stack remove " + st.taskId));
                            removed = rm.optInt("exit", -1) == 0;
                        } catch (Throwable ignored) {
                        }
                    }
                    android.util.Log.i("ShizukuControl", "Cleaned orphaned split task " + st.taskId
                            + " (" + st.topComponent + ") for " + pkg + " on display " + displayId
                            + " removed=" + removed);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private String registerVdTaskStackListener() {
        if (registeredTaskStackListener != null) return "already_registered";
        try {
            Class<?> stubCls = Class.forName("android.app.ITaskStackListener$Stub");
            final int txTaskCreated = getStaticIntField(stubCls, "TRANSACTION_onTaskCreated", -1);
            final int txTaskMoved = getStaticIntField(stubCls, "TRANSACTION_onTaskMovedToFront", -1);
            final int txTaskDisplayChanged = getStaticIntField(stubCls, "TRANSACTION_onTaskDisplayChanged", -1);
            final int txTaskStackChanged = getStaticIntField(stubCls, "TRANSACTION_onTaskStackChanged", -1);

            Binder listenerBinder = new Binder() {
                @Override
                protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                    if (code == INTERFACE_TRANSACTION) {
                        reply.writeString("android.app.ITaskStackListener");
                        return true;
                    }
                    if (code == txTaskCreated || code == txTaskMoved
                            || code == txTaskDisplayChanged || code == txTaskStackChanged) {
                        scheduleFastDriftCheck();
                        return true;
                    }
                    // Oneway AIDL callbacks: consume unknown transactions gracefully
                    return true;
                }
            };
            Object listenerIface = stubCls.getMethod("asInterface", IBinder.class).invoke(null, listenerBinder);
            Class<?> listenerCls = Class.forName("android.app.ITaskStackListener");
            Class<?> atmCls = Class.forName("android.app.ActivityTaskManager");
            Object iatm = atmCls.getMethod("getService").invoke(null);
            if (iatm == null || listenerIface == null) return "iatm_null";
            iatm.getClass().getMethod("registerTaskStackListener", listenerCls).invoke(iatm, listenerIface);
            registeredTaskStackListener = listenerIface;
            String info = "ok(created=" + txTaskCreated + ",moved=" + txTaskMoved
                    + ",disp=" + txTaskDisplayChanged + ",stack=" + txTaskStackChanged + ")";
            android.util.Log.i("ShizukuControl", "registerVdTaskStackListener -> " + info);
            return info;
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            android.util.Log.w("ShizukuControl", "registerVdTaskStackListener failed: " + c);
            return "err:" + c.getClass().getSimpleName();
        }
    }

    private void unregisterVdTaskStackListener() {
        Object listener = registeredTaskStackListener;
        registeredTaskStackListener = null;
        if (listener == null) return;
        try {
            Class<?> listenerCls = Class.forName("android.app.ITaskStackListener");
            Class<?> atmCls = Class.forName("android.app.ActivityTaskManager");
            Object iatm = atmCls.getMethod("getService").invoke(null);
            if (iatm != null) {
                iatm.getClass().getMethod("unregisterTaskStackListener", listenerCls).invoke(iatm, listener);
            }
        } catch (Throwable ignored) {
        }
    }

    private void scheduleFastDriftCheck() {
        final int vdId = virtualDisplayId;
        final String pkg = activeVdPkg;
        final int uid = activeVdUserId;
        if (vdId <= 0 || pkg == null || pkg.isEmpty()) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastFastRecoverMs < 180L) return;
        lastFastRecoverMs = now;
        vdFastExec.execute(() -> {
            if (virtualDisplayId != vdId || !pkg.equals(activeVdPkg) || uid != activeVdUserId) return;
            try {
                int effUid = uid;
                if (effUid < 0) {
                    java.util.List<StackTarget> onVd = findMatchingRootTasksOnDisplayViaBinder(vdId, pkg, -1);
                    for (StackTarget t : onVd) {
                        if (t.userId >= 0) {
                            effUid = t.userId;
                            break;
                        }
                    }
                }
                java.util.List<StackTarget> escaped = findMatchingRootTasksOnDisplayViaBinder(0, pkg, effUid);
                if (escaped.isEmpty()) return;
                // Only fast-recover if a matching (pkg, userId) task is actually on Display 0
                String mvRes = moveTaskToDisplay(encodeSpec(pkg, effUid), vdId);
                if (new JSONObject(mvRes).optBoolean("ok", false)) {
                    android.util.Log.i("ShizukuControl", "ITaskStackListener fast-recovered "
                            + encodeSpec(pkg, effUid) + " -> display " + vdId);
                }
            } catch (Throwable ignored) {
            }
        });
    }

    private boolean isComponentExportedCached(android.content.ComponentName comp) {
        if (comp == null) return false;
        Boolean cached = exportedCache.get(comp);
        if (cached != null) return cached;
        boolean exp = false;
        try {
            android.content.pm.ActivityInfo ai = ctx.getPackageManager().getActivityInfo(comp, 0);
            exp = ai != null && ai.exported;
        } catch (Throwable ignored) {
        }
        exportedCache.put(comp, exp);
        return exp;
    }

    private String registerVdActivityController() {
        if (activityControllerRegistered) return "already_registered";
        try {
            Class<?> stubCls = Class.forName("android.app.IActivityController$Stub");
            Class<?> ctrlCls = Class.forName("android.app.IActivityController");
            final int txStarting = getStaticIntField(stubCls, "TRANSACTION_activityStarting", IBinder.FIRST_CALL_TRANSACTION);
            final int txResuming = getStaticIntField(stubCls, "TRANSACTION_activityResuming", IBinder.FIRST_CALL_TRANSACTION + 1);
            final int txCrashed = getStaticIntField(stubCls, "TRANSACTION_appCrashed", IBinder.FIRST_CALL_TRANSACTION + 2);
            final int txEarlyAnr = getStaticIntField(stubCls, "TRANSACTION_appEarlyNotResponding", IBinder.FIRST_CALL_TRANSACTION + 3);
            final int txAnr = getStaticIntField(stubCls, "TRANSACTION_appNotResponding", IBinder.FIRST_CALL_TRANSACTION + 4);
            final int txSysAnr = getStaticIntField(stubCls, "TRANSACTION_systemNotResponding", IBinder.FIRST_CALL_TRANSACTION + 5);

            Binder ctrlBinder = new Binder() {
                @Override
                protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                    if (code == INTERFACE_TRANSACTION) {
                        reply.writeString("android.app.IActivityController");
                        return true;
                    }
                    if (code == txStarting) {
                        data.enforceInterface("android.app.IActivityController");
                        android.content.Intent intent = data.readInt() != 0
                                ? android.content.Intent.CREATOR.createFromParcel(data)
                                : null;
                        String pkg = data.readString();
                        boolean allow = onActivityStartingFast(intent, pkg);
                        reply.writeNoException();
                        reply.writeInt(allow ? 1 : 0);
                        return true;
                    }
                    if (code == txResuming || code == txCrashed) {
                        data.enforceInterface("android.app.IActivityController");
                        reply.writeNoException();
                        reply.writeInt(1);
                        return true;
                    }
                    if (code == txEarlyAnr || code == txAnr || code == txSysAnr) {
                        data.enforceInterface("android.app.IActivityController");
                        reply.writeNoException();
                        reply.writeInt(0);
                        return true;
                    }
                    return super.onTransact(code, data, reply, flags);
                }
            };
            Object ctrlIface = stubCls.getMethod("asInterface", IBinder.class).invoke(null, ctrlBinder);
            Class<?> amCls = Class.forName("android.app.ActivityManager");
            Object iam = amCls.getMethod("getService").invoke(null);
            if (iam == null || ctrlIface == null) return "iam_null";
            iam.getClass().getMethod("setActivityController", ctrlCls, boolean.class)
                    .invoke(iam, ctrlIface, false);
            activityControllerRegistered = true;
            String info = "ok(starting=" + txStarting + ")";
            android.util.Log.i("ShizukuControl", "registerVdActivityController -> " + info);
            return info;
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            android.util.Log.w("ShizukuControl", "registerVdActivityController failed: " + c);
            return "err:" + c.getClass().getSimpleName();
        }
    }

    private void unregisterVdActivityController() {
        if (!activityControllerRegistered) return;
        activityControllerRegistered = false;
        try {
            Class<?> ctrlCls = Class.forName("android.app.IActivityController");
            Class<?> amCls = Class.forName("android.app.ActivityManager");
            Object iam = amCls.getMethod("getService").invoke(null);
            if (iam != null) {
                iam.getClass().getMethod("setActivityController", ctrlCls, boolean.class)
                        .invoke(iam, null, false);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Synchronous callback from system_server before ActivityStarter.startActivityUnchecked().
     * NEVER calls getExtras()/putExtra() (preserves app-private Parcelable extras) and NEVER blocks.
     */
    private boolean onActivityStartingFast(android.content.Intent intent, String pkg) {
        final int vdId = virtualDisplayId;
        final String curPkg = activeVdPkg;
        if (vdId <= 0 || intent == null || pkg == null || curPkg == null || curPkg.isEmpty()) {
            return true;
        }
        if (!curPkg.equals(pkg)) {
            return true;
        }
        // Secondary user / work profile (e.g. TwinnDroid u10): never intercept and relaunch as u0;
        // let ITaskStackListener fast-recover the exact userId task instead.
        if (activeVdUserId > 0) {
            return true;
        }
        // Only intercept FLAG_ACTIVITY_NEW_TASK starts (non-startActivityForResult, ApplicationContext launches)
        if ((intent.getFlags() & android.content.Intent.FLAG_ACTIVITY_NEW_TASK) == 0) {
            return true;
        }
        android.content.ComponentName comp = intent.getComponent();
        if (comp == null) {
            return true;
        }
        // Consume one-shot relaunch token so our own VD relaunch passes straight through
        Long tokenExpiry = relaunchTokens.get(comp);
        long now = SystemClock.uptimeMillis();
        if (tokenExpiry != null) {
            relaunchTokens.remove(comp);
            if (now <= tokenExpiry) {
                return true;
            }
        }
        if (controllerBypass.contains(comp)) {
            return true;
        }
        // Pre-check exported flag via cache: exported=false cannot be relaunched by shell (no START_ANY_ACTIVITY)
        if (!isComponentExportedCached(comp)) {
            controllerBypass.add(comp);
            return true;
        }
        // Intercept exported=true NEW_TASK start and relaunch directly onto vdId on worker thread
        relaunchTokens.put(comp, now + 500L);
        final android.content.Intent relaunchIntent = intent;
        final android.content.ComponentName targetComp = comp;
        vdFastExec.execute(() -> {
            try {
                android.app.ActivityOptions opts = android.app.ActivityOptions.makeBasic();
                opts.setLaunchDisplayId(vdId);
                ctx.startActivity(relaunchIntent, opts.toBundle());
                android.util.Log.i("ShizukuControl", "IActivityController redirected "
                        + targetComp.flattenToShortString() + " -> display " + vdId);
            } catch (Throwable t) {
                controllerBypass.add(targetComp);
                android.util.Log.w("ShizukuControl", "IActivityController redirect failed ("
                        + targetComp.flattenToShortString() + "), bypassed: " + t);
            }
        });
        return false;
    }

    private java.util.List<Integer> buildLegacyFlagCandidates(boolean isolateFocus, boolean screenOffRun, boolean desktopMode) {
        int baseFlags = desktopMode ? (1 | 8 | 64 | 128 | 512) : (1 | 8 | 64 | 128);
        int fallbackBase = 1 | 8 | 64 | 128;
        int flagTrusted = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_TRUSTED", 1024);
        int flagOwnDisplayGroup = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP", 2048);
        int flagAlwaysUnlocked = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED", 4096);
        int flagOwnFocus = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_OWN_FOCUS", 16384);
        int flagStealDisabled = getStaticIntField(DisplayManager.class, "VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED", 65536);

        java.util.List<Integer> baseCandidates = new java.util.ArrayList<>();
        if (isolateFocus) {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                if (flagTrusted > 0 && flagStealDisabled > 0 && flagOwnFocus > 0) {
                    baseCandidates.add(baseFlags | flagTrusted | flagStealDisabled | flagOwnFocus);
                    if (desktopMode) {
                        baseCandidates.add(fallbackBase | flagTrusted | flagStealDisabled | flagOwnFocus);
                    }
                }
                if (flagTrusted > 0 && flagOwnFocus > 0) {
                    baseCandidates.add(baseFlags | flagTrusted | flagOwnFocus);
                }
                if (flagTrusted > 0) {
                    baseCandidates.add(baseFlags | flagTrusted);
                    if (desktopMode) {
                        baseCandidates.add(fallbackBase | flagTrusted);
                    }
                }
            }
        } else if (flagTrusted > 0) {
            if (flagOwnFocus > 0) {
                baseCandidates.add(baseFlags | flagTrusted | flagOwnFocus);
            }
            baseCandidates.add(baseFlags | flagTrusted);
            if (desktopMode) {
                baseCandidates.add(fallbackBase | flagTrusted);
            }
        }
        baseCandidates.add(baseFlags);
        if (desktopMode) {
            baseCandidates.add(fallbackBase);
        }
        baseCandidates.add(1 | 8);

        java.util.LinkedHashSet<Integer> candidateSet = new java.util.LinkedHashSet<>();
        if (screenOffRun) {
            int trustedBoth = flagTrusted | flagAlwaysUnlocked | flagOwnDisplayGroup;
            int trustedUnlocked = flagTrusted | flagAlwaysUnlocked;
            int trustedGroup = flagTrusted | flagOwnDisplayGroup;
            for (int c : baseCandidates) candidateSet.add(c | trustedBoth);
            for (int c : baseCandidates) candidateSet.add(c | trustedUnlocked);
            for (int c : baseCandidates) candidateSet.add(c | trustedGroup);
            for (int c : baseCandidates) candidateSet.add(c | flagOwnDisplayGroup);
        }
        candidateSet.addAll(baseCandidates);
        return new java.util.ArrayList<>(candidateSet);
    }

    private synchronized String createExtraVirtualDisplay(
            int width,
            int height,
            int dpi,
            String rawLabel,
            boolean isolateFocus,
            boolean screenOffRun,
            boolean desktopMode,
            int maxExtra) {
        JSONObject obj = new JSONObject();
        ImageReader reader = null;
        VirtualDisplay extraVd = null;
        int effMaxExtra = Math.max(1, Math.min(maxExtra, 8));
        try {
            if (extraVds.size() >= effMaxExtra) {
                obj.put("ok", false);
                obj.put("error", "max_virtual_displays_reached");
                obj.put("max_extra", effMaxExtra);
                obj.put("max_total", effMaxExtra + 1);
                return obj.toString();
            }
            int reqW = Math.max(360, Math.min(width > 0 ? width : 1080, 2560));
            int reqH = Math.max(640, Math.min(height > 0 ? height : 2400, 3840));
            int reqDpi = Math.max(120, Math.min(dpi > 0 ? dpi : 420, 640));
            String safeLabel = (rawLabel != null ? rawLabel.trim() : "").replaceAll("[^A-Za-z0-9_\\-가-힣 ]", "");
            if (safeLabel.length() > 32) safeLabel = safeLabel.substring(0, 32);
            if (safeLabel.isEmpty()) safeLabel = "vd_" + extraVdSeq.getAndIncrement();
            String vdName = "a11ymcp_vd_" + safeLabel;

            Context dmCtx = ctx;
            try {
                dmCtx = ctx.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY);
            } catch (Exception ignored) {
            }
            DisplayManager dm = (DisplayManager) dmCtx.getSystemService(Context.DISPLAY_SERVICE);
            if (dm == null) {
                obj.put("ok", false);
                obj.put("error", "DisplayManager unavailable");
                return obj.toString();
            }

            reader = ImageReader.newInstance(reqW, reqH, PixelFormat.RGBA_8888, 2);
            final java.util.concurrent.atomic.AtomicReference<ExtraVdSession> sessionRef = new java.util.concurrent.atomic.AtomicReference<>();
            reader.setOnImageAvailableListener(r -> {
                android.media.Image img = null;
                try {
                    img = r.acquireLatestImage();
                    ExtraVdSession curS = sessionRef.get();
                    if (img != null && curS != null) {
                        long nowMs = System.currentTimeMillis();
                        boolean wantThumb = (nowMs - curS.thumbRequestedMs) < 4500L
                                && (curS.lastThumbJpeg == null || (nowMs - curS.lastThumbMs) >= 900L);
                        if (wantThumb) {
                            byte[] enc = encodeImageToJpegThumb(img, curS.thumbMaxWidth);
                            if (enc != null && enc.length > 0) {
                                curS.lastThumbJpeg = enc;
                                curS.lastThumbMs = nowMs;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (img != null) {
                        try { img.close(); } catch (Throwable ignored) {}
                    }
                }
            }, ensureExtraVdDrainHandler());
            Surface surf = reader.getSurface();
            java.util.List<Integer> candidates = buildLegacyFlagCandidates(isolateFocus, screenOffRun, desktopMode);
            int usedFlags = 0;
            Exception lastErr = null;
            for (int f : candidates) {
                try {
                    extraVd = dm.createVirtualDisplay(vdName, reqW, reqH, reqDpi, surf, f);
                    if (extraVd != null) {
                        usedFlags = f;
                        break;
                    }
                } catch (Exception e) {
                    lastErr = e;
                }
            }
            if (extraVd == null) {
                reader.close();
                reader = null;
                obj.put("ok", false);
                obj.put("error", lastErr != null ? lastErr.toString() : "createVirtualDisplay returned null");
                return obj.toString();
            }
            Display d = extraVd.getDisplay();
            int did = d != null ? d.getDisplayId() : -1;
            if (did <= 0) {
                extraVd.release();
                reader.close();
                obj.put("ok", false);
                obj.put("error", "invalid_display_id");
                return obj.toString();
            }
            if (desktopMode) {
                configureDesktopDisplay(did);
            }
            configureFocusIsolation(did, isolateFocus);
            if (screenOffRun && (usedFlags & 1) == 0) {
                configureKeyguardAllowed(did);
            }
            if (android.os.Build.VERSION.SDK_INT >= 34 || !isolateFocus) {
                hideImeOnDisplay(did);
            }
            ExtraVdSession session = new ExtraVdSession(did, extraVd, reader, surf, safeLabel, reqW, reqH, reqDpi, desktopMode);
            sessionRef.set(session);
            extraVds.put(did, session);
            scheduleExtraVdIdleSweeperIfNeeded();
            obj.put("ok", true);
            obj.put("display_id", did);
            obj.put("label", safeLabel);
            obj.put("width", reqW);
            obj.put("height", reqH);
            obj.put("dpi", reqDpi);
            obj.put("desktop_mode", desktopMode);
            obj.put("used_flags", usedFlags);
            obj.put("is_primary", false);
            obj.put("active_count", (virtualDisplayId > 0 ? 1 : 0) + extraVds.size());
            obj.put("max_extra", effMaxExtra);
            obj.put("max_total", effMaxExtra + 1);
            android.util.Log.i("ShizukuControl", "createExtraVirtualDisplay id=" + did + " label=" + safeLabel + " activeExtras=" + extraVds.size());
            return obj.toString();
        } catch (Throwable t) {
            if (extraVd != null) {
                try { extraVd.release(); } catch (Throwable ignored) {}
            }
            if (reader != null) {
                try { reader.close(); } catch (Throwable ignored) {}
            }
            try {
                obj.put("ok", false);
                obj.put("error", t.toString());
            } catch (Exception ignored) {}
            return obj.toString();
        }
    }

    private synchronized String listVirtualDisplaysJson() {
        JSONArray arr = new JSONArray();
        try {
            if (virtualDisplayId > 0 && virtualDisplay != null) {
                JSONObject p = new JSONObject();
                p.put("display_id", virtualDisplayId);
                p.put("label", "primary");
                p.put("package", activeVdPkg);
                p.put("user_id", activeVdUserId);
                p.put("width", vdWidth);
                p.put("height", vdHeight);
                p.put("dpi", vdDpi);
                p.put("desktop_mode", vdWidth > vdHeight);
                p.put("is_primary", true);
                arr.put(p);
            }
            for (ExtraVdSession s : extraVds.values()) {
                JSONObject item = new JSONObject();
                item.put("display_id", s.displayId);
                item.put("label", s.label);
                item.put("package", s.pkg);
                item.put("user_id", s.userId);
                item.put("pulled_out_package", s.pulledOutPkg);
                item.put("pulled_out_user_id", s.pulledOutUserId);
                item.put("width", s.width);
                item.put("height", s.height);
                item.put("dpi", s.dpi);
                item.put("desktop_mode", s.desktopMode);
                item.put("is_primary", false);
                item.put("created_ms", s.createdMs);
                item.put("idle_sec", Math.max(0L, (System.currentTimeMillis() - s.lastActivityMs) / 1000L));
                arr.put(item);
            }
        } catch (Exception ignored) {
        }
        return arr.toString();
    }

    private static byte[] encodeImageToJpegThumb(android.media.Image img, int maxWidth) {
        if (img == null) return null;
        android.graphics.Bitmap full = null;
        android.graphics.Bitmap cropped = null;
        android.graphics.Bitmap scaled = null;
        try {
            android.media.Image.Plane[] planes = img.getPlanes();
            if (planes == null || planes.length == 0) return null;
            java.nio.ByteBuffer buf = planes[0].getBuffer();
            if (buf == null) return null;
            buf.rewind();
            int pixelStride = Math.max(1, planes[0].getPixelStride());
            int rowStride = planes[0].getRowStride();
            int imgW = img.getWidth();
            int imgH = img.getHeight();
            if (imgW <= 0 || imgH <= 0) return null;
            int rowPadding = Math.max(0, rowStride - pixelStride * imgW);
            int bmpW = imgW + rowPadding / pixelStride;
            full = android.graphics.Bitmap.createBitmap(bmpW, imgH, android.graphics.Bitmap.Config.ARGB_8888);
            full.copyPixelsFromBuffer(buf);
            cropped = (bmpW != imgW) ? android.graphics.Bitmap.createBitmap(full, 0, 0, imgW, imgH) : full;
            int targetW = Math.max(120, Math.min(maxWidth > 0 ? maxWidth : 240, imgW));
            int targetH = Math.max(120, Math.round((float) imgH * targetW / (float) imgW));
            scaled = (targetW < imgW) ? android.graphics.Bitmap.createScaledBitmap(cropped, targetW, targetH, true) : cropped;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 65, bos);
            return bos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (scaled != null && scaled != cropped && scaled != full) {
                try { scaled.recycle(); } catch (Throwable ignored) {}
            }
            if (cropped != null && cropped != full) {
                try { cropped.recycle(); } catch (Throwable ignored) {}
            }
            if (full != null) {
                try { full.recycle(); } catch (Throwable ignored) {}
            }
        }
    }

    private boolean setExtraVdSurface(int targetDisplayId, Surface surface) {
        ExtraVdSession s = extraVds.get(targetDisplayId);
        if (s == null) {
            if (surface != null) {
                try { surface.release(); } catch (Throwable ignored) {}
            }
            return false;
        }
        synchronized (s) {
            Surface prev = s.previewSurface;
            try {
                if (surface != null && surface.isValid()) {
                    s.virtualDisplay.setSurface(surface);
                    s.previewSurface = surface;
                } else {
                    s.virtualDisplay.setSurface(s.surface);
                    s.previewSurface = null;
                    if (surface != null) {
                        try { surface.release(); } catch (Throwable ignored) {}
                    }
                }
                if (prev != null && prev != s.previewSurface) {
                    try { prev.release(); } catch (Throwable ignored) {}
                }
                return true;
            } catch (Throwable t) {
                try { s.virtualDisplay.setSurface(s.surface); } catch (Throwable ignored) {}
                s.previewSurface = null;
                if (surface != null) {
                    try { surface.release(); } catch (Throwable ignored) {}
                }
                if (prev != null && prev != surface) {
                    try { prev.release(); } catch (Throwable ignored) {}
                }
                return false;
            }
        }
    }

    private byte[] captureExtraVdThumbnail(int targetDisplayId, int maxWidth) {
        ExtraVdSession s = extraVds.get(targetDisplayId);
        if (s == null || s.previewSurface != null) return null;
        int clampedW = Math.max(120, Math.min(maxWidth > 0 ? maxWidth : 240, 480));
        s.thumbMaxWidth = clampedW;
        long now = System.currentTimeMillis();
        s.thumbRequestedMs = now;
        if (s.lastThumbJpeg != null && (now - s.lastThumbMs) < 900L) {
            return s.lastThumbJpeg;
        }
        android.media.Image img = null;
        try {
            img = s.imageReader.acquireLatestImage();
            if (img != null) {
                byte[] enc = encodeImageToJpegThumb(img, clampedW);
                if (enc != null && enc.length > 0) {
                    s.lastThumbJpeg = enc;
                    s.lastThumbMs = System.currentTimeMillis();
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (img != null) {
                try { img.close(); } catch (Throwable ignored) {}
            }
        }
        return s.lastThumbJpeg;
    }

    private String moveExtraVdTaskToMain(int targetDisplayId, String pkgSpec) {
        JSONObject obj = new JSONObject();
        try {
            ExtraVdSession s = extraVds.get(targetDisplayId);
            if (s == null) {
                obj.put("ok", false);
                obj.put("error", "virtual_display_not_found");
                return obj.toString();
            }
            String pkgFilter = parseSpecPkg(pkgSpec);
            int userIdFilter = parseSpecUserId(pkgSpec);
            if (pkgFilter.isEmpty() && s.pkg != null && !s.pkg.isEmpty()) {
                pkgFilter = s.pkg;
                if (userIdFilter < 0) userIdFilter = s.userId;
            }
            int taskId = -1;
            int stackId = -1;
            String movedPkg = pkgFilter;
            int movedUserId = userIdFilter;
            String topComp = "";
            boolean ok = false;

            // 1. Try Binder IActivityTaskManager.getAllRootTaskInfosOnDisplay(targetDisplayId)
            try {
                Class<?> atmCls = Class.forName("android.app.ActivityTaskManager");
                Object iatm = atmCls.getMethod("getService").invoke(null);
                if (iatm != null) {
                    java.util.List<?> infos = (java.util.List<?>) iatm.getClass()
                            .getMethod("getAllRootTaskInfosOnDisplay", int.class)
                            .invoke(iatm, targetDisplayId);
                    if (infos != null) {
                        for (Object info : infos) {
                            if (info == null) continue;
                            String compPkg = "";
                            try {
                                Object topAct = info.getClass().getField("topActivity").get(info);
                                if (topAct instanceof android.content.ComponentName) {
                                    android.content.ComponentName cn = (android.content.ComponentName) topAct;
                                    compPkg = cn.getPackageName();
                                    topComp = cn.flattenToShortString();
                                }
                            } catch (Throwable ignored) {}
                            if (!pkgFilter.isEmpty() && !pkgFilter.equals(compPkg)) {
                                continue;
                            }
                            if ("com.android.systemui".equals(compPkg) || "com.djjproject.a11ymcp".equals(compPkg)) {
                                continue;
                            }
                            int tid = -1;
                            try { tid = info.getClass().getField("taskId").getInt(info); } catch (Throwable ignored) {}
                            if (tid <= 0) {
                                try { tid = info.getClass().getField("stackId").getInt(info); } catch (Throwable ignored) {}
                            }
                            if (tid > 0) {
                                iatm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class)
                                        .invoke(iatm, tid, 0);
                                taskId = tid;
                                stackId = tid;
                                if (!compPkg.isEmpty()) movedPkg = compPkg;
                                int uid = extractRootTaskUserId(info);
                                if (uid >= 0) movedUserId = uid;
                                ok = true;
                                break;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            // 2. Fallback to am stack list + am display move-stack
            if (!ok) {
                String stacks = new JSONObject(execShell("am stack list")).optString("stdout", "");
                StackTarget target = findStackOnDisplay(stacks, targetDisplayId, pkgFilter, false, userIdFilter);
                if (target != null && target.stackId > 0) {
                    stackId = target.stackId;
                    taskId = target.taskId;
                    if (target.topComponent != null && !target.topComponent.isEmpty()) {
                        topComp = target.topComponent;
                        int slash = topComp.indexOf('/');
                        if (slash > 0 && movedPkg.isEmpty()) {
                            movedPkg = topComp.substring(0, slash);
                        }
                    }
                    try {
                        Class<?> atmCls = Class.forName("android.app.ActivityTaskManager");
                        Object iatm = atmCls.getMethod("getService").invoke(null);
                        if (iatm != null) {
                            iatm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class)
                                    .invoke(iatm, stackId, 0);
                            ok = true;
                        }
                    } catch (Throwable ignored) {}
                    if (!ok) {
                        JSONObject mv = new JSONObject(execShell("am display move-stack " + stackId + " 0"));
                        ok = mv.optInt("exit", -1) == 0;
                    }
                }
            }

            if (ok) {
                try { Thread.sleep(100L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                boolean fronted = bringTaskToFront(taskId, stackId);
                if (!fronted && topComp != null && !topComp.isEmpty()) {
                    execShell("am start --display 0 -f 0x10200000 -n " + topComp);
                }
                if (movedPkg != null && !movedPkg.isEmpty()) {
                    s.pulledOutPkg = movedPkg;
                    s.pulledOutUserId = movedUserId;
                    if (movedPkg.equals(s.pkg)) {
                        s.pkg = "";
                    }
                }
                s.lastThumbJpeg = null;
            } else if (movedPkg != null && !movedPkg.isEmpty()) {
                // Fallback launch on Display 0 if task wasn't movable directly
                String userFlag = movedUserId >= 0 ? (" --user " + movedUserId) : "";
                JSONObject st = new JSONObject(execShell(
                        "am start" + userFlag + " --display 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + movedPkg));
                ok = st.optInt("exit", -1) == 0;
                if (ok) {
                    s.pulledOutPkg = movedPkg;
                    s.pulledOutUserId = movedUserId;
                    if (movedPkg.equals(s.pkg)) {
                        s.pkg = "";
                    }
                    s.lastThumbJpeg = null;
                }
            }

            obj.put("ok", ok);
            obj.put("display_id", targetDisplayId);
            obj.put("package", movedPkg != null ? movedPkg : "");
            obj.put("user_id", movedUserId);
            if (!ok) {
                obj.put("error", "No movable task found on display " + targetDisplayId);
            }
        } catch (Throwable t) {
            try {
                obj.put("ok", false);
                obj.put("error", t.toString());
            } catch (Exception ignored) {}
        }
        return obj.toString();
    }

    private synchronized boolean destroyExtraVirtualDisplay(int targetDisplayId) {
        ExtraVdSession s = extraVds.remove(targetDisplayId);
        if (s == null) {
            return false;
        }
        cleanupOrphanedSplitTasksOnDisplay(targetDisplayId);
        try { s.imageReader.setOnImageAvailableListener(null, null); } catch (Throwable ignored) {}
        try { s.virtualDisplay.release(); } catch (Throwable ignored) {}
        Surface prevSurf = s.previewSurface;
        s.previewSurface = null;
        if (prevSurf != null) {
            try { prevSurf.release(); } catch (Throwable ignored) {}
        }
        try { s.imageReader.close(); } catch (Throwable ignored) {}
        stopExtraVdDrainHandlerIfIdle();
        if (virtualDisplayId <= 0 && extraVds.isEmpty()) {
            ensureMainDisplayIme();
        }
        return true;
    }

    private synchronized int destroyAllVirtualDisplays() {
        int count = 0;
        if (virtualDisplayId > 0 || virtualDisplay != null) {
            destroyVirtualDisplay();
            count++;
        }
        java.util.List<Integer> ids = new java.util.ArrayList<>(extraVds.keySet());
        for (Integer id : ids) {
            if (destroyExtraVirtualDisplay(id)) {
                count++;
            }
        }
        return count;
    }

    private synchronized void destroyVirtualDisplay() {
        unregisterVdActivityController();
        unregisterVdTaskStackListener();
        relaunchTokens.clear();
        int closingVdId = virtualDisplayId;
        if (closingVdId > 0) {
            cleanupOrphanedSplitTasksOnDisplay(closingVdId);
        }
        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Exception ignored) {
            }
            virtualDisplay = null;
        }
        if (activeVirtualDevice != null) {
            try {
                activeVirtualDevice.getClass().getMethod("close").invoke(activeVirtualDevice);
            } catch (Throwable ignored) {
            }
            activeVirtualDevice = null;
        }
        virtualDisplayId = -1;
        activeVdPkg = "";
        activeVdUserId = -1;
        vdWidth = 0;
        vdHeight = 0;
        vdDpi = 0;
        if (extraVds.isEmpty()) {
            ensureMainDisplayIme();
        }
    }

    private static int extractRootTaskUserId(Object info) {
        if (info == null) return -1;
        try {
            return info.getClass().getField("userId").getInt(info);
        } catch (Throwable ignored) {
        }
        try {
            Object uidsObj = info.getClass().getField("childTaskUserIds").get(info);
            if (uidsObj instanceof int[]) {
                int[] uids = (int[]) uidsObj;
                if (uids.length > 0) {
                    return uids[uids.length - 1];
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private static java.util.List<StackTarget> findMatchingRootTasksOnDisplayViaBinder(int displayId, String pkgFilter) {
        return findMatchingRootTasksOnDisplayViaBinder(displayId, pkgFilter, -1);
    }

    private static java.util.List<StackTarget> findMatchingRootTasksOnDisplayViaBinder(int displayId, String pkgFilter, int userIdFilter) {
        java.util.List<StackTarget> out = new java.util.ArrayList<>();
        boolean hasFilter = pkgFilter != null && !pkgFilter.isEmpty();
        try {
            Class<?> atmCls = Class.forName("android.app.ActivityTaskManager");
            Object iatm = atmCls.getMethod("getService").invoke(null);
            if (iatm == null) return out;
            Object rawList = null;
            try {
                rawList = iatm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class).invoke(iatm, displayId);
            } catch (Throwable ignored) {
            }
            if (!(rawList instanceof java.util.List)) return out;
            for (Object info : (java.util.List<?>) rawList) {
                if (info == null) continue;
                int taskId = -1;
                try {
                    taskId = info.getClass().getField("taskId").getInt(info);
                } catch (Throwable ignored) {
                    try {
                        taskId = info.getClass().getField("stackId").getInt(info);
                    } catch (Throwable ignored2) {
                    }
                }
                if (taskId <= 0) continue;
                int taskUserId = extractRootTaskUserId(info);
                if (userIdFilter >= 0 && taskUserId >= 0 && taskUserId != userIdFilter) {
                    continue;
                }
                boolean visible = false;
                try {
                    visible = info.getClass().getField("visible").getBoolean(info);
                } catch (Throwable ignored) {
                }
                String topComp = "";
                boolean matched = !hasFilter;
                String[] compFields = new String[] { "topActivity", "baseActivity", "realActivity" };
                for (String cf : compFields) {
                    try {
                        Object cn = info.getClass().getField(cf).get(info);
                        if (cn instanceof android.content.ComponentName) {
                            android.content.ComponentName c = (android.content.ComponentName) cn;
                            if (topComp.isEmpty()) {
                                topComp = c.flattenToShortString();
                            }
                            if (hasFilter && pkgFilter.equals(c.getPackageName())) {
                                matched = true;
                                topComp = c.flattenToShortString();
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (hasFilter && !matched) {
                    try {
                        Object namesObj = info.getClass().getField("childTaskNames").get(info);
                        if (namesObj instanceof String[]) {
                            String prefix = pkgFilter + "/";
                            for (String n : (String[]) namesObj) {
                                if (n != null && (n.startsWith(prefix) || n.equals(pkgFilter))) {
                                    matched = true;
                                    if (topComp.isEmpty()) topComp = n;
                                    break;
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (!matched) continue;
                if (!hasFilter && !visible) continue;
                StackTarget st = new StackTarget();
                st.stackId = taskId;
                st.taskId = taskId;
                st.userId = taskUserId;
                st.visible = visible;
                st.topComponent = topComp;
                out.add(st);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private String moveTaskToDisplay(String pkgSpec, int targetDisplayId) {
        JSONObject obj = new JSONObject();
        try {
            if (targetDisplayId <= 0) {
                obj.put("ok", false);
                obj.put("error", "Invalid target display id");
                return obj.toString();
            }
            String pkgFilter = parseSpecPkg(pkgSpec);
            int targetUserId = parseSpecUserId(pkgSpec);
            boolean hasFilter = pkgFilter != null && !pkgFilter.isEmpty();
            // Multi-user / TwinnDroid guard: if caller did not specify userId, check whether pkgFilter
            // is ALREADY running on targetDisplayId under a specific userId (e.g. u10). If so, lock
            // targetUserId to that userId so we NEVER pull main user (u0) from Display 0 onto the VD!
            if (hasFilter && targetUserId < 0) {
                java.util.List<StackTarget> alreadyOnTarget = findMatchingRootTasksOnDisplayViaBinder(targetDisplayId, pkgFilter, -1);
                for (StackTarget onVd : alreadyOnTarget) {
                    if (onVd.userId >= 0) {
                        targetUserId = onVd.userId;
                        break;
                    }
                }
            }
            java.util.List<StackTarget> targets = findMatchingRootTasksOnDisplayViaBinder(0, pkgFilter, targetUserId);
            if (targets.isEmpty()) {
                String stacks = new JSONObject(execShell("am stack list")).optString("stdout", "");
                StackTarget fallback = findStackOnDisplay(stacks, 0, pkgFilter, hasFilter, targetUserId);
                if (fallback != null && fallback.stackId > 0) {
                    targets.add(fallback);
                }
            }
            if (targets.isEmpty()) {
                obj.put("ok", false);
                obj.put("error", hasFilter
                        ? ("No task found on Display 0 for " + encodeSpec(pkgFilter, targetUserId))
                        : "No task found on Display 0");
                return obj.toString();
            }
            // Sort ascending by stackId so the newest task (e.g. newly launched WebViewActivity)
            // is moved last and lands at the top of targetDisplayId.
            java.util.Collections.sort(targets, (a, b) -> Integer.compare(a.stackId, b.stackId));
            Object iatm = null;
            java.lang.reflect.Method moveMethod = null;
            try {
                Class<?> atmCls = Class.forName("android.app.ActivityTaskManager");
                iatm = atmCls.getMethod("getService").invoke(null);
                if (iatm != null) {
                    moveMethod = iatm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
                }
            } catch (Throwable ignored) {
            }
            boolean anyOk = false;
            StackTarget lastMoved = null;
            int movedCount = 0;
            for (StackTarget target : targets) {
                boolean ok = false;
                if (iatm != null && moveMethod != null) {
                    try {
                        moveMethod.invoke(iatm, target.stackId, targetDisplayId);
                        ok = true;
                    } catch (Throwable ignored) {
                    }
                }
                if (!ok) {
                    JSONObject mv = new JSONObject(execShell("am display move-stack " + target.stackId + " " + targetDisplayId));
                    ok = mv.optInt("exit", -1) == 0;
                }
                if (ok) {
                    anyOk = true;
                    lastMoved = target;
                    movedCount++;
                }
            }
            if (anyOk && lastMoved != null) {
                boolean fronted = bringTaskToFront(lastMoved.taskId, lastMoved.stackId);
                obj.put("fronted", fronted);
                obj.put("task_id", lastMoved.taskId);
                obj.put("user_id", lastMoved.userId);
                obj.put("top_component", lastMoved.topComponent);
                obj.put("moved_count", movedCount);
            }
            obj.put("ok", anyOk);
            obj.put("from_display", 0);
            obj.put("to_display", targetDisplayId);
        } catch (Exception e) {
            try {
                obj.put("ok", false);
                obj.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return obj.toString();
    }

    private String moveTopTaskToMain(String pkgSpec, boolean destroyAfter) {
        JSONObject obj = new JSONObject();
        try {
            if (virtualDisplayId <= 0) {
                obj.put("ok", false);
                obj.put("error", "No active virtual display");
                return obj.toString();
            }
            String pkgFilter = parseSpecPkg(pkgSpec);
            int userIdFilter = parseSpecUserId(pkgSpec);
            String stacks = new JSONObject(execShell("am stack list")).optString("stdout", "");
            StackTarget target = findStackOnDisplay(stacks, virtualDisplayId, pkgFilter, false, userIdFilter);
            if (target == null || target.stackId <= 0) {
                obj.put("ok", false);
                obj.put("error", "No task found on display " + virtualDisplayId);
                return obj.toString();
            }
            boolean ok = false;
            try {
                Class<?> atmCls = Class.forName("android.app.ActivityTaskManager");
                Object iatm = atmCls.getMethod("getService").invoke(null);
                if (iatm != null) {
                    iatm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class)
                            .invoke(iatm, target.stackId, 0);
                    ok = true;
                }
            } catch (Throwable ignored) {
            }
            JSONObject mv = null;
            if (!ok) {
                mv = new JSONObject(execShell("am display move-stack " + target.stackId + " 0"));
                ok = mv.optInt("exit", -1) == 0;
            }
            if (destroyAfter) {
                destroyVirtualDisplay();
            }
            if (ok) {
                try {
                    Thread.sleep(100L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                boolean fronted = bringTaskToFront(target.taskId, target.stackId);
                ensureMainDisplayIme();
                obj.put("fronted", fronted);
                if (!fronted && target.topComponent != null && !target.topComponent.isEmpty()) {
                    execShell("am start --display 0 -f 0x10200000 -n " + target.topComponent);
                    obj.put("fronted_via_start", target.topComponent);
                }
            } else if (target.topComponent != null && !target.topComponent.isEmpty()) {
                JSONObject st = new JSONObject(execShell("am start --display 0 -f 0x10200000 -n " + target.topComponent));
                ok = st.optInt("exit", -1) == 0;
                obj.put("fallback_start", target.topComponent);
            }
            obj.put("ok", ok);
            obj.put("stack_id", target.stackId);
            obj.put("task_id", target.taskId);
            if (target.topComponent != null && !target.topComponent.isEmpty()) {
                obj.put("top_component", target.topComponent);
            }
            if (!ok && mv != null) {
                obj.put("error", mv.optString("stderr", mv.optString("stdout", "")));
            }
        } catch (Exception e) {
            try {
                obj.put("ok", false);
                obj.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return obj.toString();
    }

    private boolean bringTaskToFront(int taskId, int stackId) {
        if (taskId <= 0) {
            return false;
        }
        boolean ok = false;
        try {
            Class<?> amCls = Class.forName("android.app.ActivityManager");
            Object iam = amCls.getMethod("getService").invoke(null);
            if (iam != null) {
                for (java.lang.reflect.Method m : iam.getClass().getMethods()) {
                    if ("moveTaskToFront".equals(m.getName()) && m.getParameterTypes().length == 5) {
                        m.invoke(iam, null, "com.android.shell", taskId, 0, null);
                        ok = true;
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> atmCls = Class.forName("android.app.ActivityTaskManager");
            Object iatm = atmCls.getMethod("getService").invoke(null);
            if (iatm != null) {
                try {
                    iatm.getClass().getMethod("setFocusedTask", int.class).invoke(iatm, taskId);
                    ok = true;
                } catch (Throwable ignored) {
                }
                if (stackId > 0) {
                    try {
                        iatm.getClass().getMethod("setFocusedRootTask", int.class).invoke(iatm, stackId);
                        ok = true;
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return ok;
    }

    private static class StackTarget {
        int stackId = -1;
        int taskId = -1;
        int userId = -1;
        boolean visible = false;
        String topComponent = "";
    }

    private static StackTarget findStackOnDisplay(String stackDump, int displayId, String pkgFilter) {
        return findStackOnDisplay(stackDump, displayId, pkgFilter, false, -1);
    }

    private static StackTarget findStackOnDisplay(String stackDump, int displayId, String pkgFilter, boolean includeInvisible) {
        return findStackOnDisplay(stackDump, displayId, pkgFilter, includeInvisible, -1);
    }

    private static StackTarget findStackOnDisplay(String stackDump, int displayId, String pkgFilter, boolean includeInvisible, int userIdFilter) {
        Pattern rootPat = Pattern.compile("RootTask id=(\\d+).*displayId=(\\d+)");
        Pattern taskPat = Pattern.compile("taskId=(\\d+):\\s*([^\\s]+)");
        Pattern topPat = Pattern.compile("topActivity=ComponentInfo\\{([^}]+)\\}");
        Pattern userPat = Pattern.compile("(?:userId=|\\bu)(\\d+)\\b");
        boolean hasFilter = pkgFilter != null && !pkgFilter.isEmpty();
        int curStack = -1;
        int curDisplay = -1;
        StackTarget visiblePkgMatch = null;
        StackTarget visibleExplicit = null;
        StackTarget visibleAny = null;
        StackTarget invisiblePkgMatch = null;
        StackTarget invisibleFallback = null;
        for (String line : stackDump.split("\n")) {
            Matcher rm = rootPat.matcher(line);
            if (rm.find()) {
                curStack = Integer.parseInt(rm.group(1));
                curDisplay = Integer.parseInt(rm.group(2));
                continue;
            }
            if (curDisplay == displayId && curStack > 0) {
                Matcher tm = taskPat.matcher(line);
                if (tm.find()) {
                    int lineUserId = -1;
                    Matcher um = userPat.matcher(line);
                    if (um.find()) {
                        try {
                            lineUserId = Integer.parseInt(um.group(1));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    if (userIdFilter >= 0 && lineUserId >= 0 && lineUserId != userIdFilter) {
                        continue;
                    }
                    boolean isExplicitlyInvisible = line.contains("visible=false");
                    boolean isExplicitlyVisible = line.contains("visible=true");
                    StackTarget st = new StackTarget();
                    st.stackId = curStack;
                    st.taskId = Integer.parseInt(tm.group(1));
                    st.userId = lineUserId;
                    st.visible = !isExplicitlyInvisible;
                    String rawComp = tm.group(2);
                    int rawSlash = rawComp.indexOf('/');
                    String pkg = rawSlash > 0 ? rawComp.substring(0, rawSlash) : rawComp;
                    st.topComponent = rawComp;
                    Matcher topM = topPat.matcher(line);
                    if (topM.find()) {
                        st.topComponent = topM.group(1);
                    }
                    String topPkg = pkg;
                    int slashIdx = st.topComponent.indexOf('/');
                    if (slashIdx > 0) {
                        topPkg = st.topComponent.substring(0, slashIdx);
                    }
                    boolean pkgMatches = hasFilter && (pkg.equals(pkgFilter) || topPkg.equals(pkgFilter));
                    if (!isExplicitlyInvisible) {
                        if (pkgMatches && visiblePkgMatch == null) {
                            visiblePkgMatch = st;
                        }
                        if (isExplicitlyVisible && visibleExplicit == null) {
                            visibleExplicit = st;
                        }
                        if (visibleAny == null) {
                            visibleAny = st;
                        }
                    } else {
                        if (pkgMatches && invisiblePkgMatch == null) {
                            invisiblePkgMatch = st;
                        }
                        if (invisibleFallback == null) {
                            invisibleFallback = st;
                        }
                    }
                }
            }
        }
        if (hasFilter) {
            // Strictly honor pkgFilter: NEVER fall back to an unrelated foreground app (e.g. chat/launcher on Display 0).
            if (visiblePkgMatch != null) return visiblePkgMatch;
            if (includeInvisible || displayId > 0) return invisiblePkgMatch;
            return null;
        }
        if (visibleExplicit != null) return visibleExplicit;
        if (visibleAny != null) return visibleAny;
        if (displayId > 0 || includeInvisible) {
            return invisibleFallback;
        }
        return null;
    }

    private static String readAll(InputStream is) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) {
            baos.write(buf, 0, n);
        }
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private String getClipboardViaBinder() {
        JSONObject res = new JSONObject();
        try {
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            IBinder cbBinder = (IBinder) smCls.getMethod("getService", String.class).invoke(null, "clipboard");
            if (cbBinder == null) {
                res.put("ok", false);
                res.put("error", "clipboard service binder is null");
                return res.toString();
            }
            Class<?> stubCls = Class.forName("android.content.IClipboard$Stub");
            Object iclip = stubCls.getMethod("asInterface", IBinder.class).invoke(null, cbBinder);
            if (iclip == null) {
                res.put("ok", false);
                res.put("error", "IClipboard interface is null");
                return res.toString();
            }
            android.content.ClipData clip = null;
            Throwable lastErr = null;
            for (java.lang.reflect.Method m : iclip.getClass().getMethods()) {
                if (!"getPrimaryClip".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                Object[] callArgs = new Object[pt.length];
                boolean supported = true;
                int strIdx = 0;
                for (int i = 0; i < pt.length; i++) {
                    if (pt[i] == String.class) {
                        callArgs[i] = (strIdx == 0) ? "com.android.shell" : null;
                        strIdx++;
                    } else if (pt[i] == int.class || pt[i] == Integer.class) {
                        callArgs[i] = 0;
                    } else {
                        supported = false;
                        break;
                    }
                }
                if (!supported) continue;
                try {
                    clip = (android.content.ClipData) m.invoke(iclip, callArgs);
                    lastErr = null;
                    break;
                } catch (Throwable t) {
                    lastErr = (t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null)
                            ? t.getCause() : t;
                }
            }
            if (lastErr != null && clip == null) {
                res.put("ok", false);
                res.put("error", lastErr.toString());
                return res.toString();
            }
            String text = "";
            if (clip != null && clip.getItemCount() > 0) {
                android.content.ClipData.Item item = clip.getItemAt(0);
                if (item != null) {
                    CharSequence cs = item.getText();
                    if (cs == null && ctx != null) {
                        cs = item.coerceToText(ctx);
                    }
                    if (cs != null) text = cs.toString();
                }
            }
            res.put("ok", true);
            res.put("text", text);
            res.put("source", "shizuku_iclipboard");
            return res.toString();
        } catch (Throwable t) {
            try {
                res.put("ok", false);
                res.put("error", t.toString());
            } catch (Exception ignored) {}
            return res.toString();
        }
    }

    private boolean setClipboardViaBinder(String text) {
        try {
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            IBinder cbBinder = (IBinder) smCls.getMethod("getService", String.class).invoke(null, "clipboard");
            if (cbBinder == null) return false;
            Class<?> stubCls = Class.forName("android.content.IClipboard$Stub");
            Object iclip = stubCls.getMethod("asInterface", IBinder.class).invoke(null, cbBinder);
            if (iclip == null) return false;
            android.content.ClipData clip = android.content.ClipData.newPlainText("a11ymcp", text != null ? text : "");
            for (java.lang.reflect.Method m : iclip.getClass().getMethods()) {
                if (!"setPrimaryClip".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length < 2 || pt[0] != android.content.ClipData.class) continue;
                Object[] callArgs = new Object[pt.length];
                callArgs[0] = clip;
                boolean supported = true;
                int strIdx = 0;
                for (int i = 1; i < pt.length; i++) {
                    if (pt[i] == String.class) {
                        callArgs[i] = (strIdx == 0) ? "com.android.shell" : null;
                        strIdx++;
                    } else if (pt[i] == int.class || pt[i] == Integer.class) {
                        callArgs[i] = 0;
                    } else {
                        supported = false;
                        break;
                    }
                }
                if (!supported) continue;
                try {
                    m.invoke(iclip, callArgs);
                    return true;
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return false;
    }
}
