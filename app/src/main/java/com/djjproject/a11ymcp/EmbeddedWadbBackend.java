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

    @Override
    public String moveTaskToVirtualDisplay(Context ctx, String pkgFilter, int targetDisplayId) {
        if (ctx == null || targetDisplayId <= 0 || pkgFilter == null || pkgFilter.trim().isEmpty()) {
            return "{\"ok\":false,\"error\":\"invalid arguments\"}";
        }
        String rawSpec = pkgFilter.trim();
        int targetUserId = -1;
        int colon = rawSpec.indexOf(':');
        if (colon > 0) {
            try {
                targetUserId = Integer.parseInt(rawSpec.substring(0, colon).trim());
                rawSpec = rawSpec.substring(colon + 1).trim();
            } catch (NumberFormatException ignored) {
            }
        }
        String pkg = rawSpec.replaceAll("[^a-zA-Z0-9_.]", "");
        if (pkg.isEmpty()) {
            return "{\"ok\":false,\"error\":\"invalid package\"}";
        }
        try {
            String out = execShell(ctx, "am stack list");
            String stdout = new org.json.JSONObject(out).optString("stdout", "");
            int stackId = -1;
            int curStackId = -1;
            int curDisplayId = -1;
            java.util.regex.Pattern pStack = java.util.regex.Pattern.compile("(?:Stack #|RootTask id=)(\\d+).*?displayId=(\\d+)");
            java.util.regex.Pattern pUser = java.util.regex.Pattern.compile("(?:userId=|\\bu)(\\d+)\\b");
            for (String line : stdout.split("\n")) {
                java.util.regex.Matcher m = pStack.matcher(line);
                if (m.find()) {
                    curStackId = Integer.parseInt(m.group(1));
                    curDisplayId = Integer.parseInt(m.group(2));
                } else if (curDisplayId == 0 && curStackId > 0 && line.contains(" " + pkg + "/")) {
                    if (targetUserId >= 0) {
                        java.util.regex.Matcher um = pUser.matcher(line);
                        if (um.find()) {
                            try {
                                int lineUid = Integer.parseInt(um.group(1));
                                if (lineUid != targetUserId) continue;
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                    stackId = curStackId;
                    break;
                }
            }
            if (stackId <= 0) {
                return "{\"ok\":false,\"error\":\"No task on Display 0 for " + pkg + "\"}";
            }
            String mv = execShell(ctx, "am display move-stack " + stackId + " " + targetDisplayId);
            boolean ok = new org.json.JSONObject(mv).optInt("exit", -1) == 0;
            return "{\"ok\":" + ok + ",\"stack_id\":" + stackId + ",\"to_display\":" + targetDisplayId + "}";
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"" + e.toString().replace("\"", "'") + "\"}";
        }
    }

    @Override
    public String getPlayAudioOpMode(Context ctx, String packageName) {
        if (ctx == null || packageName == null) return "unknown";
        String pkg = packageName.trim().replaceAll("[^a-zA-Z0-9_.]", "");
        if (pkg.isEmpty()) return "unknown";
        try {
            String out = execShell(ctx, "cmd appops get " + pkg + " PLAY_AUDIO");
            String stdout = new org.json.JSONObject(out).optString("stdout", "");
            return BackgroundMuteManager.parseAppOpsModeOutput(stdout);
        } catch (Exception e) {
            return "unknown";
        }
    }

    @Override
    public boolean setPlayAudioOpMode(Context ctx, String packageName, String mode) {
        if (ctx == null || packageName == null) return false;
        if (!"allow".equals(mode) && !"ignore".equals(mode) && !"default".equals(mode)) {
            return false;
        }
        String pkg = packageName.trim().replaceAll("[^a-zA-Z0-9_.]", "");
        if (pkg.isEmpty()) return false;
        boolean unmuting = !"ignore".equals(mode);
        String shellMode = unmuting ? "allow" : "ignore";
        try {
            String out = execShell(ctx, "cmd appops set " + pkg + " PLAY_AUDIO " + shellMode);
            boolean ok = new org.json.JSONObject(out).optInt("exit", -1) == 0;
            if (unmuting) {
                try {
                    execShell(ctx, "cmd appops set --uid " + pkg + " PLAY_AUDIO allow");
                } catch (Exception ignored) {
                }
            }
            return ok;
        } catch (Exception e) {
            return false;
        }
    }
}
