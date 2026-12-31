package com.xicun.freefiles;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;
import java.util.Locale;

/** Minimal framework-only file provider (no AndroidX FileProvider). */
public class FreeFileProvider extends ContentProvider {
    private File fileFor(Uri uri) {
        List<String> seg = uri.getPathSegments();
        // content://authority/file/<absolute path segments...>
        if (seg.size() == 2) return new File(seg.get(1));
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < seg.size(); i++) sb.append('/').append(seg.get(i));
        return new File(sb.toString());
    }
    @Override public boolean onCreate() { return true; }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = fileFor(uri);
        if (!f.isFile()) throw new FileNotFoundException(uri.toString());
        int m = ParcelFileDescriptor.MODE_READ_ONLY;
        if (mode != null && mode.contains("w")) {
            m = ParcelFileDescriptor.MODE_READ_WRITE;
            if (mode.contains("t")) m |= ParcelFileDescriptor.MODE_TRUNCATE;
        }
        return ParcelFileDescriptor.open(f, m);
    }
    @Override public String getType(Uri uri) {
        String name = fileFor(uri).getName();
        String ext = MimeTypeMap.getFileExtensionFromUrl(name).toLowerCase(Locale.US);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return mime == null ? "application/octet-stream" : mime;
    }
    @Override public Cursor query(Uri uri, String[] projection, String sel, String[] args, String sort) {
        File f = fileFor(uri);
        String[] cols = projection == null || projection.length == 0
            ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor c = new MatrixCursor(cols);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
            else if ("_data".equals(cols[i])) row[i] = f.getAbsolutePath();
            else row[i] = null;
        }
        c.addRow(row);
        return c;
    }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
