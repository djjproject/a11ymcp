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

        @Override
        public String moveTaskToVirtualDisplay(Context ctx, String pkgFilter, int targetDisplayId) {
            return ShizukuBridge.moveTaskToVirtualDisplay(ctx, pkgFilter, targetDisplayId);
        }

        @Override
        public String getPlayAudioOpMode(Context ctx, String packageName) {
            return ShizukuBridge.getPlayAudioOpMode(ctx, packageName);
        }

        @Override
        public boolean setPlayAudioOpMode(Context ctx, String packageName, String mode) {
            return ShizukuBridge.setPlayAudioOpMode(ctx, packageName, mode);
        }
    };

    private static final ShellBackend WADB_BACKEND = new EmbeddedWadbBackend();
    private static volatile boolean liteMode = false;
    private static volatile ShellBackend activeBackend = SHIZUKU_BACKEND;

    private ShellBackendRegistry() {
    }

    public static void setLiteMode(boolean lite) {
        liteMode = lite;
        if (lite && activeBackend == SHIZUKU_BACKEND) {
            activeBackend = WADB_BACKEND;
        }
    }

    public static ShellBackend get() {
        if (!liteMode && activeBackend != SHIZUKU_BACKEND && ShizukuBridge.hasPermission()) {
            activeBackend = SHIZUKU_BACKEND;
        }
        return activeBackend;
    }

    public static void preferShizukuIfAvailable() {
        if (!liteMode && ShizukuBridge.hasPermission()) {
            activeBackend = SHIZUKU_BACKEND;
        }
    }

    public static void set(ShellBackend backend) {
        if (backend == null) {
            activeBackend = liteMode ? WADB_BACKEND : SHIZUKU_BACKEND;
        } else if (liteMode && backend == SHIZUKU_BACKEND) {
            activeBackend = WADB_BACKEND;
        } else {
            activeBackend = backend;
        }
    }
}
