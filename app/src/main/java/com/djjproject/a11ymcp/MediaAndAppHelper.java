package com.djjproject.a11ymcp;

import android.Manifest;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Base64;
import android.util.Size;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Apps & Camera/Audio tools: share text, app usage stats, audio recording, and headless Camera2 photo capture.
 */
public class MediaAndAppHelper {
    private static volatile MediaRecorder activeRecorder = null;
    private static volatile String activeRecordPath = "";
    private static volatile long recordStartMs = 0L;

    public static JSONObject shareText(Context ctx, String text, String subject, String pkg) throws Exception {
        JSONObject res = new JSONObject();
        if (text == null || text.isEmpty()) {
            res.put("ok", false);
            res.put("error", "text is required");
            return res;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);
        if (subject != null && !subject.isEmpty()) {
            send.putExtra(Intent.EXTRA_SUBJECT, subject);
        }
        if (pkg != null && !pkg.trim().isEmpty()) {
            send.setPackage(pkg.trim());
            send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(send);
        } else {
            Intent chooser = Intent.createChooser(send, AppLanguage.wrap(ctx).getString(R.string.common_share));
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(chooser);
        }
        res.put("ok", true);
        return res;
    }

    public static JSONObject getAppUsage(Context ctx, int hours, int limit) throws Exception {
        JSONObject res = new JSONObject();
        if (ShizukuBridge.hasPermission()) {
            ShizukuBridge.execShell(ctx, "appops set " + ctx.getPackageName() + " GET_USAGE_STATS allow");
        }
        UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
        if (usm == null) {
            res.put("ok", false);
            res.put("error", "UsageStatsManager unavailable");
            return res;
        }
        long h = Math.max(1, Math.min(24 * 30, hours > 0 ? hours : 24));
        int max = limit > 0 ? Math.min(limit, 100) : 20;
        long end = System.currentTimeMillis();
        long start = end - h * 3_600_000L;
        List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end);
        if (stats == null || stats.isEmpty()) {
            res.put("ok", false);
            res.put("error", "No usage stats available (grant Usage Access or Shizuku)");
            return res;
        }
        Map<String, Long> totals = new HashMap<>();
        Map<String, Long> lastUsed = new HashMap<>();
        for (UsageStats u : stats) {
            long fg = u.getTotalTimeInForeground();
            if (fg <= 0) continue;
            String p = u.getPackageName();
            totals.put(p, totals.getOrDefault(p, 0L) + fg);
            long lu = u.getLastTimeUsed();
            if (lu > lastUsed.getOrDefault(p, 0L)) {
                lastUsed.put(p, lu);
            }
        }
        List<Map.Entry<String, Long>> sorted = new ArrayList<>(totals.entrySet());
        Collections.sort(sorted, (a, b) -> Long.compare(b.getValue(), a.getValue()));
        PackageManager pm = ctx.getPackageManager();
        JSONArray arr = new JSONArray();
        for (int i = 0; i < Math.min(sorted.size(), max); i++) {
            String pkg = sorted.get(i).getKey();
            long fgMs = sorted.get(i).getValue();
            String label = pkg;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                CharSequence cs = pm.getApplicationLabel(ai);
                if (cs != null) label = cs.toString();
            } catch (Exception ignored) {
            }
            JSONObject o = new JSONObject();
            o.put("package_name", pkg);
            o.put("label", label);
            o.put("foreground_min", Math.round(fgMs / 6000.0) / 10.0);
            o.put("foreground_ms", fgMs);
            o.put("last_used_ms", lastUsed.getOrDefault(pkg, 0L));
            arr.put(o);
        }
        res.put("ok", true);
        res.put("hours", h);
        res.put("count", arr.length());
        res.put("apps", arr);
        return res;
    }

    @SuppressWarnings("deprecation")
    public static synchronized JSONObject recordAudio(Context ctx, String action, String path, int maxSec) throws Exception {
        JSONObject res = new JSONObject();
        String act = action != null ? action.trim().toLowerCase(Locale.ROOT) : "status";
        if ("status".equals(act)) {
            res.put("ok", true);
            res.put("recording", activeRecorder != null);
            res.put("path", activeRecordPath);
            if (activeRecorder != null) {
                res.put("elapsed_sec", Math.max(0L, (System.currentTimeMillis() - recordStartMs) / 1000L));
            }
            return res;
        }
        if ("stop".equals(act)) {
            if (activeRecorder == null) {
                res.put("ok", false);
                res.put("error", "No active audio recording");
                return res;
            }
            String outPath = activeRecordPath;
            long durSec = Math.max(0L, (System.currentTimeMillis() - recordStartMs) / 1000L);
            try {
                activeRecorder.stop();
            } catch (Throwable ignored) {
            }
            try {
                activeRecorder.release();
            } catch (Throwable ignored) {
            }
            activeRecorder = null;
            activeRecordPath = "";
            recordStartMs = 0L;
            File f = new File(outPath);
            res.put("ok", true);
            res.put("recording", false);
            res.put("path", outPath);
            res.put("duration_sec", durSec);
            res.put("size_bytes", f.exists() ? f.length() : 0L);
            return res;
        }
        if ("start".equals(act)) {
            if (activeRecorder != null) {
                res.put("ok", false);
                res.put("error", "Recording already in progress: " + activeRecordPath);
                return res;
            }
            ensurePermission(ctx, Manifest.permission.RECORD_AUDIO);
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                res.put("ok", false);
                res.put("error", "RECORD_AUDIO permission not granted");
                return res;
            }
            String outPath = (path != null && !path.trim().isEmpty())
                    ? path.trim()
                    : new File(ctx.getExternalFilesDir(null) != null ? ctx.getExternalFilesDir(null) : ctx.getFilesDir(),
                            "a11ymcp_rec_" + System.currentTimeMillis() + ".m4a").getAbsolutePath();
            File f = new File(outPath);
            if (f.getParentFile() != null && !f.getParentFile().exists()) {
                f.getParentFile().mkdirs();
            }
            MediaRecorder mr = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? new MediaRecorder(ctx)
                    : new MediaRecorder();
            mr.setAudioSource(MediaRecorder.AudioSource.MIC);
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mr.setAudioEncodingBitRate(96000);
            mr.setAudioSamplingRate(44100);
            int limitSec = Math.max(5, Math.min(3600, maxSec > 0 ? maxSec : 300));
            mr.setMaxDuration(limitSec * 1000);
            mr.setOutputFile(outPath);
            mr.prepare();
            mr.start();
            activeRecorder = mr;
            activeRecordPath = outPath;
            recordStartMs = System.currentTimeMillis();
            res.put("ok", true);
            res.put("recording", true);
            res.put("path", outPath);
            res.put("max_sec", limitSec);
            return res;
        }
        res.put("ok", false);
        res.put("error", "Unsupported action: " + act + " (use start|stop|status)");
        return res;
    }

    public static class PhotoResult {
        public boolean ok;
        public String error;
        public String base64Jpeg;
        public String savedPath;
        public int width;
        public int height;
    }

    @SuppressWarnings("deprecation")
    public static PhotoResult takePhoto(Context ctx, String facing, String savePath, int maxWidth) {
        PhotoResult pr = new PhotoResult();
        ensurePermission(ctx, Manifest.permission.CAMERA);
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pr.ok = false;
            pr.error = "CAMERA permission not granted";
            return pr;
        }
        CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) {
            pr.ok = false;
            pr.error = "CameraManager unavailable";
            return pr;
        }
        int wantFacing = "front".equalsIgnoreCase(facing)
                ? CameraCharacteristics.LENS_FACING_FRONT
                : CameraCharacteristics.LENS_FACING_BACK;
        String camId = null;
        Size chosenSize = new Size(1280, 720);
        try {
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer f = cc.get(CameraCharacteristics.LENS_FACING);
                if (f != null && f == wantFacing) {
                    camId = id;
                    StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                    if (map != null) {
                        Size[] sizes = map.getOutputSizes(ImageFormat.JPEG);
                        if (sizes != null && sizes.length > 0) {
                            Size best = sizes[0];
                            int targetW = maxWidth > 0 ? maxWidth : 1280;
                            for (Size s : sizes) {
                                if (Math.abs(s.getWidth() - targetW) < Math.abs(best.getWidth() - targetW)) {
                                    best = s;
                                }
                            }
                            chosenSize = best;
                        }
                    }
                    break;
                }
            }
        } catch (Exception e) {
            pr.ok = false;
            pr.error = e.toString();
            return pr;
        }
        if (camId == null) {
            pr.ok = false;
            pr.error = "No matching camera found for facing=" + facing;
            return pr;
        }

        HandlerThread ht = new HandlerThread("a11ymcp-cam");
        ht.start();
        Handler camHandler = new Handler(ht.getLooper());
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<byte[]> jpegRef = new AtomicReference<>(null);
        AtomicReference<String> errRef = new AtomicReference<>(null);
        AtomicReference<CameraDevice> devRef = new AtomicReference<>(null);
        ImageReader reader = ImageReader.newInstance(chosenSize.getWidth(), chosenSize.getHeight(), ImageFormat.JPEG, 2);

        reader.setOnImageAvailableListener(ir -> {
            Image img = null;
            try {
                img = ir.acquireLatestImage();
                if (img != null && img.getPlanes().length > 0) {
                    ByteBuffer buf = img.getPlanes()[0].getBuffer();
                    byte[] bytes = new byte[buf.remaining()];
                    buf.get(bytes);
                    jpegRef.set(bytes);
                }
            } catch (Throwable t) {
                errRef.set(t.toString());
            } finally {
                if (img != null) img.close();
                latch.countDown();
            }
        }, camHandler);

        try {
            cm.openCamera(camId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice camera) {
                    devRef.set(camera);
                    try {
                        camera.createCaptureSession(
                                Collections.singletonList(reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    @Override
                                    public void onConfigured(CameraCaptureSession session) {
                                        try {
                                            CaptureRequest.Builder req = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                                            req.addTarget(reader.getSurface());
                                            req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                                            req.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                                            session.capture(req.build(), null, camHandler);
                                        } catch (Throwable t) {
                                            errRef.set(t.toString());
                                            latch.countDown();
                                        }
                                    }

                                    @Override
                                    public void onConfigureFailed(CameraCaptureSession session) {
                                        errRef.set("CameraCaptureSession configure failed");
                                        latch.countDown();
                                    }
                                },
                                camHandler);
                    } catch (Throwable t) {
                        errRef.set(t.toString());
                        latch.countDown();
                    }
                }

                @Override
                public void onDisconnected(CameraDevice camera) {
                    errRef.set("Camera disconnected");
                    latch.countDown();
                }

                @Override
                public void onError(CameraDevice camera, int error) {
                    errRef.set("Camera error code=" + error);
                    latch.countDown();
                }
            }, camHandler);

            latch.await(8, TimeUnit.SECONDS);
        } catch (Throwable t) {
            errRef.set(t.toString());
        } finally {
            CameraDevice d = devRef.get();
            if (d != null) {
                try { d.close(); } catch (Throwable ignored) {}
            }
            try { reader.close(); } catch (Throwable ignored) {}
            ht.quitSafely();
        }

        byte[] raw = jpegRef.get();
        if (raw == null || raw.length == 0) {
            pr.ok = false;
            pr.error = errRef.get() != null ? errRef.get() : "Camera capture timed out";
            return pr;
        }

        try {
            Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length);
            byte[] finalBytes = raw;
            if (bmp != null) {
                int capW = maxWidth > 0 ? maxWidth : 1280;
                if (bmp.getWidth() > capW) {
                    int newH = Math.round(bmp.getHeight() * (capW / (float) bmp.getWidth()));
                    Bitmap scaled = Bitmap.createScaledBitmap(bmp, capW, newH, true);
                    bmp.recycle();
                    bmp = scaled;
                }
                pr.width = bmp.getWidth();
                pr.height = bmp.getHeight();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos);
                finalBytes = baos.toByteArray();
                bmp.recycle();
            }
            if (savePath != null && !savePath.trim().isEmpty()) {
                File out = new File(savePath.trim());
                if (out.getParentFile() != null && !out.getParentFile().exists()) out.getParentFile().mkdirs();
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    fos.write(finalBytes);
                }
                pr.savedPath = out.getAbsolutePath();
            }
            pr.base64Jpeg = Base64.encodeToString(finalBytes, Base64.NO_WRAP);
            pr.ok = true;
        } catch (Exception e) {
            pr.ok = false;
            pr.error = e.toString();
        }
        return pr;
    }

    private static void ensurePermission(Context ctx, String perm) {
        if (ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) return;
        if (ShizukuBridge.hasPermission()) {
            ShizukuBridge.execShell(ctx, "pm grant " + ctx.getPackageName() + " " + perm);
        }
    }
}
