package com.djjproject.a11ymcp;

import android.content.Context;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strips invisible Unicode characters (anti-injection / anti-evasion) and
 * guards high-risk financial actions (remittance/transfer/withdrawal).
 */
public final class RiskGuard {
    public static final String KEY_RISK_GUARD_ENABLED = "risk_guard_enabled";
    public static final String KEY_APPLY_GUARDS_TO_ROUTINES = "apply_security_guards_to_routines";

    private static final Pattern FORMAT_CHARS = Pattern.compile(
            "[\\p{Cf}\\u034f\\u115f\\u1160\\u17b4\\u17b5\\u180b-\\u180f\\u3164\\ufe00-\\ufe0f\\uffa0]|\\uDB40[\\uDC00-\\uDC7F]");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern CAMEL_SPLIT = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])");

    private static final String LOOK_FROM = "аеорсхіуѕјοαρνικτ";
    private static final String LOOK_TO   = "aeopcxiysjoapvikt";

    private static final Pattern TEXT_RULE = Pattern.compile(
            "송금|이체|출금|계좌\\s*보내기|돈\\s*보내기"
                    + "|\\btransfer\\s*(money|funds|now)\\b"
                    + "|\\bfunds?\\s*transfer\\b"
                    + "|\\bremit\\b|remittance"
                    + "|\\b(wire|bank|money|instant|internal|external)\\s*transfer\\b"
                    + "|\\bwire\\s*(money|funds)\\b"
                    + "|\\bsend\\s*(money|funds|payment|cash)\\b"
                    + "|\\bcash\\s*out\\b"
                    + "|\\bpay\\s*bill\\b|\\bmake\\s*(a\\s*)?payment\\b"
                    + "|\\bconfirm\\s*(transfer|payment|withdrawal)\\b"
                    + "|\\bwithdraw(al)?\\b");

    private static final Pattern ID_RULE = Pattern.compile(
            "\\b(remit|songgeum|send\\s*(money|funds|payment)|cash\\s*out|wire\\s*transfer|pay\\s*now|withdraw(al)?|transfer\\s+(money|bank|account|amount|funds))\\b");

    private static final String[] RISKY_URL_SCHEMES = {
            "supertoss://", "kakaopay://", "kftc-bankpay://",
            "ispmobile://", "kb-acp://", "shinhan-sr-ansimclick://",
            "paypal://", "venmo://", "cashapp://", "zelle://",
            "revolut://", "wise://", "upi://"
    };

    private RiskGuard() {
    }

    private static final ThreadLocal<Boolean> ROUTINE_BYPASS = new ThreadLocal<>();

    public static void setRoutineBypass(boolean bypass) {
        if (bypass) {
            ROUTINE_BYPASS.set(Boolean.TRUE);
        } else {
            ROUTINE_BYPASS.remove();
        }
    }

    public static boolean isRoutineBypassed() {
        return Boolean.TRUE.equals(ROUTINE_BYPASS.get());
    }

    public static boolean isEnabled(Context ctx) {
        if (isRoutineBypassed()) return false;
        if (ctx == null) return true;
        return ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_RISK_GUARD_ENABLED, true);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_RISK_GUARD_ENABLED, enabled)
                .apply();
    }

    /**
     * When false (default), routines bypass RiskGuard, SensitiveActionGuard, and FLAG_SECURE.
     * When true, routines follow the same 3 security guard toggles as MCP calls.
     */
    public static boolean isApplyGuardsToRoutines(Context ctx) {
        if (ctx == null) return false;
        return ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_APPLY_GUARDS_TO_ROUTINES, false);
    }

    public static void setApplyGuardsToRoutines(Context ctx, boolean apply) {
        if (ctx == null) return;
        ctx.getApplicationContext()
                .getSharedPreferences(ShizukuBridge.UI_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_APPLY_GUARDS_TO_ROUTINES, apply)
                .apply();
    }

    public static String stripInvisible(String s) {
        if (s == null || s.isEmpty()) return "";
        return FORMAT_CHARS.matcher(s).replaceAll("");
    }

    public static String normalize(String s) {
        if (s == null || s.isEmpty()) return "";
        String first = stripInvisible(s);
        String nfkc = Normalizer.normalize(first, Normalizer.Form.NFKC);
        String second = stripInvisible(nfkc)
                .toLowerCase(Locale.ROOT)
                .replace('_', ' ');
        StringBuilder sb = new StringBuilder(second.length());
        for (int i = 0; i < second.length(); i++) {
            char c = second.charAt(i);
            int idx = LOOK_FROM.indexOf(c);
            sb.append(idx >= 0 ? LOOK_TO.charAt(idx) : c);
        }
        return MULTI_SPACE.matcher(sb.toString()).replaceAll(" ").trim();
    }

    public static String classifyText(String text) {
        String norm = normalize(text);
        if (norm.isEmpty()) return null;
        Matcher m = TEXT_RULE.matcher(norm);
        return m.find() ? m.group() : null;
    }

    public static String classifyResId(String resId) {
        if (resId == null || resId.isEmpty()) return null;
        int slash = resId.lastIndexOf('/');
        String name = (slash >= 0 && slash + 1 < resId.length()) ? resId.substring(slash + 1) : resId;
        String split = CAMEL_SPLIT.matcher(name).replaceAll(" ");
        String norm = normalize(split);
        if (norm.isEmpty()) return null;
        Matcher m = ID_RULE.matcher(norm);
        return m.find() ? m.group() : null;
    }

    public static String classifyUrl(String url) {
        if (url == null || url.trim().isEmpty()) return null;
        String lower = stripInvisible(url).trim().toLowerCase(Locale.ROOT);
        for (String scheme : RISKY_URL_SCHEMES) {
            if (lower.startsWith(scheme)) {
                return scheme;
            }
        }
        return classifyText(url);
    }
}
