package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Opt-in interactive confirmation guard for sensitive MCP UI clicks (e.g. transfer/payment/delete).
 * Disabled by default; applies only to interactive MCP calls (never to local ScriptRunner routines).
 */
public final class SensitiveActionGuard {
    private static final String PREFS_NAME = "a11y_mcp_security";
    private static final String KEY_SENSITIVE_CONFIRM = "sensitive_action_confirm_enabled";

    private static final String[] SENSITIVE_KEYWORDS = new String[]{
            "송금", "이체", "결제", "결제하기", "송금하기", "이체하기", "구매하기", "주문하기",
            "회원탈퇴", "계정 삭제", "초기화",
            "transfer", "send money", "pay now", "checkout", "purchase", "buy now",
            "place order", "complete order", "confirm payment", "confirm purchase",
            "withdraw", "wire transfer", "cash out", "delete account", "close account",
            "factory reset", "erase all"
    };

    private static final class PendingConfirm {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean approved = new AtomicBoolean(false);
    }

    private static final ConcurrentHashMap<String, PendingConfirm> PENDING = new ConcurrentHashMap<>();

    private SensitiveActionGuard() {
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
        if (ctx == null) return false;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getBoolean(KEY_SENSITIVE_CONFIRM, false);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SENSITIVE_CONFIRM, enabled).apply();
    }

    public static String matchSensitiveKeyword(String label) {
        if (label == null || label.trim().isEmpty()) return null;
        String low = label.trim().toLowerCase(Locale.ROOT);
        for (String kw : SENSITIVE_KEYWORDS) {
            if (low.contains(kw)) {
                return kw;
            }
        }
        return null;
    }

    public static boolean requestUserApproval(Context ctx, String targetLabel, String matchedKeyword, String clientName) {
        if (ctx == null) return false;
        String reqId = UUID.randomUUID().toString();
        PendingConfirm pc = new PendingConfirm();
        PENDING.put(reqId, pc);
        try {
            Intent i = new Intent(ctx.getApplicationContext(), SensitiveActionConfirmActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            i.putExtra(SensitiveActionConfirmActivity.EXTRA_REQ_ID, reqId);
            i.putExtra(SensitiveActionConfirmActivity.EXTRA_TARGET_LABEL, targetLabel != null ? targetLabel : "");
            i.putExtra(SensitiveActionConfirmActivity.EXTRA_KEYWORD, matchedKeyword != null ? matchedKeyword : "");
            i.putExtra(SensitiveActionConfirmActivity.EXTRA_CLIENT_NAME, clientName != null ? clientName : "MCP AI");
            ctx.getApplicationContext().startActivity(i);
            boolean answered = pc.latch.await(30, TimeUnit.SECONDS);
            return answered && pc.approved.get();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Throwable ignored) {
            return false;
        } finally {
            PENDING.remove(reqId);
        }
    }

    static void complete(String reqId, boolean approved) {
        if (reqId == null) return;
        PendingConfirm pc = PENDING.get(reqId);
        if (pc != null) {
            pc.approved.set(approved);
            pc.latch.countDown();
        }
    }
}
