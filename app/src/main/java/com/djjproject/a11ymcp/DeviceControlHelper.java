package com.djjproject.a11ymcp;

import android.Manifest;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.CalendarContract;
import android.provider.CallLog;
import android.provider.Settings;
import android.provider.Telephony;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Automate-inspired device, system, clipboard, media, TTS, location, calendar, SMS, and call-log helpers.
 */
public class DeviceControlHelper {
    private static final String ALERT_CHANNEL_ID = "a11ymcp_routine_alerts";
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final AtomicInteger notifyIdSeq = new AtomicInteger(2000);
    private static volatile TextToSpeech ttsInstance = null;
    private static volatile boolean ttsReady = false;

    public static JSONObject getClipboard(Context ctx) throws Exception {
        // Android 10+ restricts background ClipboardManager.getPrimaryClip(); prefer Shizuku UID 2000 IClipboard when available.
        try {
            JSONObject shizukuClip = ShizukuBridge.getClipboard(ctx);
            if (shizukuClip != null && shizukuClip.optBoolean("ok", false)) {
                return shizukuClip;
            }
        } catch (Throwable ignored) {
        }
        Context targetCtx = McpAccessibilityService.getInstance() != null ? McpAccessibilityService.getInstance() : ctx;
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> textRef = new AtomicReference<>("");
        AtomicReference<String> errRef = new AtomicReference<>(null);
        mainHandler.post(() -> {
            try {
                ClipboardManager cm = (ClipboardManager) targetCtx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip()) {
                    ClipData clip = cm.getPrimaryClip();
                    if (clip != null && clip.getItemCount() > 0) {
                        CharSequence cs = clip.getItemAt(0).coerceToText(targetCtx);
                        if (cs != null) {
                            textRef.set(cs.toString());
                        }
                    }
                }
            } catch (Throwable t) {
                errRef.set(t.toString());
            } finally {
                latch.countDown();
            }
        });
        latch.await(3, TimeUnit.SECONDS);
        JSONObject res = new JSONObject();
        res.put("ok", errRef.get() == null);
        res.put("text", textRef.get());
        if (errRef.get() != null) {
            res.put("error", errRef.get());
        }
        return res;
    }

    public static JSONObject setClipboard(Context ctx, String text) throws Exception {
        Context targetCtx = McpAccessibilityService.getInstance() != null ? McpAccessibilityService.getInstance() : ctx;
        CountDownLatch latch = new CountDownLatch(1);
        AtomicBoolean okRef = new AtomicBoolean(false);
        AtomicReference<String> errRef = new AtomicReference<>(null);
        mainHandler.post(() -> {
            try {
                ClipboardManager cm = (ClipboardManager) targetCtx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("a11ymcp", text != null ? text : ""));
                    okRef.set(true);
                } else {
                    errRef.set("ClipboardManager unavailable");
                }
            } catch (Throwable t) {
                errRef.set(t.toString());
            } finally {
                latch.countDown();
            }
        });
        latch.await(3, TimeUnit.SECONDS);
        JSONObject res = new JSONObject();
        res.put("ok", okRef.get());
        if (errRef.get() != null) {
            res.put("error", errRef.get());
        }
        return res;
    }

    private static final class CachedAppEntry {
        final String packageName;
        final String label;
        final String labelLower;
        final String pkgLower;
        final boolean system;
        CachedAppEntry(String packageName, String label, boolean system) {
            this.packageName = packageName;
            this.label = label;
            this.labelLower = label.toLowerCase(Locale.ROOT);
            this.pkgLower = packageName.toLowerCase(Locale.ROOT);
            this.system = system;
        }
    }

    private static final Object APP_CACHE_LOCK = new Object();
    private static final long APP_CACHE_TTL_MS = 5L * 60_000L;
    private static volatile List<CachedAppEntry> cachedApps = null;
    private static volatile String cachedAppsFingerprint = "";
    private static volatile long cachedAppsAtMs = 0L;
    private static volatile boolean packageReceiverRegistered = false;

    public static void invalidateAppListCache() {
        synchronized (APP_CACHE_LOCK) {
            cachedApps = null;
            cachedAppsAtMs = 0L;
        }
    }

    private static void ensurePackageChangeReceiver(Context ctx) {
        if (packageReceiverRegistered || ctx == null) return;
        synchronized (APP_CACHE_LOCK) {
            if (packageReceiverRegistered) return;
            try {
                Context appCtx = ctx.getApplicationContext();
                android.content.IntentFilter f = new android.content.IntentFilter();
                f.addAction(Intent.ACTION_PACKAGE_ADDED);
                f.addAction(Intent.ACTION_PACKAGE_REMOVED);
                f.addAction(Intent.ACTION_PACKAGE_REPLACED);
                f.addDataScheme("package");
                android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent intent) {
                        invalidateAppListCache();
                    }
                };
                if (Build.VERSION.SDK_INT >= 33) {
                    appCtx.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    appCtx.registerReceiver(r, f);
                }
                packageReceiverRegistered = true;
            } catch (Throwable ignored) {
            }
        }
    }

    private static List<CachedAppEntry> loadOrGetCachedApps(Context ctx, boolean[] fromCacheOut) {
        ensurePackageChangeReceiver(ctx);
        long now = android.os.SystemClock.uptimeMillis();
        List<CachedAppEntry> snap = cachedApps;
        if (snap != null && (now - cachedAppsAtMs) < APP_CACHE_TTL_MS) {
            if (fromCacheOut != null && fromCacheOut.length > 0) fromCacheOut[0] = true;
            return snap;
        }
        synchronized (APP_CACHE_LOCK) {
            snap = cachedApps;
            if (snap != null && (android.os.SystemClock.uptimeMillis() - cachedAppsAtMs) < APP_CACHE_TTL_MS) {
                if (fromCacheOut != null && fromCacheOut.length > 0) fromCacheOut[0] = true;
                return snap;
            }
            PackageManager pm = ctx.getPackageManager();
            Intent launcher = new Intent(Intent.ACTION_MAIN, null);
            launcher.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> infos = pm.queryIntentActivities(launcher, 0);
            Set<String> seen = new HashSet<>();
            List<CachedAppEntry> built = new ArrayList<>();
            for (ResolveInfo ri : infos) {
                if (ri.activityInfo == null || ri.activityInfo.packageName == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (!seen.add(pkg)) continue;
                boolean isSys = (ri.activityInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
                String label = ri.loadLabel(pm) != null ? ri.loadLabel(pm).toString() : pkg;
                built.add(new CachedAppEntry(pkg, label, isSys));
            }
            Collections.sort(built, Comparator.comparing(e -> e.labelLower));
            StringBuilder fpSb = new StringBuilder(built.size() * 24);
            for (CachedAppEntry e : built) {
                fpSb.append(e.packageName).append('|').append(e.label).append(';');
            }
            String fp;
            try {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                byte[] digest = md.digest(fpSb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                StringBuilder hex = new StringBuilder(16);
                for (int i = 0; i < 8 && i < digest.length; i++) {
                    hex.append(String.format(Locale.US, "%02x", digest[i] & 0xff));
                }
                fp = hex.toString();
            } catch (Throwable t) {
                fp = Integer.toHexString(fpSb.toString().hashCode());
            }
            cachedApps = Collections.unmodifiableList(built);
            cachedAppsFingerprint = fp;
            cachedAppsAtMs = android.os.SystemClock.uptimeMillis();
            if (fromCacheOut != null && fromCacheOut.length > 0) fromCacheOut[0] = false;
            return cachedApps;
        }
    }

    public static JSONObject listApps(Context ctx, String query, boolean includeSystem, int limit) throws Exception {
        String q = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
        String qCompact = q.replaceAll("[\\s._-]+", "");
        int max = limit > 0 ? Math.min(limit, 500) : 100;

        boolean[] fromCache = new boolean[]{false};
        List<CachedAppEntry> all = loadOrGetCachedApps(ctx, fromCache);
        List<CachedAppEntry> exactMatches = new ArrayList<>();
        List<CachedAppEntry> partialMatches = new ArrayList<>();
        for (CachedAppEntry e : all) {
            if (!includeSystem && e.system && q.isEmpty()) {
                continue;
            }
            if (!q.isEmpty()) {
                String lblCompact = e.labelLower.replaceAll("[\\s._-]+", "");
                String pkgCompact = e.pkgLower.replaceAll("[\\s._-]+", "");
                boolean rawHit = e.labelLower.contains(q) || e.pkgLower.contains(q);
                boolean compactHit = !qCompact.isEmpty()
                        && (lblCompact.contains(qCompact) || pkgCompact.contains(qCompact));
                if (!rawHit && !compactHit) {
                    continue;
                }
                if (!qCompact.isEmpty() && (lblCompact.equals(qCompact) || e.pkgLower.equals(q))) {
                    exactMatches.add(e);
                } else {
                    partialMatches.add(e);
                }
            } else {
                partialMatches.add(e);
            }
        }
        JSONArray arr = new JSONArray();
        List<CachedAppEntry> ordered = new ArrayList<>(exactMatches.size() + partialMatches.size());
        ordered.addAll(exactMatches);
        ordered.addAll(partialMatches);
        for (CachedAppEntry e : ordered) {
            JSONObject obj = new JSONObject();
            obj.put("package_name", e.packageName);
            obj.put("label", e.label);
            obj.put("system", e.system);
            arr.put(obj);
            if (arr.length() >= max) break;
        }
        JSONObject res = new JSONObject();
        res.put("count", arr.length());
        res.put("cached", fromCache[0]);
        res.put("fingerprint", cachedAppsFingerprint);
        res.put("apps", arr);
        return res;
    }

    public static JSONObject showToast(Context ctx, String text, boolean longDuration) throws Exception {
        String clean = text != null ? text.trim() : "";
        JSONObject res = new JSONObject();
        if (clean.isEmpty()) {
            res.put("ok", false);
            res.put("error", "toast text is empty");
            return res;
        }
        mainHandler.post(() -> Toast.makeText(
                ctx.getApplicationContext(),
                clean,
                longDuration ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show());
        res.put("ok", true);
        return res;
    }

    public static JSONObject showNotification(Context ctx, String title, String text, int id) throws Exception {
        Context uiCtx = AppLanguage.wrap(ctx);
        NotificationManager nm = (NotificationManager) uiCtx.getSystemService(Context.NOTIFICATION_SERVICE);
        JSONObject res = new JSONObject();
        if (nm == null) {
            res.put("ok", false);
            res.put("error", "NotificationManager unavailable");
            return res;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    ALERT_CHANNEL_ID, uiCtx.getString(R.string.device_channel_name), NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription(uiCtx.getString(R.string.device_channel_desc));
            ch.enableVibration(true);
            ch.enableLights(true);
            ch.setShowBadge(true);
            nm.createNotificationChannel(ch);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(uiCtx, ALERT_CHANNEL_ID)
                : new Notification.Builder(uiCtx);
        b.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title != null && !title.isEmpty() ? title : "a11ymcp")
                .setContentText(text != null ? text : "")
                .setStyle(new Notification.BigTextStyle().bigText(text != null ? text : ""))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setPriority(Notification.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .setAutoCancel(true);
        int nid = id > 0 ? id : notifyIdSeq.incrementAndGet();
        nm.notify(nid, b.build());
        res.put("ok", true);
        res.put("id", nid);
        return res;
    }

    public static JSONObject getDeviceStatus(Context ctx) throws Exception {
        JSONObject res = new JSONObject();

        // Battery
        JSONObject bat = new JSONObject();
        Intent bi = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bi != null) {
            int level = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int status = bi.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            int temp = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
            bat.put("level", scale > 0 ? Math.round(level * 100f / scale) : level);
            bat.put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL);
            bat.put("temperature_c", temp / 10.0);
        }
        res.put("battery", bat);

        // Screen
        JSONObject scr = new JSONObject();
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        scr.put("interactive", pm != null && pm.isInteractive());
        scr.put("locked", km != null && km.isKeyguardLocked());
        scr.put("credential_required", km != null && km.isDeviceLocked());
        try {
            scr.put("brightness", Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS));
            scr.put("auto_brightness", Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
            scr.put("timeout_ms", Settings.System.getInt(ctx.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT));
        } catch (Throwable ignored) {
        }
        res.put("screen", scr);

        // Network
        JSONObject net = new JSONObject();
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        boolean connected = false;
        String netType = "none";
        if (cm != null) {
            Network active = cm.getActiveNetwork();
            NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
            if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                connected = true;
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) netType = "wifi";
                else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) netType = "cellular";
                else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) netType = "ethernet";
                else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) netType = "vpn";
                else netType = "other";
            }
        }
        net.put("connected", connected);
        net.put("type", netType);
        res.put("network", net);

        // Audio & DND
        JSONObject aud = new JSONObject();
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            aud.put("music", am.getStreamVolume(AudioManager.STREAM_MUSIC));
            aud.put("music_max", am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            aud.put("ring", am.getStreamVolume(AudioManager.STREAM_RING));
            aud.put("ring_max", am.getStreamMaxVolume(AudioManager.STREAM_RING));
            aud.put("alarm", am.getStreamVolume(AudioManager.STREAM_ALARM));
            aud.put("alarm_max", am.getStreamMaxVolume(AudioManager.STREAM_ALARM));
            int rm = am.getRingerMode();
            aud.put("ringer_mode", rm == AudioManager.RINGER_MODE_SILENT ? "silent"
                    : (rm == AudioManager.RINGER_MODE_VIBRATE ? "vibrate" : "normal"));
        }
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            aud.put("dnd_filter", nm.getCurrentInterruptionFilter());
        }
        res.put("audio", aud);

        // Display & Foreground
        res.put("display_mode", ShizukuBridge.getEffectiveLaunchMode(ctx));
        res.put("configured_display_mode", ShizukuBridge.getLaunchMode(ctx));
        res.put("lite_fallback", !McpToolConfig.isLiteFlavor(ctx) && !ShizukuBridge.hasPermission());
        res.put("virtual_display_id", ShizukuBridge.getVirtualDisplayId());
        res.put("active_vd_package", ShizukuBridge.getActiveVdPackage());
        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        res.put("foreground_package", svc != null ? svc.getForegroundPackage() : "");
        return res;
    }

    public static JSONObject setVolume(Context ctx, String streamName, int level, int percent, String ringerMode) throws Exception {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        JSONObject res = new JSONObject();
        if (am == null) {
            res.put("ok", false);
            res.put("error", "AudioManager unavailable");
            return res;
        }
        if (ringerMode != null && !ringerMode.trim().isEmpty()) {
            String rm = ringerMode.trim().toLowerCase(Locale.ROOT);
            int mode = "silent".equals(rm) ? AudioManager.RINGER_MODE_SILENT
                    : ("vibrate".equals(rm) ? AudioManager.RINGER_MODE_VIBRATE : AudioManager.RINGER_MODE_NORMAL);
            try {
                am.setRingerMode(mode);
                res.put("ringer_mode", rm);
            } catch (SecurityException se) {
                res.put("ringer_mode_error", "DND policy permission required");
            }
        }
        if (level >= 0 || percent >= 0) {
            int stream = parseAudioStream(streamName);
            int max = am.getStreamMaxVolume(stream);
            int target = percent >= 0
                    ? Math.round(Math.max(0, Math.min(100, percent)) * max / 100f)
                    : Math.max(0, Math.min(max, level));
            am.setStreamVolume(stream, target, 0);
            res.put("stream", streamName != null && !streamName.isEmpty() ? streamName : "music");
            res.put("volume", target);
            res.put("max", max);
        }
        res.put("ok", true);
        return res;
    }

    private static int parseAudioStream(String name) {
        if (name == null) return AudioManager.STREAM_MUSIC;
        switch (name.trim().toLowerCase(Locale.ROOT)) {
            case "ring": return AudioManager.STREAM_RING;
            case "alarm": return AudioManager.STREAM_ALARM;
            case "notification": return AudioManager.STREAM_NOTIFICATION;
            case "call":
            case "voice": return AudioManager.STREAM_VOICE_CALL;
            default: return AudioManager.STREAM_MUSIC;
        }
    }

    public static JSONObject setBrightness(Context ctx, int percent, Boolean auto) throws Exception {
        JSONObject res = new JSONObject();
        boolean canWrite = Settings.System.canWrite(ctx);
        if (auto != null) {
            int modeVal = auto ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL;
            if (canWrite) {
                Settings.System.putInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, modeVal);
            } else if (ShizukuBridge.hasPermission()) {
                ShizukuBridge.execShell(ctx, "settings put system screen_brightness_mode " + modeVal);
            } else {
                res.put("ok", false);
                res.put("error", "WRITE_SETTINGS or Shizuku permission required");
                return res;
            }
            res.put("auto", auto);
        }
        if (percent >= 0) {
            int val = Math.max(1, Math.min(255, Math.round(Math.max(0, Math.min(100, percent)) * 255f / 100f)));
            if (canWrite) {
                Settings.System.putInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Settings.System.putInt(ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, val);
            } else if (ShizukuBridge.hasPermission()) {
                ShizukuBridge.execShell(ctx, "settings put system screen_brightness_mode 0 && settings put system screen_brightness " + val);
            } else {
                res.put("ok", false);
                res.put("error", "WRITE_SETTINGS or Shizuku permission required");
                return res;
            }
            res.put("brightness", val);
            res.put("percent", percent);
        }
        res.put("ok", true);
        return res;
    }

    @SuppressWarnings("deprecation")
    public static JSONObject vibrate(Context ctx, long durationMs) throws Exception {
        Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        JSONObject res = new JSONObject();
        if (v == null || !v.hasVibrator()) {
            res.put("ok", false);
            res.put("error", "Vibrator unavailable");
            return res;
        }
        long dur = Math.max(20L, Math.min(5000L, durationMs > 0 ? durationMs : 300L));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(dur, VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            v.vibrate(dur);
        }
        res.put("ok", true);
        res.put("duration_ms", dur);
        return res;
    }

    public static JSONObject speak(Context ctx, String text, String langTag, float pitch, float rate, boolean stop) throws Exception {
        JSONObject res = new JSONObject();
        if (ttsInstance == null || !ttsReady) {
            CountDownLatch latch = new CountDownLatch(1);
            mainHandler.post(() -> {
                ttsInstance = new TextToSpeech(ctx.getApplicationContext(), status -> {
                    ttsReady = (status == TextToSpeech.SUCCESS);
                    latch.countDown();
                });
            });
            latch.await(5, TimeUnit.SECONDS);
        }
        if (ttsInstance == null || !ttsReady) {
            res.put("ok", false);
            res.put("error", "TextToSpeech init failed");
            return res;
        }
        if (stop) {
            ttsInstance.stop();
            res.put("ok", true);
            res.put("stopped", true);
            return res;
        }
        Locale loc = (langTag != null && !langTag.trim().isEmpty())
                ? Locale.forLanguageTag(langTag.trim())
                : Locale.KOREA;
        ttsInstance.setLanguage(loc);
        if (pitch > 0f) ttsInstance.setPitch(Math.max(0.2f, Math.min(2.0f, pitch)));
        if (rate > 0f) ttsInstance.setSpeechRate(Math.max(0.2f, Math.min(3.0f, rate)));
        int code = ttsInstance.speak(text != null ? text : "", TextToSpeech.QUEUE_FLUSH, null, "a11ymcp_" + System.currentTimeMillis());
        res.put("ok", code == TextToSpeech.SUCCESS);
        return res;
    }

    public static JSONObject getLocation(Context ctx, long timeoutMs) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION);
        ensurePermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION);
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "Location permission not granted");
            return res;
        }
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            res.put("ok", false);
            res.put("error", "LocationManager unavailable");
            return res;
        }
        Location best = null;
        for (String provider : lm.getProviders(true)) {
            try {
                Location loc = lm.getLastKnownLocation(provider);
                if (loc != null && (best == null || loc.getTime() > best.getTime())) {
                    best = loc;
                }
            } catch (SecurityException ignored) {
            }
        }
        // If no recent location (< 2 min), try getCurrentLocation on Android 11+
        if ((best == null || System.currentTimeMillis() - best.getTime() > 120_000L)
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            String provider = lm.isProviderEnabled(LocationManager.FUSED_PROVIDER)
                    ? LocationManager.FUSED_PROVIDER
                    : (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                            ? LocationManager.NETWORK_PROVIDER
                            : LocationManager.GPS_PROVIDER);
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<Location> fresh = new AtomicReference<>(null);
            try {
                lm.getCurrentLocation(provider, null, ctx.getMainExecutor(), loc -> {
                    fresh.set(loc);
                    latch.countDown();
                });
                latch.await(Math.max(1000L, Math.min(10_000L, timeoutMs > 0 ? timeoutMs : 5000L)), TimeUnit.MILLISECONDS);
                if (fresh.get() != null) {
                    best = fresh.get();
                }
            } catch (Throwable ignored) {
            }
        }
        if (best == null) {
            res.put("ok", false);
            res.put("error", "No location available");
            return res;
        }
        res.put("ok", true);
        res.put("latitude", best.getLatitude());
        res.put("longitude", best.getLongitude());
        res.put("accuracy_m", best.getAccuracy());
        res.put("provider", best.getProvider());
        res.put("time_ms", best.getTime());
        return res;
    }

    public static JSONObject getCalendarEvents(Context ctx, int daysBehind, int daysAhead, String query, int limit) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.READ_CALENDAR);
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "READ_CALENDAR permission not granted");
            return res;
        }
        long now = System.currentTimeMillis();
        long startMs = now - Math.max(0, daysBehind) * 86_400_000L;
        long endMs = now + Math.max(1, daysAhead > 0 ? daysAhead : 7) * 86_400_000L;
        int max = limit > 0 ? Math.min(limit, 200) : 50;
        String q = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";

        Uri.Builder builder = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(builder, startMs);
        ContentUris.appendId(builder, endMs);

        String[] proj = new String[] {
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.DESCRIPTION,
                CalendarContract.Instances.EVENT_TIMEZONE
        };
        JSONArray arr = new JSONArray();
        try (Cursor c = ctx.getContentResolver().query(
                builder.build(), proj, null, null, CalendarContract.Instances.BEGIN + " ASC")) {
            if (c != null) {
                while (c.moveToNext() && arr.length() < max) {
                    String title = c.getString(1) != null ? c.getString(1) : "";
                    String loc = c.getString(5) != null ? c.getString(5) : "";
                    String desc = c.getString(6) != null ? c.getString(6) : "";
                    String tz = c.getString(7) != null ? c.getString(7) : "";
                    if (!q.isEmpty()
                            && !title.toLowerCase(Locale.ROOT).contains(q)
                            && !loc.toLowerCase(Locale.ROOT).contains(q)
                            && !desc.toLowerCase(Locale.ROOT).contains(q)) {
                        continue;
                    }
                    JSONObject obj = new JSONObject();
                    obj.put("event_id", c.getLong(0));
                    obj.put("title", title);
                    obj.put("start_ms", c.getLong(2));
                    obj.put("end_ms", c.getLong(3));
                    obj.put("all_day", c.getInt(4) == 1);
                    obj.put("location", loc);
                    obj.put("description", desc);
                    obj.put("timezone", tz);
                    arr.put(obj);
                }
            }
        }
        res.put("ok", true);
        res.put("device_timezone", TimeZone.getDefault().getID());
        res.put("count", arr.length());
        res.put("events", arr);
        return res;
    }

    public static JSONObject addCalendarEvent(
            Context ctx, String title, long startMs, long endMs, String description, String location, boolean allDay, String timezone) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.READ_CALENDAR);
        ensurePermission(ctx, Manifest.permission.WRITE_CALENDAR);
        if (ctx.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "WRITE_CALENDAR permission not granted");
            return res;
        }
        if (title == null || title.trim().isEmpty() || startMs <= 0) {
            res.put("ok", false);
            res.put("error", "title and start_ms are required");
            return res;
        }
        long calId = findPrimaryCalendarId(ctx.getContentResolver());
        if (calId < 0) {
            res.put("ok", false);
            res.put("error", "No writable calendar found on device");
            return res;
        }
        long actualEnd = endMs > startMs ? endMs : (startMs + 3_600_000L);
        String tzId = (timezone != null && !timezone.trim().isEmpty())
                ? timezone.trim()
                : TimeZone.getDefault().getID();
        ContentValues cv = new ContentValues();
        cv.put(CalendarContract.Events.CALENDAR_ID, calId);
        cv.put(CalendarContract.Events.TITLE, title.trim());
        cv.put(CalendarContract.Events.DTSTART, startMs);
        cv.put(CalendarContract.Events.DTEND, actualEnd);
        cv.put(CalendarContract.Events.ALL_DAY, allDay ? 1 : 0);
        cv.put(CalendarContract.Events.EVENT_TIMEZONE, tzId);
        cv.put(CalendarContract.Events.EVENT_END_TIMEZONE, tzId);
        if (description != null && !description.isEmpty()) {
            cv.put(CalendarContract.Events.DESCRIPTION, description);
        }
        if (location != null && !location.isEmpty()) {
            cv.put(CalendarContract.Events.EVENT_LOCATION, location);
        }
        Uri inserted = ctx.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, cv);
        res.put("ok", inserted != null);
        if (inserted != null) {
            res.put("event_id", ContentUris.parseId(inserted));
            res.put("calendar_id", calId);
            res.put("timezone", tzId);
        } else {
            res.put("error", "Failed to insert calendar event");
        }
        return res;
    }

    public static JSONObject deleteCalendarEvent(Context ctx, long eventId) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.WRITE_CALENDAR);
        if (ctx.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "WRITE_CALENDAR permission not granted");
            return res;
        }
        if (eventId <= 0) {
            res.put("ok", false);
            res.put("error", "event_id > 0 is required");
            return res;
        }
        Uri deleteUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId);
        int rows = ctx.getContentResolver().delete(deleteUri, null, null);
        res.put("ok", rows > 0);
        res.put("event_id", eventId);
        res.put("deleted_rows", rows);
        if (rows <= 0) {
            res.put("error", "Event not found or not deletable");
        }
        return res;
    }

    public static JSONObject updateCalendarEvent(
            Context ctx,
            long eventId,
            String title,
            Long startMs,
            Long endMs,
            String description,
            String location,
            Boolean allDay,
            String timezone) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.WRITE_CALENDAR);
        if (ctx.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "WRITE_CALENDAR permission not granted");
            return res;
        }
        if (eventId <= 0) {
            res.put("ok", false);
            res.put("error", "event_id > 0 is required");
            return res;
        }
        ContentValues cv = new ContentValues();
        if (title != null) {
            cv.put(CalendarContract.Events.TITLE, title.trim());
        }
        if (startMs != null && startMs > 0) {
            cv.put(CalendarContract.Events.DTSTART, startMs);
        }
        if (endMs != null && endMs > 0) {
            cv.put(CalendarContract.Events.DTEND, endMs);
        }
        if (description != null) {
            cv.put(CalendarContract.Events.DESCRIPTION, description);
        }
        if (location != null) {
            cv.put(CalendarContract.Events.EVENT_LOCATION, location);
        }
        if (allDay != null) {
            cv.put(CalendarContract.Events.ALL_DAY, allDay ? 1 : 0);
        }
        String appliedTz = null;
        if (timezone != null && !timezone.trim().isEmpty()) {
            appliedTz = timezone.trim();
            cv.put(CalendarContract.Events.EVENT_TIMEZONE, appliedTz);
            cv.put(CalendarContract.Events.EVENT_END_TIMEZONE, appliedTz);
        }
        if (cv.size() == 0) {
            res.put("ok", false);
            res.put("error", "At least one field (title, start_ms, end_ms, description, location, all_day, timezone) is required");
            return res;
        }
        Uri updateUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId);
        int rows = ctx.getContentResolver().update(updateUri, cv, null, null);
        res.put("ok", rows > 0);
        res.put("event_id", eventId);
        res.put("updated_rows", rows);
        if (appliedTz != null) {
            res.put("timezone", appliedTz);
        }
        if (rows <= 0) {
            res.put("error", "Event not found or not writable");
        }
        return res;
    }

    private static long findPrimaryCalendarId(ContentResolver cr) {
        String[] proj = new String[] {
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.IS_PRIMARY,
                CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL
        };
        long fallback = -1;
        try (Cursor c = cr.query(CalendarContract.Calendars.CONTENT_URI, proj, null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    int primary = c.getInt(1);
                    int access = c.getInt(2);
                    if (access >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) {
                        if (primary == 1) return id;
                        if (fallback < 0) fallback = id;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    public static JSONObject getSms(Context ctx, String query, String addressFilter, int limit) throws Exception {
        return getSms(ctx, query, addressFilter, limit, true);
    }

    public static JSONObject getSms(Context ctx, String query, String addressFilter, int limit, boolean includeMms) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.READ_SMS);
        if (ctx.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "READ_SMS permission not granted");
            return res;
        }
        int max = limit > 0 ? Math.min(limit, 100) : 20;
        String q = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
        String addr = addressFilter != null ? addressFilter.trim() : "";

        List<JSONObject> merged = new ArrayList<>();
        String[] proj = new String[] {
                Telephony.Sms._ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE
        };
        try (Cursor c = ctx.getContentResolver().query(
                Telephony.Sms.CONTENT_URI, proj, null, null, Telephony.Sms.DATE + " DESC")) {
            if (c != null) {
                int smsCount = 0;
                while (c.moveToNext() && smsCount < max) {
                    String a = c.getString(1) != null ? c.getString(1) : "";
                    String body = c.getString(2) != null ? c.getString(2) : "";
                    if (!addr.isEmpty() && !a.contains(addr)) continue;
                    if (!q.isEmpty() && !body.toLowerCase(Locale.ROOT).contains(q) && !a.toLowerCase(Locale.ROOT).contains(q)) {
                        continue;
                    }
                    int type = c.getInt(4);
                    JSONObject obj = new JSONObject();
                    obj.put("id", c.getLong(0));
                    obj.put("kind", "sms");
                    obj.put("address", a);
                    obj.put("body", body);
                    obj.put("date_ms", c.getLong(3));
                    obj.put("type", type == Telephony.Sms.MESSAGE_TYPE_INBOX ? "inbox"
                            : (type == Telephony.Sms.MESSAGE_TYPE_SENT ? "sent" : String.valueOf(type)));
                    merged.add(obj);
                    smsCount++;
                }
            }
        }

        if (includeMms) {
            collectMmsMessages(ctx.getContentResolver(), q, addr, max, merged);
        }

        Collections.sort(merged, (a, b) -> Long.compare(b.optLong("date_ms", 0L), a.optLong("date_ms", 0L)));
        JSONArray arr = new JSONArray();
        for (int i = 0; i < merged.size() && i < max; i++) {
            arr.put(merged.get(i));
        }
        res.put("ok", true);
        res.put("include_mms", includeMms);
        res.put("count", arr.length());
        res.put("messages", arr);
        return res;
    }

    private static void collectMmsMessages(
            ContentResolver cr, String queryLower, String addrFilter, int max, List<JSONObject> out) {
        Uri mmsUri = Uri.parse("content://mms");
        String[] proj = new String[] { "_id", "date", "msg_box", "sub", "sub_cs" };
        int scanLimit = Math.max(max * 4, 80);
        int scanned = 0;
        int matched = 0;
        try (Cursor c = cr.query(mmsUri, proj, null, null, "date DESC")) {
            if (c == null) return;
            while (c.moveToNext() && matched < max && scanned < scanLimit) {
                scanned++;
                long mmsId = c.getLong(0);
                long rawDate = c.getLong(1);
                long dateMs = rawDate > 10_000_000_000L ? rawDate : rawDate * 1000L;
                int msgBox = c.getInt(2);
                String rawSub = c.getString(3);
                int subCs = c.isNull(4) ? 0 : c.getInt(4);
                String subject = decodeMmsSubject(rawSub, subCs);

                String address = getMmsAddress(cr, mmsId, msgBox);
                if (!addrFilter.isEmpty() && !address.contains(addrFilter)) {
                    continue;
                }

                StringBuilder bodySb = new StringBuilder();
                JSONArray attachments = new JSONArray();
                readMmsParts(cr, mmsId, bodySb, attachments);
                String body = bodySb.toString().trim();

                if (!queryLower.isEmpty()
                        && !body.toLowerCase(Locale.ROOT).contains(queryLower)
                        && !subject.toLowerCase(Locale.ROOT).contains(queryLower)
                        && !address.toLowerCase(Locale.ROOT).contains(queryLower)) {
                    continue;
                }

                JSONObject obj = new JSONObject();
                obj.put("id", mmsId);
                obj.put("kind", "mms");
                obj.put("address", address);
                if (!subject.isEmpty()) {
                    obj.put("subject", subject);
                }
                obj.put("body", body);
                obj.put("date_ms", dateMs);
                obj.put("type", msgBox == 1 ? "inbox" : (msgBox == 2 ? "sent" : String.valueOf(msgBox)));
                if (attachments.length() > 0) {
                    obj.put("attachments", attachments);
                }
                out.add(obj);
                matched++;
            }
        } catch (Throwable ignored) {
        }
    }

    private static String decodeMmsSubject(String rawSub, int charset) {
        if (rawSub == null || rawSub.isEmpty()) return "";
        if (charset == 106) {
            boolean allLatin1 = true;
            for (int i = 0; i < rawSub.length(); i++) {
                if (rawSub.charAt(i) > 0xFF) {
                    allLatin1 = false;
                    break;
                }
            }
            if (allLatin1) {
                try {
                    return new String(rawSub.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
                } catch (Throwable ignored) {
                }
            }
        }
        return rawSub;
    }

    private static String getMmsAddress(ContentResolver cr, long mmsId, int msgBox) {
        Uri addrUri = Uri.parse("content://mms/" + mmsId + "/addr");
        int preferredType = (msgBox == 2) ? 151 : 137; // 137=FROM, 151=TO
        String fallback = "";
        try (Cursor c = cr.query(addrUri, new String[] { "address", "type" }, null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String a = c.getString(0);
                    int t = c.getInt(1);
                    if (a == null || a.isEmpty() || "insert-address-token".equals(a)) {
                        continue;
                    }
                    if (t == preferredType) {
                        return a;
                    }
                    if (fallback.isEmpty()) {
                        fallback = a;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private static void readMmsParts(ContentResolver cr, long mmsId, StringBuilder bodyOut, JSONArray attachmentsOut) {
        Uri partUri = Uri.parse("content://mms/part");
        String[] proj = new String[] { "_id", "ct", "text", "_data", "name", "cl" };
        try (Cursor c = cr.query(partUri, proj, "mid=?", new String[] { String.valueOf(mmsId) }, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                long partId = c.getLong(0);
                String ct = c.getString(1) != null ? c.getString(1) : "";
                String text = c.getString(2);
                String dataPath = c.getString(3);
                String name = c.getString(4);
                String cl = c.getString(5);

                if ("text/plain".equalsIgnoreCase(ct)) {
                    String piece = text;
                    if ((piece == null || piece.isEmpty()) && dataPath != null && !dataPath.isEmpty()) {
                        byte[] bytes = readMmsPartBytes(cr, partId, 512 * 1024);
                        if (bytes != null) {
                            piece = new String(bytes, StandardCharsets.UTF_8);
                        }
                    }
                    if (piece != null && !piece.isEmpty()) {
                        if (bodyOut.length() > 0) bodyOut.append("\n");
                        bodyOut.append(piece);
                    }
                } else if (!ct.isEmpty() && !"application/smil".equalsIgnoreCase(ct)) {
                    JSONObject att = new JSONObject();
                    att.put("part_id", partId);
                    att.put("content_type", ct);
                    String fname = (name != null && !name.isEmpty()) ? name : (cl != null ? cl : "");
                    if (!fname.isEmpty()) {
                        att.put("name", fname);
                    }
                    attachmentsOut.put(att);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static byte[] readMmsPartBytes(ContentResolver cr, long partId, int maxBytes) {
        Uri uri = Uri.parse("content://mms/part/" + partId);
        try (InputStream is = cr.openInputStream(uri)) {
            if (is == null) return null;
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = is.read(buf)) > 0) {
                if (total + n > maxBytes) {
                    baos.write(buf, 0, maxBytes - total);
                    break;
                }
                baos.write(buf, 0, n);
                total += n;
            }
            return baos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static JSONObject getMmsAttachment(
            Context ctx, long partId, String savePath, int maxImageDim) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.READ_SMS);
        if (ctx.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "READ_SMS permission not granted");
            return res;
        }
        if (partId <= 0) {
            res.put("ok", false);
            res.put("error", "part_id > 0 is required");
            return res;
        }
        ContentResolver cr = ctx.getContentResolver();
        String ct = "";
        String fname = "";
        String inlineText = null;
        Uri partUri = Uri.parse("content://mms/part/" + partId);
        try (Cursor c = cr.query(partUri, new String[] { "ct", "name", "cl", "text" }, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                ct = c.getString(0) != null ? c.getString(0) : "";
                String name = c.getString(1);
                String cl = c.getString(2);
                fname = (name != null && !name.isEmpty()) ? name : (cl != null ? cl : "");
                inlineText = c.getString(3);
            } else {
                res.put("ok", false);
                res.put("error", "MMS part not found: " + partId);
                return res;
            }
        }

        byte[] raw = readMmsPartBytes(cr, partId, 15 * 1024 * 1024);
        if ((raw == null || raw.length == 0) && inlineText != null) {
            raw = inlineText.getBytes(StandardCharsets.UTF_8);
        }
        if (raw == null || raw.length == 0) {
            res.put("ok", false);
            res.put("error", "Failed to read MMS part bytes (empty or unreadable)");
            return res;
        }

        res.put("ok", true);
        res.put("part_id", partId);
        res.put("content_type", ct);
        if (!fname.isEmpty()) {
            res.put("name", fname);
        }
        res.put("size_bytes", raw.length);

        if (savePath != null && !savePath.trim().isEmpty()) {
            File outFile = new File(savePath.trim());
            File parent = outFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(raw);
            }
            res.put("saved_path", outFile.getAbsolutePath());
            return res;
        }

        if (ct.toLowerCase(Locale.ROOT).startsWith("image/")) {
            Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length);
            if (bmp != null) {
                int maxDim = maxImageDim > 0 ? Math.min(maxImageDim, 2048) : 1280;
                int w = bmp.getWidth();
                int h = bmp.getHeight();
                Bitmap outBmp = bmp;
                if (Math.max(w, h) > maxDim) {
                    float scale = maxDim / (float) Math.max(w, h);
                    int nw = Math.max(1, Math.round(w * scale));
                    int nh = Math.max(1, Math.round(h * scale));
                    outBmp = Bitmap.createScaledBitmap(bmp, nw, nh, true);
                    bmp.recycle();
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                boolean isPng = "image/png".equalsIgnoreCase(ct);
                outBmp.compress(isPng ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, isPng ? 90 : 85, baos);
                res.put("width", outBmp.getWidth());
                res.put("height", outBmp.getHeight());
                res.put("is_image", true);
                res.put("mime_type", isPng ? "image/png" : "image/jpeg");
                res.put("base64", Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP));
                outBmp.recycle();
                return res;
            }
        }

        if (ct.toLowerCase(Locale.ROOT).startsWith("text/")) {
            res.put("text", new String(raw, StandardCharsets.UTF_8));
            return res;
        }

        if (raw.length <= 2 * 1024 * 1024) {
            res.put("base64", Base64.encodeToString(raw, Base64.NO_WRAP));
        } else {
            res.put("ok", false);
            res.put("error", "Attachment exceeds 2MB inline limit (" + raw.length + " bytes); provide save_path to save to disk.");
        }
        return res;
    }

    public static JSONObject getCallLog(Context ctx, int limit) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.READ_CALL_LOG);
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "READ_CALL_LOG permission not granted");
            return res;
        }
        int max = limit > 0 ? Math.min(limit, 100) : 20;
        String[] proj = new String[] {
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION
        };
        JSONArray arr = new JSONArray();
        try (Cursor c = ctx.getContentResolver().query(
                CallLog.Calls.CONTENT_URI, proj, null, null, CallLog.Calls.DATE + " DESC")) {
            if (c != null) {
                while (c.moveToNext() && arr.length() < max) {
                    int type = c.getInt(2);
                    String typeStr = type == CallLog.Calls.INCOMING_TYPE ? "incoming"
                            : (type == CallLog.Calls.OUTGOING_TYPE ? "outgoing"
                            : (type == CallLog.Calls.MISSED_TYPE ? "missed"
                            : (type == CallLog.Calls.REJECTED_TYPE ? "rejected" : String.valueOf(type))));
                    JSONObject obj = new JSONObject();
                    obj.put("number", c.getString(0) != null ? c.getString(0) : "");
                    obj.put("name", c.getString(1) != null ? c.getString(1) : "");
                    obj.put("type", typeStr);
                    obj.put("date_ms", c.getLong(3));
                    obj.put("duration_sec", c.getLong(4));
                    arr.put(obj);
                }
            }
        }
        res.put("ok", true);
        res.put("count", arr.length());
        res.put("calls", arr);
        return res;
    }

    private static void ensurePermission(Context ctx, String perm) {
        if (ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        if (ShizukuBridge.hasPermission()) {
            ShizukuBridge.execShell(ctx, "pm grant " + ctx.getPackageName() + " " + perm);
        }
    }
}
