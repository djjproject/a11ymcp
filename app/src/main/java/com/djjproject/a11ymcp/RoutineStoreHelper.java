package com.djjproject.a11ymcp;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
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
    public static final String DEFAULT_OAUTH_CLIENT_ID = "";

    private static final String PREFS = "a11ymcp_routine_store";
    private static final String KEY_GH_TOKEN = "gh_token";
    private static final String KEY_GH_USER = "gh_user";
    private static final String KEY_OAUTH_CLIENT_ID = "gh_oauth_client_id";
    private static final Pattern RATING_TAG_PAT = Pattern.compile("\\[rating\\s*:\\s*([1-5])\\]", Pattern.CASE_INSENSITIVE);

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
        if (ctx == null) return;
        prefs(ctx).edit()
                .putString(KEY_GH_TOKEN, token != null ? token.trim() : "")
                .putString(KEY_GH_USER, username != null ? username.trim() : "")
                .apply();
    }

    public static void logout(Context ctx) {
        if (ctx == null) return;
        prefs(ctx).edit().remove(KEY_GH_TOKEN).remove(KEY_GH_USER).apply();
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
        String raw = httpGet(STORE_PAGES_BASE + "/index.json", null);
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

    public static AutomationStore.Routine installRoutine(Context ctx, StoreRoutine item) throws Exception {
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
        AutomationStore.Routine saved = AutomationStore.upsertFromStore(ctx, r);
        if (saved == null) {
            throw new IllegalStateException("Failed to save routine (max limit reached)");
        }
        return saved;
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
        String raw = httpGet(STORE_PAGES_BASE + "/" + path, null);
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

    public static DeviceCodeInfo requestDeviceCode(Context ctx) throws Exception {
        String clientId = getOAuthClientId(ctx);
        if (clientId.isEmpty()) {
            throw new IllegalStateException("GitHub OAuth Client ID가 설정되지 않았습니다.");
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
            throw new IllegalStateException("GitHub Device Code 발급 실패");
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
        String userRaw = httpGet("https://api.github.com/user", accessToken);
        String login = new JSONObject(userRaw).optString("login", "github-user");
        saveGithubAuth(ctx, accessToken, login);
        return "ok";
    }

    public static void postRatingAndComment(Context ctx, StoreRoutine item, int rating, String text) throws Exception {
        String token = getGithubToken(ctx);
        if (token.isEmpty()) {
            throw new IllegalStateException("GitHub 로그인이 필요합니다.");
        }
        if (item.issueNumber <= 0) {
            throw new IllegalStateException("이 루틴의 토론 이슈가 아직 생성되지 않았습니다.");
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
            throw new IllegalArgumentException("별점 또는 댓글 내용을 입력하세요.");
        }
        JSONObject payload = new JSONObject();
        payload.put("body", sb.toString());
        httpPostJson("https://api.github.com/repos/" + STORE_REPO + "/issues/" + item.issueNumber + "/comments",
                payload.toString(), token);
    }

    public static String buildSubmissionBody(AutomationStore.Routine r, String author, String customDesc, List<String> tags) {
        try {
            String safeId = (r.storeId != null && !r.storeId.isEmpty() ? r.storeId : r.id)
                    .toLowerCase(Locale.US).replaceAll("[^a-z0-9_-]", "_");
            JSONObject obj = new JSONObject();
            obj.put("id", safeId);
            obj.put("name", r.name != null ? r.name.trim() : "");
            obj.put("description", customDesc != null ? customDesc.trim() : (r.description != null ? r.description.trim() : ""));
            obj.put("author", author != null && !author.isEmpty() ? author : "community");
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
            return "### 루틴 설명\n" + obj.optString("description", "")
                    + "\n\n```json\n" + obj.toString(2) + "\n```\n";
        } catch (Exception e) {
            return "";
        }
    }

    public static String submitRoutineIssue(Context ctx, AutomationStore.Routine r, String customDesc, List<String> tags) throws Exception {
        String token = getGithubToken(ctx);
        if (token.isEmpty()) {
            throw new IllegalStateException("GitHub 로그인이 필요합니다.");
        }
        String author = getGithubUser(ctx);
        String body = buildSubmissionBody(r, author, customDesc, tags);
        JSONObject payload = new JSONObject();
        payload.put("title", "[Submit] " + (r.name != null ? r.name.trim() : r.id));
        payload.put("body", body);
        JSONArray labels = new JSONArray();
        labels.put("routine-submission");
        payload.put("labels", labels);
        String resp = httpPostJson("https://api.github.com/repos/" + STORE_REPO + "/issues", payload.toString(), token);
        return new JSONObject(resp).optString("html_url", "https://github.com/" + STORE_REPO + "/issues");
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
        StringBuilder sb = new StringBuilder();
        if (is != null) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
        }
        conn.disconnect();
        if (code < 200 || code >= 300) {
            throw new IllegalStateException("HTTP " + code + ": " + sb.toString().trim());
        }
        return sb.toString();
    }
}
