package com.pankajkc.rgbmix;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import java.io.*;

/** Lets the app you share to read just the files you shared. */
public final class ShareProvider extends ContentProvider {
    static final String AUTHORITY = "com.pankajkc.rgbmix.share";

    static File savedDir() { return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "RGBMix"); }
    static Uri uri(File f, boolean jpg) { return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(jpg ? "jpg" : "saved").appendPath(f.getName()).build(); }

    private File file(Uri u) throws FileNotFoundException {
        if (u.getPathSegments().size() != 2) throw new FileNotFoundException();
        File dir = "jpg".equals(u.getPathSegments().get(0)) ? new File(getContext().getCacheDir(), "work/share") : savedDir();
        File f = new File(dir, new File(u.getPathSegments().get(1)).getName());
        try { if (!f.getCanonicalFile().getParentFile().equals(dir.getCanonicalFile())) throw new FileNotFoundException(); } catch (IOException e) { throw new FileNotFoundException(); }
        return f;
    }

    @Override public boolean onCreate() { return true; }
    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException { return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY); }
    @Override public String getType(Uri u) { return u.getPath().startsWith("/jpg") ? "image/jpeg" : "application/octet-stream"; }
    @Override public Cursor query(Uri u, String[] cols, String s, String[] a, String o) {
        File f; try { f = file(u); } catch (FileNotFoundException e) { return null; }
        if (cols == null) cols = new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
        MatrixCursor c = new MatrixCursor(cols, 1); Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) row[i] = OpenableColumns.DISPLAY_NAME.equals(cols[i]) ? f.getName() : OpenableColumns.SIZE.equals(cols[i]) ? (Object) f.length() : null;
        c.addRow(row); return c;
    }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
