package com.djjproject.a11ymcp;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;
import java.util.Locale;

/**
 * Minimal read-only ContentProvider serving the downloaded update APK, exported logs,
 * and temporary backup/routine export files (.zip / .a11ymcp) without external FileProvider.
 */
public class ApkFileProvider extends ContentProvider {
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String LOG_MIME = "text/plain";
    private static final String ZIP_MIME = "application/zip";
    private static final String OCTET_MIME = "application/octet-stream";
    private static final String PATH_UPDATE_APK = "a11ymcp-update.apk";
    private static final String PATH_EXPORT_LOGS = "a11ymcp-logs.txt";
    private static final String DIR_EXPORTS = "exports";
    private static final long EXPORT_CACHE_TTL_MS = 24L * 60 * 60_000L;

    public static Uri getApkUri(Context ctx) {
        return new Uri.Builder()
                .scheme("content")
                .authority(ctx.getPackageName() + ".apkprovider")
                .appendPath(PATH_UPDATE_APK)
                .build();
    }

    public static Uri getLogExportUri(Context ctx) {
        return new Uri.Builder()
                .scheme("content")
                .authority(ctx.getPackageName() + ".apkprovider")
                .appendPath(PATH_EXPORT_LOGS)
                .build();
    }

    public static File getExportedLogsFile(Context ctx) {
        return new File(ctx.getCacheDir(), PATH_EXPORT_LOGS);
    }

    public static File createExportFile(Context ctx, String fileName) {
        File exportsDir = new File(ctx.getCacheDir(), DIR_EXPORTS);
        if (!exportsDir.exists()) {
            exportsDir.mkdirs();
        }
        long cutoff = System.currentTimeMillis() - EXPORT_CACHE_TTL_MS;
        File[] existing = exportsDir.listFiles();
        if (existing != null) {
            for (File f : existing) {
                if (f.isFile() && f.lastModified() < cutoff) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
        String safe = sanitizeExportName(fileName);
        return new File(exportsDir, safe);
    }

    public static Uri getExportUri(Context ctx, String fileName) {
        return new Uri.Builder()
                .scheme("content")
                .authority(ctx.getPackageName() + ".apkprovider")
                .appendPath(DIR_EXPORTS)
                .appendPath(sanitizeExportName(fileName))
                .build();
    }

    private static String sanitizeExportName(String fileName) {
        String s = fileName == null ? "export.a11ymcp" : new File(fileName).getName();
        s = s.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (s.isEmpty() || ".".equals(s) || "..".equals(s)) {
            return "export.a11ymcp";
        }
        return s;
    }

    private static boolean isLogsUri(Uri uri) {
        return uri != null && PATH_EXPORT_LOGS.equals(uri.getLastPathSegment());
    }

    private static File resolveExportFile(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return null;
        List<String> segs = uri.getPathSegments();
        if (segs == null || segs.size() != 2 || !DIR_EXPORTS.equals(segs.get(0))) {
            return null;
        }
        try {
            File exportsDir = new File(ctx.getCacheDir(), DIR_EXPORTS).getCanonicalFile();
            File candidate = new File(exportsDir, segs.get(1)).getCanonicalFile();
            String dirPath = exportsDir.getPath();
            String filePath = candidate.getPath();
            if (!filePath.startsWith(dirPath + File.separator)) {
                return null;
            }
            return candidate;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        if (uri != null) {
            List<String> segs = uri.getPathSegments();
            if (segs != null && segs.size() == 2 && DIR_EXPORTS.equals(segs.get(0))) {
                String name = segs.get(1).toLowerCase(Locale.US);
                if (name.endsWith(".pdu")) return "application/vnd.wap.mms-message";
                return name.endsWith(".zip") ? ZIP_MIME : OCTET_MIME;
            }
        }
        return isLogsUri(uri) ? LOG_MIME : APK_MIME;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode == null || !mode.startsWith("r")) {
            throw new SecurityException("Read-only provider");
        }
        Context ctx = getContext();
        if (ctx == null) {
            throw new FileNotFoundException("Context unavailable");
        }
        File exportTarget = resolveExportFile(ctx, uri);
        File target = exportTarget != null
                ? exportTarget
                : (isLogsUri(uri) ? getExportedLogsFile(ctx) : AppUpdateHelper.getDownloadedApkFile(ctx));
        if (target == null || !target.isFile()) {
            throw new FileNotFoundException("File not found");
        }
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        Context ctx = getContext();
        File exportTarget = resolveExportFile(ctx, uri);
        boolean logs = isLogsUri(uri);
        File target = ctx == null ? null : (exportTarget != null
                ? exportTarget
                : (logs ? getExportedLogsFile(ctx) : AppUpdateHelper.getDownloadedApkFile(ctx)));
        String displayName = exportTarget != null
                ? exportTarget.getName()
                : (logs ? PATH_EXPORT_LOGS : PATH_UPDATE_APK);

        String[] cols = (projection != null && projection.length > 0)
                ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                row[i] = displayName;
            } else if (OpenableColumns.SIZE.equals(cols[i])) {
                row[i] = (target != null && target.isFile()) ? target.length() : 0L;
            } else {
                row[i] = null;
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }
}
