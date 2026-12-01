package io.privatehub.mobile;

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
import java.io.IOException;
import java.util.UUID;

public final class CameraPhotoProvider extends ContentProvider {
    private static final String AUTHORITY = "io.privatehub.mobile.camera";

    static Uri create(Context context) throws IOException {
        File directory = new File(context.getCacheDir(), "camera");
        if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException("Camera cache unavailable");
        File[] expired = directory.listFiles(file -> file.lastModified() < System.currentTimeMillis() - 86_400_000L);
        if (expired != null) for (File file : expired) file.delete();
        String name = "Photo-" + UUID.randomUUID() + ".jpg";
        if (!new File(directory, name).createNewFile()) throw new IOException("Camera file unavailable");
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(name).build();
    }

    static File resolve(Context context, Uri uri) {
        String name = uri.getLastPathSegment();
        if (!AUTHORITY.equals(uri.getAuthority()) || uri.getPathSegments().size() != 1 || name == null
                || !name.matches("Photo-[a-f0-9-]{36}\\.jpg")) throw new IllegalArgumentException("Invalid camera URI");
        return new File(new File(context.getCacheDir(), "camera"), name);
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { resolve(getContext(), uri); return "image/jpeg"; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File photo = resolve(getContext(), uri);
        if (!photo.isFile()) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(photo, ParcelFileDescriptor.parseMode(mode));
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] arguments, String sort) {
        File photo = resolve(getContext(), uri);
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        if (photo.isFile()) {
            Object[] values = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) values[i] = photo.getName();
                if (OpenableColumns.SIZE.equals(columns[i])) values[i] = photo.length();
            }
            cursor.addRow(values);
        }
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
}
