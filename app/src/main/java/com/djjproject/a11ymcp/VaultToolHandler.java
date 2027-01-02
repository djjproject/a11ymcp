package com.djjproject.a11ymcp;

import android.content.Context;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Isolated MCP tool schema builder and executor for the local encrypted secret vault.
 * Keeps McpHttpServer thin and enforces opt-in, strict package validation, AppAccessConfig,
 * confirmation, and atomic target verification in one place.
 */
final class VaultToolHandler {
    static final String TOOL_LIST = "a11y_vault_list";
    static final String TOOL_PROMPT = "a11y_vault_prompt";
    static final String TOOL_FILL = "a11y_vault_fill";

    private VaultToolHandler() {
    }

    static boolean isVaultTool(String name) {
        return TOOL_LIST.equals(name) || TOOL_PROMPT.equals(name) || TOOL_FILL.equals(name);
    }

    static void appendToolsSchema(JSONArray tools) throws Exception {
        tools.put(McpHttpServer.toolDef(
                TOOL_LIST,
                "List stored secret vault keys and policy metadata only (label, allowed_packages, require_confirm, password_only). Never returns plaintext values.",
                new JSONObject()));

        JSONObject promptProps = new JSONObject();
        promptProps.put("key", McpHttpServer.propDef("string",
                "Secret key name matching [A-Za-z0-9._-]{1,64} (e.g. naver_pw, card_pin)"));
        promptProps.put("label", McpHttpServer.propDef("string",
                "Optional human-readable label displayed on the secure input sheet"));
        promptProps.put("hint", McpHttpServer.propDef("string",
                "Optional short helper text shown to the user"));
        promptProps.put("input_type", McpHttpServer.propDef("string",
                "Input mode: 'password' (default), 'pin', or 'text'"));
        JSONObject pkgArrSchema = new JSONObject();
        pkgArrSchema.put("type", "array");
        pkgArrSchema.put("items", McpHttpServer.propDef("string", "Android package name"));
        pkgArrSchema.put("description",
                "Allowed Android package names for blind fill (required for new keys; defaults to current foreground app if omitted).");
        promptProps.put("allowed_packages", pkgArrSchema);
        promptProps.put("require_confirm", McpHttpServer.propDef("boolean",
                "Require user approval before blind fill (default true)"));
        promptProps.put("password_only", McpHttpServer.propDef("boolean",
                "Restrict blind fill to isPassword() editable fields only (default true)"));
        promptProps.put("timeout_sec", McpHttpServer.propDef("integer",
                "Seconds to wait for user input on the device (15-300, default 90)"));
        tools.put(McpHttpServer.toolDef(
                TOOL_PROMPT,
                "Show a FLAG_SECURE input sheet on the device so the user can enter or update a secret directly into the local encrypted vault. Never returns the entered value.",
                promptProps,
                "key"));

        JSONObject fillProps = new JSONObject();
        fillProps.put("key", McpHttpServer.propDef("string",
                "Stored secret key name to decrypt in memory and inject"));
        fillProps.put("node_id", McpHttpServer.propDef("integer",
                "Optional target node_id from a11y_dump"));
        fillProps.put("stable_key", McpHttpServer.propDef("string",
                "Optional target stable_key (@xxxxxxxx)"));
        fillProps.put("resource_id", McpHttpServer.propDef("string",
                "Optional target resourceId"));
        fillProps.put("wait_ms", McpHttpServer.propDef("integer",
                "Optional event-driven wait timeout in ms if target input is not yet ready (0-10000, default 0)"));
        tools.put(McpHttpServer.toolDef(
                TOOL_FILL,
                "Blind-inject a secret from the local encrypted vault directly into a verified editable field without exposing plaintext, diffs, or follow-up actions.",
                fillProps,
                "key"));
    }

    static JSONObject handleTool(
            Context ctx,
            String name,
            JSONObject args,
            McpHttpServer.AuthContext authCtx) throws Exception {
        if (!SecretVaultStore.isMcpEnabled(ctx)) {
            return err("vault_mcp_disabled",
                    "Secret vault MCP access is disabled. Enable it in A11yMCP (Safety -> Secret Vault).");
        }
        JSONObject safeArgs = args != null ? args : new JSONObject();
        if (TOOL_LIST.equals(name)) {
            return handleList(ctx);
        }
        if (TOOL_PROMPT.equals(name)) {
            return handlePrompt(ctx, safeArgs, authCtx);
        }
        if (TOOL_FILL.equals(name)) {
            return handleFill(ctx, safeArgs, authCtx);
        }
        return err("unknown_vault_tool", "Unsupported vault tool.");
    }

    private static JSONObject handleList(Context ctx) throws Exception {
        List<SecretVaultStore.SecretMeta> list;
        try {
            list = SecretVaultStore.listMetadataStrict(ctx);
        } catch (SecretVaultStore.VaultDbException e) {
            return err("vault_db_error", "Failed to read secret vault database.");
        }
        JSONArray items = new JSONArray();
        for (SecretVaultStore.SecretMeta m : list) {
            items.put(m.toJson());
        }
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("count", items.length());
        out.put("items", items);
        return out;
    }

    private static JSONObject handlePrompt(
            Context ctx,
            JSONObject args,
            McpHttpServer.AuthContext authCtx) throws Exception {
        String key = args.optString("key", "").trim();
        if (!SecretVaultStore.isValidKey(key)) {
            return err("invalid_key", "Key must match [A-Za-z0-9._-]{1,64}.");
        }

        String inputType = args.optString("input_type", "password").trim().toLowerCase(Locale.US);
        if (!"password".equals(inputType) && !"pin".equals(inputType)
                && !"number_password".equals(inputType) && !"text".equals(inputType)) {
            return err("invalid_input_type", "input_type must be 'password', 'pin', or 'text'.");
        }

        List<String> allowedPkgs;
        try {
            allowedPkgs = parseAllowedPackagesArg(args);
        } catch (SecretVaultStore.InvalidPackageException e) {
            return err("invalid_package", "Invalid Android package name: " + e.invalidToken);
        }

        SecretVaultStore.SecretMeta existing;
        try {
            existing = SecretVaultStore.getMetaStrict(ctx, key);
        } catch (SecretVaultStore.VaultDbException e) {
            return err("vault_db_error", "Failed to read secret vault database.");
        }

        if (allowedPkgs.isEmpty()) {
            if (existing != null && !existing.allowedPackages.isEmpty()) {
                allowedPkgs = existing.allowedPackages;
            } else {
                McpAccessibilityService svc = McpAccessibilityService.getInstance();
                String fgPkg = (svc != null) ? svc.getForegroundPackage() : "";
                if (fgPkg != null) fgPkg = fgPkg.trim();
                if (fgPkg != null
                        && SecretVaultStore.isValidPackageName(fgPkg)
                        && !fgPkg.equals(ctx.getPackageName())
                        && AppAccessConfig.isAppAllowed(ctx, fgPkg)) {
                    allowedPkgs = Collections.singletonList(fgPkg);
                }
            }
        }
        if (allowedPkgs.isEmpty()) {
            return err("allowed_packages_required",
                    "Provide at least one valid package name in allowed_packages (or open the target app first).");
        }

        Boolean requireConfirmOverride = (args.has("require_confirm") && !args.isNull("require_confirm"))
                ? Boolean.valueOf(args.optBoolean("require_confirm", true))
                : Boolean.TRUE;
        Boolean passwordOnlyOverride = (args.has("password_only") && !args.isNull("password_only"))
                ? Boolean.valueOf(args.optBoolean("password_only", true))
                : null;

        String clientName = (authCtx != null && authCtx.clientName != null)
                ? authCtx.clientName : "MCP Client";
        SecretVaultStore.PromptResult pr = SecretVaultStore.requestUserSecretInput(
                ctx,
                key,
                args.optString("label", ""),
                args.optString("hint", ""),
                inputType,
                allowedPkgs,
                requireConfirmOverride,
                passwordOnlyOverride,
                clientName,
                args.optInt("timeout_sec", 90));

        JSONObject out = new JSONObject();
        out.put("ok", pr.ok);
        out.put("key", key);
        out.put("saved", pr.saved);
        out.put("cancelled", pr.cancelled);
        if (pr.timedOut) out.put("timed_out", true);
        if (pr.errorCode != null && !pr.errorCode.isEmpty()) out.put("error_code", pr.errorCode);
        if (pr.errorMessage != null && !pr.errorMessage.isEmpty()) out.put("error", pr.errorMessage);
        return out;
    }

    private static JSONObject handleFill(
            Context ctx,
            JSONObject args,
            McpHttpServer.AuthContext authCtx) throws Exception {
        String key = args.optString("key", "").trim();
        if (!SecretVaultStore.isValidKey(key)) {
            return err("invalid_key", "Key must match [A-Za-z0-9._-]{1,64}.");
        }
        McpAccessibilityService svc = McpAccessibilityService.getInstance();
        if (svc == null) {
            return err("a11y_unavailable", "Accessibility service is not connected.");
        }
        if (McpAccessibilityService.getTargetDisplayId() < 0) {
            return err("virtual_display_inactive", "Target display is inactive.");
        }
        String blockedPkg = AppAccessConfig.findBlockedPackage(ctx, svc.getActivePackagesOnTargetDisplay());
        if (blockedPkg != null) {
            return err("app_blocked", AppAccessConfig.buildBlockedMessage(ctx, blockedPkg, true));
        }

        SecretVaultStore.SecretMeta meta;
        try {
            meta = SecretVaultStore.getMetaStrict(ctx, key);
        } catch (SecretVaultStore.VaultDbException e) {
            return err("vault_db_error", "Failed to read secret vault database.");
        }
        if (meta == null) {
            return err("secret_not_found", "No secret found for key.");
        }

        final Integer nodeId = (args.has("node_id") && !args.isNull("node_id"))
                ? Integer.valueOf(args.optInt("node_id", -1))
                : null;
        final String stableKey = args.optString("stable_key", "").trim();
        final String resourceId = args.optString("resource_id", "").trim();
        final long waitMs = Math.max(0L, Math.min(10_000L, args.optLong("wait_ms", 0L)));

        McpAccessibilityService.VaultTargetInfo info = svc.inspectVaultTarget(nodeId, stableKey, resourceId);
        if (!info.ok && waitMs > 0L && isRetryableTargetError(info.errorCode)) {
            long start = android.os.SystemClock.uptimeMillis();
            long deadline = start + waitMs;
            while (!info.ok && isRetryableTargetError(info.errorCode)
                    && android.os.SystemClock.uptimeMillis() < deadline) {
                long seqBefore = McpAccessibilityService.getUiEventSeq();
                long rem = deadline - android.os.SystemClock.uptimeMillis();
                if (rem <= 0L) break;
                McpAccessibilityService.awaitUiEvent(seqBefore, Math.min(300L, rem));
                if (Thread.currentThread().isInterrupted()) break;
                String reBlocked = AppAccessConfig.findBlockedPackage(ctx, svc.getActivePackagesOnTargetDisplay());
                if (reBlocked != null) {
                    return err("app_blocked", AppAccessConfig.buildBlockedMessage(ctx, reBlocked, true));
                }
                info = svc.inspectVaultTarget(nodeId, stableKey, resourceId);
            }
        }
        if (!info.ok) {
            return err(info.errorCode, info.errorMessage);
        }
        if (!meta.isPackageAllowed(info.targetPackage)) {
            JSONObject o = err("package_not_allowed",
                    "Target app is not allowed for this secret key.");
            o.put("target_package", info.targetPackage);
            o.put("allowed_packages", new JSONArray(meta.allowedPackages));
            return o;
        }
        if (!info.isEditable) {
            return err("target_not_editable", "Target UI node is not editable.");
        }
        if (meta.passwordOnly && !info.isPassword) {
            return err("target_not_password",
                    "This secret is restricted to password fields only.");
        }

        if (meta.requireConfirm || meta.allowedPackages.isEmpty()) {
            String clientName = (authCtx != null && authCtx.clientName != null)
                    ? authCtx.clientName : "MCP Client";
            SecretVaultStore.ConfirmResult cr = SecretVaultStore.requestFillApproval(
                    ctx,
                    meta.key,
                    meta.label,
                    info.targetPackage,
                    info.targetAppName,
                    info.isPassword,
                    clientName,
                    45);
            if (!cr.approved) {
                JSONObject o = err(
                        (cr.errorCode != null && !cr.errorCode.isEmpty()) ? cr.errorCode : "user_declined",
                        (cr.errorMessage != null && !cr.errorMessage.isEmpty())
                                ? cr.errorMessage : "User declined secret fill request.");
                o.put("key", meta.key);
                if (cr.timedOut) o.put("timed_out", true);
                return o;
            }
        }

        final String finalTargetPackage = info.targetPackage;
        final boolean waitedForApproval = meta.requireConfirm || meta.allowedPackages.isEmpty();
        if (waitedForApproval) {
            // Wait for VaultConfirmActivity to finish leaving the screen before decrypting the secret.
            String ownPkg = ctx.getPackageName();
            long dismissDeadline = android.os.SystemClock.uptimeMillis() + 2000L;
            while ((SecretVaultStore.isVaultUiActive() || ownPkg.equals(svc.getForegroundPackage()))
                    && android.os.SystemClock.uptimeMillis() < dismissDeadline) {
                long seqBefore = McpAccessibilityService.getUiEventSeq();
                long rem = dismissDeadline - android.os.SystemClock.uptimeMillis();
                if (rem <= 0L) break;
                McpAccessibilityService.awaitUiEvent(seqBefore, Math.min(150L, rem));
                if (Thread.currentThread().isInterrupted()) break;
            }
        }
        return SecretVaultStore.useSecret(ctx, key, (plaintext, m) -> {
            McpAccessibilityService.NodeActionResult nr =
                    svc.fillSecretIntoTarget(nodeId, stableKey, resourceId, plaintext, m);
            if (!nr.ok && waitedForApproval && isPostConfirmTransient(nr.errorCode)) {
                // Allow the target app window/focus to settle right after confirmation sheet dismissal.
                long deadline = android.os.SystemClock.uptimeMillis() + 2500L;
                while (!nr.ok && isPostConfirmTransient(nr.errorCode)
                        && android.os.SystemClock.uptimeMillis() < deadline) {
                    long seqBefore = McpAccessibilityService.getUiEventSeq();
                    long rem = deadline - android.os.SystemClock.uptimeMillis();
                    if (rem <= 0L) break;
                    McpAccessibilityService.awaitUiEvent(seqBefore, Math.min(250L, rem));
                    if (Thread.currentThread().isInterrupted()) break;
                    nr = svc.fillSecretIntoTarget(nodeId, stableKey, resourceId, plaintext, m);
                }
            }
            JSONObject out = new JSONObject();
            out.put("ok", nr.ok);
            out.put("key", m.key);
            out.put("masked", true);
            if (nr.ok) {
                out.put("target_package", finalTargetPackage);
            } else {
                out.put("error_code", nr.errorCode);
                out.put("error", nr.errorMessage);
            }
            return out;
        });
    }

    private static boolean isRetryableTargetError(String code) {
        return "node_not_found".equals(code);
    }

    private static boolean isPostConfirmTransient(String code) {
        return "node_not_found".equals(code)
                || "self_package_blocked".equals(code);
    }

    private static List<String> parseAllowedPackagesArg(JSONObject args)
            throws SecretVaultStore.InvalidPackageException {
        if (!args.has("allowed_packages") || args.isNull("allowed_packages")) {
            return Collections.emptyList();
        }
        Object raw = args.opt("allowed_packages");
        if (raw instanceof JSONArray) {
            return SecretVaultStore.parsePackagesJsonStrict((JSONArray) raw);
        }
        if (raw instanceof String) {
            return SecretVaultStore.parsePackagesStrict((String) raw);
        }
        throw new SecretVaultStore.InvalidPackageException(String.valueOf(raw));
    }

    private static JSONObject err(String code, String msg) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error_code", code);
            o.put("error", msg);
        } catch (Throwable ignored) {
        }
        return o;
    }
}
