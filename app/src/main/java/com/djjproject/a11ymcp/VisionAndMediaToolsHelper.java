package com.djjproject.a11ymcp;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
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
        JSONObject out = new JSONObject();
        if (imageBytes == null || imageBytes.length == 0) {
            out.put("ok", false);
            out.put("error", "Empty image bytes for OCR");
            return out;
        }
        File tempShot = new File(ctx.getCacheDir(), "ocr_bytes_" + System.currentTimeMillis() + ".png");
        try (FileOutputStream fos = new FileOutputStream(tempShot)) {
            fos.write(imageBytes);
        }
        try {
            return runOcrIfAvailable(ctx, tempShot.getAbsolutePath(), false, lang, null);
        } finally {
            if (tempShot.exists()) {
                tempShot.delete();
            }
        }
    }

    public static JSONObject runOcrIfAvailable(Context ctx, String path, boolean fromScreen, String lang) throws Exception {
        return runOcrIfAvailable(ctx, path, fromScreen, lang, null);
    }

    public static JSONObject runOcrIfAvailable(Context ctx, String path, boolean fromScreen, String lang, JSONObject cropObj) throws Exception {
        JSONObject out = new JSONObject();
        String ocrLang = (lang != null && !lang.trim().isEmpty()) ? lang.trim() : "kor+eng";
        if (!ocrLang.matches("^[A-Za-z0-9_+\\-]+$")) {
            ocrLang = "kor+eng";
        }

        // 1. Resolve image path (capture temporary screen file if fromScreen)
        File tempShot = null;
        String targetPath = path != null ? path.trim() : "";
        if (fromScreen) {
            McpAccessibilityService svc = McpAccessibilityService.getInstance();
            if (svc == null) {
                out.put("ok", false);
                out.put("error", "AccessibilityService is not enabled");
                return out;
            }
            JSONObject capArgs = new JSONObject();
            capArgs.put("format", "png");
            if (cropObj != null) {
                capArgs.put("crop", cropObj);
            }
            ScreenshotHelper.CaptureResult cap = ScreenshotHelper.captureAndProcess(ctx, svc, "ocr", capArgs);
            if (!cap.ok || cap.base64 == null) {
                out.put("ok", false);
                out.put("error", cap.errorMessage != null ? cap.errorMessage : "Screen capture failed");
                return out;
            }
            tempShot = new File(ctx.getCacheDir(), "ocr_screen_" + System.currentTimeMillis() + ".png");
            try (FileOutputStream fos = new FileOutputStream(tempShot)) {
                fos.write(Base64.decode(cap.base64, Base64.DEFAULT));
            }
            targetPath = tempShot.getAbsolutePath();
        }

        try {
            if (targetPath.isEmpty() || !new File(targetPath).isFile()) {
                out.put("ok", false);
                out.put("error", "Image file not found");
                return out;
            }

            // 2. Check external tesseract binary + traineddata (zero bundling)
            String tessBin = findTesseractBinary();
            File tessDataDir = findTessDataDir(ctx, ocrLang);
            if (tessBin != null && tessDataDir != null) {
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

            // 3. Check GMS/MLKit text recognizer availability via reflection (no compile dependency)
            boolean hasPlayText = hasClass("com.google.android.gms.vision.text.TextRecognizer")
                    || hasClass("com.google.mlkit.vision.text.TextRecognition");
            if (hasPlayText) {
                out.put("ok", false);
                out.put("error", "ocr_model_not_installed");
                out.put("hint", "온디바이스 OCR 모델이 기기에 설치되어 있지 않습니다. OCR이 필요하면 a11y_screenshot으로 이미지를 직접 확인하거나 tessdata 모델을 배치하세요.");
                return out;
            }

            out.put("ok", false);
            out.put("error", "ocr_model_not_installed");
            out.put("hint", "온디바이스 OCR 모델이 기기에 설치되어 있지 않습니다. OCR이 필요하면 a11y_screenshot으로 이미지를 직접 확인하거나 tessdata 모델을 배치하세요.");
            return out;
        } finally {
            if (tempShot != null && tempShot.exists()) {
                tempShot.delete();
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
