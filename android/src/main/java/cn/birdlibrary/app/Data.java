package cn.birdlibrary.app;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.webkit.MimeTypeMap;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Data extends SQLiteOpenHelper {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    static final String CHANGE = "cn.birdlibrary.app.CHANGE";
    static final String DEFAULT = "default";
    static final long MAX_FILE = 2L * 1024 * 1024 * 1024;
    private static Data instance;
    final File files;
    final Context context;
    final SharedPreferences prefs;

    static synchronized Data get(Context context) {
        if (instance == null) instance = new Data(context.getApplicationContext());
        return instance;
    }
    private Data(Context context) {
        super(context, "bird.sqlite", null, 1);
        this.context = context;
        files = new File(context.getFilesDir(), "assets");
        files.mkdirs();
        prefs = context.getSharedPreferences("bird", Context.MODE_PRIVATE);
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE records (kind TEXT NOT NULL, library TEXT NOT NULL, id TEXT NOT NULL, body TEXT NOT NULL, PRIMARY KEY(kind,library,id))");
        put(db, DEFAULT, "library", obj("id", DEFAULT, "name", "我的素材库"));
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {}
    String active() { return prefs.getString("library", DEFAULT); }
    void setActive(String library) { prefs.edit().putString("library", library).apply(); }
    static String id() { return UUID.randomUUID().toString(); }
    static JSONObject obj(Object... pairs) {
        JSONObject object = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) set(object, (String) pairs[i], pairs[i + 1]);
        return object;
    }
    static void set(JSONObject object, String key, Object value) {
        try { object.put(key, value); } catch (org.json.JSONException error) { throw new IllegalArgumentException(error); }
    }
    static List<String> list(JSONObject object, String field) {
        JSONArray array = object.optJSONArray(field);
        List<String> result = new ArrayList<>();
        if (array != null) for (int i = 0; i < array.length(); i++) {
            String s = array.optString(i).trim();
            if (!s.isEmpty() && !result.contains(s)) result.add(s);
        }
        return result;
    }
    static List<JSONObject> objects(JSONArray array) {
        List<JSONObject> result = new ArrayList<>();
        if (array != null) for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o != null) result.add(o);
        }
        return result;
    }
    static String fold(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }
    static List<String> tokens(String value) {
        List<String> result = new ArrayList<>();
        for (String token : value.split("[,，\\n]")) {
            String clean = token.trim();
            if (!clean.isEmpty() && !result.contains(clean)) result.add(clean);
        }
        return result;
    }

    private static void put(SQLiteDatabase db, String library, String kind, JSONObject object) {
        ContentValues row = new ContentValues();
        row.put("kind", kind);
        row.put("library", library);
        row.put("id", object.optString("id"));
        row.put("body", object.toString());
        if (db.insertWithOnConflict("records", null, row, SQLiteDatabase.CONFLICT_REPLACE) < 0)
            throw new IllegalStateException("保存失败");
    }
    void save(String library, String kind, JSONObject object) {
        put(getWritableDatabase(), library, kind, object);
    }
    void batch(String library, Map<String, List<JSONObject>> records) {
        edit(library, records, Collections.emptyMap());
    }
    void edit(String library, Map<String, List<JSONObject>> records, Map<String, List<String>> removed) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Map.Entry<String, List<String>> section : removed.entrySet())
                for (String id : section.getValue())
                    db.delete("records", "kind=? AND library=? AND id=?", new String[]{section.getKey(), library, id});
            for (Map.Entry<String, List<JSONObject>> section : records.entrySet())
                for (JSONObject object : section.getValue()) put(db, library, section.getKey(), object);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    void remove(String library, String kind, String id) {
        getWritableDatabase().delete("records", "kind=? AND library=? AND id=?", new String[]{kind, library, id});
    }
    List<JSONObject> all(String library, String kind) {
        List<JSONObject> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query("records", new String[]{"body"}, "kind=? AND library=?",
                new String[]{kind, library}, null, null, "rowid")) {
            while (cursor.moveToNext()) result.add(new JSONObject(cursor.getString(0)));
        } catch (org.json.JSONException error) { throw new IllegalStateException(error); }
        return result;
    }
    JSONObject find(String library, String kind, String id) {
        try (Cursor cursor = getReadableDatabase().query("records", new String[]{"body"}, "kind=? AND library=? AND id=?",
                new String[]{kind, library, id}, null, null, null)) {
            if (cursor.moveToFirst()) return new JSONObject(cursor.getString(0));
        } catch (org.json.JSONException error) { throw new IllegalStateException(error); }
        return null;
    }
    void changed() { context.sendBroadcast(new android.content.Intent(CHANGE).setPackage(context.getPackageName())); }

    static String extension(String name) {
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return ext.matches("[a-z0-9]{1,12}") ? ext : "";
    }
    static String mime(String ext) {
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if ("svg".equals(ext)) return "image/svg+xml";
        if ("pdf".equals(ext)) return "application/pdf";
        return type == null ? "application/octet-stream" : type;
    }
    static String cleanName(String filename, String ext) {
        String name = filename == null ? "" : filename.trim();
        if (!ext.isEmpty() && name.toLowerCase(Locale.ROOT).endsWith("." + ext))
            name = name.substring(0, name.length() - ext.length() - 1);
        return name.isEmpty() ? "未命名" : name;
    }
    static String fileName(JSONObject item) {
        String name = item.optString("name", "Bird").replaceAll("[\\p{Cntrl}/\\\\:*?\"<>|]", "_").trim();
        if (name.isEmpty()) name = "Bird";
        if (name.length() > 120) name = name.substring(0, 120);
        String ext = item.optString("ext");
        return ext.isEmpty() ? name : name + "." + ext;
    }
    File file(JSONObject item) {
        String hash = item.optString("sha256");
        return hash.matches("[0-9a-f]{64}") ? new File(files, hash) : null;
    }
    JSONObject item(String name, String ext, String mime, String source, String origin, String notes) {
        long now = System.currentTimeMillis();
        return obj("id", id(), "name", name, "ext", ext, "mime", mime, "url", source, "origin", origin,
                "annotation", notes, "created", now, "modified", now, "rating", 0,
                "tags", new JSONArray(), "folders", new JSONArray(), "comments", new JSONArray());
    }
    static long copy(InputStream input, OutputStream output, long limit, MessageDigest digest) throws IOException {
        byte[] buffer = new byte[65536];
        long total = 0;
        for (int n; (n = input.read(buffer)) != -1;) {
            total += n;
            if (total > limit) throw new IOException("文件超过大小限制");
            if (output != null) output.write(buffer, 0, n);
            if (digest != null) digest.update(buffer, 0, n);
        }
        return total;
    }
    static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) text.append(String.format(Locale.ROOT, "%02x", value & 255));
        return text.toString();
    }
    void ingest(InputStream input, JSONObject item, String digestExpected) throws Exception {
        File temp = File.createTempFile("bird-", ".tmp", files);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long size;
            try (OutputStream output = new BufferedOutputStream(new FileOutputStream(temp))) {
                size = copy(input, output, MAX_FILE, digest);
            }
            String hash = hex(digest.digest());
            if (!digestExpected.isEmpty() && !digestExpected.equals(hash)) throw new IOException("素材校验失败");
            set(item, "sha256", hash);
            set(item, "size", size);
            File destination = new File(files, hash);
            if (!destination.exists() && !temp.renameTo(destination)) throw new IOException("无法保存原文件");
            inspect(item, destination);
        } finally { temp.delete(); }
    }
    private void inspect(JSONObject item, File file) {
        String mime = item.optString("mime");
        if (mime.startsWith("image/")) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), options);
            if (options.outWidth <= 0 || options.outHeight <= 0) return;
            set(item, "width", options.outWidth);
            set(item, "height", options.outHeight);
            if ("image/jpeg".equals(mime) || "image/heic".equals(mime) || "image/heif".equals(mime))
                readPhotoMetadata(item, file);
            Bitmap thumb = image(file, 32);
            if (thumb == null) return;
            try {
                Map<Integer, Integer> bins = new HashMap<>();
                for (int y = 0; y < thumb.getHeight(); y++) for (int x = 0; x < thumb.getWidth(); x++) {
                    int pixel = thumb.getPixel(x, y);
                    if (Color.alpha(pixel) < 128) continue;
                    int bin = Color.rgb((Color.red(pixel) & 224) + 15, (Color.green(pixel) & 224) + 15, (Color.blue(pixel) & 224) + 15);
                    bins.merge(bin, 1, Integer::sum);
                }
                List<Integer> keys = new ArrayList<>(bins.keySet());
                keys.sort(Comparator.<Integer>comparingInt(bins::get).reversed().thenComparingInt(Integer::intValue));
                JSONArray palette = new JSONArray();
                for (int i = 0; i < Math.min(5, keys.size()); i++)
                    palette.put(String.format(Locale.ROOT, "#%06X", keys.get(i) & 0xffffff));
                if (item.optJSONArray("palette") == null || item.optJSONArray("palette").length() == 0)
                    set(item, "palette", palette);
                if (!item.has("visualHash")) set(item, "visualHash", visualHash(thumb));
            } finally { thumb.recycle(); }
        } else if (mime.startsWith("video/") || mime.startsWith("audio/")) {
            try (MediaMetadataRetriever media = new MediaMetadataRetriever()) {
                media.setDataSource(file.getPath());
                readMedia(item, media, "duration", MediaMetadataRetriever.METADATA_KEY_DURATION);
                readMedia(item, media, "width", MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                readMedia(item, media, "height", MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            } catch (Exception ignored) {}
        }
    }
    private static void readMedia(JSONObject item, MediaMetadataRetriever media, String key, int field) {
        String value = media.extractMetadata(field);
        if (value != null) set(item, key, Long.parseLong(value));
    }
    private static void readPhotoMetadata(JSONObject item, File file) {
        try (InputStream input = new FileInputStream(file)) {
            android.media.ExifInterface exif = new android.media.ExifInterface(input);
            String make = exif.getAttribute(android.media.ExifInterface.TAG_MAKE);
            String model = exif.getAttribute(android.media.ExifInterface.TAG_MODEL);
            String date = exif.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL);
            if (make != null || model != null)
                set(item, "camera", ((make == null ? "" : make) + " " + (model == null ? "" : model)).trim());
            if (date != null) set(item, "takenAt", date);
        } catch (IOException ignored) {}
    }
    static Bitmap image(File file, int target) {
        if (file == null) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return null;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > target * 2)
            options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }
    private static String visualHash(Bitmap bitmap) {
        Bitmap small = Bitmap.createScaledBitmap(bitmap, 9, 8, true);
        long hash = 0;
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++)
            hash = (hash << 1) | (gray(small.getPixel(x, y)) > gray(small.getPixel(x + 1, y)) ? 1 : 0);
        if (small != bitmap) small.recycle();
        return Long.toUnsignedString(hash, 16);
    }
    private static int gray(int pixel) { return 3 * Color.red(pixel) + 6 * Color.green(pixel) + Color.blue(pixel); }
    void purge(String library, JSONObject item) {
        remove(library, "item", item.optString("id"));
        removeUnused(file(item));
    }
    void replaceAsset(String library, JSONObject item, JSONObject incoming) {
        File prior = file(item);
        copyAssetFields(item, incoming);
        set(item, "modified", System.currentTimeMillis());
        save(library, "item", item);
        removeUnused(prior);
    }
    boolean replaceSharedAsset(String library, String id, String expected, JSONObject incoming) {
        SQLiteDatabase db = getWritableDatabase();
        File prior;
        db.beginTransaction();
        try {
            JSONObject item = find(library, "item", id);
            if (item == null || item.optBoolean("trashed") || !expected.equals(item.optString("sha256"))) return false;
            prior = file(item);
            copyAssetFields(item, incoming);
            set(item, "modified", System.currentTimeMillis());
            put(db, library, "item", item);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        removeUnused(prior);
        return true;
    }
    void saveItemDetails(String library, List<JSONObject> items) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (JSONObject item : items) {
                JSONObject current = find(library, "item", item.optString("id"));
                if (current == null) continue;
                copyAssetFields(item, current);
                set(item, "modified", System.currentTimeMillis());
                put(db, library, "item", item);
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    private static void copyAssetFields(JSONObject item, JSONObject incoming) {
        for (String field : new String[]{"ext","mime","sha256","size","width","height","duration","palette","visualHash"}) {
            item.remove(field);
            if (incoming.has(field)) set(item, field, incoming.opt(field));
        }
    }
    void removeUnused(File asset) {
        if (asset == null) return;
        for (JSONObject lib : all(DEFAULT, "library")) for (JSONObject entry : all(lib.optString("id"), "item"))
            if (asset.getName().equals(entry.optString("sha256"))) return;
        asset.delete();
    }
}
