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

/**
 * Minimal read-only ContentProvider serving the downloaded update APK to the
 * system PackageInstaller without external FileProvider dependencies.
 */
public class ApkFileProvider extends ContentProvider {
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String LOG_MIME = "text/plain";
    private static final String PATH_UPDATE_APK = "a11ymcp-update.apk";
    private static final String PATH_EXPORT_LOGS = "a11ymcp-logs.txt";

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

    private static boolean isLogsUri(Uri uri) {
        return uri != null && PATH_EXPORT_LOGS.equals(uri.getLastPathSegment());
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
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
        File target = isLogsUri(uri)
                ? getExportedLogsFile(ctx)
                : AppUpdateHelper.getDownloadedApkFile(ctx);
        if (target == null || !target.isFile()) {
            throw new FileNotFoundException("File not found");
        }
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        Context ctx = getContext();
        boolean logs = isLogsUri(uri);
        File target = ctx == null ? null : (logs ? getExportedLogsFile(ctx) : AppUpdateHelper.getDownloadedApkFile(ctx));
        String[] cols = (projection != null && projection.length > 0)
                ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                row[i] = logs ? PATH_EXPORT_LOGS : PATH_UPDATE_APK;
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
