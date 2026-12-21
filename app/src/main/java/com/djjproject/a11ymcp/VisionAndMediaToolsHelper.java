package com.djjproject.a11ymcp;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Base64;
import android.view.Surface;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import com.google.android.gms.common.moduleinstall.ModuleInstall;
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.sdkinternal.MlKitContext;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.TextRecognizerOptionsInterface;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions;
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Implements Wave 4 vision, QR generation, conditional OCR, media tag reading, and video recording tools.
 */
public final class VisionAndMediaToolsHelper {
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static MediaRecorder videoRecorder = null;
    private static CameraDevice videoCamera = null;
    private static CameraCaptureSession videoSession = null;
    private static HandlerThread videoThread = null;
    private static Handler videoHandler = null;
    private static String videoOutputPath = null;
    private static long videoStartMs = 0L;
    private static Runnable videoAutoStopRunnable = null;

    private VisionAndMediaToolsHelper() {
    }

    public static JSONObject generateQr(String text, int size, String outputPath, boolean returnBase64) throws Exception {
        JSONObject out = new JSONObject();
        if (text == null || text.isEmpty()) {
            out.put("ok", false);
            out.put("error", "text is required");
            return out;
        }
        if (text.getBytes(StandardCharsets.UTF_8).length > 512) {
            out.put("ok", false);
            out.put("error", "text exceeds 512 UTF-8 bytes");
            return out;
        }
        int px = Math.max(128, Math.min(1024, size <= 0 ? 512 : size));
        boolean[][] modules = PureQrEncoder.encode(text);
        int modCount = modules.length;
        int quiet = 4;
        int totalMods = modCount + quiet * 2;
        int scale = Math.max(1, px / totalMods);
        int rawSize = totalMods * scale;
        Bitmap raw = Bitmap.createBitmap(rawSize, rawSize, Bitmap.Config.ARGB_8888);
        raw.eraseColor(Color.WHITE);
        int[] row = new int[rawSize];
        for (int r = 0; r < modCount; r++) {
            for (int x = 0; x < rawSize; x++) {
                row[x] = Color.WHITE;
            }
            for (int c = 0; c < modCount; c++) {
                if (modules[r][c]) {
                    int x0 = (c + quiet) * scale;
                    for (int dx = 0; dx < scale; dx++) {
                        row[x0 + dx] = Color.BLACK;
                    }
                }
            }
            int y0 = (r + quiet) * scale;
            for (int dy = 0; dy < scale; dy++) {
                raw.setPixels(row, 0, rawSize, 0, y0 + dy, rawSize, 1);
            }
        }
        Bitmap bmp = (rawSize == px) ? raw : Bitmap.createScaledBitmap(raw, px, px, false);
        if (bmp != raw) {
            raw.recycle();
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos);
        byte[] pngBytes = baos.toByteArray();
        bmp.recycle();

        if (outputPath != null && !outputPath.trim().isEmpty()) {
            File f = new File(outputPath.trim());
            File p = f.getParentFile();
            if (p != null && !p.exists()) p.mkdirs();
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(pngBytes);
            }
            out.put("output_path", f.getAbsolutePath());
        }
        out.put("ok", true);
        out.put("size", px);
        out.put("modules", modCount);
        if (returnBase64) {
            out.put("base64", Base64.encodeToString(pngBytes, Base64.NO_WRAP));
            out.put("mime_type", "image/png");
        }
        return out;
    }

    public static JSONObject runOcrOnBytes(Context ctx, byte[] imageBytes, String lang) throws Exception {
        return runOcrOnBytes(ctx, imageBytes, lang, null);
    }

    public static JSONObject runOcrOnBytes(Context ctx, byte[] imageBytes, String lang, ScreenshotHelper.ScreenContext screenCtx) throws Exception {
        JSONObject out = new JSONObject();
        if (imageBytes == null || imageBytes.length == 0) {
            out.put("ok", false);
            out.put("error", "Empty image bytes for OCR");
            return out;
        }
        String ocrLang = normalizeOcrLang(lang);
        Bitmap bmp = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length);
        if (bmp != null) {
            try {
                JSONObject mlRes = tryMlKitOcr(ctx, bmp, ocrLang, screenCtx);
                if (mlRes != null) {
                    return mlRes;
                }
            } finally {
                bmp.recycle();
            }
        }
        File tempShot = new File(ctx.getCacheDir(), "ocr_bytes_" + System.currentTimeMillis() + ".png");
        try (FileOutputStream fos = new FileOutputStream(tempShot)) {
            fos.write(imageBytes);
        }
        try {
            return runOcrIfAvailable(ctx, tempShot.getAbsolutePath(), false, ocrLang, null, screenCtx);
        } finally {
            if (tempShot.exists()) {
                tempShot.delete();
            }
        }
    }

    public static JSONObject runOcrIfAvailable(Context ctx, String path, boolean fromScreen, String lang) throws Exception {
        return runOcrIfAvailable(ctx, path, fromScreen, lang, null, null);
    }

    public static JSONObject runOcrIfAvailable(Context ctx, String path, boolean fromScreen, String lang, JSONObject cropObj) throws Exception {
        return runOcrIfAvailable(ctx, path, fromScreen, lang, cropObj, null);
    }

    public static JSONObject runOcrIfAvailable(Context ctx, String path, boolean fromScreen, String lang, JSONObject cropObj, ScreenshotHelper.ScreenContext externalScreenCtx) throws Exception {
        JSONObject out = new JSONObject();
        String ocrLang = normalizeOcrLang(lang);

        // 1. Resolve image bytes/path (capture screen if fromScreen)
        File tempShot = null;
        String targetPath = path != null ? path.trim() : "";
        byte[] capturedBytes = null;
        ScreenshotHelper.ScreenContext screenCtx = externalScreenCtx;

        if (fromScreen) {
            McpAccessibilityService svc = McpAccessibilityService.getInstance();
            if (svc == null) {
                out.put("ok", false);
                out.put("error", "AccessibilityService is not enabled");
                return out;
            }
            JSONObject capArgs = new JSONObject();
            capArgs.put("format", "png");
            capArgs.put("max_width", 1080);
            if (cropObj != null) {
                capArgs.put("crop", cropObj);
            }
            ScreenshotHelper.CaptureResult cap = ScreenshotHelper.captureAndProcess(ctx, svc, "ocr", capArgs);
            if (!cap.ok || cap.base64 == null) {
                out.put("ok", false);
                out.put("error", cap.errorMessage != null ? cap.errorMessage : "Screen capture failed");
                return out;
            }
            capturedBytes = Base64.decode(cap.base64, Base64.DEFAULT);
            screenCtx = cap.context;
        }

        try {
            // 2. Primary engine: Google Play Services ML Kit Text Recognition v2 (on-device, 5 scripts, with tap coordinates)
            Bitmap bmp = null;
            if (capturedBytes != null) {
                bmp = BitmapFactory.decodeByteArray(capturedBytes, 0, capturedBytes.length);
            } else if (!targetPath.isEmpty() && new File(targetPath).isFile()) {
                bmp = BitmapFactory.decodeFile(targetPath);
            } else {
                out.put("ok", false);
                out.put("error", "Image file not found");
                return out;
            }

            if (bmp != null) {
                try {
                    JSONObject mlRes = tryMlKitOcr(ctx, bmp, ocrLang, screenCtx);
                    if (mlRes != null) {
                        return mlRes;
                    }
                } finally {
                    bmp.recycle();
                }
            }

            // 3. Fallback: external tesseract binary + traineddata (for devices without Google Play Services)
            if (capturedBytes != null) {
                tempShot = new File(ctx.getCacheDir(), "ocr_screen_" + System.currentTimeMillis() + ".png");
                try (FileOutputStream fos = new FileOutputStream(tempShot)) {
                    fos.write(capturedBytes);
                }
                targetPath = tempShot.getAbsolutePath();
            }
            String tessBin = findTesseractBinary();
            File tessDataDir = findTessDataDir(ctx, ocrLang);
            if (tessBin != null && tessDataDir != null && !targetPath.isEmpty() && new File(targetPath).isFile()) {
                ProcessBuilder pb = new ProcessBuilder(
                        tessBin, targetPath, "stdout",
                        "--tessdata-dir", tessDataDir.getAbsolutePath(),
                        "-l", ocrLang);
                pb.redirectErrorStream(true);
                Process p = pb.start();
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                }
                int code = p.waitFor();
                if (code == 0) {
                    out.put("ok", true);
                    out.put("engine", "tesseract");
                    out.put("lang", ocrLang);
                    out.put("text", sb.toString().trim());
                    return out;
                }
            }

            out.put("ok", false);
            out.put("error", "ocr_unavailable");
            out.put("hint", "Google Play 서비스 ML Kit OCR을 사용할 수 없습니다. Play 서비스 상태와 네트워크를 확인하거나 a11y_screenshot으로 이미지를 직접 확인하세요.");
            return out;
        } finally {
            if (tempShot != null && tempShot.exists()) {
                tempShot.delete();
            }
        }
    }

    private static String normalizeOcrLang(String lang) {
        String ocrLang = (lang != null && !lang.trim().isEmpty()) ? lang.trim() : "kor+eng";
        if (!ocrLang.matches("^[A-Za-z0-9_+\\-]+$")) {
            ocrLang = "kor+eng";
        }
        return ocrLang;
    }

    private static String resolveMlKitScript(String ocrLang) {
        String low = ocrLang.toLowerCase(Locale.US);
        if (low.contains("jpn") || low.equals("ja") || low.contains("japanese")) {
            return "japanese";
        }
        if (low.contains("chi") || low.equals("zh") || low.contains("chinese")) {
            return "chinese";
        }
        if (low.contains("hin") || low.equals("hi") || low.contains("dev") || low.contains("devanagari")) {
            return "devanagari";
        }
        if (!low.contains("kor") && !low.equals("ko") && !low.contains("korean")
                && (low.contains("eng") || low.equals("en") || low.contains("lat")
                || low.contains("spa") || low.contains("fra") || low.contains("deu")
                || low.contains("vie") || low.contains("por") || low.contains("ita"))) {
            return "latin";
        }
        return "korean";
    }

    private static TextRecognizerOptionsInterface buildMlKitOptions(String script) {
        switch (script) {
            case "latin":
                return TextRecognizerOptions.DEFAULT_OPTIONS;
            case "japanese":
                return new JapaneseTextRecognizerOptions.Builder().build();
            case "chinese":
                return new ChineseTextRecognizerOptions.Builder().build();
            case "devanagari":
                return new DevanagariTextRecognizerOptions.Builder().build();
            case "korean":
            default:
                return new KoreanTextRecognizerOptions.Builder().build();
        }
    }

    private static JSONObject tryMlKitOcr(Context ctx, Bitmap bmp, String ocrLang, ScreenshotHelper.ScreenContext screenCtx) {
        TextRecognizer recognizer = null;
        String script = resolveMlKitScript(ocrLang);
        try {
            Context appCtx = ctx.getApplicationContext();
            try {
                MlKitContext.initializeIfNeeded(appCtx);
            } catch (Throwable ignored) {
            }
            TextRecognizerOptionsInterface opts = buildMlKitOptions(script);
            recognizer = TextRecognition.getClient(opts);
            InputImage image = InputImage.fromBitmap(bmp, 0);

            Text result;
            try {
                result = Tasks.await(recognizer.process(image), 20, TimeUnit.SECONDS);
            } catch (Exception firstErr) {
                String msg = String.valueOf(firstErr.getMessage()).toLowerCase(Locale.US);
                Throwable cause = firstErr.getCause();
                String causeMsg = cause != null ? String.valueOf(cause.getMessage()).toLowerCase(Locale.US) : "";
                boolean moduleDownloading = msg.contains("waiting for") || msg.contains("optional module")
                        || causeMsg.contains("waiting for") || causeMsg.contains("optional module")
                        || causeMsg.contains("unavailable");
                if (moduleDownloading) {
                    // Explicitly request Play Services dynamic module install and retry once
                    try {
                        ModuleInstallRequest req = ModuleInstallRequest.newBuilder()
                                .addApi(recognizer)
                                .build();
                        Tasks.await(ModuleInstall.getClient(appCtx).installModules(req), 15, TimeUnit.SECONDS);
                    } catch (Throwable ignored) {
                    }
                    try {
                        Thread.sleep(1500L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                    try {
                        result = Tasks.await(recognizer.process(image), 20, TimeUnit.SECONDS);
                    } catch (Exception retryErr) {
                        JSONObject dlOut = new JSONObject();
                        dlOut.put("ok", false);
                        dlOut.put("engine", "mlkit");
                        dlOut.put("script", script);
                        dlOut.put("error", "ocr_module_downloading");
                        dlOut.put("hint", "Google Play 서비스에서 OCR(" + script + ") 언어 모델을 다운로드 중입니다. 5~10초 후 다시 호출해 주세요.");
                        return dlOut;
                    }
                } else {
                    // Play Services unavailable or non-download error: allow fallback to tesseract
                    return null;
                }
            }

            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("engine", "mlkit");
            out.put("script", script);
            out.put("lang", ocrLang);

            boolean hasScreenSpace = screenCtx != null && screenCtx.imageWidth > 0 && screenCtx.imageHeight > 0;
            double scaleX = hasScreenSpace ? ((double) screenCtx.cropWidth / (double) screenCtx.imageWidth) : 1.0;
            double scaleY = hasScreenSpace ? ((double) screenCtx.cropHeight / (double) screenCtx.imageHeight) : 1.0;
            int offsetX = hasScreenSpace ? screenCtx.cropLeft : 0;
            int offsetY = hasScreenSpace ? screenCtx.cropTop : 0;

            out.put("coord_space", hasScreenSpace ? "screen" : "image");
            if (hasScreenSpace) {
                out.put("screen_width", screenCtx.screenWidth);
                out.put("screen_height", screenCtx.screenHeight);
                out.put("display_id", screenCtx.displayId);
                if (screenCtx.fgPackage != null && !screenCtx.fgPackage.isEmpty()) {
                    out.put("fg_package", screenCtx.fgPackage);
                }
            } else {
                out.put("image_width", bmp.getWidth());
                out.put("image_height", bmp.getHeight());
            }

            JSONArray linesArr = new JSONArray();
            for (Text.TextBlock block : result.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    String lineText = line.getText();
                    if (lineText == null || lineText.trim().isEmpty()) {
                        continue;
                    }
                    JSONObject item = new JSONObject();
                    item.put("text", lineText.trim());
                    Rect r = line.getBoundingBox();
                    if (r != null) {
                        int l = offsetX + (int) Math.round(r.left * scaleX);
                        int t = offsetY + (int) Math.round(r.top * scaleY);
                        int ri = offsetX + (int) Math.round(r.right * scaleX);
                        int b = offsetY + (int) Math.round(r.bottom * scaleY);
                        JSONArray bounds = new JSONArray();
                        bounds.put(l);
                        bounds.put(t);
                        bounds.put(ri);
                        bounds.put(b);
                        item.put("bounds", bounds);
                        item.put("cx", (l + ri) / 2);
                        item.put("cy", (t + b) / 2);
                    }
                    linesArr.put(item);
                }
            }
            out.put("text", result.getText() != null ? result.getText().trim() : "");
            out.put("line_count", linesArr.length());
            out.put("lines", linesArr);
            return out;
        } catch (Throwable t) {
            android.util.Log.w("A11yMcpOcr", "ML Kit OCR failed: " + t);
            return null;
        } finally {
            if (recognizer != null) {
                try {
                    recognizer.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String findTesseractBinary() {
        String[] candidates = {
                "/system/bin/tesseract",
                "/system/xbin/tesseract",
                "/data/data/com.termux/files/usr/bin/tesseract"
        };
        for (String c : candidates) {
            File f = new File(c);
            if (f.isFile() && f.canExecute()) {
                return c;
            }
        }
        return null;
    }

    private static File findTessDataDir(Context ctx, String lang) {
        String firstLang = lang.split("\\+")[0];
        File appExt = ctx.getExternalFilesDir(null);
        File[] dirs = {
                appExt != null ? new File(appExt, "tessdata") : null,
                new File("/sdcard/A11yMCP/tessdata"),
                new File("/data/data/com.termux/files/usr/share/tessdata")
        };
        for (File d : dirs) {
            if (d != null && d.isDirectory() && new File(d, firstLang + ".traineddata").isFile()) {
                return d;
            }
        }
        return null;
    }

    private static boolean hasClass(String name) {
        try {
            Class.forName(name);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static JSONObject readMediaTags(String path) throws Exception {
        JSONObject out = new JSONObject();
        if (path == null || path.trim().isEmpty()) {
            out.put("ok", false);
            out.put("error", "path is required");
            return out;
        }
        File f = new File(path.trim());
        if (!f.exists() || !f.isFile()) {
            out.put("ok", false);
            out.put("error", "File not found");
            return out;
        }
        String low = f.getName().toLowerCase(Locale.US);
        out.put("ok", true);
        out.put("path", f.getAbsolutePath());
        out.put("size", f.length());

        if (low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png")
                || low.endsWith(".webp") || low.endsWith(".heic") || low.endsWith(".heif")) {
            out.put("media_type", "image");
            ExifInterface exif = new ExifInterface(f.getAbsolutePath());
            putIfPresent(out, "date_time", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL));
            putIfPresent(out, "make", exif.getAttribute(ExifInterface.TAG_MAKE));
            putIfPresent(out, "model", exif.getAttribute(ExifInterface.TAG_MODEL));
            putIfPresent(out, "width", exif.getAttribute(ExifInterface.TAG_IMAGE_WIDTH));
            putIfPresent(out, "height", exif.getAttribute(ExifInterface.TAG_IMAGE_LENGTH));
            putIfPresent(out, "orientation", exif.getAttribute(ExifInterface.TAG_ORIENTATION));
            float[] latLong = new float[2];
            if (exif.getLatLong(latLong)) {
                out.put("latitude", latLong[0]);
                out.put("longitude", latLong[1]);
            }
            return out;
        }

        out.put("media_type", "av");
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(f.getAbsolutePath());
            putIfPresent(out, "title", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
            putIfPresent(out, "artist", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST));
            putIfPresent(out, "album", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM));
            putIfPresent(out, "mime", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE));
            putIfPresent(out, "duration_ms", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            putIfPresent(out, "bitrate", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE));
            putIfPresent(out, "width", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            putIfPresent(out, "height", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            putIfPresent(out, "rotation", mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
        } finally {
            try {
                mmr.release();
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static void putIfPresent(JSONObject obj, String key, String val) throws Exception {
        if (val != null && !val.trim().isEmpty()) {
            obj.put(key, val.trim());
        }
    }

    public static synchronized JSONObject recordVideo(
            Context ctx, String action, String cameraFacing,
            int maxDurationSec, boolean withAudio, String outputPath) throws Exception {
        JSONObject out = new JSONObject();
        String act = (action != null && !action.trim().isEmpty())
                ? action.trim().toLowerCase(Locale.US) : "status";

        if ("status".equals(act)) {
            out.put("ok", true);
            out.put("recording", videoRecorder != null);
            out.put("output_path", videoOutputPath != null ? videoOutputPath : "");
            if (videoRecorder != null && videoStartMs > 0) {
                out.put("elapsed_ms", System.currentTimeMillis() - videoStartMs);
            }
            return out;
        }

        if ("stop".equals(act)) {
            if (videoRecorder == null) {
                out.put("ok", true);
                out.put("stopped", false);
                out.put("message", "No active video recording");
                return out;
            }
            String savedPath = stopVideoInternal();
            File f = savedPath != null ? new File(savedPath) : null;
            out.put("ok", true);
            out.put("stopped", true);
            out.put("output_path", savedPath != null ? savedPath : "");
            out.put("size", (f != null && f.exists()) ? f.length() : 0L);
            return out;
        }

        if (!"start".equals(act)) {
            out.put("ok", false);
            out.put("error", "Unknown action: " + act);
            return out;
        }
        if (videoRecorder != null) {
            out.put("ok", false);
            out.put("error", "already_recording");
            out.put("output_path", videoOutputPath != null ? videoOutputPath : "");
            return out;
        }
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            out.put("ok", false);
            out.put("error", "CAMERA permission is required");
            return out;
        }
        if (withAudio && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            out.put("ok", false);
            out.put("error", "RECORD_AUDIO permission is required when with_audio=true");
            return out;
        }

        int maxSec = Math.max(1, Math.min(120, maxDurationSec <= 0 ? 30 : maxDurationSec));
        File destFile;
        if (outputPath != null && !outputPath.trim().isEmpty()) {
            destFile = new File(outputPath.trim());
        } else {
            File moviesDir = ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
            File dir = new File(moviesDir != null ? moviesDir : ctx.getFilesDir(), "A11yMCP");
            if (!dir.exists()) dir.mkdirs();
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            destFile = new File(dir, "vid_" + ts + ".mp4");
        }
        File parent = destFile.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();

        CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) {
            out.put("ok", false);
            out.put("error", "CameraManager unavailable");
            return out;
        }
        boolean wantFront = "front".equalsIgnoreCase(cameraFacing);
        String chosenId = null;
        for (String id : cm.getCameraIdList()) {
            CameraCharacteristics cc = cm.getCameraCharacteristics(id);
            Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
            if (facing != null) {
                if ((wantFront && facing == CameraCharacteristics.LENS_FACING_FRONT)
                        || (!wantFront && facing == CameraCharacteristics.LENS_FACING_BACK)) {
                    chosenId = id;
                    break;
                }
            }
        }
        if (chosenId == null && cm.getCameraIdList().length > 0) {
            chosenId = cm.getCameraIdList()[0];
        }
        if (chosenId == null) {
            out.put("ok", false);
            out.put("error", "No camera found");
            return out;
        }

        videoThread = new HandlerThread("a11ymcp-video");
        videoThread.start();
        videoHandler = new Handler(videoThread.getLooper());

        MediaRecorder mr = Build.VERSION.SDK_INT >= 31
                ? new MediaRecorder(ctx)
                : new MediaRecorder();
        try {
            if (withAudio) {
                mr.setAudioSource(MediaRecorder.AudioSource.MIC);
            }
            mr.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            if (withAudio) {
                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
                mr.setAudioEncodingBitRate(96_000);
                mr.setAudioSamplingRate(44_100);
            }
            mr.setVideoEncodingBitRate(3_000_000);
            mr.setVideoFrameRate(30);
            mr.setVideoSize(1280, 720);
            mr.setMaxDuration(maxSec * 1000);
            mr.setOutputFile(destFile.getAbsolutePath());
            mr.prepare();
        } catch (Throwable t) {
            try { mr.release(); } catch (Exception ignored) {}
            stopVideoInternal();
            out.put("ok", false);
            out.put("error", "MediaRecorder prepare failed: " + t.getMessage());
            return out;
        }

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> errRef = new AtomicReference<>(null);
        Surface recSurface = mr.getSurface();
        cm.openCamera(chosenId, new CameraDevice.StateCallback() {
            @Override
            public void onOpened(CameraDevice cam) {
                videoCamera = cam;
                try {
                    CaptureRequest.Builder req = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                    req.addTarget(recSurface);
                    cam.createCaptureSession(Collections.singletonList(recSurface), new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            videoSession = session;
                            try {
                                session.setRepeatingRequest(req.build(), null, videoHandler);
                                mr.start();
                                videoRecorder = mr;
                                videoOutputPath = destFile.getAbsolutePath();
                                videoStartMs = System.currentTimeMillis();
                                videoAutoStopRunnable = () -> {
                                    synchronized (VisionAndMediaToolsHelper.class) {
                                        stopVideoInternal();
                                    }
                                };
                                mainHandler.postDelayed(videoAutoStopRunnable, maxSec * 1000L + 300L);
                            } catch (Throwable e) {
                                errRef.set(e.getMessage());
                            } finally {
                                latch.countDown();
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            errRef.set("Camera capture session configure failed");
                            latch.countDown();
                        }
                    }, videoHandler);
                } catch (Throwable e) {
                    errRef.set(e.getMessage());
                    latch.countDown();
                }
            }

            @Override
            public void onDisconnected(CameraDevice cam) {
                errRef.set("Camera disconnected");
                latch.countDown();
            }

            @Override
            public void onError(CameraDevice cam, int error) {
                errRef.set("Camera error code " + error);
                latch.countDown();
            }
        }, videoHandler);

        boolean okWait = latch.await(8, TimeUnit.SECONDS);
        if (!okWait || errRef.get() != null) {
            try { mr.release(); } catch (Exception ignored) {}
            stopVideoInternal();
            out.put("ok", false);
            out.put("error", errRef.get() != null ? errRef.get() : "Camera open timeout");
            return out;
        }

        out.put("ok", true);
        out.put("recording", true);
        out.put("output_path", videoOutputPath);
        out.put("max_duration_sec", maxSec);
        out.put("with_audio", withAudio);
        return out;
    }

    private static synchronized String stopVideoInternal() {
        String path = videoOutputPath;
        if (videoAutoStopRunnable != null) {
            mainHandler.removeCallbacks(videoAutoStopRunnable);
            videoAutoStopRunnable = null;
        }
        if (videoRecorder != null) {
            try { videoRecorder.stop(); } catch (Throwable ignored) {}
            try { videoRecorder.reset(); } catch (Throwable ignored) {}
            try { videoRecorder.release(); } catch (Throwable ignored) {}
            videoRecorder = null;
        }
        if (videoSession != null) {
            try { videoSession.close(); } catch (Throwable ignored) {}
            videoSession = null;
        }
        if (videoCamera != null) {
            try { videoCamera.close(); } catch (Throwable ignored) {}
            videoCamera = null;
        }
        if (videoThread != null) {
            try { videoThread.quitSafely(); } catch (Throwable ignored) {}
            videoThread = null;
            videoHandler = null;
        }
        videoOutputPath = null;
        videoStartMs = 0L;
        return path;
    }
}
