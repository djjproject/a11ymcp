package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * Per-app A11y access control (blocklist or allowlist).
 * Enforced both on explicit app launch / URL open and on active foreground windows,
 * so blocked apps remain protected even if opened via another launcher, notification, or deep link.
 */
public class AppAccessConfig {
    public static final String PREFS_NAME = "a11y_mcp_app_access";
    public static final String KEY_MODE = "access_mode";
    public static final String KEY_BLOCKED = "blocked_packages";
    public static final String KEY_ALLOWED = "allowed_packages";
    private static final String KEY_DEFAULTS_SEEDED = "defaults_seeded_v2";

    public static final String[] DEFAULT_BLOCKED_PACKAGES = new String[]{
            "com.djjproject.a11ymcp",
            "com.djjproject.a11ymcplite"
    };

    public static final String[] KOREA_SENSITIVE_PACKAGES = new String[]{
            // 본인인증 / 인증서 / OTP (6)
            "com.sktelecom.tauth",
            "kr.go.mobileid",
            "com.sci.siren24.ipin",
            "com.kjbank.smart.airbank",
            "com.dreammirae.nh.android",
            "com.softforum.xecureanysign",
            // 결제 / 간편결제 (7)
            "com.naverfin.payapp",
            "com.nhnent.payapp",
            "com.mysmilepay.app",
            "com.lotte.lpay",
            "com.elevenst.skpay",
            "kvp.jjy.MispAndroid320",
            "com.finnq.f1",
            // 카드사 (6)
            "com.shcard.smartpay",
            "com.shinhancard.localpayplatform",
            "com.hanaskcard.paycla",
            "com.hyundaicard.appcard",
            "kr.co.samsungcard.mpocket",
            "com.lcacApp",
            // 은행 / 증권 (3)
            "kr.co.busanbank.mbp",
            "com.wr.biz.sb",
            "com.truefriend.smartnewa",
            // 계좌통합 / 세무 (4)
            "com.kftc.payinfo.android",
            "kr.go.nts.android",
            "kr.go.wetax.android",
            "kr.or.giro.android"
    };

    public static final String MODE_BLOCKLIST = "blocklist";
    public static final String MODE_ALLOWLIST = "allowlist";

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static boolean isPackageInstalled(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return false;
        if (pkg.equals(ctx.getPackageName())) return true;
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void ensureDefaultsSeeded(Context ctx) {
        if (ctx == null) return;
        SharedPreferences sp = prefs(ctx);
        if (sp.getBoolean(KEY_DEFAULTS_SEEDED, false)) return;
        Set<String> stored = sp.getStringSet(KEY_BLOCKED, null);
        Set<String> merged = stored != null ? new HashSet<>(stored) : new HashSet<>();
        for (String pkg : DEFAULT_BLOCKED_PACKAGES) {
            if (isPackageInstalled(ctx, pkg)) {
                merged.add(pkg);
            } else {
                merged.remove(pkg);
            }
        }
        sp.edit()
                .putStringSet(KEY_BLOCKED, merged)
                .putBoolean(KEY_DEFAULTS_SEEDED, true)
                .apply();
    }

    public static String getMode(Context ctx) {
        if (ctx == null) return MODE_BLOCKLIST;
        String m = prefs(ctx).getString(KEY_MODE, MODE_BLOCKLIST);
        return MODE_ALLOWLIST.equals(m) ? MODE_ALLOWLIST : MODE_BLOCKLIST;
    }

    public static void setMode(Context ctx, String mode) {
        if (ctx == null) return;
        String norm = MODE_ALLOWLIST.equals(mode) ? MODE_ALLOWLIST : MODE_BLOCKLIST;
        prefs(ctx).edit().putString(KEY_MODE, norm).apply();
    }

    public static Set<String> getSelectedPackages(Context ctx) {
        return getSelectedPackages(ctx, getMode(ctx));
    }

    public static Set<String> getSelectedPackages(Context ctx, String mode) {
        if (ctx == null) return new HashSet<>();
        ensureDefaultsSeeded(ctx);
        String key = MODE_ALLOWLIST.equals(mode) ? KEY_ALLOWED : KEY_BLOCKED;
        Set<String> stored = prefs(ctx).getStringSet(key, null);
        return stored != null ? new HashSet<>(stored) : new HashSet<>();
    }

    public static void setPackageSelected(Context ctx, String mode, String pkg, boolean selected) {
        if (ctx == null || pkg == null || pkg.trim().isEmpty()) return;
        String clean = pkg.trim();
        String key = MODE_ALLOWLIST.equals(mode) ? KEY_ALLOWED : KEY_BLOCKED;
        Set<String> cur = getSelectedPackages(ctx, mode);
        if (selected) {
            cur.add(clean);
        } else {
            cur.remove(clean);
        }
        prefs(ctx).edit().putStringSet(key, cur).apply();
    }

    public static void clearSelectedPackages(Context ctx, String mode) {
        if (ctx == null) return;
        String key = MODE_ALLOWLIST.equals(mode) ? KEY_ALLOWED : KEY_BLOCKED;
        prefs(ctx).edit().putStringSet(key, new HashSet<>()).apply();
    }

    public static int addKoreaSensitivePreset(Context ctx) {
        if (ctx == null) return -1;
        Set<String> cur = getSelectedPackages(ctx, MODE_BLOCKLIST);
        int installedCount = 0;
        for (String pkg : KOREA_SENSITIVE_PACKAGES) {
            if (isPackageInstalled(ctx, pkg)) {
                installedCount++;
                cur.add(pkg);
            }
        }
        if (installedCount > 0) {
            prefs(ctx).edit().putStringSet(KEY_BLOCKED, cur).apply();
        }
        return installedCount;
    }

    public static int getSelectedCount(Context ctx) {
        return getSelectedPackages(ctx).size();
    }

    public static boolean isAppAllowed(Context ctx, String packageName) {
        if (ctx == null) return true;
        String pkg = packageName != null ? packageName.trim() : "";
        String mode = getMode(ctx);
        if (MODE_ALLOWLIST.equals(mode)) {
            if (pkg.isEmpty()) return false;
            return getSelectedPackages(ctx, MODE_ALLOWLIST).contains(pkg);
        }
        if (pkg.isEmpty()) return true;
        return !getSelectedPackages(ctx, MODE_BLOCKLIST).contains(pkg);
    }

    /**
     * Checks all visible packages on the target display.
     * Returns the first blocked package name, or null if all are allowed.
     */
    public static String findBlockedPackage(Context ctx, Collection<String> activePackages) {
        if (ctx == null) return null;
        String mode = getMode(ctx);
        if (activePackages == null || activePackages.isEmpty()) {
            return MODE_ALLOWLIST.equals(mode) ? "(unknown)" : null;
        }
        for (String pkg : activePackages) {
            if (pkg == null || pkg.trim().isEmpty()) continue;
            if (!isAppAllowed(ctx, pkg)) {
                return pkg.trim();
            }
        }
        return null;
    }

    /**
     * Resolves the default handler package for a URL / deep link (if any).
     */
    public static String resolveUrlTargetPackage(Context ctx, String url, String explicitPkg) {
        if (explicitPkg != null && !explicitPkg.trim().isEmpty()) {
            return explicitPkg.trim();
        }
        if (ctx == null || url == null || url.trim().isEmpty()) return "";
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url.trim()));
            PackageManager pm = ctx.getPackageManager();
            ResolveInfo ri = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null) {
                String p = ri.activityInfo.packageName;
                if (!"android".equals(p)) {
                    return p;
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static String buildBlockedMessage(Context ctx, String pkg, boolean fromForeground) {
        Context localizedCtx = AppLanguage.wrap(ctx);
        String mode = getMode(ctx);
        String modeDesc = MODE_ALLOWLIST.equals(mode)
                ? localizedCtx.getString(R.string.app_access_mode_allowlist_label)
                : localizedCtx.getString(R.string.app_access_mode_blocklist_label);
        if (fromForeground) {
            return localizedCtx.getString(R.string.app_access_blocked_active_fmt, pkg, modeDesc);
        }
        return localizedCtx.getString(R.string.app_access_blocked_fmt, pkg, modeDesc);
    }

    public static String getSummaryLabel(Context ctx) {
        String mode = getMode(ctx);
        int count = getSelectedCount(ctx);
        if (MODE_ALLOWLIST.equals(mode)) {
            return ctx.getString(R.string.app_access_summary_allow_fmt, count);
        }
        return ctx.getString(R.string.app_access_summary_block_fmt, count);
    }
}
