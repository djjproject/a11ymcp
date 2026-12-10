package com.djjproject.a11ymcp;

import android.Manifest;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Address;
import android.location.Geocoder;
import android.media.MediaPlayer;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.ContactsContract;
import android.provider.Settings;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Additional Automate-inspired helpers: geocoding, Wi-Fi info/scan, file management & storage,
 * sound playback, screen timeout, power-save mode, contact creation, and hardware sensors.
 */
public class ExtraAutomateHelper {
    private static volatile Ringtone activeRingtone = null;
    private static volatile MediaPlayer activePlayer = null;

    @SuppressWarnings("deprecation")
    public static JSONObject geocode(Context ctx, String address, double lat, double lon, boolean hasLatLon) throws Exception {
        JSONObject res = new JSONObject();
        if (!Geocoder.isPresent()) {
            res.put("ok", false);
            res.put("error", "Geocoder service is not available on this device");
            return res;
        }
        Geocoder geocoder = new Geocoder(ctx, Locale.getDefault());
        List<Address> list;
        if (hasLatLon) {
            list = geocoder.getFromLocation(lat, lon, 5);
        } else if (address != null && !address.trim().isEmpty()) {
            list = geocoder.getFromLocationName(address.trim(), 5);
        } else {
            res.put("ok", false);
            res.put("error", "Provide either address or latitude+longitude");
            return res;
        }
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (Address a : list) {
                JSONObject o = new JSONObject();
                o.put("latitude", a.getLatitude());
                o.put("longitude", a.getLongitude());
                String line = a.getMaxAddressLineIndex() >= 0 ? a.getAddressLine(0) : "";
                o.put("address", line != null ? line : "");
                o.put("country", a.getCountryName() != null ? a.getCountryName() : "");
                o.put("admin_area", a.getAdminArea() != null ? a.getAdminArea() : "");
                o.put("locality", a.getLocality() != null ? a.getLocality() : "");
                o.put("sub_locality", a.getSubLocality() != null ? a.getSubLocality() : "");
                o.put("thoroughfare", a.getThoroughfare() != null ? a.getThoroughfare() : "");
                arr.put(o);
            }
        }
        res.put("ok", true);
        res.put("count", arr.length());
        res.put("results", arr);
        return res;
    }

    @SuppressWarnings("deprecation")
    public static JSONObject getWifiInfo(Context ctx, boolean includeScan) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION);
        WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm == null) {
            res.put("ok", false);
            res.put("error", "WifiManager unavailable");
            return res;
        }
        res.put("enabled", wm.isWifiEnabled());
        WifiInfo info = wm.getConnectionInfo();
        if (info != null) {
            String ssid = info.getSSID() != null ? info.getSSID() : "";
            if (ssid.startsWith("\"") && ssid.endsWith("\"") && ssid.length() >= 2) {
                ssid = ssid.substring(1, ssid.length() - 1);
            }
            res.put("ssid", ssid);
            res.put("bssid", info.getBSSID() != null ? info.getBSSID() : "");
            res.put("rssi_dbm", info.getRssi());
            res.put("link_speed_mbps", info.getLinkSpeed());
            res.put("frequency_mhz", info.getFrequency());
            int ip = info.getIpAddress();
            if (ip != 0) {
                String ipStr = (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + "." + ((ip >> 24) & 0xff);
                res.put("ip", ipStr);
            }
        }
        if (includeScan && ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            try {
                wm.startScan();
            } catch (Throwable ignored) {
            }
            List<ScanResult> scans = wm.getScanResults();
            JSONArray arr = new JSONArray();
            if (scans != null) {
                List<ScanResult> sorted = new ArrayList<>(scans);
                Collections.sort(sorted, Comparator.comparingInt((ScanResult s) -> s.level).reversed());
                for (int i = 0; i < Math.min(sorted.size(), 30); i++) {
                    ScanResult sr = sorted.get(i);
                    JSONObject o = new JSONObject();
                    o.put("ssid", sr.SSID != null ? sr.SSID : "");
                    o.put("bssid", sr.BSSID != null ? sr.BSSID : "");
                    o.put("rssi_dbm", sr.level);
                    o.put("frequency_mhz", sr.frequency);
                    arr.put(o);
                }
            }
            res.put("scan_results", arr);
        }
        res.put("ok", true);
        return res;
    }

    public static JSONObject wifiNetworkAction(Context ctx, String action, String ssid, String security, String password, int networkId) throws Exception {
        JSONObject res = new JSONObject();
        if (!ShizukuBridge.hasPermission()) {
            res.put("ok", false);
            res.put("error", "Shizuku permission required for Wi-Fi network management");
            return res;
        }
        String act = action != null ? action.trim().toLowerCase(Locale.ROOT) : "list_saved";
        if ("list_saved".equals(act)) {
            JSONObject jo = new JSONObject(ShizukuBridge.execShell(ctx, "cmd wifi list-networks"));
            res.put("ok", jo.optInt("exit", -1) == 0);
            res.put("networks", jo.optString("stdout", "").trim());
            if (jo.optInt("exit", -1) != 0) res.put("error", jo.optString("stderr", ""));
            return res;
        }
        if ("forget".equals(act)) {
            if (networkId < 0) {
                res.put("ok", false);
                res.put("error", "network_id >= 0 is required (from list_saved)");
                return res;
            }
            JSONObject jo = new JSONObject(ShizukuBridge.execShell(ctx, "cmd wifi forget-network " + networkId));
            res.put("ok", jo.optInt("exit", -1) == 0);
            res.put("stdout", jo.optString("stdout", "").trim());
            if (jo.optInt("exit", -1) != 0) res.put("error", jo.optString("stderr", ""));
            return res;
        }
        if ("connect".equals(act)) {
            if (ssid == null || ssid.trim().isEmpty()) {
                res.put("ok", false);
                res.put("error", "ssid is required");
                return res;
            }
            String sec = (security != null && !security.trim().isEmpty()) ? security.trim().toLowerCase(Locale.ROOT) : "wpa2";
            StringBuilder cmd = new StringBuilder("cmd wifi connect-network ")
                    .append(shellQuote(ssid.trim()))
                    .append(" ")
                    .append(shellQuote(sec));
            if (password != null && !password.isEmpty() && !"open".equals(sec) && !"owe".equals(sec)) {
                cmd.append(" ").append(shellQuote(password));
            }
            JSONObject jo = new JSONObject(ShizukuBridge.execShell(ctx, cmd.toString()));
            res.put("ok", jo.optInt("exit", -1) == 0);
            res.put("stdout", jo.optString("stdout", "").trim());
            if (jo.optInt("exit", -1) != 0) res.put("error", jo.optString("stderr", ""));
            return res;
        }
        res.put("ok", false);
        res.put("error", "Unsupported action: " + act + " (use connect|list_saved|forget)");
        return res;
    }

    public static JSONObject fileManage(Context ctx, String action, String path, String destPath) throws Exception {
        JSONObject res = new JSONObject();
        String act = action != null ? action.trim().toLowerCase(Locale.ROOT) : "";
        if ("storage_info".equals(act)) {
            File ext = Environment.getExternalStorageDirectory();
            StatFs sf = new StatFs(ext.getAbsolutePath());
            long total = sf.getTotalBytes();
            long avail = sf.getAvailableBytes();
            res.put("ok", true);
            res.put("path", ext.getAbsolutePath());
            res.put("total_bytes", total);
            res.put("available_bytes", avail);
            res.put("used_bytes", Math.max(0L, total - avail));
            res.put("available_gb", Math.round(avail / (1024.0 * 1024.0 * 1024.0) * 100.0) / 100.0);
            res.put("total_gb", Math.round(total / (1024.0 * 1024.0 * 1024.0) * 100.0) / 100.0);
            return res;
        }
        if (path == null || path.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "path is required");
            return res;
        }
        String p = path.trim();
        String dp = destPath != null ? destPath.trim() : "";
        if ("delete".equals(act)) {
            File f = new File(p);
            boolean ok = deleteRecursive(f);
            if (!ok && ShizukuBridge.hasPermission()) {
                ok = new JSONObject(ShizukuBridge.execShell(ctx, "rm -rf " + shellQuote(p))).optInt("exit", -1) == 0;
            }
            res.put("ok", ok);
            res.put("path", p);
            return res;
        }
        if ("mkdir".equals(act)) {
            File f = new File(p);
            boolean ok = f.exists() || f.mkdirs();
            if (!ok && ShizukuBridge.hasPermission()) {
                ok = new JSONObject(ShizukuBridge.execShell(ctx, "mkdir -p " + shellQuote(p))).optInt("exit", -1) == 0;
            }
            res.put("ok", ok);
            res.put("path", p);
            return res;
        }
        if ("move".equals(act) || "copy".equals(act)) {
            if (dp.isEmpty()) {
                res.put("ok", false);
                res.put("error", "dest_path is required for " + act);
                return res;
            }
            boolean ok = false;
            if ("move".equals(act)) {
                ok = new File(p).renameTo(new File(dp));
                if (!ok && ShizukuBridge.hasPermission()) {
                    ok = new JSONObject(ShizukuBridge.execShell(ctx, "mv " + shellQuote(p) + " " + shellQuote(dp))).optInt("exit", -1) == 0;
                }
            } else {
                try {
                    copyFile(new File(p), new File(dp));
                    ok = true;
                } catch (Exception ignored) {
                    if (ShizukuBridge.hasPermission()) {
                        ok = new JSONObject(ShizukuBridge.execShell(ctx, "cp -r " + shellQuote(p) + " " + shellQuote(dp))).optInt("exit", -1) == 0;
                    }
                }
            }
            res.put("ok", ok);
            res.put("path", p);
            res.put("dest_path", dp);
            return res;
        }
        res.put("ok", false);
        res.put("error", "Unsupported action: " + act + " (use delete|move|copy|mkdir|storage_info)");
        return res;
    }

    private static boolean deleteRecursive(File f) {
        if (!f.exists()) return false;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRecursive(c);
                }
            }
        }
        return f.delete();
    }

    private static void copyFile(File src, File dst) throws Exception {
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    public static synchronized JSONObject playSound(Context ctx, String type, String filePath, boolean stop) throws Exception {
        JSONObject res = new JSONObject();
        stopActiveSound();
        if (stop) {
            res.put("ok", true);
            res.put("stopped", true);
            return res;
        }
        String t = type != null ? type.trim().toLowerCase(Locale.ROOT) : "notification";
        if ("file".equals(t) || (filePath != null && !filePath.trim().isEmpty())) {
            String fp = filePath != null ? filePath.trim() : "";
            if (fp.isEmpty()) {
                res.put("ok", false);
                res.put("error", "path is required when type=file");
                return res;
            }
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(fp);
            mp.prepare();
            mp.setOnCompletionListener(m -> {
                try { m.release(); } catch (Throwable ignored) {}
                if (activePlayer == m) activePlayer = null;
            });
            mp.start();
            activePlayer = mp;
            res.put("ok", true);
            res.put("playing", fp);
            return res;
        }
        int rtType = "ringtone".equals(t) ? RingtoneManager.TYPE_RINGTONE
                : ("alarm".equals(t) ? RingtoneManager.TYPE_ALARM : RingtoneManager.TYPE_NOTIFICATION);
        Uri uri = RingtoneManager.getDefaultUri(rtType);
        Ringtone r = RingtoneManager.getRingtone(ctx.getApplicationContext(), uri);
        if (r == null) {
            res.put("ok", false);
            res.put("error", "Ringtone unavailable");
            return res;
        }
        r.play();
        activeRingtone = r;
        res.put("ok", true);
        res.put("type", t);
        return res;
    }

    private static void stopActiveSound() {
        if (activeRingtone != null) {
            try { activeRingtone.stop(); } catch (Throwable ignored) {}
            activeRingtone = null;
        }
        if (activePlayer != null) {
            try { activePlayer.stop(); activePlayer.release(); } catch (Throwable ignored) {}
            activePlayer = null;
        }
    }

    public static JSONObject setScreenTimeout(Context ctx, int seconds) throws Exception {
        JSONObject res = new JSONObject();
        if (seconds < 5 || seconds > 3600) {
            res.put("ok", false);
            res.put("error", "seconds must be between 5 and 3600");
            return res;
        }
        int ms = seconds * 1000;
        if (Settings.System.canWrite(ctx)) {
            Settings.System.putInt(ctx.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, ms);
            res.put("ok", true);
        } else if (ShizukuBridge.hasPermission()) {
            JSONObject jo = new JSONObject(ShizukuBridge.execShell(ctx, "settings put system screen_off_timeout " + ms));
            res.put("ok", jo.optInt("exit", -1) == 0);
        } else {
            res.put("ok", false);
            res.put("error", "WRITE_SETTINGS or Shizuku permission required");
            return res;
        }
        res.put("seconds", seconds);
        res.put("timeout_ms", ms);
        return res;
    }

    public static JSONObject setPowerSave(Context ctx, boolean enabled) throws Exception {
        JSONObject res = new JSONObject();
        if (!ShizukuBridge.hasPermission()) {
            res.put("ok", false);
            res.put("error", "Shizuku permission required for power save mode");
            return res;
        }
        JSONObject jo = new JSONObject(ShizukuBridge.execShell(
                ctx, "settings put global low_power " + (enabled ? "1" : "0")));
        res.put("ok", jo.optInt("exit", -1) == 0);
        res.put("enabled", enabled);
        return res;
    }

    public static JSONObject addContact(Context ctx, String name, String phone, String email, String note) throws Exception {
        JSONObject res = new JSONObject();
        if (name == null || name.trim().isEmpty()) {
            res.put("ok", false);
            res.put("error", "name is required");
            return res;
        }
        ensurePermission(ctx, Manifest.permission.WRITE_CONTACTS);
        if (ctx.checkSelfPermission(Manifest.permission.WRITE_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "WRITE_CONTACTS permission not granted");
            return res;
        }
        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        ops.add(ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                .build());
        ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name.trim())
                .build());
        if (phone != null && !phone.trim().isEmpty()) {
            ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phone.trim())
                    .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                    .build());
        }
        if (email != null && !email.trim().isEmpty()) {
            ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Email.DATA, email.trim())
                    .withValue(ContactsContract.CommonDataKinds.Email.TYPE, ContactsContract.CommonDataKinds.Email.TYPE_HOME)
                    .build());
        }
        if (note != null && !note.trim().isEmpty()) {
            ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Note.NOTE, note.trim())
                    .build());
        }
        ContentProviderResult[] results = ctx.getContentResolver().applyBatch(ContactsContract.AUTHORITY, ops);
        res.put("ok", true);
        if (results != null && results.length > 0 && results[0] != null && results[0].uri != null) {
            res.put("raw_contact_id", ContentUris.parseId(results[0].uri));
        }
        res.put("name", name.trim());
        res.put("phone", phone != null ? phone.trim() : "");
        return res;
    }

    public static JSONObject updateContact(
            Context ctx,
            long contactId,
            long rawContactId,
            String name,
            String phone,
            String email,
            String note) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.READ_CONTACTS);
        ensurePermission(ctx, Manifest.permission.WRITE_CONTACTS);
        if (ctx.checkSelfPermission(Manifest.permission.WRITE_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "WRITE_CONTACTS permission not granted");
            return res;
        }
        ContentResolver cr = ctx.getContentResolver();
        long targetRawId = rawContactId;
        if (targetRawId <= 0 && contactId > 0) {
            try (Cursor c = cr.query(
                    ContactsContract.RawContacts.CONTENT_URI,
                    new String[] { ContactsContract.RawContacts._ID },
                    ContactsContract.RawContacts.CONTACT_ID + "=? AND " + ContactsContract.RawContacts.DELETED + "=0",
                    new String[] { String.valueOf(contactId) },
                    null)) {
                if (c != null && c.moveToFirst()) {
                    targetRawId = c.getLong(0);
                }
            }
        }
        if (targetRawId <= 0) {
            res.put("ok", false);
            res.put("error", "Valid raw_contact_id or contact_id is required");
            return res;
        }
        if (name == null && phone == null && email == null && note == null) {
            res.put("ok", false);
            res.put("error", "At least one field (name, phone, email, note) is required");
            return res;
        }
        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        JSONArray updatedFields = new JSONArray();

        if (name != null) {
            String trimmed = name.trim();
            if (!trimmed.isEmpty()) {
                long dataId = findContactDataId(cr, targetRawId, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE);
                if (dataId > 0) {
                    ops.add(ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                            .withSelection(ContactsContract.Data._ID + "=?", new String[] { String.valueOf(dataId) })
                            .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, trimmed)
                            .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, null)
                            .withValue(ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME, null)
                            .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, null)
                            .withValue(ContactsContract.CommonDataKinds.StructuredName.PREFIX, null)
                            .withValue(ContactsContract.CommonDataKinds.StructuredName.SUFFIX, null)
                            .build());
                } else {
                    ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                            .withValue(ContactsContract.Data.RAW_CONTACT_ID, targetRawId)
                            .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                            .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, trimmed)
                            .build());
                }
                updatedFields.put("name");
            }
        }
        if (phone != null) {
            upsertContactDataField(
                    cr, ops, targetRawId,
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    phone.trim(),
                    ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE);
            updatedFields.put("phone");
        }
        if (email != null) {
            upsertContactDataField(
                    cr, ops, targetRawId,
                    ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
                    ContactsContract.CommonDataKinds.Email.DATA,
                    email.trim(),
                    ContactsContract.CommonDataKinds.Email.TYPE,
                    ContactsContract.CommonDataKinds.Email.TYPE_HOME);
            updatedFields.put("email");
        }
        if (note != null) {
            upsertContactDataField(
                    cr, ops, targetRawId,
                    ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE,
                    ContactsContract.CommonDataKinds.Note.NOTE,
                    note.trim(),
                    null,
                    null);
            updatedFields.put("note");
        }
        if (ops.isEmpty()) {
            res.put("ok", false);
            res.put("error", "No valid update operations generated");
            return res;
        }
        cr.applyBatch(ContactsContract.AUTHORITY, ops);
        res.put("ok", true);
        res.put("raw_contact_id", targetRawId);
        if (contactId > 0) {
            res.put("contact_id", contactId);
        }
        res.put("updated_fields", updatedFields);
        return res;
    }

    public static JSONObject deleteContact(Context ctx, long contactId, long rawContactId) throws Exception {
        JSONObject res = new JSONObject();
        ensurePermission(ctx, Manifest.permission.WRITE_CONTACTS);
        if (ctx.checkSelfPermission(Manifest.permission.WRITE_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            res.put("ok", false);
            res.put("error", "WRITE_CONTACTS permission not granted");
            return res;
        }
        int rows;
        if (rawContactId > 0) {
            rows = ctx.getContentResolver().delete(
                    ContactsContract.RawContacts.CONTENT_URI,
                    ContactsContract.RawContacts._ID + "=?",
                    new String[] { String.valueOf(rawContactId) });
        } else if (contactId > 0) {
            rows = ctx.getContentResolver().delete(
                    ContactsContract.RawContacts.CONTENT_URI,
                    ContactsContract.RawContacts.CONTACT_ID + "=?",
                    new String[] { String.valueOf(contactId) });
        } else {
            res.put("ok", false);
            res.put("error", "raw_contact_id or contact_id is required");
            return res;
        }
        res.put("ok", rows > 0);
        res.put("deleted_rows", rows);
        if (contactId > 0) res.put("contact_id", contactId);
        if (rawContactId > 0) res.put("raw_contact_id", rawContactId);
        if (rows <= 0) {
            res.put("error", "Contact not found or not deletable");
        }
        return res;
    }

    private static long findContactDataId(ContentResolver cr, long rawContactId, String mimeType) {
        try (Cursor c = cr.query(
                ContactsContract.Data.CONTENT_URI,
                new String[] { ContactsContract.Data._ID },
                ContactsContract.Data.RAW_CONTACT_ID + "=? AND " + ContactsContract.Data.MIMETYPE + "=?",
                new String[] { String.valueOf(rawContactId), mimeType },
                null)) {
            if (c != null && c.moveToFirst()) {
                return c.getLong(0);
            }
        }
        return -1L;
    }

    private static void upsertContactDataField(
            ContentResolver cr,
            ArrayList<ContentProviderOperation> ops,
            long rawContactId,
            String mimeType,
            String dataColumn,
            String value,
            String typeColumn,
            Integer defaultType) {
        long dataId = findContactDataId(cr, rawContactId, mimeType);
        if (dataId > 0) {
            if (value.isEmpty()) {
                ops.add(ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                        .withSelection(ContactsContract.Data._ID + "=?", new String[] { String.valueOf(dataId) })
                        .build());
            } else {
                ops.add(ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                        .withSelection(ContactsContract.Data._ID + "=?", new String[] { String.valueOf(dataId) })
                        .withValue(dataColumn, value)
                        .build());
            }
        } else if (!value.isEmpty()) {
            ContentProviderOperation.Builder b = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                    .withValue(ContactsContract.Data.MIMETYPE, mimeType)
                    .withValue(dataColumn, value);
            if (typeColumn != null && defaultType != null) {
                b.withValue(typeColumn, defaultType);
            }
            ops.add(b.build());
        }
    }

    public static JSONObject getSensors(Context ctx) throws Exception {
        JSONObject res = new JSONObject();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ensurePermission(ctx, Manifest.permission.ACTIVITY_RECOGNITION);
        }
        SensorManager sm = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) {
            res.put("ok", false);
            res.put("error", "SensorManager unavailable");
            return res;
        }
        int[] types = new int[] {
                Sensor.TYPE_STEP_COUNTER,
                Sensor.TYPE_LIGHT,
                Sensor.TYPE_PROXIMITY,
                Sensor.TYPE_ACCELEROMETER,
                Sensor.TYPE_PRESSURE,
                Sensor.TYPE_AMBIENT_TEMPERATURE
        };
        String[] names = new String[] {
                "step_counter", "light_lux", "proximity_cm", "accelerometer", "pressure_hpa", "ambient_temp_c"
        };
        ConcurrentHashMap<String, float[]> readings = new ConcurrentHashMap<>();
        List<Sensor> registered = new ArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);
        SensorEventListener listener = new SensorEventListener() {
            @Override
            public void onSensorChanged(SensorEvent event) {
                for (int i = 0; i < types.length; i++) {
                    if (event.sensor.getType() == types[i]) {
                        readings.put(names[i], event.values.clone());
                        break;
                    }
                }
                if (readings.size() >= registered.size() && !registered.isEmpty()) {
                    latch.countDown();
                }
            }

            @Override
            public void onAccuracyChanged(Sensor sensor, int accuracy) {
            }
        };
        for (int type : types) {
            Sensor s = sm.getDefaultSensor(type);
            if (s != null) {
                if (sm.registerListener(listener, s, SensorManager.SENSOR_DELAY_UI)) {
                    registered.add(s);
                }
            }
        }
        try {
            latch.await(700L, TimeUnit.MILLISECONDS);
        } finally {
            sm.unregisterListener(listener);
        }
        JSONObject data = new JSONObject();
        for (String key : readings.keySet()) {
            float[] vals = readings.get(key);
            if (vals == null || vals.length == 0) continue;
            if (vals.length == 1 || !"accelerometer".equals(key)) {
                data.put(key, vals[0]);
            } else {
                JSONArray a = new JSONArray();
                for (int i = 0; i < Math.min(3, vals.length); i++) a.put(vals[i]);
                data.put(key, a);
            }
        }
        res.put("ok", true);
        res.put("sensors", data);
        return res;
    }

    public static JSONObject inspectDeeplinks(
            Context ctx, String packageName, boolean includeSchemes, boolean includeRecentStarts) throws Exception {
        JSONObject res = new JSONObject();
        if (!ShizukuBridge.hasPermission()) {
            res.put("ok", false);
            res.put("error", "Shizuku permission required for inspecting deep links and intents");
            return res;
        }
        String pkg = packageName != null ? packageName.trim() : "";
        if (pkg.isEmpty()) {
            McpAccessibilityService svc = McpAccessibilityService.getInstance();
            if (svc != null) {
                pkg = svc.getForegroundPackage();
            }
        }
        if (pkg.isEmpty()) {
            pkg = ShizukuBridge.getActiveVdPackage();
        }
        res.put("package_name", pkg);
        res.put("display_id", McpAccessibilityService.getTargetDisplayId());

        // 1. Current active intents on the device (filtered by package if available)
        String actCmd = pkg.isEmpty()
                ? "dumpsys activity activities | grep -E 'Display #|Hist  #|Intent \\{' | head -n 60"
                : "dumpsys activity activities | grep -E 'Display #|Hist  #|Intent \\{' | grep -B 1 -A 1 " + shellQuote(pkg) + " | head -n 80";
        String actOut = new JSONObject(ShizukuBridge.execShell(ctx, actCmd)).optString("stdout", "");
        JSONArray currentIntents = new JSONArray();
        java.util.regex.Pattern datPat = java.util.regex.Pattern.compile("dat=([^\\s}]+)");
        java.util.regex.Pattern cmpPat = java.util.regex.Pattern.compile("cmp=([^\\s}]+)");
        for (String line : actOut.split("\n")) {
            String t = line.trim();
            if (t.startsWith("Intent {")) {
                JSONObject o = new JSONObject();
                o.put("intent", t);
                java.util.regex.Matcher dm = datPat.matcher(t);
                if (dm.find()) o.put("data_uri", dm.group(1));
                java.util.regex.Matcher cm = cmpPat.matcher(t);
                if (cm.find()) o.put("component", cm.group(1));
                currentIntents.put(o);
            }
        }
        res.put("current_intents", currentIntents);

        // 2. Registered deep link schemes from dumpsys package
        if (includeSchemes && !pkg.isEmpty()) {
            String pkgOut = new JSONObject(ShizukuBridge.execShell(
                    ctx, "dumpsys package " + shellQuote(pkg) + " | sed -n '/Schemes:/,/Non-Data Actions:/p' | head -n 120"))
                    .optString("stdout", "");
            JSONArray schemesArr = new JSONArray();
            java.util.Set<String> seen = new java.util.LinkedHashSet<>();
            String curComp = "";
            for (String line : pkgOut.split("\n")) {
                String t = line.trim();
                if (t.contains(" filter ") && t.contains("/")) {
                    String[] parts = t.split("\\s+");
                    if (parts.length >= 2) curComp = parts[1];
                } else if (t.startsWith("Scheme:")) {
                    String scheme = t.replace("Scheme:", "").replace("\"", "").trim();
                    String key = scheme + "|" + curComp;
                    if (!scheme.isEmpty() && seen.add(key)) {
                        JSONObject o = new JSONObject();
                        o.put("scheme", scheme);
                        o.put("component", curComp);
                        schemesArr.put(o);
                    }
                } else if (t.startsWith("Authority:")) {
                    String auth = t.replace("Authority:", "").replace("\"", "").trim();
                    String key = "auth:" + auth + "|" + curComp;
                    if (!auth.isEmpty() && seen.add(key)) {
                        JSONObject o = new JSONObject();
                        o.put("authority", auth);
                        o.put("component", curComp);
                        schemesArr.put(o);
                    }
                }
            }
            res.put("registered_schemes", schemesArr);
        }

        // 3. Recent ActivityTaskManager START u0 intents
        if (includeRecentStarts) {
            String logCmd = pkg.isEmpty()
                    ? "logcat -d -s ActivityTaskManager:I | grep 'START u0' | tail -n 15"
                    : "logcat -d -s ActivityTaskManager:I | grep 'START u0' | grep " + shellQuote(pkg) + " | tail -n 15";
            String logOut = new JSONObject(ShizukuBridge.execShell(ctx, logCmd)).optString("stdout", "");
            JSONArray recentArr = new JSONArray();
            for (String line : logOut.split("\n")) {
                String t = line.trim();
                if (!t.isEmpty()) recentArr.put(t);
            }
            res.put("recent_starts", recentArr);
        }

        res.put("ok", true);
        return res;
    }

    private static void ensurePermission(Context ctx, String perm) {
        if (ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) return;
        if (ShizukuBridge.hasPermission()) {
            ShizukuBridge.execShell(ctx, "pm grant " + ctx.getPackageName() + " " + perm);
        }
    }

    private static String shellQuote(String s) {
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }
}
