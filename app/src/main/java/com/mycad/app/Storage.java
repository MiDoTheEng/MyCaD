package com.mycad.app;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Saves drawings to the shared "Documents/MyCaD" folder (Internal storage → Documents → MyCaD)
 * through MediaStore, so files are visible in the file manager and to other apps (AutoCAD, email)
 * without any storage permission on Android 10+.
 */
final class Storage {
    private Storage() {}

    static final String FOLDER = Environment.DIRECTORY_DOCUMENTS + "/MyCaD/";
    static final String SHOWN_PATH = "Internal storage/Documents/MyCaD";

    static final class Item {
        final Uri uri;
        final String name;
        final long modified;
        Item(Uri uri, String name, long modified) { this.uri = uri; this.name = name; this.modified = modified; }
    }

    private static Uri collection() { return MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY); }

    private static String mime(String name) {
        return "application/octet-stream";   // keeps the .dxf / .mycad extension exactly as given
    }

    /** Finds an existing file of ours by name, or null. */
    static Uri find(Context c, String name) {
        ContentResolver r = c.getContentResolver();
        String sel = MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + "=?";
        try (Cursor cur = r.query(collection(), new String[]{MediaStore.MediaColumns._ID}, sel, new String[]{FOLDER, name}, null)) {
            if (cur != null && cur.moveToFirst()) return ContentUris.withAppendedId(collection(), cur.getLong(0));
        } catch (Exception ignored) { }
        return null;
    }

    /** Creates or overwrites Documents/MyCaD/name. */
    static Uri write(Context c, String name, byte[] data) throws IOException {
        ContentResolver r = c.getContentResolver();
        Uri uri = find(c, name);
        if (uri == null) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime(name));
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
            uri = r.insert(collection(), v);
            if (uri == null) throw new IOException("Could not create " + name + " in " + SHOWN_PATH + ".");
        }
        try (OutputStream o = r.openOutputStream(uri, "wt")) {
            if (o == null) throw new IOException("Could not write " + name + ".");
            o.write(data);
        }
        return uri;
    }

    /** Our .mycad and .dxf files in Documents/MyCaD, newest first. */
    static List<Item> list(Context c) {
        List<Item> out = new ArrayList<>();
        ContentResolver r = c.getContentResolver();
        String sel = MediaStore.MediaColumns.RELATIVE_PATH + "=?";
        String[] cols = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_MODIFIED};
        try (Cursor cur = r.query(collection(), cols, sel, new String[]{FOLDER}, MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
            while (cur != null && cur.moveToNext()) {
                String n = cur.getString(1);
                if (n == null) continue;
                String l = n.toLowerCase(java.util.Locale.US);
                if (!l.endsWith(".mycad") && !l.endsWith(".dxf")) continue;
                out.add(new Item(ContentUris.withAppendedId(collection(), cur.getLong(0)), n, cur.getLong(2)));
            }
        } catch (Exception ignored) { }
        return out;
    }

    static byte[] read(Context c, Uri uri) throws IOException {
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Cannot open the file.");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        }
    }
}
