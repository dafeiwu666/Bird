package cn.birdlibrary.app;

import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class DirectoryImport {
    private DirectoryImport() {}
    static String read(Data db, String library, String target, Uri tree) throws Exception {
        String rootId = DocumentsContract.getTreeDocumentId(tree);
        Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId);
        List<JSONObject> added = new ArrayList<>();
        List<JSONObject> folders = new ArrayList<>();
        Map<String, JSONObject> known = new HashMap<>();
        for (JSONObject folder : db.all(library, "folder")) known.put(key(folder.optString("parent"), folder.optString("name")), folder);
        JSONObject top = folder(target, Intake.displayName(db.context, root), known, folders);
        ArrayDeque<String[]> pending = new ArrayDeque<>();
        pending.add(new String[]{rootId, top.optString("id")});
        Set<String> visited = new HashSet<>();
        int count = 0, failures = 0;
        String[] fields = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE};
        while (!pending.isEmpty()) {
            String[] current = pending.removeFirst();
            if (!visited.add(current[0])) continue;
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, current[0]);
            List<String[]> records = new ArrayList<>();
            try (Cursor cursor = db.context.getContentResolver().query(children, fields, null, null, null)) {
                if (cursor == null) throw new IOException("无法读取文件夹");
                while (cursor.moveToNext()) {
                    if (++count > 20000) throw new IOException("文件夹超过 20,000 项，请分批导入");
                    records.add(new String[]{cursor.getString(0), cursor.getString(1), cursor.getString(2)});
                }
            }
            for (String[] child : records) {
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(child[2])) {
                    JSONObject subfolder = folder(current[1], child[1], known, folders);
                    pending.add(new String[]{child[0], subfolder.optString("id")});
                } else try {
                    Uri source = DocumentsContract.buildDocumentUriUsingTree(tree, child[0]);
                    JSONObject item = Intake.file(db, source, "", "", "文件夹导入", "", child[2]);
                    Data.set(item, "folders", new JSONArray(Collections.singleton(current[1])));
                    added.add(item);
                } catch (Exception error) { failures++; }
            }
        }
        Map<String, List<JSONObject>> updates = new LinkedHashMap<>();
        updates.put("folder", folders);
        updates.put("item", added);
        db.batch(library, updates);
        return "已导入 " + added.size() + " 项素材，创建 " + folders.size() + " 个文件夹"
                + (failures == 0 ? "" : "，失败 " + failures + " 项");
    }
    private static JSONObject folder(String parent, String name, Map<String, JSONObject> known, List<JSONObject> added) {
        String normalized = name == null || name.trim().isEmpty() ? "导入文件夹" : name.trim();
        String key = key(parent, normalized);
        JSONObject folder = known.get(key);
        if (folder == null) {
            folder = Data.obj("id", Data.id(), "parent", parent, "name", normalized);
            known.put(key, folder);
            added.add(folder);
        }
        return folder;
    }
    private static String key(String parent, String name) { return parent + "\u0000" + Data.fold(name); }
    static String writeCsv(Data db, String library, Set<String> locked, OutputStream output) throws IOException {
        OutputStreamWriter writer = new OutputStreamWriter(output, StandardCharsets.UTF_8);
        writer.write("\uFEFF");
        writer.write("名称,来源网址,标签,备注,评分,扩展名,体积,加入时间,宽度,高度\r\n");
        int count = 0;
        for (JSONObject item : db.all(library, "item")) {
            if (item.optBoolean("trashed") || !Collections.disjoint(locked, Data.list(item, "folders"))) continue;
            List<String> values = Arrays.asList(item.optString("name"), item.optString("url"), String.join(", ", Data.list(item, "tags")),
                    item.optString("annotation"), item.optString("rating"), item.optString("ext"), item.optString("size"),
                    item.optString("created"), item.optString("width"), item.optString("height"));
            List<String> escaped = new ArrayList<>();
            for (String text : values) {
                String value = text.trim();
                if (!value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0) text = "'" + text;
                escaped.add("\"" + text.replace("\"", "\"\"") + "\"");
            }
            writer.write(String.join(",", escaped) + "\r\n");
            count++;
        }
        writer.flush();
        return "已导出 " + count + " 项素材的清单";
    }
}
