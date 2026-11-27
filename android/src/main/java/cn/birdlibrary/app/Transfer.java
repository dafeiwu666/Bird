package cn.birdlibrary.app;

import android.net.Uri;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

final class Transfer {
    private static final String FORMAT = "birdpack";
    private static final int MAX_JSON = 32 * 1024 * 1024;
    private static final int MAX_ITEMS = 50000;
    private static final long MAX_TOTAL = 16L * 1024 * 1024 * 1024;
    private static final Map<String, String> SECTIONS = new LinkedHashMap<>();
    static {
        SECTIONS.put("folders", "folder");
        SECTIONS.put("tagGroups", "group");
        SECTIONS.put("tags", "tag");
        SECTIONS.put("smartFolders", "smart");
        SECTIONS.put("actions", "action");
    }
    private Transfer() {}
    static void write(Data db, String library, Uri output, Set<String> ids) throws Exception {
        JSONObject manifest = Data.obj("format", FORMAT, "version", 1, "source", "bird",
                "library", db.find(Data.DEFAULT, "library", library).optString("name"));
        for (Map.Entry<String, String> entry : SECTIONS.entrySet())
            Data.set(manifest, entry.getKey(), new JSONArray(db.all(library, entry.getValue())));
        List<JSONObject> items = new ArrayList<>();
        Map<String, File> payload = new LinkedHashMap<>();
        for (JSONObject item : db.all(library, "item")) {
            if (ids == null ? item.optBoolean("trashed") : !ids.contains(item.optString("id"))) continue;
            File file = db.file(item);
            if (file != null) {
                if (!file.isFile()) throw new IOException("缺少原件 " + item.optString("name"));
                String entry = "assets/" + file.getName();
                payload.put(entry, file);
                Data.set(item, "file", entry);
            }
            if (item.optString("transferKey").isEmpty()) Data.set(item, "transferKey", "bird:" + item.optString("id"));
            items.add(item);
        }
        Data.set(manifest, "items", new JSONArray(items));
        byte[] bytes = manifest.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_JSON || items.size() > MAX_ITEMS) throw new IOException("交换包过大，请分批导出");
        if (payload.values().stream().mapToLong(File::length).sum() > MAX_TOTAL) throw new IOException("原文件过大，请分批导出");
        OutputStream destination = db.context.getContentResolver().openOutputStream(output, "wt");
        if (destination == null) throw new IOException("无法写入交换包");
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(destination))) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(bytes);
            zip.closeEntry();
            zip.setLevel(Deflater.NO_COMPRESSION);
            for (Map.Entry<String, File> entry : payload.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                try (InputStream input = new FileInputStream(entry.getValue())) { Data.copy(input, zip, Data.MAX_FILE, null); }
                zip.closeEntry();
            }
        }
    }
    static String read(Data db, String library, Uri source) throws Exception {
        File staged = File.createTempFile("birdpack-", ".zip", db.context.getCacheDir());
        try {
            try (InputStream input = db.context.getContentResolver().openInputStream(source);
                 OutputStream output = new BufferedOutputStream(new FileOutputStream(staged))) {
                if (input == null) throw new IOException("无法读取交换包");
                Data.copy(input, output, MAX_TOTAL + MAX_JSON + 16L * 1024 * 1024, null);
            }
            return readStaged(db, library, staged);
        } finally { staged.delete(); }
    }
    private static String readStaged(Data db, String library, File staged) throws Exception {
        Map<String, List<JSONObject>> batch = new LinkedHashMap<>();
        int skipped = 0;
        try (ZipFile zip = new ZipFile(staged)) {
            ZipEntry first = zip.getEntry("manifest.json");
            if (first == null || first.getSize() > MAX_JSON) throw new IOException("无效的 Bird 交换包");
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (CheckedInputStream input = new CheckedInputStream(zip.getInputStream(first), new CRC32())) {
                long length = Data.copy(input, buffer, MAX_JSON, null);
                verify(first, input, length);
            }
            JSONObject manifest = new JSONObject(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
            if (!FORMAT.equals(manifest.optString("format")) || manifest.optInt("version") != 1)
                throw new IOException("交换包版本不支持");
            List<JSONObject> all = Data.objects(manifest.optJSONArray("items"));
            if (all.size() > MAX_ITEMS) throw new IOException("交换包素材过多");
            List<JSONObject> folders = Data.objects(manifest.optJSONArray("folders"));
            if (folders.size() > MAX_ITEMS) throw new IOException("交换包文件夹过多");
            Map<String, String> folderIds = folders(db, library, folders, batch);
            Map<String, String> keys = new HashMap<>();
            for (JSONObject item : db.all(library, "item"))
                keys.put(item.optString("transferKey", "bird:" + item.optString("id")), item.optString("id"));
            Map<String, List<JSONObject>> payload = new LinkedHashMap<>();
            List<JSONObject> added = new ArrayList<>();
            Set<String> declared = new HashSet<>();
            for (JSONObject item : all) {
                String entry = item.optString("file");
                if (!entry.isEmpty()) {
                    if (!entry.matches("assets/[a-zA-Z0-9_-]{1,120}")) throw new IOException("交换包包含无效文件名");
                    declared.add(entry);
                }
                String key = item.optString("transferKey");
                if (key.isEmpty() || key.length() > 300) throw new IOException("交换包素材缺少稳定标识");
                if (keys.containsKey(key)) { skipped++; continue; }
                String id = Data.id();
                keys.put(key, id);
                Data.set(item, "id", id);
                Data.set(item, "trashed", false);
                String ext = item.optString("ext").toLowerCase(Locale.ROOT);
                if (!ext.matches("[a-z0-9]{0,12}")) ext = "";
                Data.set(item, "ext", ext);
                if (!item.has("mime") || item.optString("mime").isEmpty()) Data.set(item, "mime", Data.mime(ext));
                List<String> mapped = new ArrayList<>();
                for (String old : Data.list(item, "folders")) if (folderIds.containsKey(old)) mapped.add(folderIds.get(old));
                Data.set(item, "folders", new JSONArray(mapped));
                if (!entry.isEmpty()) payload.computeIfAbsent(entry, unused -> new ArrayList<>()).add(item);
                else item.remove("sha256");
                item.remove("file");
                added.add(item);
            }
            Set<String> seen = new HashSet<>();
            long total = 0;
            boolean metadataSeen = false;
            Enumeration<? extends ZipEntry> entryList = zip.entries();
            while (entryList.hasMoreElements()) {
                ZipEntry entry = entryList.nextElement();
                String name = entry.getName();
                if ("manifest.json".equals(name) && !metadataSeen) { metadataSeen = true; continue; }
                if (!declared.contains(name) || !seen.add(name) || entry.isDirectory())
                    throw new IOException("交换包包含多余或重复的文件");
                if (entry.getSize() < 0 || entry.getSize() > Data.MAX_FILE) throw new IOException("交换包文件大小无效");
                total += entry.getSize();
                if (total > MAX_TOTAL) throw new IOException("交换包解压后超过 16 GB");
                List<JSONObject> items = payload.get(name);
                if (items != null) {
                    JSONObject firstItem = items.get(0);
                    try (CheckedInputStream input = new CheckedInputStream(zip.getInputStream(entry), new CRC32())) {
                        db.ingest(input, firstItem, firstItem.optString("sha256"));
                        verify(entry, input, firstItem.optLong("size"));
                    }
                    for (JSONObject item : items.subList(1, items.size())) {
                        if (!item.optString("sha256").isEmpty() && !item.optString("sha256").equals(firstItem.optString("sha256")))
                            throw new IOException("共享素材校验值不一致");
                        for (String field : new String[]{"sha256", "size", "width", "height", "palette", "visualHash"})
                            if (firstItem.has(field)) Data.set(item, field, firstItem.opt(field));
                    }
                }
            }
            if (!seen.containsAll(declared)) throw new IOException("交换包缺少原文件");
            for (Map.Entry<String, String> section : SECTIONS.entrySet()) {
                String kind = section.getValue();
                if ("folder".equals(kind)) continue;
                List<JSONObject> current = db.all(library, kind);
                Set<String> names = new HashSet<>();
                for (JSONObject existing : current) names.add(Data.fold(existing.optString("name")));
                List<JSONObject> incoming = new ArrayList<>();
                for (JSONObject record : Data.objects(manifest.optJSONArray(section.getKey()))) {
                    String name = record.optString("name").trim();
                    if (name.isEmpty() || !names.add(Data.fold(name))) continue;
                    Data.set(record, "id", Data.id());
                    if ("smart".equals(kind)) remapRules(record, folderIds);
                    if ("action".equals(kind) && record.has("folder"))
                        Data.set(record, "folder", folderIds.getOrDefault(record.optString("folder"), ""));
                    incoming.add(record);
                }
                batch.put(kind, incoming);
            }
            batch.put("item", added);
            db.batch(library, batch);
            return "已导入 " + added.size() + " 项，跳过 " + skipped + " 项已有素材";
        }
    }
    private static void verify(ZipEntry entry, CheckedInputStream input, long length) throws IOException {
        if (entry.getSize() != length || entry.getCrc() != input.getChecksum().getValue())
            throw new IOException("交换包文件完整性校验失败");
    }
    private static void remapRules(JSONObject record, Map<String, String> ids) {
        JSONArray rules = record.optJSONArray("rules");
        for (JSONObject rule : Data.objects(rules)) if ("folder".equals(rule.optString("field")))
            Data.set(rule, "value", ids.getOrDefault(rule.optString("value"), "!missing"));
    }
    private static Map<String, String> folders(Data db, String library, List<JSONObject> incoming, Map<String, List<JSONObject>> batch)
            throws IOException {
        Map<String, String> mapped = new HashMap<>();
        Map<String, String> existing = new HashMap<>();
        for (JSONObject folder : db.all(library, "folder"))
            existing.put(folder.optString("parent") + "\\0" + Data.fold(folder.optString("name")), folder.optString("id"));
        List<JSONObject> created = new ArrayList<>();
        Map<String, JSONObject> pending = new LinkedHashMap<>();
        Map<String, List<String>> children = new HashMap<>();
        ArrayDeque<String> ready = new ArrayDeque<>();
        for (JSONObject folder : incoming) {
            String id = folder.optString("id");
            String parent = folder.optString("parent");
            if (id.isEmpty() || pending.put(id, folder) != null) throw new IOException("文件夹标识无效");
            if (parent.isEmpty()) ready.add(id);
            else children.computeIfAbsent(parent, unused -> new ArrayList<>()).add(id);
        }
        while (!ready.isEmpty()) {
            String oldId = ready.removeFirst();
            JSONObject folder = pending.get(oldId);
            String name = folder.optString("name").trim();
            if (name.isEmpty()) throw new IOException("文件夹名称为空");
            String parent = mapped.getOrDefault(folder.optString("parent"), "");
            String key = parent + "\\0" + Data.fold(name);
            String id = existing.get(key);
            if (id == null) {
                id = Data.id();
                existing.put(key, id);
                Data.set(folder, "id", id);
                Data.set(folder, "parent", parent);
                folder.remove("pin");
                created.add(folder);
            }
            mapped.put(oldId, id);
            ready.addAll(children.getOrDefault(oldId, Collections.emptyList()));
        }
        if (mapped.size() != pending.size()) throw new IOException("交换包文件夹结构无效");
        batch.put("folder", created);
        return mapped;
    }
}
