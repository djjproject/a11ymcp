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
import android.widget.Toast;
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
    private static final String ALERT_CHANNEL_ID = "a11ymcp_alerts";
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final AtomicInteger notifyIdSeq = new AtomicInteger(2000);
    private static volatile TextToSpeech ttsInstance = null;
    private static volatile boolean ttsReady = false;

    public static JSONObject getClipboard(Context ctx) throws Exception {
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

    public static JSONObject listApps(Context ctx, String query, boolean includeSystem, int limit) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        String q = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
        int max = limit > 0 ? Math.min(limit, 500) : 100;

        Intent launcher = new Intent(Intent.ACTION_MAIN, null);
        launcher.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> infos = pm.queryIntentActivities(launcher, 0);
        Set<String> seen = new HashSet<>();
        List<JSONObject> items = new ArrayList<>();
        for (ResolveInfo ri : infos) {
            if (ri.activityInfo == null || ri.activityInfo.packageName == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (!seen.add(pkg)) continue;
            boolean isSys = (ri.activityInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
            if (!includeSystem && isSys && q.isEmpty()) {
                continue;
            }
            String label = ri.loadLabel(pm) != null ? ri.loadLabel(pm).toString() : pkg;
            if (!q.isEmpty()) {
                if (!label.toLowerCase(Locale.ROOT).contains(q) && !pkg.toLowerCase(Locale.ROOT).contains(q)) {
                    continue;
                }
            }
            JSONObject obj = new JSONObject();
            obj.put("package_name", pkg);
            obj.put("label", label);
            obj.put("system", isSys);
            items.add(obj);
        }
        Collections.sort(items, Comparator.comparing(o -> o.optString("label", "").toLowerCase(Locale.ROOT)));
        JSONArray arr = new JSONArray();
        for (int i = 0; i < Math.min(items.size(), max); i++) {
            arr.put(items.get(i));
        }
        JSONObject res = new JSONObject();
        res.put("count", arr.length());
        res.put("apps", arr);
        return res;
    }

    public static JSONObject showToast(Context ctx, String text, boolean longDuration) throws Exception {
        mainHandler.post(() -> Toast.makeText(
                ctx.getApplicationContext(),
                text != null ? text : "",
                longDuration ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show());
        JSONObject res = new JSONObject();
        res.put("ok", true);
        return res;
    }

    public static JSONObject showNotification(Context ctx, String title, String text, int id) throws Exception {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        JSONObject res = new JSONObject();
        if (nm == null) {
            res.put("ok", false);
            res.put("error", "NotificationManager unavailable");
            return res;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    ALERT_CHANNEL_ID, "a11ymcp Alerts", NotificationManager.IMPORTANCE_DEFAULT);
            nm.createNotificationChannel(ch);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(ctx, ALERT_CHANNEL_ID)
                : new Notification.Builder(ctx);
        b.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title != null && !title.isEmpty() ? title : "a11ymcp")
                .setContentText(text != null ? text : "")
                .setStyle(new Notification.BigTextStyle().bigText(text != null ? text : ""))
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
        res.put("display_mode", ShizukuBridge.getLaunchMode(ctx));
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

        String[] proj = new String[] {
                Telephony.Sms._ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE
        };
        JSONArray arr = new JSONArray();
        try (Cursor c = ctx.getContentResolver().query(
                Telephony.Sms.CONTENT_URI, proj, null, null, Telephony.Sms.DATE + " DESC")) {
            if (c != null) {
                while (c.moveToNext() && arr.length() < max) {
                    String a = c.getString(1) != null ? c.getString(1) : "";
                    String body = c.getString(2) != null ? c.getString(2) : "";
                    if (!addr.isEmpty() && !a.contains(addr)) continue;
                    if (!q.isEmpty() && !body.toLowerCase(Locale.ROOT).contains(q) && !a.toLowerCase(Locale.ROOT).contains(q)) {
                        continue;
                    }
                    int type = c.getInt(4);
                    JSONObject obj = new JSONObject();
                    obj.put("id", c.getLong(0));
                    obj.put("address", a);
                    obj.put("body", body);
                    obj.put("date_ms", c.getLong(3));
                    obj.put("type", type == Telephony.Sms.MESSAGE_TYPE_INBOX ? "inbox"
                            : (type == Telephony.Sms.MESSAGE_TYPE_SENT ? "sent" : String.valueOf(type)));
                    arr.put(obj);
                }
            }
        }
        res.put("ok", true);
        res.put("count", arr.length());
        res.put("messages", arr);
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
