package com.djjproject.a11ymcp;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.Parcel;
import android.view.Surface;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import rikka.shizuku.Shizuku;

public class ShizukuBridge {
    private static volatile boolean initialized = false;
    private static volatile IBinder remoteBinder = null;
    private static volatile CountDownLatch bindLatch = null;

    private static final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            remoteBinder = service;
            CountDownLatch l = bindLatch;
            if (l != null) l.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            remoteBinder = null;
        }
    };

    public static synchronized void init() {
        if (initialized) return;
        initialized = true;
        Shizuku.addBinderDeadListener(() -> remoteBinder = null);
    }

    public static boolean isAvailable() {
        init();
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPermission() {
        if (!isAvailable()) return false;
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestPermission(int requestCode) {
        if (!isAvailable()) return;
        try {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(requestCode);
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean isUserServiceBound() {
        return remoteBinder != null && remoteBinder.pingBinder();
    }

    public static synchronized IBinder ensureService(Context ctx) {
        if (isUserServiceBound()) return remoteBinder;
        if (!hasPermission()) return null;
        bindLatch = new CountDownLatch(1);
        try {
            Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                    new ComponentName(ctx.getPackageName(), ShizukuControlService.class.getName()))
                    .daemon(false)
                    .processNameSuffix("shizuku")
                    .debuggable(false)
                    .version(1);
            Shizuku.bindUserService(args, conn);
            bindLatch.await(5, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        }
        return remoteBinder;
    }

    public static String execShell(Context ctx, String cmd) {
        IBinder b = ensureService(ctx);
        if (b == null) return "{\"exit\":-1,\"stderr\":\"Shizuku unavailable or permission denied\"}";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeString(cmd);
            b.transact(ShizukuControlService.TX_EXEC, data, reply, 0);
            reply.readException();
            return reply.readString();
        } catch (Exception e) {
            return "{\"exit\":-1,\"stderr\":\"" + e.toString().replace("\"", "'") + "\"}";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static String createVirtualDisplay(Context ctx, int width, int height, int dpi, Surface surface) {
        IBinder b = ensureService(ctx);
        if (b == null) return "{\"ok\":false,\"error\":\"Shizuku unavailable or permission denied\"}";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeInt(width);
            data.writeInt(height);
            data.writeInt(dpi);
            if (surface != null) {
                data.writeInt(1);
                surface.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            b.transact(ShizukuControlService.TX_CREATE_VD, data, reply, 0);
            reply.readException();
            return reply.readString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"" + e.toString().replace("\"", "'") + "\"}";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean setSurface(Context ctx, Surface surface) {
        IBinder b = ensureService(ctx);
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            if (surface != null) {
                data.writeInt(1);
                surface.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            b.transact(ShizukuControlService.TX_SET_SURFACE, data, reply, 0);
            reply.readException();
            return reply.readInt() == 1;
        } catch (Exception e) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static void destroyVirtualDisplay(Context ctx) {
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder()) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            b.transact(ShizukuControlService.TX_DESTROY_VD, data, reply, 0);
            reply.readException();
        } catch (Exception ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static int getVirtualDisplayId() {
        IBinder b = remoteBinder;
        if (b == null || !b.pingBinder()) return -1;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            b.transact(ShizukuControlService.TX_GET_VD_ID, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } catch (Exception e) {
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static String moveToMainDisplay(Context ctx, String pkgFilter) {
        IBinder b = ensureService(ctx);
        if (b == null) return "{\"ok\":false,\"error\":\"Shizuku unavailable\"}";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShizukuControlService.DESCRIPTOR);
            data.writeString(pkgFilter != null ? pkgFilter : "");
            b.transact(ShizukuControlService.TX_MOVE_TO_MAIN, data, reply, 0);
            reply.readException();
            return reply.readString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"" + e.toString().replace("\"", "'") + "\"}";
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static boolean launchOnVirtualDisplay(Context ctx, String pkg, String activity) {
        int vd = getVirtualDisplayId();
        if (vd <= 0 || pkg == null || pkg.trim().isEmpty()) return false;
        String target = (activity != null && !activity.trim().isEmpty())
                ? "am start --display " + vd + " -n " + pkg.trim() + "/" + activity.trim()
                : "monkey -p " + pkg.trim() + " -c android.intent.category.LAUNCHER 1";
        if (activity == null || activity.trim().isEmpty()) {
            // Resolve launcher activity via cmd package resolve-activity so we can pass --display
            String res = execShell(ctx, "cmd package resolve-activity --brief -c android.intent.category.LAUNCHER " + pkg.trim() + " | tail -n 1");
            try {
                String comp = new JSONObject(res).optString("stdout", "").trim();
                if (comp.contains("/")) {
                    target = "am start --display " + vd + " -n " + comp;
                }
            } catch (Exception ignored) {
            }
        }
        String out = execShell(ctx, target);
        try {
            return new JSONObject(out).optInt("exit", -1) == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
