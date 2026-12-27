package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * GitHub-backed Routine Store client:
 * - Reads static catalog (index.json), routine JSONs, and cached comments from GitHub Pages.
 * - Supports GitHub Device Flow OAuth so users can post 1-5 star ratings, comments,
 *   and submit routines directly from inside the app (with web fallback when logged out).
 */
public final class RoutineStoreHelper {
    public static final String STORE_REPO = "djjproject/a11ymcp-routines";
    public static final String STORE_PAGES_BASE = "https://djjproject.github.io/a11ymcp-routines";
    public static final String[] STORE_CATEGORIES = new String[] {
            "general", "finance", "shopping", "voucher", "utility", "notification", "system", "tutorial"
    };
    public static final String OAUTH_REDIRECT_URI = "a11ymcp://oauth/callback";
    public static final String DEFAULT_OAUTH_CLIENT_ID = "Ov23liE0mNl125sGBdih";
    public static final String DEFAULT_OAUTH_CLIENT_SECRET = "ee23ca29d8ebfd4ecfb6b524ed004630fcc9269b";
    public static final String DEFAULT_OAUTH_TOKEN_EXCHANGE_URL = "";

    private static final String PREFS = "a11ymcp_routine_store";
    private static final String KEY_GH_TOKEN = "gh_token";
    private static final String KEY_GH_REFRESH_TOKEN = "gh_refresh_token";
    private static final String KEY_GH_EXPIRES_AT = "gh_expires_at_ms";
    private static final String KEY_GH_USER = "gh_user";
    private static final String KEY_OAUTH_CLIENT_ID = "gh_oauth_client_id";
    private static final String KEY_OAUTH_STATE = "gh_oauth_state";
    private static final String KEY_OAUTH_VERIFIER = "gh_oauth_verifier";
    private static final Pattern RATING_TAG_PAT = Pattern.compile("\\[rating\\s*:\\s*([1-5])\\]", Pattern.CASE_INSENSITIVE);

    public interface OAuthCallbackListener {
        void onOAuthSuccess(String username);
        void onOAuthError(String message);
    }

    private static volatile OAuthCallbackListener oauthListener;

    public static void setOAuthCallbackListener(OAuthCallbackListener listener) {
        oauthListener = listener;
    }

    public static final class StoreRoutine {
        public String id = "";
        public String name = "";
        public String description = "";
        public String author = "";
        public String category = "general";
        public String targetPackage = "";
        public String displayMode = "default";
        public int timeoutSec = 0;
        public List<String> tags = new ArrayList<>();
        public int storeVersion = 1;
        public String updatedAt = "";
        public List<String> usedTools = new ArrayList<>();
        public List<String> riskFlags = new ArrayList<>();
        public String sha256 = "";
        public String routinePath = "";
        public String commentsPath = "";
        public int issueNumber = 0;
        public double avgRating = 0.0;
        public int ratingCount = 0;
        public int commentCount = 0;
        public int linkedTaskCount = 0;
        public int linkedTriggerCount = 0;
        public String forkedFrom = "";
        public String forkedFromAuthor = "";
        public String forkRootId = "";
        public String forkRootAuthor = "";
        public int forkCount = 0;
        public List<ForkRef> forks = new ArrayList<>();

        public static final class ForkRef {
            public String id = "";
            public String name = "";
            public String author = "";
            public int storeVersion = 1;
            public double avgRating = 0.0;
            public int ratingCount = 0;
        }

        public static StoreRoutine fromJson(JSONObject o) {
            if (o == null) return null;
            StoreRoutine r = new StoreRoutine();
            r.id = o.optString("id", "").trim();
            r.name = o.optString("name", r.id).trim();
            r.description = o.optString("description", "").trim();
            r.author = o.optString("author", "community").trim();
            r.category = o.optString("category", "general").trim();
            r.targetPackage = o.optString("target_package", "").trim();
            r.displayMode = o.optString("display_mode", "default").trim();
            r.timeoutSec = o.optInt("timeout_sec", 0);
            r.storeVersion = Math.max(1, o.optInt("store_version", 1));
            r.updatedAt = o.optString("updated_at", "").trim();
            r.sha256 = o.optString("sha256", "").trim();
            r.routinePath = o.optString("routine_path", "routines/" + r.id + ".json").trim();
            r.commentsPath = o.optString("comments_path", "comments/" + r.id + ".json").trim();
            r.issueNumber = o.optInt("issue_number", 0);
            r.avgRating = o.optDouble("avg_rating", 0.0);
            r.ratingCount = o.optInt("rating_count", 0);
            r.commentCount = o.optInt("comment_count", 0);
            r.linkedTaskCount = Math.max(0, o.optInt("linked_task_count", 0));
            r.linkedTriggerCount = Math.max(0, o.optInt("linked_trigger_count", 0));
            r.forkedFrom = o.optString("forked_from", "").trim();
            r.forkedFromAuthor = o.optString("forked_from_author", "").trim();
            r.forkRootId = o.optString("fork_root_id", "").trim();
            r.forkRootAuthor = o.optString("fork_root_author", "").trim();
            r.forkCount = Math.max(0, o.optInt("fork_count", 0));
            JSONArray fArr = o.optJSONArray("forks");
            if (fArr != null) {
                for (int i = 0; i < fArr.length(); i++) {
                    JSONObject fo = fArr.optJSONObject(i);
                    if (fo == null) continue;
                    String fid = fo.optString("id", "").trim();
                    if (fid.isEmpty()) continue;
                    ForkRef fr = new ForkRef();
                    fr.id = fid;
                    fr.name = fo.optString("name", fid).trim();
                    fr.author = fo.optString("author", "community").trim();
                    fr.storeVersion = Math.max(1, fo.optInt("store_version", 1));
                    fr.avgRating = fo.optDouble("avg_rating", 0.0);
                    fr.ratingCount = Math.max(0, fo.optInt("rating_count", 0));
                    r.forks.add(fr);
                }
                if (r.forkCount == 0 && !r.forks.isEmpty()) r.forkCount = r.forks.size();
            }
            fillStringList(o.optJSONArray("tags"), r.tags);
            fillStringList(o.optJSONArray("used_tools"), r.usedTools);
            fillStringList(o.optJSONArray("risk_flags"), r.riskFlags);
            return r.id.isEmpty() ? null : r;
        }
    }

    public static final class StoreComment {
        public long id = 0L;
        public String author = "";
        public int rating = 0;
        public String body = "";
        public String createdAt = "";
    }

    public static final class CommentsResult {
        public List<StoreComment> comments = new ArrayList<>();
        public double avgRating = 0.0;
        public int ratingCount = 0;
        public int issueNumber = 0;
    }

    public static final class DeviceCodeInfo {
        public String deviceCode = "";
        public String userCode = "";
        public String verificationUri = "https://github.com/login/device";
        public int expiresIn = 900;
        public int interval = 5;
    }

    private RoutineStoreHelper() {
    }

    private static void fillStringList(JSONArray arr, List<String> out) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, "").trim();
            if (!s.isEmpty()) out.add(s);
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String getOAuthClientId(Context ctx) {
        if (ctx == null) return DEFAULT_OAUTH_CLIENT_ID;
        String saved = prefs(ctx).getString(KEY_OAUTH_CLIENT_ID, "").trim();
        return !saved.isEmpty() ? saved : DEFAULT_OAUTH_CLIENT_ID;
    }

    public static void setOAuthClientId(Context ctx, String clientId) {
        if (ctx == null) return;
        prefs(ctx).edit().putString(KEY_OAUTH_CLIENT_ID, clientId != null ? clientId.trim() : "").apply();
    }

    public static String getGithubToken(Context ctx) {
        if (ctx == null) return "";
        return prefs(ctx).getString(KEY_GH_TOKEN, "").trim();
    }

    public static String getGithubUser(Context ctx) {
        if (ctx == null) return "";
        return prefs(ctx).getString(KEY_GH_USER, "").trim();
    }

    public static boolean isLoggedIn(Context ctx) {
        return !getGithubToken(ctx).isEmpty();
    }

    public static void saveGithubAuth(Context ctx, String token, String username) {
        saveGithubAuth(ctx, token, "", 0L, username);
    }

    public static void saveGithubAuth(Context ctx, String token, String refreshToken, long expiresInSec, String username) {
        if (ctx == null) return;
        SharedPreferences.Editor ed = prefs(ctx).edit()
                .putString(KEY_GH_TOKEN, token != null ? token.trim() : "")
                .putString(KEY_GH_USER, username != null ? username.trim() : "");
        if (refreshToken != null && !refreshToken.trim().isEmpty()) {
            ed.putString(KEY_GH_REFRESH_TOKEN, refreshToken.trim());
        }
        if (expiresInSec > 0L) {
            ed.putLong(KEY_GH_EXPIRES_AT, System.currentTimeMillis() + (expiresInSec * 1000L));
        } else {
            ed.remove(KEY_GH_EXPIRES_AT);
        }
        ed.apply();
    }

    public static void logout(Context ctx) {
        if (ctx == null) return;
        prefs(ctx).edit()
                .remove(KEY_GH_TOKEN)
                .remove(KEY_GH_REFRESH_TOKEN)
                .remove(KEY_GH_EXPIRES_AT)
                .remove(KEY_GH_USER)
                .apply();
    }

    private static synchronized String refreshGithubToken(Context ctx) throws Exception {
        SharedPreferences sp = prefs(ctx);
        String refreshToken = sp.getString(KEY_GH_REFRESH_TOKEN, "").trim();
        if (refreshToken.isEmpty()) {
            return "";
        }
        String clientId = getOAuthClientId(ctx);
        String endpoint = !DEFAULT_OAUTH_TOKEN_EXCHANGE_URL.isEmpty()
                ? DEFAULT_OAUTH_TOKEN_EXCHANGE_URL
                : "https://github.com/login/oauth/access_token";
        StringBuilder form = new StringBuilder();
        form.append("client_id=").append(URLEncoder.encode(clientId, "UTF-8"));
        if (!DEFAULT_OAUTH_CLIENT_SECRET.isEmpty() && DEFAULT_OAUTH_TOKEN_EXCHANGE_URL.isEmpty()) {
            form.append("&client_secret=").append(URLEncoder.encode(DEFAULT_OAUTH_CLIENT_SECRET, "UTF-8"));
        }
        form.append("&grant_type=refresh_token");
        form.append("&refresh_token=").append(URLEncoder.encode(refreshToken, "UTF-8"));

        String raw = httpPostForm(endpoint, form.toString());
        JSONObject jo = new JSONObject(raw);
        if (jo.has("error")) {
            return "";
        }
        String newAccess = jo.optString("access_token", "").trim();
        if (newAccess.isEmpty()) {
            return "";
        }
        String newRefresh = jo.optString("refresh_token", "").trim();
        long expiresIn = jo.optLong("expires_in", 0L);
        String user = getGithubUser(ctx);
        saveGithubAuth(ctx, newAccess, !newRefresh.isEmpty() ? newRefresh : refreshToken, expiresIn, user);
        return newAccess;
    }

    private static String getValidGithubToken(Context ctx) {
        String token = getGithubToken(ctx);
        if (token.isEmpty()) return "";
        long expAt = prefs(ctx).getLong(KEY_GH_EXPIRES_AT, 0L);
        if (expAt > 0L && System.currentTimeMillis() >= (expAt - 300_000L)) {
            try {
                String refreshed = refreshGithubToken(ctx);
                if (!refreshed.isEmpty()) return refreshed;
            } catch (Throwable ignored) {}
        }
        return token;
    }

    private static String httpPostJsonWithAutoRefresh(Context ctx, String urlStr, String jsonBody) throws Exception {
        String token = getValidGithubToken(ctx);
        if (token.isEmpty()) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_github_login_required));
        }
        try {
            return httpPostJson(urlStr, jsonBody, token);
        } catch (IllegalStateException e) {
            String msg = e.getMessage() != null ? e.getMessage() : "";
            if (msg.startsWith("HTTP 401")) {
                String refreshed = "";
                try {
                    refreshed = refreshGithubToken(ctx);
                } catch (Throwable ignored) {}
                if (!refreshed.isEmpty()) {
                    return httpPostJson(urlStr, jsonBody, refreshed);
                }
                logout(ctx);
                throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_github_session_expired));
            }
            throw e;
        }
    }

    public static String buildWebDiscussionUrl(int issueNumber) {
        if (issueNumber > 0) {
            return "https://github.com/" + STORE_REPO + "/issues/" + issueNumber;
        }
        return "https://github.com/" + STORE_REPO + "/issues";
    }

    public static String buildWebSubmissionUrl(String title, String body) {
        try {
            return "https://github.com/" + STORE_REPO + "/issues/new?labels=routine-submission&title="
                    + URLEncoder.encode(title != null ? title : "[Submit] ", "UTF-8")
                    + "&body=" + URLEncoder.encode(body != null ? body : "", "UTF-8");
        } catch (Exception e) {
            return "https://github.com/" + STORE_REPO + "/issues/new?labels=routine-submission";
        }
    }

    public static List<StoreRoutine> fetchCatalog() throws Exception {
        String raw = httpGet(STORE_PAGES_BASE + "/index.json?t=" + System.currentTimeMillis(), null);
        JSONObject root = new JSONObject(raw);
        JSONArray arr = root.optJSONArray("routines");
        List<StoreRoutine> list = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                StoreRoutine sr = StoreRoutine.fromJson(arr.optJSONObject(i));
                if (sr != null) list.add(sr);
            }
        }
        return list;
    }

    public static JSONObject fetchRoutineJson(StoreRoutine item) throws Exception {
        String path = item.routinePath != null && !item.routinePath.isEmpty()
                ? item.routinePath
                : ("routines/" + item.id + ".json");
        String raw = httpGet(STORE_PAGES_BASE + "/" + path, null);
        if (item.sha256 != null && !item.sha256.isEmpty()) {
            String actual = sha256Hex(raw);
            if (!item.sha256.equalsIgnoreCase(actual)) {
                throw new IllegalStateException("SHA-256 checksum mismatch for " + item.id);
            }
        }
        return new JSONObject(raw);
    }

    public static final class InstallResult {
        public AutomationStore.Routine routine;
        public int linkedTasksInstalled = 0;
        public int linkedTriggersInstalled = 0;
    }

    public static InstallResult installRoutineWithLinked(Context ctx, StoreRoutine item) throws Exception {
        return installRoutineWithLinked(ctx, item, true);
    }

    public static InstallResult installRoutineWithLinked(Context ctx, StoreRoutine item, boolean overwriteExisting) throws Exception {
        JSONObject full = fetchRoutineJson(item);
        String code = full.optString("code", "");
        if (code.trim().isEmpty()) {
            throw new IllegalStateException("Routine code is empty");
        }
        AutomationStore.Routine r = new AutomationStore.Routine();
        r.name = full.optString("name", item.name).trim();
        r.description = full.optString("description", item.description).trim();
        r.code = code;
        r.timeoutSec = full.optInt("timeout_sec", item.timeoutSec);
        r.displayMode = full.optString("display_mode", item.displayMode);
        r.storeId = item.id;
        r.storeVersion = Math.max(item.storeVersion, full.optInt("store_version", 1));
        JSONArray tArr = full.optJSONArray("tags");
        if (tArr != null) {
            fillStringList(tArr, r.tags);
        } else {
            r.tags.addAll(item.tags);
        }
        AutomationStore.Routine saved = overwriteExisting
                ? AutomationStore.upsertFromStore(ctx, r)
                : AutomationStore.insertNewFromStore(ctx, r);
        if (saved == null) {
            throw new IllegalStateException("Failed to save routine (max limit reached)");
        }

        InstallResult res = new InstallResult();
        res.routine = saved;
        String safeStore = item.id.replaceAll("[^a-zA-Z0-9_-]", "_");

        JSONArray tasksArr = full.optJSONArray("scheduled_tasks");
        if (tasksArr != null) {
            for (int i = 0; i < tasksArr.length(); i++) {
                JSONObject to = tasksArr.optJSONObject(i);
                if (to == null) continue;
                ScheduledTaskStore.Task t = ScheduledTaskStore.Task.fromJson(to);
                if (t == null) continue;
                t.id = overwriteExisting ? ("store_" + safeStore + "_task_" + i) : ScheduledTaskStore.newTaskId();
                t.automationId = saved.id;
                t.enabled = false;
                t.nextRunMs = 0L;
                t.lastRunMs = 0L;
                t.lastStatus = "";
                ScheduledTaskStore.upsertImported(ctx, t);
                res.linkedTasksInstalled++;
            }
        }

        JSONArray trigsArr = full.optJSONArray("notification_triggers");
        if (trigsArr != null) {
            for (int i = 0; i < trigsArr.length(); i++) {
                JSONObject tro = trigsArr.optJSONObject(i);
                if (tro == null) continue;
                NotificationTriggerStore.Trigger tr = NotificationTriggerStore.Trigger.fromJson(tro);
                if (tr == null) continue;
                tr.id = overwriteExisting
                        ? ("store_" + safeStore + "_trig_" + i)
                        : ("ntrig_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8));
                tr.automationId = saved.id;
                tr.enabled = false;
                tr.lastTriggeredMs = 0L;
                tr.lastTriggeredDate = "";
                tr.triggerCount = 0;
                NotificationTriggerStore.upsertImported(ctx, tr);
                res.linkedTriggersInstalled++;
            }
        }
        return res;
    }

    public static AutomationStore.Routine installRoutine(Context ctx, StoreRoutine item) throws Exception {
        return installRoutineWithLinked(ctx, item).routine;
    }

    public static InstallResult forkRoutine(Context ctx, StoreRoutine item) throws Exception {
        JSONObject full = fetchRoutineJson(item);
        String code = full.optString("code", "");
        if (code.trim().isEmpty()) {
            throw new IllegalStateException("Routine code is empty");
        }
        AutomationStore.Routine r = new AutomationStore.Routine();
        r.name = full.optString("name", item.name).trim() + " (Fork)";
        r.description = full.optString("description", item.description).trim();
        r.code = code;
        r.timeoutSec = full.optInt("timeout_sec", item.timeoutSec);
        r.displayMode = full.optString("display_mode", item.displayMode);
        r.storeId = "";
        r.storeVersion = 0;
        r.forkedFrom = item.id;
        r.forkedFromAuthor = item.author != null ? item.author : "community";
        JSONArray tArr = full.optJSONArray("tags");
        if (tArr != null) {
            fillStringList(tArr, r.tags);
        } else {
            r.tags.addAll(item.tags);
        }
        AutomationStore.Routine saved = AutomationStore.insertNewFromStore(ctx, r);
        if (saved == null) {
            throw new IllegalStateException("Failed to fork routine (max limit reached)");
        }
        InstallResult res = new InstallResult();
        res.routine = saved;
        JSONArray tasksArr = full.optJSONArray("scheduled_tasks");
        if (tasksArr != null) {
            for (int i = 0; i < tasksArr.length(); i++) {
                JSONObject to = tasksArr.optJSONObject(i);
                if (to == null) continue;
                ScheduledTaskStore.Task t = ScheduledTaskStore.Task.fromJson(to);
                if (t == null) continue;
                t.id = ScheduledTaskStore.newTaskId();
                t.automationId = saved.id;
                t.enabled = false;
                t.nextRunMs = 0L;
                t.lastRunMs = 0L;
                t.lastStatus = "";
                ScheduledTaskStore.upsertImported(ctx, t);
                res.linkedTasksInstalled++;
            }
        }
        JSONArray trigsArr = full.optJSONArray("notification_triggers");
        if (trigsArr != null) {
            for (int i = 0; i < trigsArr.length(); i++) {
                JSONObject tro = trigsArr.optJSONObject(i);
                if (tro == null) continue;
                NotificationTriggerStore.Trigger tr = NotificationTriggerStore.Trigger.fromJson(tro);
                if (tr == null) continue;
                tr.id = "ntrig_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8);
                tr.automationId = saved.id;
                tr.enabled = false;
                tr.lastTriggeredMs = 0L;
                tr.lastTriggeredDate = "";
                tr.triggerCount = 0;
                NotificationTriggerStore.upsertImported(ctx, tr);
                res.linkedTriggersInstalled++;
            }
        }
        return res;
    }

    public static CommentsResult fetchComments(Context ctx, StoreRoutine item, boolean preferLiveApi) throws Exception {
        String token = getGithubToken(ctx);
        if (preferLiveApi && item.issueNumber > 0 && !token.isEmpty()) {
            try {
                return fetchCommentsLiveApi(item.issueNumber, token);
            } catch (Throwable ignored) {
            }
        }
        String path = item.commentsPath != null && !item.commentsPath.isEmpty()
                ? item.commentsPath
                : ("comments/" + item.id + ".json");
        String raw = httpGet(STORE_PAGES_BASE + "/" + path + "?t=" + System.currentTimeMillis(), null);
        JSONObject root = new JSONObject(raw);
        CommentsResult res = new CommentsResult();
        res.issueNumber = root.optInt("issue_number", item.issueNumber);
        res.avgRating = root.optDouble("avg_rating", item.avgRating);
        res.ratingCount = root.optInt("rating_count", item.ratingCount);
        JSONArray arr = root.optJSONArray("comments");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject c = arr.optJSONObject(i);
                if (c == null) continue;
                StoreComment sc = new StoreComment();
                sc.id = c.optLong("id", 0L);
                sc.author = c.optString("author", "anonymous");
                sc.rating = c.optInt("rating", 0);
                sc.body = c.optString("body", "");
                sc.createdAt = c.optString("created_at", "");
                res.comments.add(sc);
            }
        }
        return res;
    }

    private static CommentsResult fetchCommentsLiveApi(int issueNumber, String token) throws Exception {
        String raw = httpGet("https://api.github.com/repos/" + STORE_REPO
                + "/issues/" + issueNumber + "/comments?per_page=100", token);
        JSONArray arr = new JSONArray(raw);
        CommentsResult res = new CommentsResult();
        res.issueNumber = issueNumber;
        java.util.Map<String, Integer> latestRating = new java.util.HashMap<>();
        List<StoreComment> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject c = arr.optJSONObject(i);
            if (c == null) continue;
            JSONObject u = c.optJSONObject("user");
            String author = u != null ? u.optString("login", "anonymous") : "anonymous";
            if (author.endsWith("[bot]")) continue;
            String body = c.optString("body", "").trim();
            if (body.isEmpty()) continue;
            int rating = 0;
            Matcher m = RATING_TAG_PAT.matcher(body);
            if (m.find()) {
                rating = Integer.parseInt(m.group(1));
                latestRating.put(author, rating);
                body = RATING_TAG_PAT.matcher(body).replaceAll("").trim();
            }
            StoreComment sc = new StoreComment();
            sc.id = c.optLong("id", 0L);
            sc.author = author;
            sc.rating = rating;
            sc.body = body;
            sc.createdAt = c.optString("created_at", "");
            list.add(0, sc);
        }
        res.comments = list;
        res.ratingCount = latestRating.size();
        if (res.ratingCount > 0) {
            int sum = 0;
            for (int v : latestRating.values()) sum += v;
            res.avgRating = Math.round((sum * 100.0) / res.ratingCount) / 100.0;
        }
        return res;
    }

    public static boolean isOAuthRedirectConfigured(Context ctx) {
        String cid = getOAuthClientId(ctx);
        if (cid.isEmpty()) return false;
        return !DEFAULT_OAUTH_CLIENT_SECRET.isEmpty() || !DEFAULT_OAUTH_TOKEN_EXCHANGE_URL.isEmpty();
    }

    public static String startOAuthRedirectUrl(Context ctx) throws Exception {
        String clientId = getOAuthClientId(ctx);
        if (clientId.isEmpty()) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_oauth_client_id));
        }
        SecureRandom rng = new SecureRandom();
        byte[] stateBytes = new byte[24];
        byte[] verifierBytes = new byte[32];
        rng.nextBytes(stateBytes);
        rng.nextBytes(verifierBytes);
        String state = base64UrlNoPad(stateBytes);
        String verifier = base64UrlNoPad(verifierBytes);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        String challenge = base64UrlNoPad(md.digest(verifier.getBytes(StandardCharsets.US_ASCII)));

        prefs(ctx).edit()
                .putString(KEY_OAUTH_STATE, state)
                .putString(KEY_OAUTH_VERIFIER, verifier)
                .apply();

        return "https://github.com/login/oauth/authorize"
                + "?client_id=" + URLEncoder.encode(clientId, "UTF-8")
                + "&redirect_uri=" + URLEncoder.encode(OAUTH_REDIRECT_URI, "UTF-8")
                + "&scope=" + URLEncoder.encode("public_repo", "UTF-8")
                + "&state=" + URLEncoder.encode(state, "UTF-8")
                + "&code_challenge=" + URLEncoder.encode(challenge, "UTF-8")
                + "&code_challenge_method=S256";
    }

    public static void handleOAuthCallbackAsync(final Context appCtx, final Uri uri) {
        if (appCtx == null || uri == null) return;
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                String err = uri.getQueryParameter("error");
                if (err != null && !err.isEmpty()) {
                    String desc = uri.getQueryParameter("error_description");
                    throw new IllegalStateException(desc != null && !desc.isEmpty() ? desc : err);
                }
                String code = uri.getQueryParameter("code");
                String state = uri.getQueryParameter("state");
                SharedPreferences sp = prefs(appCtx);
                String expectedState = sp.getString(KEY_OAUTH_STATE, "");
                String verifier = sp.getString(KEY_OAUTH_VERIFIER, "");
                sp.edit().remove(KEY_OAUTH_STATE).remove(KEY_OAUTH_VERIFIER).apply();

                if (code == null || code.isEmpty()) {
                    throw new IllegalStateException(AppLanguage.wrap(appCtx).getString(R.string.store_err_oauth_code_missing));
                }
                if (expectedState.isEmpty() || !expectedState.equals(state)) {
                    throw new IllegalStateException(AppLanguage.wrap(appCtx).getString(R.string.store_err_oauth_state_invalid));
                }

                String clientId = getOAuthClientId(appCtx);
                String endpoint = !DEFAULT_OAUTH_TOKEN_EXCHANGE_URL.isEmpty()
                        ? DEFAULT_OAUTH_TOKEN_EXCHANGE_URL
                        : "https://github.com/login/oauth/access_token";
                StringBuilder form = new StringBuilder();
                form.append("client_id=").append(URLEncoder.encode(clientId, "UTF-8"));
                if (!DEFAULT_OAUTH_CLIENT_SECRET.isEmpty() && DEFAULT_OAUTH_TOKEN_EXCHANGE_URL.isEmpty()) {
                    form.append("&client_secret=").append(URLEncoder.encode(DEFAULT_OAUTH_CLIENT_SECRET, "UTF-8"));
                }
                form.append("&code=").append(URLEncoder.encode(code, "UTF-8"));
                form.append("&redirect_uri=").append(URLEncoder.encode(OAUTH_REDIRECT_URI, "UTF-8"));
                if (!verifier.isEmpty()) {
                    form.append("&code_verifier=").append(URLEncoder.encode(verifier, "UTF-8"));
                }

                String raw = httpPostForm(endpoint, form.toString());
                JSONObject jo = new JSONObject(raw);
                if (jo.has("error")) {
                    throw new IllegalStateException(jo.optString("error_description", jo.optString("error")));
                }
                String accessToken = jo.optString("access_token", "").trim();
                if (accessToken.isEmpty()) {
                    throw new IllegalStateException(AppLanguage.wrap(appCtx).getString(R.string.store_err_oauth_token_failed));
                }
                String refreshToken = jo.optString("refresh_token", "").trim();
                long expiresIn = jo.optLong("expires_in", 0L);
                String userRaw = httpGet("https://api.github.com/user", accessToken);
                String login = new JSONObject(userRaw).optString("login", "github-user");
                saveGithubAuth(appCtx, accessToken, refreshToken, expiresIn, login);
                OAuthCallbackListener l = oauthListener;
                if (l != null) {
                    main.post(() -> l.onOAuthSuccess(login));
                }
            } catch (Throwable t) {
                OAuthCallbackListener l = oauthListener;
                String msg = t.getMessage() != null ? t.getMessage() : String.valueOf(t);
                if (l != null) {
                    main.post(() -> l.onOAuthError(msg));
                }
            }
        }, "RoutineStoreOAuth").start();
    }

    private static String base64UrlNoPad(byte[] data) {
        return Base64.encodeToString(data, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    public static DeviceCodeInfo requestDeviceCode(Context ctx) throws Exception {
        String clientId = getOAuthClientId(ctx);
        if (clientId.isEmpty()) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_oauth_client_id));
        }
        String form = "client_id=" + URLEncoder.encode(clientId, "UTF-8")
                + "&scope=" + URLEncoder.encode("public_repo", "UTF-8");
        String raw = httpPostForm("https://github.com/login/device/code", form);
        JSONObject jo = new JSONObject(raw);
        if (jo.has("error")) {
            throw new IllegalStateException(jo.optString("error_description", jo.optString("error")));
        }
        DeviceCodeInfo info = new DeviceCodeInfo();
        info.deviceCode = jo.optString("device_code", "");
        info.userCode = jo.optString("user_code", "");
        info.verificationUri = jo.optString("verification_uri", "https://github.com/login/device");
        info.expiresIn = jo.optInt("expires_in", 900);
        info.interval = Math.max(5, jo.optInt("interval", 5));
        if (info.deviceCode.isEmpty() || info.userCode.isEmpty()) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_device_code_failed));
        }
        return info;
    }

    /**
     * Polls GitHub OAuth device token once.
     * Returns "ok" when authorized, "pending" when still waiting, or throws on hard error.
     */
    public static String pollDeviceTokenOnce(Context ctx, String deviceCode) throws Exception {
        String clientId = getOAuthClientId(ctx);
        String form = "client_id=" + URLEncoder.encode(clientId, "UTF-8")
                + "&device_code=" + URLEncoder.encode(deviceCode, "UTF-8")
                + "&grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:device_code", "UTF-8");
        String raw = httpPostForm("https://github.com/login/oauth/access_token", form);
        JSONObject jo = new JSONObject(raw);
        String err = jo.optString("error", "");
        if ("authorization_pending".equals(err) || "slow_down".equals(err)) {
            return "pending";
        }
        if (!err.isEmpty()) {
            throw new IllegalStateException(jo.optString("error_description", err));
        }
        String accessToken = jo.optString("access_token", "").trim();
        if (accessToken.isEmpty()) {
            return "pending";
        }
        String refreshToken = jo.optString("refresh_token", "").trim();
        long expiresIn = jo.optLong("expires_in", 0L);
        String userRaw = httpGet("https://api.github.com/user", accessToken);
        String login = new JSONObject(userRaw).optString("login", "github-user");
        saveGithubAuth(ctx, accessToken, refreshToken, expiresIn, login);
        return "ok";
    }

    public static void postRatingAndComment(Context ctx, StoreRoutine item, int rating, String text) throws Exception {
        String token = getGithubToken(ctx);
        if (token.isEmpty()) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_github_login_required));
        }
        if (item.issueNumber <= 0) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_discussion_missing));
        }
        StringBuilder sb = new StringBuilder();
        if (rating >= 1 && rating <= 5) {
            sb.append("[rating:").append(rating).append("]");
            if (text != null && !text.trim().isEmpty()) {
                sb.append("\n");
            }
        }
        if (text != null && !text.trim().isEmpty()) {
            sb.append(text.trim());
        }
        if (sb.length() == 0) {
            throw new IllegalArgumentException(AppLanguage.wrap(ctx).getString(R.string.store_err_rating_or_comment_required));
        }
        JSONObject payload = new JSONObject();
        payload.put("body", sb.toString());
        httpPostJsonWithAutoRefresh(ctx,
                "https://api.github.com/repos/" + STORE_REPO + "/issues/" + item.issueNumber + "/comments",
                payload.toString());
    }

    public static String buildSubmissionBody(
            AutomationStore.Routine r, String author, String customDesc, List<String> tags, String category,
            List<ScheduledTaskStore.Task> linkedTasks, List<NotificationTriggerStore.Trigger> linkedTriggers) {
        try {
            String safeId = (r.storeId != null && !r.storeId.isEmpty() ? r.storeId : r.id)
                    .toLowerCase(Locale.US).replaceAll("[^a-z0-9_-]", "_");
            JSONObject obj = new JSONObject();
            obj.put("id", safeId);
            obj.put("name", r.name != null ? r.name.trim() : "");
            obj.put("description", customDesc != null ? customDesc.trim() : (r.description != null ? r.description.trim() : ""));
            obj.put("author", author != null && !author.isEmpty() ? author : "community");
            obj.put("category", category != null && !category.trim().isEmpty() ? category.trim() : "general");
            obj.put("display_mode", r.displayMode != null ? r.displayMode : "default");
            obj.put("timeout_sec", r.timeoutSec);
            JSONArray tArr = new JSONArray();
            if (tags != null) {
                for (String t : tags) {
                    if (t != null && !t.trim().isEmpty()) tArr.put(t.trim());
                }
            }
            obj.put("tags", tArr);
            obj.put("code", r.code != null ? r.code : "");
            if (r.forkedFrom != null && !r.forkedFrom.isEmpty()) {
                obj.put("forked_from", r.forkedFrom);
            }
            if (r.forkedFromAuthor != null && !r.forkedFromAuthor.isEmpty()) {
                obj.put("forked_from_author", r.forkedFromAuthor);
            }
            if (linkedTasks != null && !linkedTasks.isEmpty()) {
                JSONArray stArr = new JSONArray();
                for (ScheduledTaskStore.Task t : linkedTasks) {
                    if (t == null) continue;
                    JSONObject to = t.toJson();
                    to.remove("next_run_ms");
                    to.remove("last_run_ms");
                    to.remove("last_status");
                    stArr.put(to);
                }
                if (stArr.length() > 0) obj.put("scheduled_tasks", stArr);
            }
            if (linkedTriggers != null && !linkedTriggers.isEmpty()) {
                JSONArray trArr = new JSONArray();
                for (NotificationTriggerStore.Trigger tr : linkedTriggers) {
                    if (tr == null) continue;
                    JSONObject tro = tr.toJson();
                    tro.remove("created_ms");
                    tro.remove("last_triggered_ms");
                    tro.remove("last_triggered_date");
                    tro.remove("trigger_count");
                    trArr.put(tro);
                }
                if (trArr.length() > 0) obj.put("notification_triggers", trArr);
            }
            return "### Routine Description\n" + obj.optString("description", "")
                    + "\n\n```json\n" + obj.toString(2) + "\n```\n";
        } catch (Exception e) {
            return "";
        }
    }

    public static String submitRoutineIssue(
            Context ctx, AutomationStore.Routine r, String customDesc, List<String> tags, String category,
            List<ScheduledTaskStore.Task> linkedTasks, List<NotificationTriggerStore.Trigger> linkedTriggers) throws Exception {
        String token = getGithubToken(ctx);
        if (token.isEmpty()) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_github_login_required));
        }
        String author = getGithubUser(ctx);
        String body = buildSubmissionBody(r, author, customDesc, tags, category, linkedTasks, linkedTriggers);
        JSONObject payload = new JSONObject();
        payload.put("title", "[Submit] " + (r.name != null ? r.name.trim() : r.id));
        payload.put("body", body);
        String resp = httpPostJsonWithAutoRefresh(ctx,
                "https://api.github.com/repos/" + STORE_REPO + "/issues", payload.toString());
        String safeId = (r.storeId != null && !r.storeId.isEmpty() ? r.storeId : r.id)
                .toLowerCase(Locale.US).replaceAll("[^a-z0-9_-]", "_");
        AutomationStore.markUploadedToStore(ctx, r.id, safeId, Math.max(1, r.storeVersion + 1));
        return new JSONObject(resp).optString("html_url", "https://github.com/" + STORE_REPO + "/issues");
    }

    public static void requestUpdateCategory(Context ctx, StoreRoutine item, String newCategory) throws Exception {
        String token = getGithubToken(ctx);
        String user = getGithubUser(ctx);
        if (token.isEmpty() || user.isEmpty()) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_github_login_required));
        }
        if (item == null || item.id == null || item.id.isEmpty()) {
            throw new IllegalArgumentException(AppLanguage.wrap(ctx).getString(R.string.store_err_routine_id_missing));
        }
        if (!user.equalsIgnoreCase(item.author)) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_only_author_category_fmt, item.author));
        }
        String cat = (newCategory != null && !newCategory.trim().isEmpty()) ? newCategory.trim() : "general";
        JSONObject payload = new JSONObject();
        payload.put("title", "[Category] " + item.id + " " + cat);
        payload.put("body", "Author @" + user + " updated category of `" + item.id + "` to `" + cat + "`.");
        httpPostJsonWithAutoRefresh(ctx,
                "https://api.github.com/repos/" + STORE_REPO + "/issues", payload.toString());
    }

    public static void requestDeleteRoutine(Context ctx, StoreRoutine item) throws Exception {
        String token = getGithubToken(ctx);
        String user = getGithubUser(ctx);
        if (token.isEmpty() || user.isEmpty()) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_github_login_required));
        }
        if (item == null || item.id == null || item.id.isEmpty()) {
            throw new IllegalArgumentException(AppLanguage.wrap(ctx).getString(R.string.store_err_delete_routine_id_missing));
        }
        if (!user.equalsIgnoreCase(item.author)) {
            throw new IllegalStateException(AppLanguage.wrap(ctx).getString(R.string.store_err_only_author_delete_fmt, item.author));
        }
        JSONObject payload = new JSONObject();
        payload.put("title", "[Delete] " + item.id);
        payload.put("body", "Author @" + user + " requested removal of routine `" + item.id + "` (" + item.name + ") from the Routine Store.");
        httpPostJsonWithAutoRefresh(ctx,
                "https://api.github.com/repos/" + STORE_REPO + "/issues", payload.toString());
    }

    private static String sha256Hex(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static String httpGet(String urlStr, String bearerToken) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(12_000);
        conn.setRequestProperty("Accept", "application/vnd.github+json, application/json");
        conn.setRequestProperty("Cache-Control", "no-cache");
        conn.setRequestProperty("User-Agent", "A11yMCP-RoutineStore");
        if (bearerToken != null && !bearerToken.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        }
        return readHttpResponse(conn);
    }

    private static String httpPostForm(String urlStr, String formBody) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(12_000);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        conn.setRequestProperty("User-Agent", "A11yMCP-RoutineStore");
        byte[] bytes = formBody.getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
        return readHttpResponse(conn);
    }

    private static String httpPostJson(String urlStr, String jsonBody, String bearerToken) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(12_000);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("User-Agent", "A11yMCP-RoutineStore");
        if (bearerToken != null && !bearerToken.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        }
        byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
        return readHttpResponse(conn);
    }

    private static String readHttpResponse(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        if (is != null) {
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                }
            } finally {
                try {
                    is.close();
                } catch (Throwable ignored) {
                }
            }
        }
        conn.disconnect();
        String body = new String(baos.toByteArray(), StandardCharsets.UTF_8);
        if (code < 200 || code >= 300) {
            throw new IllegalStateException("HTTP " + code + ": " + body.trim());
        }
        return body;
    }
}
