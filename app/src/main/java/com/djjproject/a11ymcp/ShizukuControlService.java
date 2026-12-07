package com.djjproject.a11ymcp;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.Display;
import android.view.Surface;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

    private final Context ctx;
    private VirtualDisplay virtualDisplay;
    private int virtualDisplayId = -1;

    public ShizukuControlService(Context context) {
        this.ctx = context;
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
                String res = createVirtualDisplay(w, h, dpi, surface);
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
                String res = moveTopTaskToMain(pkg);
                reply.writeNoException();
                reply.writeString(res);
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
            obj.put("exit", exit);
            obj.put("stdout", stdout);
            obj.put("stderr", stderr);
        } catch (Exception e) {
            try {
                obj.put("exit", -1);
                obj.put("stderr", e.toString());
            } catch (Exception ignored) {
            }
        }
        return obj.toString();
    }

    private synchronized String createVirtualDisplay(int width, int height, int dpi, Surface surface) {
        JSONObject obj = new JSONObject();
        try {
            destroyVirtualDisplay();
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
            // VIRTUAL_DISPLAY_FLAG_PUBLIC (1) | VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY (8)
            // | VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH (64) | VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT (128)
            // | VIRTUAL_DISPLAY_FLAG_TRUSTED (1024)
            int[] flagCandidates = new int[] {
                1 | 8 | 64 | 128 | 1024,
                1 | 8 | 64 | 128,
                1 | 8
            };
            Exception lastErr = null;
            for (int f : flagCandidates) {
                try {
                    virtualDisplay = dm.createVirtualDisplay(
                            "a11ymcp_vd",
                            Math.max(360, width),
                            Math.max(640, height),
                            Math.max(160, dpi),
                            surface,
                            f);
                    if (virtualDisplay != null) {
                        break;
                    }
                } catch (Exception e) {
                    lastErr = e;
                }
            }
            if (virtualDisplay == null) {
                obj.put("ok", false);
                obj.put("error", lastErr != null ? lastErr.toString() : "createVirtualDisplay returned null");
                return obj.toString();
            }
            Display d = virtualDisplay.getDisplay();
            virtualDisplayId = d != null ? d.getDisplayId() : -1;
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

    private synchronized boolean setSurface(Surface surface) {
        if (virtualDisplay == null) return false;
        virtualDisplay.setSurface(surface);
        return true;
    }

    private synchronized void destroyVirtualDisplay() {
        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Exception ignored) {
            }
            virtualDisplay = null;
        }
        virtualDisplayId = -1;
    }

    private String moveTopTaskToMain(String pkgFilter) {
        JSONObject obj = new JSONObject();
        try {
            if (virtualDisplayId <= 0) {
                obj.put("ok", false);
                obj.put("error", "No active virtual display");
                return obj.toString();
            }
            String stacks = new JSONObject(execShell("am stack list")).optString("stdout", "");
            StackTarget target = findStackOnDisplay(stacks, virtualDisplayId, pkgFilter);
            if (target == null || target.stackId <= 0) {
                obj.put("ok", false);
                obj.put("error", "No task found on display " + virtualDisplayId);
                return obj.toString();
            }
            JSONObject mv = new JSONObject(execShell("am display move-stack " + target.stackId + " 0"));
            boolean ok = mv.optInt("exit", -1) == 0;
            if (!ok && target.topComponent != null && !target.topComponent.isEmpty()) {
                JSONObject st = new JSONObject(execShell("am start --display 0 -f 0x10200000 -n " + target.topComponent));
                ok = st.optInt("exit", -1) == 0;
                obj.put("fallback_start", target.topComponent);
            }
            obj.put("ok", ok);
            obj.put("stack_id", target.stackId);
            obj.put("task_id", target.taskId);
            if (!ok) {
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

    private static class StackTarget {
        int stackId = -1;
        int taskId = -1;
        String topComponent = "";
    }

    private static StackTarget findStackOnDisplay(String stackDump, int displayId, String pkgFilter) {
        Pattern rootPat = Pattern.compile("RootTask id=(\\d+).*displayId=(\\d+)");
        Pattern taskPat = Pattern.compile("taskId=(\\d+):\\s*([^/\\s]+)/([^\\s]+)");
        Pattern topPat = Pattern.compile("topActivity=ComponentInfo\\{([^}]+)\\}");
        int curStack = -1;
        int curDisplay = -1;
        StackTarget fallback = null;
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
                    StackTarget st = new StackTarget();
                    st.stackId = curStack;
                    st.taskId = Integer.parseInt(tm.group(1));
                    String pkg = tm.group(2);
                    st.topComponent = pkg + "/" + tm.group(3);
                    Matcher topM = topPat.matcher(line);
                    if (topM.find()) {
                        st.topComponent = topM.group(1);
                    }
                    if (pkgFilter != null && !pkgFilter.isEmpty() && pkg.equals(pkgFilter)) {
                        return st;
                    }
                    if (fallback == null) {
                        fallback = st;
                    }
                }
            }
        }
        return fallback;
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
}
