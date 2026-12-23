package com.djjproject.a11ymcp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.MediaScannerConnection;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONObject;

/**
 * Screenshot context store (stale/screen_changed guard), crop/zoom/resize pipeline,
 * coordinate grid overlay renderer, and image-to-screen coordinate mapper.
 */
public final class ScreenshotHelper {
    private static final int MAX_STORED_CONTEXTS = 32;
    private static final int DEFAULT_MAX_WIDTH = 720;
    private static final int MIN_MAX_WIDTH = 240;
    private static final int MAX_MAX_WIDTH = 1080;
    private static final int MAX_HEIGHT_CAP = 2400;
    private static final int DEFAULT_GRID_STEP = 100;

    private static final AtomicLong ID_GEN = new AtomicLong(1);
    private static final ConcurrentHashMap<String, String> LATEST_BY_CLIENT = new ConcurrentHashMap<>();
    private static final Map<String, ScreenContext> CONTEXTS = new LinkedHashMap<String, ScreenContext>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ScreenContext> eldest) {
            return size() > MAX_STORED_CONTEXTS;
        }
    };

    public static final class ScreenContext {
        public final String screenshotId;
        public final String clientId;
        public final int displayId;
        public final int screenWidth;
        public final int screenHeight;
        public final int rotation;
        public final String fgPackage;
        public final int cropLeft;
        public final int cropTop;
        public final int cropWidth;
        public final int cropHeight;
        public final int imageWidth;
        public final int imageHeight;
        public final long capturedAtMs;

        ScreenContext(String screenshotId, String clientId, int displayId,
                      int screenWidth, int screenHeight, int rotation, String fgPackage,
                      int cropLeft, int cropTop, int cropWidth, int cropHeight,
                      int imageWidth, int imageHeight, long capturedAtMs) {
            this.screenshotId = screenshotId;
            this.clientId = clientId;
            this.displayId = displayId;
            this.screenWidth = screenWidth;
            this.screenHeight = screenHeight;
            this.rotation = rotation;
            this.fgPackage = fgPackage;
            this.cropLeft = cropLeft;
            this.cropTop = cropTop;
            this.cropWidth = cropWidth;
            this.cropHeight = cropHeight;
            this.imageWidth = imageWidth;
            this.imageHeight = imageHeight;
            this.capturedAtMs = capturedAtMs;
        }
    }

    public static final class CaptureResult {
        public final boolean ok;
        public final String errorCode;
        public final String errorMessage;
        public final String base64;
        public final String mimeType;
        public final ScreenContext context;
        public final String savedPath;
        public final int savedWidth;
        public final int savedHeight;
        public final long savedBytes;
        public final String savedFormat;
        public final String saveError;

        private CaptureResult(boolean ok, String errorCode, String errorMessage,
                              String base64, String mimeType, ScreenContext context,
                              String savedPath, int savedWidth, int savedHeight,
                              long savedBytes, String savedFormat, String saveError) {
            this.ok = ok;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
            this.base64 = base64;
            this.mimeType = mimeType;
            this.context = context;
            this.savedPath = savedPath;
            this.savedWidth = savedWidth;
            this.savedHeight = savedHeight;
            this.savedBytes = savedBytes;
            this.savedFormat = savedFormat;
            this.saveError = saveError;
        }

        static CaptureResult ok(String base64, String mimeType, ScreenContext ctx) {
            return new CaptureResult(true, "", "", base64, mimeType, ctx, null, 0, 0, 0L, null, null);
        }

        static CaptureResult ok(String base64, String mimeType, ScreenContext ctx,
                                String savedPath, int savedWidth, int savedHeight,
                                long savedBytes, String savedFormat, String saveError) {
            return new CaptureResult(true, "", "", base64, mimeType, ctx,
                    savedPath, savedWidth, savedHeight, savedBytes, savedFormat, saveError);
        }

        static CaptureResult err(String code, String msg) {
            return new CaptureResult(false, code, msg, null, null, null, null, 0, 0, 0L, null, null);
        }
    }

    public static final class CoordResult {
        public final boolean ok;
        public final float x;
        public final float y;
        public final String errorCode;
        public final String errorMessage;

        private CoordResult(boolean ok, float x, float y, String errorCode, String errorMessage) {
            this.ok = ok;
            this.x = x;
            this.y = y;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
        }

        static CoordResult ok(float x, float y) {
            return new CoordResult(true, x, y, "", "");
        }

        static CoordResult err(String code, String msg) {
            return new CoordResult(false, 0f, 0f, code, msg);
        }
    }

    private ScreenshotHelper() {
    }

    public static synchronized void clearForClient(String clientId) {
        if (clientId == null) return;
        LATEST_BY_CLIENT.remove(clientId);
    }

    public static synchronized void clearAll() {
        LATEST_BY_CLIENT.clear();
        CONTEXTS.clear();
    }

    private static synchronized void storeContext(ScreenContext sc) {
        CONTEXTS.put(sc.screenshotId, sc);
        if (sc.clientId != null && !sc.clientId.isEmpty()) {
            LATEST_BY_CLIENT.put(sc.clientId, sc.screenshotId);
        }
    }

    private static synchronized ScreenContext getContext(String screenshotId) {
        return screenshotId != null ? CONTEXTS.get(screenshotId) : null;
    }

    private static synchronized ScreenContext getLatestContext(String clientId) {
        if (clientId == null) return null;
        String id = LATEST_BY_CLIENT.get(clientId);
        return id != null ? CONTEXTS.get(id) : null;
    }

    /**
     * Lightweight pixel-color sampler for routines and agents.
     * Captures the active display Bitmap once (Virtual Display or Android 11+ main display)
     * without PNG/Base64 encoding and reads up to 512 coordinates (with optional radius averaging).
     */
    public static JSONObject samplePixelColors(
            Context ctx, McpAccessibilityService svc, JSONObject args) throws Exception {
        JSONObject out = new JSONObject();
        if (svc == null) {
            out.put("ok", false);
            out.put("error_code", "service_unavailable");
            out.put("error", "AccessibilityService is not enabled.");
            return out;
        }
        String fgPkg = svc.getForegroundPackage();
        if (fgPkg != null && !fgPkg.isEmpty() && !AppAccessConfig.isAppAllowed(ctx, fgPkg)) {
            clearAll();
            out.put("ok", false);
            out.put("error_code", "app_blocked");
            out.put("error", AppAccessConfig.buildBlockedMessage(ctx, fgPkg, true));
            return out;
        }

        java.util.List<int[]> pts = new java.util.ArrayList<>();
        boolean singlePointMode = false;
        if (args != null && args.has("points") && !args.isNull("points")) {
            org.json.JSONArray arr = args.optJSONArray("points");
            if (arr != null) {
                int maxPts = Math.min(arr.length(), 512);
                for (int i = 0; i < maxPts; i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item != null && item.has("x") && item.has("y")) {
                        pts.add(new int[]{
                                (int) Math.round(item.optDouble("x", -1)),
                                (int) Math.round(item.optDouble("y", -1))
                        });
                    } else {
                        org.json.JSONArray pair = arr.optJSONArray(i);
                        if (pair != null && pair.length() >= 2) {
                            pts.add(new int[]{
                                    (int) Math.round(pair.optDouble(0, -1)),
                                    (int) Math.round(pair.optDouble(1, -1))
                            });
                        }
                    }
                }
            }
        }
        if (pts.isEmpty() && args != null && args.has("x") && args.has("y")) {
            singlePointMode = true;
            pts.add(new int[]{
                    (int) Math.round(args.optDouble("x", -1)),
                    (int) Math.round(args.optDouble("y", -1))
            });
        }
        if (pts.isEmpty()) {
            out.put("ok", false);
            out.put("error_code", "invalid_arguments");
            out.put("error", "Specify points: [{x, y}, ...] or x and y.");
            return out;
        }

        int radius = args != null ? Math.max(0, Math.min(10, args.optInt("radius", 0))) : 0;
        int displayId = McpAccessibilityService.getTargetDisplayId();
        Bitmap bmp = svc.takeScreenshotBitmap();
        if (bmp == null) {
            String errCode = svc.getLastScreenshotErrorCode();
            String errMsg = svc.getLastScreenshotErrorMessage();
            out.put("ok", false);
            out.put("error_code", (errCode != null && !errCode.isEmpty()) ? errCode : "screenshot_failed");
            out.put("error", (errMsg != null && !errMsg.isEmpty()) ? errMsg : "Failed to capture screenshot bitmap.");
            return out;
        }

        try {
            int w = bmp.getWidth();
            int h = bmp.getHeight();
            org.json.JSONArray pixels = new org.json.JSONArray();
            for (int[] pt : pts) {
                int px = pt[0];
                int py = pt[1];
                JSONObject po = new JSONObject();
                po.put("x", px);
                po.put("y", py);
                if (px < 0 || py < 0 || px >= w || py >= h) {
                    po.put("out_of_bounds", true);
                    pixels.put(po);
                    continue;
                }
                if (radius == 0) {
                    int c = bmp.getPixel(px, py);
                    int r = Color.red(c);
                    int g = Color.green(c);
                    int b = Color.blue(c);
                    int luma = (299 * r + 587 * g + 114 * b + 500) / 1000;
                    po.put("hex", String.format(Locale.US, "#%02X%02X%02X", r, g, b));
                    po.put("r", r);
                    po.put("g", g);
                    po.put("b", b);
                    po.put("luma", luma);
                } else {
                    int x0 = Math.max(0, px - radius);
                    int x1 = Math.min(w - 1, px + radius);
                    int y0 = Math.max(0, py - radius);
                    int y1 = Math.min(h - 1, py + radius);
                    long sumR = 0, sumG = 0, sumB = 0;
                    int minLuma = 255, maxLuma = 0, cnt = 0;
                    for (int sy = y0; sy <= y1; sy++) {
                        for (int sx = x0; sx <= x1; sx++) {
                            int c = bmp.getPixel(sx, sy);
                            int r = Color.red(c);
                            int g = Color.green(c);
                            int b = Color.blue(c);
                            int luma = (299 * r + 587 * g + 114 * b + 500) / 1000;
                            sumR += r;
                            sumG += g;
                            sumB += b;
                            if (luma < minLuma) minLuma = luma;
                            if (luma > maxLuma) maxLuma = luma;
                            cnt++;
                        }
                    }
                    int avgR = cnt > 0 ? (int) ((sumR + cnt / 2) / cnt) : 0;
                    int avgG = cnt > 0 ? (int) ((sumG + cnt / 2) / cnt) : 0;
                    int avgB = cnt > 0 ? (int) ((sumB + cnt / 2) / cnt) : 0;
                    int avgLuma = (299 * avgR + 587 * avgG + 114 * avgB + 500) / 1000;
                    po.put("hex", String.format(Locale.US, "#%02X%02X%02X", avgR, avgG, avgB));
                    po.put("r", avgR);
                    po.put("g", avgG);
                    po.put("b", avgB);
                    po.put("luma", avgLuma);
                    po.put("min_luma", minLuma);
                    po.put("max_luma", maxLuma);
                    po.put("samples", cnt);
                }
                pixels.put(po);
            }
            out.put("ok", true);
            out.put("display_id", displayId);
            out.put("width", w);
            out.put("height", h);
            out.put("radius", radius);
            out.put("count", pixels.length());
            out.put("pixels", pixels);
            if (singlePointMode && pixels.length() == 1) {
                out.put("pixel", pixels.getJSONObject(0));
            }
            return out;
        } finally {
            try {
                bmp.recycle();
            } catch (Throwable ignored) {
            }
        }
    }

    public static CaptureResult captureAndProcess(
            Context ctx, McpAccessibilityService svc, String clientId, JSONObject args) {
        if (svc == null) {
            return CaptureResult.err("service_unavailable", "AccessibilityService is not enabled.");
        }
        String fgPkg = svc.getForegroundPackage();
        if (fgPkg != null && !fgPkg.isEmpty() && !AppAccessConfig.isAppAllowed(ctx, fgPkg)) {
            clearAll();
            return CaptureResult.err("app_blocked", AppAccessConfig.buildBlockedMessage(ctx, fgPkg, true));
        }

        String savePath = (args != null && args.has("save_path") && !args.isNull("save_path"))
                ? args.optString("save_path", "").trim()
                : "";
        boolean hasSavePath = !savePath.isEmpty();
        boolean wantOcr = args != null && args.optBoolean("ocr", false);
        boolean returnImage = args == null || args.optBoolean("return_image", true);
        if (!returnImage && !hasSavePath && !wantOcr) {
            return CaptureResult.err("invalid_arguments", "return_image=false requires save_path or ocr=true.");
        }
        if (wantOcr && !hasSavePath) {
            returnImage = true;
        }

        boolean hasOptions = args != null && (
                args.has("grid") || args.has("grid_step") || args.has("crop")
                        || args.has("center_x") || args.has("center_y") || args.has("zoom")
                        || args.has("max_width") || args.has("format") || args.has("quality"));

        int displayId = McpAccessibilityService.getTargetDisplayId();
        int[] szRot = svc.getTargetDisplaySizeAndRotation();
        int screenW = szRot[0];
        int screenH = szRot[1];
        int rotation = szRot[2];

        int cropLeft = 0;
        int cropTop = 0;
        int cropWidth = screenW;
        int cropHeight = screenH;

        if (args != null && args.has("crop") && args.optJSONObject("crop") != null) {
            JSONObject c = args.optJSONObject("crop");
            String cSpace = c.optString("coord_space", "screen");
            String refId = c.optString("screenshot_id", args.optString("screenshot_id", ""));
            double rx = c.optDouble("x", 0);
            double ry = c.optDouble("y", 0);
            double rw = c.optDouble("width", screenW);
            double rh = c.optDouble("height", screenH);
            if ("screenshot".equalsIgnoreCase(cSpace) || !refId.isEmpty()) {
                CoordResult tl = resolveAndValidateCoords(svc, clientId, rx, ry, refId, cSpace);
                if (!tl.ok) return CaptureResult.err(tl.errorCode, tl.errorMessage);
                ScreenContext ref = !refId.isEmpty() ? getContext(refId) : getLatestContext(clientId);
                double scaleX = (ref != null && "screenshot".equalsIgnoreCase(cSpace))
                        ? (double) ref.cropWidth / Math.max(1, ref.imageWidth) : 1.0;
                double scaleY = (ref != null && "screenshot".equalsIgnoreCase(cSpace))
                        ? (double) ref.cropHeight / Math.max(1, ref.imageHeight) : 1.0;
                cropLeft = Math.max(0, Math.min(screenW - 1, Math.round(tl.x)));
                cropTop = Math.max(0, Math.min(screenH - 1, Math.round(tl.y)));
                cropWidth = Math.max(16, Math.min(screenW - cropLeft, (int) Math.round(rw * scaleX)));
                cropHeight = Math.max(16, Math.min(screenH - cropTop, (int) Math.round(rh * scaleY)));
            } else {
                cropLeft = Math.max(0, Math.min(screenW - 1, (int) Math.round(rx)));
                cropTop = Math.max(0, Math.min(screenH - 1, (int) Math.round(ry)));
                cropWidth = Math.max(16, Math.min(screenW - cropLeft, (int) Math.round(rw)));
                cropHeight = Math.max(16, Math.min(screenH - cropTop, (int) Math.round(rh)));
            }
        } else if (args != null && args.has("zoom") && args.optDouble("zoom", 1.0) > 1.0) {
            double zoom = Math.max(1.0, Math.min(16.0, args.optDouble("zoom", 1.0)));
            double cxRaw = args.optDouble("center_x", screenW / 2.0);
            double cyRaw = args.optDouble("center_y", screenH / 2.0);
            String cSpace = args.optString("coord_space", "screen");
            String refId = args.optString("screenshot_id", "");
            CoordResult center = resolveAndValidateCoords(svc, clientId, cxRaw, cyRaw, refId, cSpace);
            if (!center.ok) return CaptureResult.err(center.errorCode, center.errorMessage);
            int boxW = Math.max(32, (int) Math.round(screenW / zoom));
            int boxH = Math.max(32, (int) Math.round(screenH / zoom));
            cropLeft = Math.max(0, Math.min(screenW - boxW, Math.round(center.x - boxW / 2f)));
            cropTop = Math.max(0, Math.min(screenH - boxH, Math.round(center.y - boxH / 2f)));
            cropWidth = Math.min(boxW, screenW - cropLeft);
            cropHeight = Math.min(boxH, screenH - cropTop);
        }

        Bitmap raw = svc.takeScreenshotBitmap();
        if (raw != null && isAllBlackBitmap(raw)) {
            try { Thread.sleep(200L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            Bitmap retry = svc.takeScreenshotBitmap();
            if (retry != null) {
                raw.recycle();
                raw = retry;
            }
        }
        if (raw == null) {
            String errCode = svc.getLastScreenshotErrorCode();
            String errMsg = svc.getLastScreenshotErrorMessage();
            if (errCode == null || errCode.isEmpty()) errCode = "screenshot_failed";
            if (errMsg == null || errMsg.isEmpty()) errMsg = "Screenshot unavailable (requires Android 11+).";
            return CaptureResult.err(errCode, errMsg);
        }
        boolean maskPasswords = args == null || args.optBoolean("mask_passwords", true);
        if (maskPasswords) {
            raw = maskPasswordRegions(raw, svc, screenW, screenH);
        }

        Bitmap working = raw;
        try {
            int rawW = raw.getWidth();
            int rawH = raw.getHeight();
            if (cropLeft > 0 || cropTop > 0 || cropWidth < screenW || cropHeight < screenH) {
                int bmpLeft = Math.max(0, Math.min(rawW - 1, (int) Math.round((double) cropLeft * rawW / screenW)));
                int bmpTop = Math.max(0, Math.min(rawH - 1, (int) Math.round((double) cropTop * rawH / screenH)));
                int bmpW = Math.max(1, Math.min(rawW - bmpLeft, (int) Math.round((double) cropWidth * rawW / screenW)));
                int bmpH = Math.max(1, Math.min(rawH - bmpTop, (int) Math.round((double) cropHeight * rawH / screenH)));
                Bitmap cropped = Bitmap.createBitmap(raw, bmpLeft, bmpTop, bmpW, bmpH);
                if (cropped != raw) {
                    raw.recycle();
                    working = cropped;
                }
            }

            String explicitFormat = (args != null && args.has("format") && !args.isNull("format"))
                    ? args.optString("format", "").trim().toLowerCase(Locale.US)
                    : "";

            String savedPathOut = null;
            int savedW = 0;
            int savedH = 0;
            long savedBytes = 0L;
            String savedFmt = null;
            String saveError = null;

            if (hasSavePath) {
                savedFmt = resolveSaveFormat(explicitFormat, savePath);
                int saveDefaultQ = "png".equals(savedFmt) ? 100 : 85;
                int saveQuality = (args != null && args.has("quality"))
                        ? Math.max(30, Math.min(100, args.optInt("quality", saveDefaultQ)))
                        : saveDefaultQ;
                SaveOutcome so = saveBitmapAtomically(ctx, working, savePath, savedFmt, saveQuality);
                if (so.ok) {
                    savedPathOut = so.savedPath;
                    savedW = working.getWidth();
                    savedH = working.getHeight();
                    savedBytes = so.bytes;
                } else {
                    saveError = so.error;
                    if (!returnImage) {
                        return CaptureResult.err("save_failed", saveError);
                    }
                }
            }

            if (!returnImage) {
                String ssId = "ss_" + ID_GEN.getAndIncrement();
                ScreenContext sc = new ScreenContext(
                        ssId, clientId, displayId, screenW, screenH, rotation,
                        fgPkg != null ? fgPkg : "",
                        cropLeft, cropTop, cropWidth, cropHeight,
                        working.getWidth(), working.getHeight(), System.currentTimeMillis());
                storeContext(sc);
                return CaptureResult.ok(null, null, sc, savedPathOut, savedW, savedH, savedBytes, savedFmt, null);
            }

            if (hasOptions) {
                int reqMaxW = args.optInt("max_width", DEFAULT_MAX_WIDTH);
                int maxW = Math.max(MIN_MAX_WIDTH, Math.min(MAX_MAX_WIDTH, reqMaxW));
                int curW = working.getWidth();
                int curH = working.getHeight();
                float scale = 1.0f;
                if (curW > maxW) {
                    scale = Math.min(scale, (float) maxW / curW);
                }
                if (curH * scale > MAX_HEIGHT_CAP) {
                    scale = (float) MAX_HEIGHT_CAP / curH;
                }
                if (scale < 0.999f) {
                    int dstW = Math.max(1, Math.round(curW * scale));
                    int dstH = Math.max(1, Math.round(curH * scale));
                    Bitmap scaled = Bitmap.createScaledBitmap(working, dstW, dstH, true);
                    if (scaled != working) {
                        working.recycle();
                        working = scaled;
                    }
                }

                boolean drawGrid = args.optBoolean("grid", false) || args.has("grid_step");
                if (drawGrid) {
                    int stepPx = Math.max(10, Math.min(200, args.optInt("grid_step", DEFAULT_GRID_STEP)));
                    if (!working.isMutable()) {
                        Bitmap mut = working.copy(Bitmap.Config.ARGB_8888, true);
                        working.recycle();
                        working = mut;
                    }
                    drawCoordinateGrid(working, stepPx);
                }
            }

            String format = !explicitFormat.isEmpty()
                    ? ("jpg".equals(explicitFormat) ? "jpeg" : explicitFormat)
                    : (hasOptions ? "jpeg" : "png");
            boolean usePng = "png".equals(format);
            boolean useWebp = "webp".equals(format);
            int defaultQ = usePng ? 90 : 75;
            int quality = args != null && args.has("quality")
                    ? Math.max(30, Math.min(100, args.optInt("quality", defaultQ)))
                    : defaultQ;
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            String mime;
            if (usePng) {
                working.compress(Bitmap.CompressFormat.PNG, quality, baos);
                mime = "image/png";
            } else if (useWebp) {
                Bitmap.CompressFormat wf = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
                        ? Bitmap.CompressFormat.WEBP_LOSSY
                        : Bitmap.CompressFormat.WEBP;
                working.compress(wf, quality, baos);
                mime = "image/webp";
            } else {
                working.compress(Bitmap.CompressFormat.JPEG, quality, baos);
                mime = "image/jpeg";
            }
            String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);

            String ssId = "ss_" + ID_GEN.getAndIncrement();
            ScreenContext sc = new ScreenContext(
                    ssId, clientId, displayId, screenW, screenH, rotation,
                    fgPkg != null ? fgPkg : "",
                    cropLeft, cropTop, cropWidth, cropHeight,
                    working.getWidth(), working.getHeight(), System.currentTimeMillis());
            storeContext(sc);
            return CaptureResult.ok(b64, mime, sc, savedPathOut, savedW, savedH, savedBytes, savedFmt, saveError);
        } finally {
            try {
                if (working != null && !working.isRecycled()) {
                    working.recycle();
                }
            } catch (Exception ignored) {
            }
        }
    }

    public static CoordResult resolveAndValidateCoords(
            McpAccessibilityService svc, String clientId,
            double x, double y, String screenshotId, String coordSpace) {
        boolean hasId = screenshotId != null && !screenshotId.trim().isEmpty();
        boolean useScreenshotSpace = "screenshot".equalsIgnoreCase(coordSpace);
        if (!hasId && !useScreenshotSpace) {
            return CoordResult.ok((float) x, (float) y);
        }
        ScreenContext latest = getLatestContext(clientId);
        ScreenContext meta = hasId ? getContext(screenshotId.trim()) : latest;
        if (meta == null) {
            return CoordResult.err("no_screenshot",
                    "No screenshot context found for screenshot_id; call a11y_screenshot first.");
        }
        if (hasId && latest != null && !meta.screenshotId.equals(latest.screenshotId)) {
            return CoordResult.err("stale_screenshot",
                    "screenshot_id '" + screenshotId + "' is stale; latest is '" + latest.screenshotId + "'.");
        }
        if (svc != null) {
            int curDisp = McpAccessibilityService.getTargetDisplayId();
            int[] curSz = svc.getTargetDisplaySizeAndRotation();
            int curW = curSz[0];
            int curH = curSz[1];
            int curRot = curSz[2];
            if (curDisp != meta.displayId || curW != meta.screenWidth
                    || curH != meta.screenHeight || curRot != meta.rotation) {
                return CoordResult.err("screen_changed",
                        "The screen is now " + curW + "x" + curH
                                + " (display=" + curDisp + ", rot=" + curRot + ")"
                                + " but the screenshot was " + meta.screenWidth + "x" + meta.screenHeight
                                + " (display=" + meta.displayId + ", rot=" + meta.rotation + ");"
                                + " take a new screenshot and use its coordinates.");
            }
        }

        float tx;
        float ty;
        if (useScreenshotSpace) {
            tx = meta.cropLeft + (float) (x * meta.cropWidth / Math.max(1.0, meta.imageWidth));
            ty = meta.cropTop + (float) (y * meta.cropHeight / Math.max(1.0, meta.imageHeight));
        } else {
            tx = (float) x;
            ty = (float) y;
        }
        if (tx < 0f || ty < 0f || tx >= meta.screenWidth || ty >= meta.screenHeight) {
            return CoordResult.err("out_of_bounds",
                    "Resolved coordinates (" + Math.round(tx) + ", " + Math.round(ty)
                            + ") are outside " + meta.screenWidth + "x" + meta.screenHeight);
        }
        return CoordResult.ok(tx, ty);
    }

    private static boolean isAllBlackBitmap(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return false;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w < 8 || h < 8) return false;
        for (int gx = 1; gx <= 5; gx++) {
            int x = (w * gx) / 6;
            for (int gy = 1; gy <= 5; gy++) {
                int y = (h * gy) / 6;
                int c = bmp.getPixel(x, y);
                if (Color.red(c) > 4 || Color.green(c) > 4 || Color.blue(c) > 4) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Bitmap maskPasswordRegions(Bitmap raw, McpAccessibilityService svc, int screenW, int screenH) {
        try {
            java.util.List<android.graphics.Rect> rects = svc.getVisiblePasswordBounds();
            if (rects == null || rects.isEmpty()) return raw;
            Bitmap target = raw;
            if (!target.isMutable()) {
                target = raw.copy(Bitmap.Config.ARGB_8888, true);
                raw.recycle();
            }
            int bw = target.getWidth();
            int bh = target.getHeight();
            double sx = (double) bw / Math.max(1, screenW);
            double sy = (double) bh / Math.max(1, screenH);
            Canvas canvas = new Canvas(target);
            Paint p = new Paint();
            p.setColor(Color.BLACK);
            p.setStyle(Paint.Style.FILL);
            for (android.graphics.Rect r : rects) {
                float l = (float) Math.max(0, Math.min(bw, r.left * sx));
                float t = (float) Math.max(0, Math.min(bh, r.top * sy));
                float ri = (float) Math.max(0, Math.min(bw, r.right * sx));
                float b = (float) Math.max(0, Math.min(bh, r.bottom * sy));
                if (ri > l && b > t) {
                    canvas.drawRect(l, t, ri, b, p);
                }
            }
            return target;
        } catch (Throwable ignored) {
            return raw;
        }
    }

    private static void drawCoordinateGrid(Bitmap img, int stepPx) {
        Canvas canvas = new Canvas(img);
        int w = img.getWidth();
        int h = img.getHeight();

        Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        linePaint.setColor(Color.argb(110, 0, 220, 255));
        linePaint.setStrokeWidth(1.5f);

        Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bgPaint.setColor(Color.argb(180, 12, 16, 22));

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(Math.max(16f, Math.min(24f, w / 36f)));

        for (int x = stepPx; x < w; x += stepPx) {
            canvas.drawLine(x, 0, x, h, linePaint);
            String label = String.valueOf(x);
            float tw = textPaint.measureText(label);
            RectF box = new RectF(x + 2, 4, x + tw + 10, textPaint.getTextSize() + 10);
            canvas.drawRoundRect(box, 4f, 4f, bgPaint);
            canvas.drawText(label, x + 6, textPaint.getTextSize() + 4, textPaint);
        }
        for (int y = stepPx; y < h; y += stepPx) {
            canvas.drawLine(0, y, w, y, linePaint);
            String label = String.valueOf(y);
            float tw = textPaint.measureText(label);
            RectF box = new RectF(4, y + 2, tw + 12, y + textPaint.getTextSize() + 8);
            canvas.drawRoundRect(box, 4f, 4f, bgPaint);
            canvas.drawText(label, 8, y + textPaint.getTextSize() + 2, textPaint);
        }
    }

    private static final class SaveOutcome {
        final boolean ok;
        final String savedPath;
        final long bytes;
        final String error;

        SaveOutcome(boolean ok, String savedPath, long bytes, String error) {
            this.ok = ok;
            this.savedPath = savedPath;
            this.bytes = bytes;
            this.error = error;
        }
    }

    private static String resolveSaveFormat(String explicitFormat, String savePath) {
        if ("png".equals(explicitFormat)) return "png";
        if ("jpeg".equals(explicitFormat) || "jpg".equals(explicitFormat)) return "jpeg";
        if ("webp".equals(explicitFormat)) return "webp";
        if (savePath != null) {
            String lower = savePath.toLowerCase(Locale.US);
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "jpeg";
            if (lower.endsWith(".webp")) return "webp";
            if (lower.endsWith(".png")) return "png";
        }
        return "png";
    }

    private static SaveOutcome saveBitmapAtomically(
            Context ctx, Bitmap bmp, String savePath, String format, int quality) {
        File target = new File(savePath);
        if (!target.isAbsolute()) {
            return new SaveOutcome(false, null, 0L, "save_path must be an absolute path: " + savePath);
        }
        if (target.exists() && target.isDirectory()) {
            return new SaveOutcome(false, null, 0L, "save_path is a directory: " + savePath);
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            if (!parent.mkdirs() && !parent.isDirectory()) {
                return new SaveOutcome(false, null, 0L,
                        "Failed to create parent directory: " + parent.getAbsolutePath());
            }
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        String mime;
        boolean encoded;
        if ("png".equals(format)) {
            encoded = bmp.compress(Bitmap.CompressFormat.PNG, quality, baos);
            mime = "image/png";
        } else if ("webp".equals(format)) {
            Bitmap.CompressFormat wf = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
                    ? Bitmap.CompressFormat.WEBP_LOSSY
                    : Bitmap.CompressFormat.WEBP;
            encoded = bmp.compress(wf, quality, baos);
            mime = "image/webp";
        } else {
            encoded = bmp.compress(Bitmap.CompressFormat.JPEG, quality, baos);
            mime = "image/jpeg";
        }
        byte[] data = baos.toByteArray();
        if (!encoded || data.length == 0) {
            return new SaveOutcome(false, null, 0L, "Failed to encode bitmap as " + format);
        }

        File tmpDir = parent != null ? parent : new File("/");
        File tmp = new File(tmpDir, "." + target.getName() + ".tmp." + System.nanoTime());
        try {
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                fos.write(data);
                fos.flush();
                try {
                    fos.getFD().sync();
                } catch (Throwable ignored) {
                }
            } finally {
                try {
                    fos.close();
                } catch (Throwable ignored) {
                }
            }

            boolean moved = tmp.renameTo(target);
            if (!moved && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                try {
                    java.nio.file.Files.move(
                            tmp.toPath(),
                            target.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    moved = true;
                } catch (Throwable ignored) {
                }
            }
            if (!moved) {
                if (target.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                }
                moved = tmp.renameTo(target);
            }
            if (!moved) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return new SaveOutcome(false, null, 0L, "Failed to write file: " + target.getAbsolutePath());
            }
        } catch (Throwable t) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            String msg = t.getMessage();
            return new SaveOutcome(false, null, 0L,
                    "Cannot write save_path: " + (msg != null && !msg.isEmpty() ? msg : t.getClass().getSimpleName()));
        }

        try {
            if (ctx != null) {
                MediaScannerConnection.scanFile(
                        ctx.getApplicationContext(),
                        new String[]{target.getAbsolutePath()},
                        new String[]{mime},
                        null);
            }
        } catch (Throwable scanErr) {
            android.util.Log.w("ScreenshotHelper", "MediaScannerConnection.scanFile failed: " + scanErr.getMessage());
        }
        return new SaveOutcome(true, target.getAbsolutePath(), data.length, null);
    }
}
