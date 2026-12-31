package com.stradaos.hanspace;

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
 * Pure-Android (zero-androidx) read-only ContentProvider serving verified OTA APK downloads
 * from HanSpace's {@code ota/} cache directories to Android's PackageInstaller (API 16-35).
 *
 * Layer contract: L0 leaf (zero subsystem dependencies).
 * Strict Java 8 / minSdk 16 compatible.
 */
public final class HanOtaFileProvider extends ContentProvider {

    public static final String AUTHORITY_SUFFIX = ".ota_file";
    public static final String OTA_DIR = "ota";
    private static final String MIME_APK = "application/vnd.android.package-archive";

    public static Uri buildUri(Context ctx, File apkFile) {
        if (ctx == null || apkFile == null) return null;
        return new Uri.Builder()
            .scheme("content")
            .authority(ctx.getPackageName() + AUTHORITY_SUFFIX)
            .appendPath(OTA_DIR)
            .appendPath(apkFile.getName())
            .build();
    }

    public static boolean isSafeApkFileName(String name) {
        if (name == null || name.length() < 5 || name.length() > 120) return false;
        if (!name.endsWith(".apk")) return false;
        if (name.contains("..") || name.contains("/") || name.contains("\\")) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_';
            if (!ok) return false;
        }
        return true;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        return MIME_APK;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        File file = resolveApk(uri);
        if (file == null || !file.isFile()) return null;
        String[] cols = projection != null && projection.length > 0
            ? projection
            : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                row[i] = file.getName();
            } else if (OpenableColumns.SIZE.equals(cols[i])) {
                row[i] = Long.valueOf(file.length());
            } else {
                row[i] = null;
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !"r".equals(mode)) {
            throw new SecurityException("HanOtaFileProvider is strictly read-only");
        }
        File file = resolveApk(uri);
        if (file == null || !file.isFile()) {
            throw new FileNotFoundException("OTA APK not found: " + uri);
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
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

    private File resolveApk(Uri uri) {
        Context ctx = getContext();
        if (ctx == null || uri == null) return null;
        String name = uri.getLastPathSegment();
        if (!isSafeApkFileName(name)) return null;

        File extCache = null;
        try { extCache = ctx.getExternalCacheDir(); } catch (Throwable ignored) { }
        if (extCache != null) {
            File cand = new File(new File(extCache, OTA_DIR), name);
            if (cand.isFile()) return cand;
        }
        File intCache = ctx.getCacheDir();
        if (intCache != null) {
            File cand = new File(new File(intCache, OTA_DIR), name);
            if (cand.isFile()) return cand;
        }
        return null;
    }
}
