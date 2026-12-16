package com.djjproject.a11ymcp;

import android.content.Context;
import android.view.Surface;

/**
 * ShellBackend backed by the embedded ADB TLS (WADB) self-pairing channel.
 */
public final class EmbeddedWadbBackend implements ShellBackend {
    @Override
    public String getName() {
        return "wadb";
    }

    @Override
    public boolean isAvailable() {
        return TsnetBridge.isNativeLoaded();
    }

    @Override
    public boolean hasPermission() {
        return true;
    }

    @Override
    public boolean ensureBoundBeforeAction(Context ctx, long timeoutMs) {
        return WadbClient.isPaired(ctx) && WadbClient.getConnectPort(ctx) > 0;
    }

    @Override
    public String execShell(Context ctx, String cmd) {
        return WadbClient.exec(ctx, cmd);
    }

    @Override
    public String createVirtualDisplay(Context ctx, int width, int height, int dpi, Surface surface) {
        return "{\"ok\":false,\"error\":\"VirtualDisplay requires Shizuku binder\"}";
    }

    @Override
    public void destroyVirtualDisplay(Context ctx) {
    }

    @Override
    public int getVirtualDisplayId() {
        return -1;
    }

    @Override
    public void ensureDisplayAwakeForVd(Context ctx) {
    }
}
