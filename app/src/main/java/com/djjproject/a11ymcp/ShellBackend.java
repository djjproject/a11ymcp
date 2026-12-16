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
}
