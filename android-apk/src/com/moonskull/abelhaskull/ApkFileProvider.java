package com.moonskull.abelhaskull;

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
 * Expõe o APK baixado (update.apk) via content:// para o instalador do
 * sistema. Necessário desde o Android 7 (não dá pra passar file:// direto).
 */
public class ApkFileProvider extends ContentProvider {

    public static final String APK_NAME = "update.apk";

    /** Autoridade acompanha o pacote do app (oficial e DEV convivem no aparelho). */
    public static String authority(Context ctx) {
        return ctx.getPackageName() + ".apkprovider";
    }

    /** Uri do arquivo de atualização na pasta files do app. */
    public static Uri uriFor(Context ctx, File file) {
        return Uri.parse("content://" + authority(ctx) + "/" + file.getName());
    }

    private File apkFile() {
        return new File(getContext().getFilesDir(), APK_NAME);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = apkFile();
        if (!f.exists()) throw new FileNotFoundException(f.getName());
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                       String[] selectionArgs, String sortOrder) {
        File f = apkFile();
        MatrixCursor c = new MatrixCursor(
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        c.addRow(new Object[]{f.getName(), f.length()});
        return c;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
