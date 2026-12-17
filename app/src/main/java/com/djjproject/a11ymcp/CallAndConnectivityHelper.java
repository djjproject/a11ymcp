package com.djjproject.a11ymcp;

import android.Manifest;
import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.TrafficStats;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.telecom.TelecomManager;
import android.telephony.SignalStrength;
import android.telephony.TelephonyManager;
import java.lang.reflect.Method;
import java.util.Calendar;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Full-only Wave 4 helper for call state/answering, audio routing, Wi-Fi hotspot, and data usage.
 */
public final class CallAndConnectivityHelper {
    private CallAndConnectivityHelper() {
    }

    public static JSONObject answerCall(Context ctx, String action) throws Exception {
        JSONObject out = new JSONObject();
        String act = (action != null && !action.trim().isEmpty())
                ? action.trim().toLowerCase(Locale.US) : "answer";
        TelecomManager tm = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
        if (tm == null) {
            out.put("ok", false);
            out.put("error", "TelecomManager unavailable");
            return out;
        }
        boolean hasPerm = ctx.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS)
                == PackageManager.PERMISSION_GRANTED;

        if ("silence_ringer".equals(act)) {
            if (!hasPerm) {
                out.put("ok", false);
                out.put("error", "ANSWER_PHONE_CALLS permission required");
                return out;
            }
            tm.silenceRinger();
            out.put("ok", true);
            out.put("action", "silence_ringer");
            return out;
        }
        if ("answer".equals(act)) {
            if (hasPerm) {
                tm.acceptRingingCall();
                out.put("ok", true);
                out.put("action", "answer");
                out.put("method", "telecom");
                return out;
            }
            String sh = ShellBackendRegistry.get().execShell(ctx, "input keyevent KEYCODE_HEADSETHOOK");
            JSONObject shObj = new JSONObject(sh);
            boolean ok = shObj.optBoolean("ok", false);
            out.put("ok", ok);
            out.put("action", "answer");
            out.put("method", "shell_headsethook");
            if (!ok) {
                out.put("error", shObj.optString("error", "ANSWER_PHONE_CALLS permission denied"));
            }
            return out;
        }
        out.put("ok", false);
        out.put("error", "Unknown action: " + act);
        return out;
    }

    public static JSONObject getCallState(Context ctx) throws Exception {
        JSONObject out = new JSONObject();
        TelecomManager tm = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        TelephonyManager tel = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);

        boolean inCall = false;
        try {
            if (tm != null && ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
                inCall = tm.isInCall();
            }
        } catch (Throwable ignored) {
        }

        int callState = TelephonyManager.CALL_STATE_IDLE;
        try {
            if (tel != null) {
                if (Build.VERSION.SDK_INT >= 31
                        && ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
                    callState = tel.getCallStateForSubscription();
                } else {
                    callState = tel.getCallState();
                }
            }
        } catch (Throwable ignored) {
        }

        String stateStr = "IDLE";
        if (callState == TelephonyManager.CALL_STATE_RINGING) stateStr = "RINGING";
        else if (callState == TelephonyManager.CALL_STATE_OFFHOOK || inCall) stateStr = "OFFHOOK";

        String audioMode = "NORMAL";
        if (am != null) {
            int m = am.getMode();
            if (m == AudioManager.MODE_RINGTONE) audioMode = "RINGTONE";
            else if (m == AudioManager.MODE_IN_CALL) audioMode = "IN_CALL";
            else if (m == AudioManager.MODE_IN_COMMUNICATION) audioMode = "IN_COMMUNICATION";
        }
        out.put("ok", true);
        out.put("state", stateStr);
        out.put("in_call", inCall || !"IDLE".equals(stateStr));
        out.put("audio_mode", audioMode);
        return out;
    }

    public static JSONObject controlAudioRoute(
            Context ctx, String action, Boolean speakerphone, Boolean micMute) throws Exception {
        JSONObject out = new JSONObject();
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) {
            out.put("ok", false);
            out.put("error", "AudioManager unavailable");
            return out;
        }
        String act = (action != null && !action.trim().isEmpty())
                ? action.trim().toLowerCase(Locale.US) : "get";
        if ("set".equals(act)) {
            if (speakerphone != null) {
                am.setSpeakerphoneOn(speakerphone);
            }
            if (micMute != null) {
                am.setMicrophoneMute(micMute);
            }
        } else if (!"get".equals(act)) {
            out.put("ok", false);
            out.put("error", "Unknown action: " + act);
            return out;
        }

        JSONArray devices = new JSONArray();
        AudioDeviceInfo[] outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        if (outs != null) {
            for (AudioDeviceInfo d : outs) {
                devices.put(mapAudioDeviceType(d.getType()));
            }
        }
        out.put("ok", true);
        out.put("speakerphone", am.isSpeakerphoneOn());
        out.put("mic_muted", am.isMicrophoneMute());
        out.put("output_devices", devices);
        return out;
    }

    private static String mapAudioDeviceType(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_EARPIECE: return "BUILTIN_EARPIECE";
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return "BUILTIN_SPEAKER";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: return "WIRED_HEADSET";
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: return "WIRED_HEADPHONES";
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: return "BLUETOOTH_SCO";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: return "BLUETOOTH_A2DP";
            case AudioDeviceInfo.TYPE_USB_DEVICE: return "USB_DEVICE";
            case AudioDeviceInfo.TYPE_USB_HEADSET: return "USB_HEADSET";
            case AudioDeviceInfo.TYPE_HEARING_AID: return "HEARING_AID";
            default: return "TYPE_" + type;
        }
    }

    public static JSONObject controlHotspot(Context ctx, String action) throws Exception {
        JSONObject out = new JSONObject();
        String act = (action != null && !action.trim().isEmpty())
                ? action.trim().toLowerCase(Locale.US) : "status";

        if ("status".equals(act)) {
            Boolean enabled = null;
            try {
                WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    Method m = wm.getClass().getDeclaredMethod("isWifiApEnabled");
                    m.setAccessible(true);
                    Object r = m.invoke(wm);
                    if (r instanceof Boolean) {
                        enabled = (Boolean) r;
                    }
                }
            } catch (Throwable ignored) {
            }
            if (enabled == null) {
                JSONObject sh = new JSONObject(ShellBackendRegistry.get().execShell(ctx, "dumpsys wifi | grep -i SoftAp"));
                String stdout = sh.optString("stdout", "").toLowerCase(Locale.US);
                enabled = stdout.contains("curstate=started") || stdout.contains("ap_enabled");
            }
            out.put("ok", true);
            out.put("hotspot_enabled", enabled);
            return out;
        }

        if ("on".equals(act) || "off".equals(act)) {
            boolean turnOn = "on".equals(act);
            String[] cmds = turnOn
                    ? new String[] { "cmd wifi start-softap a11ymcp-ap open", "cmd connectivity tether wifi on" }
                    : new String[] { "cmd wifi stop-softap", "cmd connectivity tether wifi off" };
            String lastErr = "Hotspot control unsupported on this ROM";
            for (String cmd : cmds) {
                JSONObject sh = new JSONObject(ShellBackendRegistry.get().execShell(ctx, cmd));
                if (sh.optBoolean("ok", false)) {
                    out.put("ok", true);
                    out.put("action", act);
                    out.put("command", cmd);
                    return out;
                }
                String err = sh.optString("stderr", sh.optString("error", ""));
                if (!err.isEmpty()) lastErr = err;
            }
            out.put("ok", false);
            out.put("error", lastErr);
            return out;
        }

        out.put("ok", false);
        out.put("error", "Unknown action: " + act);
        return out;
    }

    public static JSONObject getDataUsage(Context ctx, String period) throws Exception {
        JSONObject out = new JSONObject();
        String p = (period != null && !period.trim().isEmpty())
                ? period.trim().toLowerCase(Locale.US) : "month";
        long endMs = System.currentTimeMillis();
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(endMs);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if ("7d".equals(p)) {
            cal.add(Calendar.DAY_OF_YEAR, -6);
        } else if (!"today".equals(p)) {
            p = "month";
            cal.set(Calendar.DAY_OF_MONTH, 1);
        }
        long startMs = cal.getTimeInMillis();

        long mobileRx = -1, mobileTx = -1, wifiRx = -1, wifiTx = -1;
        String source = "network_stats";
        try {
            NetworkStatsManager nsm = (NetworkStatsManager) ctx.getSystemService(Context.NETWORK_STATS_SERVICE);
            if (nsm != null) {
                NetworkStats.Bucket mb = nsm.querySummaryForDevice(ConnectivityManager.TYPE_MOBILE, null, startMs, endMs);
                if (mb != null) {
                    mobileRx = mb.getRxBytes();
                    mobileTx = mb.getTxBytes();
                }
                NetworkStats.Bucket wb = nsm.querySummaryForDevice(ConnectivityManager.TYPE_WIFI, "", startMs, endMs);
                if (wb != null) {
                    wifiRx = wb.getRxBytes();
                    wifiTx = wb.getTxBytes();
                }
            }
        } catch (Throwable ignored) {
        }
        if (mobileRx < 0 && wifiRx < 0) {
            source = "traffic_stats_boot";
            mobileRx = Math.max(0L, TrafficStats.getMobileRxBytes());
            mobileTx = Math.max(0L, TrafficStats.getMobileTxBytes());
            long totRx = Math.max(0L, TrafficStats.getTotalRxBytes());
            long totTx = Math.max(0L, TrafficStats.getTotalTxBytes());
            wifiRx = Math.max(0L, totRx - mobileRx);
            wifiTx = Math.max(0L, totTx - mobileTx);
        }

        out.put("ok", true);
        out.put("period", p);
        out.put("source", source);
        out.put("mobile_rx_bytes", Math.max(0L, mobileRx));
        out.put("mobile_tx_bytes", Math.max(0L, mobileTx));
        out.put("wifi_rx_bytes", Math.max(0L, wifiRx));
        out.put("wifi_tx_bytes", Math.max(0L, wifiTx));

        try {
            TelephonyManager tel = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
            if (tel != null) {
                out.put("operator", tel.getNetworkOperatorName() != null ? tel.getNetworkOperatorName() : "");
                if (ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
                    out.put("network_type", mapNetworkType(tel.getDataNetworkType()));
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    SignalStrength ss = tel.getSignalStrength();
                    if (ss != null) {
                        out.put("signal_level", ss.getLevel());
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String mapNetworkType(int type) {
        if (type == 20) return "5G_NR";
        switch (type) {
            case TelephonyManager.NETWORK_TYPE_LTE: return "LTE";
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA:
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSPAP:
            case TelephonyManager.NETWORK_TYPE_UMTS: return "3G";
            case TelephonyManager.NETWORK_TYPE_GPRS:
            case TelephonyManager.NETWORK_TYPE_EDGE: return "2G";
            default: return "UNKNOWN";
        }
    }
}
