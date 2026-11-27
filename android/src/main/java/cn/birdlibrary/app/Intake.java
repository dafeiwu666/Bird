package cn.birdlibrary.app;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import java.util.regex.*;

final class Intake {
    private static final Pattern LINK = Pattern.compile("https?://[^\\s<>\"'，。；）】]+", Pattern.CASE_INSENSITIVE);
    private Intake() {}
    static String url(String text) {
        Matcher match = LINK.matcher(text == null ? "" : text);
        return match.find() ? match.group().replaceFirst("[.,;)\\]]+$", "") : "";
    }
    static String displayName(Context context, Uri uri) {
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null) return cursor.getString(0);
            } catch (RuntimeException ignored) {}
        }
        return uri.getLastPathSegment() == null ? "导入素材" : uri.getLastPathSegment();
    }
    static JSONObject file(Data db, Uri uri, String title, String source, String origin, String note, String fallbackMime) throws Exception {
        if (!"content".equals(uri.getScheme())) throw new IOException("请通过 Android 文件选择器分享文件");
        if ("cn.birdlibrary.app.assets".equals(uri.getAuthority())) throw new IOException("素材已在 Bird 中");
        String filename = displayName(db.context, uri);
        String ext = Data.extension(filename);
        String mime = db.context.getContentResolver().getType(uri);
        if (mime == null || mime.equals("application/octet-stream"))
            mime = fallbackMime != null && !fallbackMime.contains("*") ? fallbackMime : Data.mime(ext);
        if (ext.isEmpty()) {
            String inferred = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
            if (inferred != null) ext = inferred;
        }
        JSONObject item = db.item(title.trim().isEmpty() ? Data.cleanName(filename, ext) : title, ext, mime, source, origin, note);
        try (InputStream input = db.context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new FileNotFoundException(filename);
            db.ingest(input, item, "");
        }
        return item;
    }
    static List<Uri> streams(Intent intent) {
        LinkedHashSet<Uri> uris = new LinkedHashSet<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> extra = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (extra != null) uris.addAll(extra);
        } else {
            Uri extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (extra != null) uris.add(extra);
        }
        ClipData clip = intent.getClipData();
        if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) {
            Uri uri = clip.getItemAt(i).getUri();
            if (uri != null) uris.add(uri);
        }
        if (intent.getData() != null) uris.add(intent.getData());
        uris.remove(null);
        return new ArrayList<>(uris);
    }
    static String plain(CharSequence text) { return text == null ? "" : text.toString().trim(); }
}
