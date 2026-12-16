package com.djjproject.a11ymcp;

import android.content.Context;
import android.view.Surface;

/**
 * Registry holding the active ShellBackend implementation.
 */
public final class ShellBackendRegistry {
    private static final ShellBackend SHIZUKU_BACKEND = new ShellBackend() {
        @Override
        public String getName() {
            return "shizuku";
        }

        @Override
        public boolean isAvailable() {
            return ShizukuBridge.isAvailable();
        }

        @Override
        public boolean hasPermission() {
            return ShizukuBridge.hasPermission();
        }

        @Override
        public boolean ensureBoundBeforeAction(Context ctx, long timeoutMs) {
            return ShizukuBridge.ensureBoundBeforeAction(ctx, timeoutMs);
        }

        @Override
        public String execShell(Context ctx, String cmd) {
            return ShizukuBridge.execShell(ctx, cmd);
        }

        @Override
        public String createVirtualDisplay(Context ctx, int width, int height, int dpi, Surface surface) {
            return ShizukuBridge.createVirtualDisplay(ctx, width, height, dpi, surface);
        }

        @Override
        public void destroyVirtualDisplay(Context ctx) {
            ShizukuBridge.destroyVirtualDisplay(ctx);
        }

        @Override
        public int getVirtualDisplayId() {
            return ShizukuBridge.getVirtualDisplayId();
        }

        @Override
        public void ensureDisplayAwakeForVd(Context ctx) {
            ShizukuBridge.ensureDisplayAwakeForVd(ctx);
        }
    };

    private static volatile ShellBackend activeBackend = SHIZUKU_BACKEND;

    private ShellBackendRegistry() {
    }

    public static ShellBackend get() {
        return activeBackend;
    }

    public static void set(ShellBackend backend) {
        activeBackend = backend != null ? backend : SHIZUKU_BACKEND;
    }
}
