package com.djjproject.a11ymcp;

import android.content.Context;
import android.view.Surface;

/**
 * Abstraction for privileged shell and virtual display operations
 * (implemented by Shizuku and extensible to embedded WADB).
 */
public interface ShellBackend {
    String getName();

    boolean isAvailable();

    boolean hasPermission();

    boolean ensureBoundBeforeAction(Context ctx, long timeoutMs);

    String execShell(Context ctx, String cmd);

    String createVirtualDisplay(Context ctx, int width, int height, int dpi, Surface surface);

    void destroyVirtualDisplay(Context ctx);

    int getVirtualDisplayId();

    void ensureDisplayAwakeForVd(Context ctx);

    default String moveTaskToVirtualDisplay(Context ctx, String pkgFilter, int targetDisplayId) {
        return "{\"ok\":false,\"error\":\"unsupported\"}";
    }

    default String getPlayAudioOpMode(Context ctx, String packageName) {
        return "unknown";
    }

    default boolean setPlayAudioOpMode(Context ctx, String packageName, String mode) {
        return false;
    }
}
