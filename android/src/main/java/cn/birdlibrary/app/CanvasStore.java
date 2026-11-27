package cn.birdlibrary.app;

import android.graphics.*;
import android.net.Uri;
import org.json.*;
import java.io.*;
import java.util.*;

final class CanvasStore {
    private final Data db;
    private final String library;
    private final File imports;

    CanvasStore(Data db, String library) {
        this.db = db;
        this.library = library;
        imports = new File(new File(db.context.getFilesDir(), "canvas-imports"), library);
    }
    static String key(String library) { return "canvas_draft_" + library; }
    String draft() { return db.prefs.getString(key(library), ""); }
    void saveDraft(String draft) throws IOException {
        if (!db.prefs.edit().putString(key(library), draft).commit()) throw new IOException("无法保存画布草稿");
    }
    void clearDraft() { db.prefs.edit().remove(key(library)).apply(); }
    File source(CanvasLayer layer) {
        return layer.imported.isEmpty() ? db.file(layer.source)
                : layer.imported.matches("layer[0-9]+\\.image") ? new File(imports, layer.imported) : null;
    }
    void pruneImports(Collection<CanvasLayer> kept) {
        Set<String> filenames = new HashSet<>();
        for (CanvasLayer layer : kept) filenames.add(layer.imported);
        File[] staged = imports.listFiles((dir, name) -> name.matches("layer[0-9]+\\.image") && !filenames.contains(name));
        if (staged != null) for (File file : staged) file.delete();
    }
    CanvasLayer importImage(Uri uri) throws IOException {
        if (!imports.isDirectory() && !imports.mkdirs()) throw new IOException("无法创建画布文件夹");
        File file = File.createTempFile("layer", ".image", imports);
        boolean ready = false;
        try {
            try (InputStream input = db.context.getContentResolver().openInputStream(uri);
                 OutputStream output = new FileOutputStream(file)) {
                if (input == null) throw new IOException("无法读取文件");
                Data.copy(input, output, Data.MAX_FILE, null);
            }
            Bitmap sample = Data.image(file, 48);
            if (sample == null) throw new IOException("无法预览所选图片");
            String filename = Intake.displayName(db.context, uri);
            String ext = Data.extension(filename);
            JSONObject source = db.item(Data.cleanName(filename, ext), ext, "image/png", "", "画布导入", "");
            Data.set(source, "width", sample.getWidth());
            Data.set(source, "height", sample.getHeight());
            sample.recycle();
            ready = true;
            return new CanvasLayer(source, file.getName());
        } finally {
            if (!ready) file.delete();
        }
    }
    static final class Saved {
        final int count, copies;
        final Map<String,String> replaced;
        Saved(int count, int copies, Map<String,String> replaced) {
            this.count = count;
            this.copies = copies;
            this.replaced = replaced;
        }
    }
    Saved save(List<CanvasLayer> layers, boolean overwrite) throws Exception {
        List<JSONObject> records = new ArrayList<>();
        Map<String,String> replaced = new LinkedHashMap<>();
        List<JSONObject> incoming = new ArrayList<>();
        Map<String,JSONObject> existing = new HashMap<>();
        long now = System.currentTimeMillis();
        int copies = 0;
        try {
            for (CanvasLayer layer : layers) {
                String id = layer.sourceId();
                JSONObject current = overwrite && !id.isEmpty() && !replaced.containsKey(id)
                        ? db.find(library, "item", id) : null;
                if (current != null && !current.optBoolean("trashed") && !layer.expectedHash.equals(current.optString("sha256")))
                    throw new IOException("原图已在画布外修改，请把「" + layer.name() + "」另存为新素材");
                boolean replace = current != null && !current.optBoolean("trashed");
                if (replace) existing.put(id, current);
                JSONObject basis = replace ? current : layer.source;
                JSONObject edited = new JSONObject(basis.toString());
                if (replace) {
                    JSONObject archived = new JSONObject(current.toString());
                    Data.set(archived, "id", Data.id());
                    archived.remove("transferKey");
                    Data.set(archived, "trashed", true);
                    Data.set(archived, "modified", now);
                    records.add(archived);
                } else {
                    Data.set(edited, "id", Data.id());
                    edited.remove("transferKey");
                    Data.set(edited, "name", layer.name() + "（调色）");
                    Data.set(edited, "created", now);
                    copies++;
                }
                Data.set(edited, "modified", now);
                Data.set(edited, "trashed", false);
                encode(layer, edited, incoming);
                if (replace) replaced.put(id, edited.optString("sha256"));
                records.add(edited);
            }
            for (Map.Entry<String,JSONObject> target : existing.entrySet()) {
                JSONObject latest = db.find(library, "item", target.getKey());
                if (latest == null || !latest.toString().equals(target.getValue().toString()))
                    throw new IOException("原图记录在保存期间发生变化，请重试或另存");
            }
            db.batch(library, Collections.singletonMap("item", records));
            db.changed();
            return new Saved(layers.size(), copies, replaced);
        } catch (Exception | OutOfMemoryError failure) {
            for (JSONObject item : incoming) db.removeUnused(db.file(item));
            if (failure instanceof OutOfMemoryError) throw new IOException("图片太大，手机没有足够内存完成保存");
            throw failure;
        }
    }
    private void encode(CanvasLayer layer, JSONObject edited, List<JSONObject> incoming) throws Exception {
        File source = source(layer);
        if (source == null || !source.isFile()) throw new IOException("找不到原图「" + layer.name() + "」");
        Bitmap image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source), (decoder, info, src) -> {
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setMutableRequired(true);
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
        });
        Bitmap result = image;
        File tempfile = null;
        try {
            ImageTone.apply(image, layer.tone);
            Matrix transform = new Matrix();
            transform.setRotate(layer.angle);
            RectF bounds = new RectF(0, 0, image.getWidth(), image.getHeight());
            transform.mapRect(bounds);
            transform.postTranslate(-bounds.left, -bounds.top);
            if (Math.abs(layer.angle) > .001f) {
                int w = Math.max(1, (int) Math.ceil(bounds.width() - .001f));
                int h = Math.max(1, (int) Math.ceil(bounds.height() - .001f));
                result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                new Canvas(result).drawBitmap(image, transform, new Paint(Paint.FILTER_BITMAP_FLAG));
            }
            tempfile = File.createTempFile("canvas-output-", ".png", db.context.getCacheDir());
            try (OutputStream output = new BufferedOutputStream(new FileOutputStream(tempfile))) {
                if (!result.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("无法编码图片");
            }
            JSONObject asset = Data.obj("ext", "png", "mime", "image/png");
            try (InputStream stream = new FileInputStream(tempfile)) { db.ingest(stream, asset, ""); }
            incoming.add(asset);
            for (String field : new String[]{"ext", "mime", "sha256", "size", "width", "height", "palette", "visualHash", "duration"}) {
                edited.remove(field);
                if (asset.has(field)) Data.set(edited, field, asset.opt(field));
            }
            JSONArray comments = layer.source.optJSONArray("comments");
            if (comments != null) {
                comments = new JSONArray(comments.toString());
                Data.set(edited, "comments", comments);
            }
            for (JSONObject comment : Data.objects(comments)) if (comment.has("x") && comment.has("width")) {
                float x = (float) comment.optDouble("x"), y = (float) comment.optDouble("y");
                RectF rect = new RectF(x, y, x + (float) comment.optDouble("width"), y + (float) comment.optDouble("height"));
                transform.mapRect(rect);
                Data.set(comment, "x", Math.round(rect.left));
                Data.set(comment, "y", Math.round(rect.top));
                Data.set(comment, "width", Math.round(rect.width()));
                Data.set(comment, "height", Math.round(rect.height()));
            }
        } finally {
            if (tempfile != null) tempfile.delete();
            if (result != image) result.recycle();
            image.recycle();
        }
    }
}
