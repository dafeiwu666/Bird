package cn.birdlibrary.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import org.json.JSONObject;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

public final class AssetProvider extends ContentProvider {
    static final Uri UPDATE = Uri.parse("content://cn.birdlibrary.app.assets/update/Bird.apk");
    static final String APK = "application/vnd.android.package-archive";
    static Uri uri(String library, JSONObject item) {
        return Uri.parse("content://cn.birdlibrary.app.assets").buildUpon()
                .appendPath(library).appendPath(item.optString("id")).appendPath(Data.fileName(item)).build();
    }
    private JSONObject get(Uri uri) {
        List<String> path = uri.getPathSegments();
        return path.size() == 3 ? Data.get(getContext()).find(path.get(0), "item", path.get(1)) : null;
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) {
        if (UPDATE.equals(uri)) return APK;
        JSONObject item = get(uri);
        return item == null ? null : item.optString("mime", "application/octet-stream");
    }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (UPDATE.equals(uri) && "r".equals(mode))
            return ParcelFileDescriptor.open(ReleaseUpdates.cached(getContext()), ParcelFileDescriptor.MODE_READ_ONLY);
        JSONObject item = get(uri);
        File file = item == null ? null : Data.get(getContext()).file(item);
        if (!"r".equals(mode) || file == null) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri, String[] projection, String select, String[] args, String order) {
        boolean update = UPDATE.equals(uri);
        JSONObject item = get(uri);
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        if (item != null || update) {
            Object[] values = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) values[i] = update ? "Bird.apk" : Data.fileName(item);
                if (OpenableColumns.SIZE.equals(columns[i])) values[i] = update ? ReleaseUpdates.cached(getContext()).length() : item.optLong("size");
            }
            cursor.addRow(values);
        }
        return cursor;
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String select, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String select, String[] args) { throw new UnsupportedOperationException(); }
}
