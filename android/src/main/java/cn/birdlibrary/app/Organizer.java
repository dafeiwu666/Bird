package cn.birdlibrary.app;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Consumer;

final class Organizer {
    final MainActivity activity;
    final Data db;
    final Ui ui;
    final Set<String> openFolders = new HashSet<>();
    Organizer(MainActivity activity) { this.activity = activity; db = activity.db; ui = activity.ui; }
    String lib() { return activity.library; }
    List<JSONObject> records(String kind) { return db.all(lib(), kind); }
    void save(String kind, JSONObject record) { db.save(lib(), kind, record); activity.refresh(); }
    void promptName(String title, String initial, Consumer<String> callback) {
        LinearLayout form = ui.dialogPanel();
        EditText field = ui.field(form, "名称", initial, InputType.TYPE_CLASS_TEXT);
        AlertDialog dialog = ui.alert().setTitle(title).setView(form).setNegativeButton("取消", null)
                .setPositiveButton("保存", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = Ui.value(field);
            if (name.isEmpty() || name.length() > 120) { field.setError("请输入 1 至 120 个字符"); return; }
            dialog.dismiss(); callback.accept(name);
        }));
        dialog.show();
    }
    void folders(LinearLayout panel) {
        List<JSONObject> catalog = records("folder");
        Set<String> locked = lockedIds();
        Map<String, Integer> counts = new HashMap<>();
        List<JSONObject> assets = records("item");
        assets.removeIf(item -> item.optBoolean("trashed") || !Collections.disjoint(locked, Data.list(item, "folders")));
        for (JSONObject item : assets)
            for (String id : Data.list(item, "folders")) counts.merge(id, 1, Integer::sum);
        Set<String> valid = folderMap(catalog).keySet();
        Map<String, List<JSONObject>> children = new HashMap<>();
        catalog.sort(Comparator.comparing(folder -> Data.fold(folder.optString("name"))));
        for (JSONObject folder : catalog) {
            String parent = folder.optString("parent");
            children.computeIfAbsent(valid.contains(parent) ? parent : "", key -> new ArrayList<>()).add(folder);
        }
        folderTree(panel, "", children, counts, locked, 0);
        if (catalog.isEmpty()) compactHeading(panel, "文件夹", "新建普通文件夹", () -> folderForm(null, ""));
        ui.separator(panel);
        compactHeading(panel, "智能文件夹", "新建智能文件夹", () -> rulesDialog(Data.obj("id", Data.id())));
        List<JSONObject> smart = records("smart");
        for (JSONObject item : smart) {
            String id = item.optString("id");
            JSONArray rules = item.optJSONArray("rules");
            long count = assets.stream().filter(asset -> Rules.matches(asset, rules, item.optBoolean("any"))).count();
            LinearLayout smartRow = ui.compact(item.optString("name"), Long.toString(count), id.equals(activity.smart),
                    () -> activity.scope("", "", id), null);
            PressDrag.bind(smartRow, ui, null, (anchor,x,y) -> ui.menu(anchor,x,y,new String[]{"编辑规则","删除"}, index -> {
                        if (index == 0) rulesDialog(item);
                        else ui.ask("删除智能文件夹", item.optString("name"), "删除", () -> { db.remove(lib(), "smart", id); activity.refresh(); });
                    }));
            panel.addView(smartRow);
        }
        ui.separator(panel);
        compactHeading(panel, "动作", "新建动作", () -> actionForm(null));
        for (JSONObject action : records("action")) {
            LinearLayout actionRow = ui.compact(action.optString("name"), "", false, () -> actionForm(action), null);
            PressDrag.bind(actionRow, ui, null, (anchor,x,y) -> ui.menu(anchor,x,y,new String[]{"编辑动作","删除动作"}, index -> {
                if (index == 0) actionForm(action);
                else ui.ask("删除动作", action.optString("name"), "删除", () -> { db.remove(lib(), "action", action.optString("id")); activity.refresh(); });
            }));
            panel.addView(actionRow);
        }
        ui.space(panel, 6);
    }
    private void compactHeading(LinearLayout panel, String title, String description, Runnable action) {
        LinearLayout header = ui.row();
        header.setPadding(ui.dp(7), 0, 0, 0);
        ui.grow(header, ui.text(title, 13, Ui.SUB, true));
        TextView add = ui.button("＋", Ui.PAPER, Ui.ACCENT, action);
        add.setContentDescription(description);
        add.setMinHeight(0);
        add.setPadding(0, 0, 0, 0);
        header.addView(add, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(35)));
        panel.addView(header);
    }
    private void folderTree(LinearLayout panel, String parent, Map<String,List<JSONObject>> children,
                            Map<String,Integer> counts, Set<String> locked, int depth) {
        if (depth > 64) return;
        List<JSONObject> siblings = children.get(parent);
        if (siblings == null) return;
        Ordering.apply(siblings, Ordering.read(db.prefs, folderOrderKey(parent)), folder -> folder.optString("id"));
        for (JSONObject folder : siblings) {
            String id = folder.optString("id");
            LinearLayout row = ui.row();
            for (int level = 0; level < Math.min(depth, 6); level++) {
                ui.space(row, 10);
                View guide = new View(activity);
                guide.setBackgroundColor(ui.color(Ui.LINE));
                row.addView(guide, new LinearLayout.LayoutParams(ui.dp(1), -1));
                ui.space(row, 4);
            }
            boolean expandable = children.containsKey(id) && !locked.contains(id);
            if (expandable) {
                TextView disclosure = ui.button(openFolders.contains(id) ? "▾" : "▸", Ui.PAPER, Ui.SUB, () -> {
                    if (!openFolders.add(id)) openFolders.remove(id);
                    activity.updateOpenDrawer();
                });
                disclosure.setContentDescription("展开或折叠 " + folder.optString("name"));
                disclosure.setPadding(0, 0, 0, 0);
                disclosure.setMinHeight(0);
                row.addView(disclosure, new LinearLayout.LayoutParams(ui.dp(32), ui.dp(36)));
            } else ui.space(row, 32);
            LinearLayout select = ui.compact(folder.optString("name"),
                    locked.contains(id) ? "锁定" : Integer.toString(counts.getOrDefault(id, 0)), id.equals(activity.folder),
                    () -> withFolder(folder, () -> { openFolders.add(id); activity.scope(id, "", ""); }), null);
            View icon = new MainActivity.Mark(activity, "folders", ui.color(Ui.SUB));
            LinearLayout.LayoutParams glyph = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
            glyph.setMarginEnd(ui.dp(6));
            select.addView(icon, 0, glyph);
            PressDrag.bind(select, ui, locked.contains(id) ? null : new PressDrag.Item(PressDrag.FOLDER, id, parent),
                    (v,x,y) -> withFolder(folder, () -> folderMenu(folder, v, x, y)));
            if (!locked.contains(id))
                PressDrag.drop(select, ui, PressDrag.FOLDER, (source,x,y) ->
                        dropFolder(source.id, id, y < select.getHeight() * .27f ? -1 : y > select.getHeight() * .73f ? 1 : 0));
            ui.grow(row, select);
            panel.addView(row);
            if (expandable && openFolders.contains(id)) folderTree(panel, id, children, counts, locked, depth + 1);
        }
    }
    void newGrouping(View anchor) {
        ui.menu(anchor, new String[]{"文件夹","智能文件夹","动作"}, choice -> {
            if (choice == 0) folderForm(null, "");
            else if (choice == 1) rulesDialog(Data.obj("id", Data.id()));
            else actionForm(null);
        });
    }
    private String folderOrderKey(String parent) { return "folder_order_" + lib() + "_" + parent; }
    boolean dropFolder(String source, String target, int position) {
        if (source.equals(target)) return false;
        Map<String,JSONObject> folders = folderMap(records("folder"));
        JSONObject moving = folders.get(source);
        JSONObject peer = folders.get(target);
        if (moving == null || (!target.isEmpty() && peer == null)) return false;
        String nextParent = position == 0 || peer == null ? target : peer.optString("parent");
        Set<String> locked = lockedIds();
        if (locked.contains(source) || locked.contains(target)
                || within(nextParent, source, folders) || !validFolder(moving, moving.optString("name"), nextParent)) return false;
        if (position != 0) {
            List<JSONObject> peers = new ArrayList<>();
            for (JSONObject row : folders.values()) if (nextParent.equals(row.optString("parent"))) peers.add(row);
            peers.sort(Comparator.comparing(row -> Data.fold(row.optString("name"))));
            String key = folderOrderKey(nextParent);
            Ordering.apply(peers, Ordering.read(db.prefs, key), row -> row.optString("id"));
            List<String> ids = new ArrayList<>();
            for (JSONObject row : peers) ids.add(row.optString("id"));
            Ordering.move(db.prefs, key, ids, source, target, position > 0);
        }
        Data.set(moving, "parent", nextParent);
        db.save(lib(), "folder", moving);
        openFolders.add(nextParent);
        activity.getWindow().getDecorView().post(activity::refresh);
        return true;
    }
    String folderPath(String id) {
        if (id.isEmpty()) return "";
        Map<String, JSONObject> choices = folderMap(records("folder"));
        List<String> path = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        while (!id.isEmpty() && seen.add(id)) {
            JSONObject folder = choices.get(id);
            if (folder == null) break;
            path.add(folder.optString("name"));
            id = folder.optString("parent");
        }
        Collections.reverse(path);
        return String.join(" / ", path);
    }
    private static Map<String, JSONObject> folderMap(List<JSONObject> folders) {
        Map<String, JSONObject> map = new HashMap<>();
        for (JSONObject folder : folders) map.put(folder.optString("id"), folder);
        return map;
    }
    private List<JSONObject> sortedFolders(List<JSONObject> folders) {
        folders.sort(Comparator.comparing(folder -> Data.fold(folderPath(folder.optString("id")))));
        return folders;
    }
    private boolean within(String id, String ancestor, Map<String, JSONObject> choices) {
        Set<String> seen = new HashSet<>();
        while (!id.isEmpty() && seen.add(id)) {
            if (id.equals(ancestor)) return true;
            JSONObject current = choices.get(id);
            if (current == null) break;
            id = current.optString("parent");
        }
        return false;
    }
    Set<String> lockedIds() {
        Map<String, JSONObject> choices = folderMap(records("folder"));
        Set<String> result = new HashSet<>();
        for (JSONObject folder : choices.values()) {
            String locked = folder.optString("id");
            if (folder.optString("pin").isEmpty() || activity.unlocked.contains(locked)) continue;
            for (String child : choices.keySet()) if (within(child, locked, choices)) result.add(child);
        }
        return result;
    }
    private void withFolder(JSONObject folder, Runnable action) {
        String id = folder.optString("id");
        if (folder.optString("pin").isEmpty() || activity.unlocked.contains(id)) { action.run(); return; }
        LinearLayout form = ui.dialogPanel();
        EditText password = ui.field(form, "PIN", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        ui.alert().setTitle("解锁文件夹").setView(form).setNegativeButton("取消", null)
                .setPositiveButton("解锁", (d, n) -> {
                    if (!folder.optString("pin").equals(pin(id, Ui.value(password)))) { ui.toast("PIN 不正确"); return; }
                    activity.unlocked.add(id);
                    action.run();
                }).show();
    }
    private String pin(String salt, String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] result = digest.digest((salt + ":" + text).getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < 3500; i++) result = digest.digest(result);
            return android.util.Base64.encodeToString(result, android.util.Base64.NO_WRAP);
        } catch (Exception error) { throw new IllegalStateException(error); }
    }
    private void folderForm(JSONObject existing, String parent) {
        JSONObject folder = existing == null ? Data.obj("id", Data.id(), "parent", parent) : existing;
        LinearLayout form = ui.dialogPanel();
        EditText name = ui.field(form, "名称", folder.optString("name"), InputType.TYPE_CLASS_TEXT);
        String[] destination = {folder.optString("parent")};
        if (existing == null) {
            TextView parentChoice = ui.button(parent.isEmpty() ? "上级文件夹 · 根目录" : "上级文件夹 · " + folderPath(parent),
                    Ui.MINT, Ui.ACCENT, () -> {});
            parentChoice.setOnClickListener(v -> chooseParent("选择上级文件夹", destination[0], "", value -> {
                destination[0] = value;
                parentChoice.setText("上级文件夹 · " + (value.isEmpty() ? "根目录" : folderPath(value)));
            }));
            form.addView(parentChoice);
        }
        EditText description = ui.field(form, "说明", folder.optString("description"), InputType.TYPE_CLASS_TEXT);
        EditText tags = ui.field(form, "自动标签（逗号分隔）", String.join(", ", Data.list(folder, "autoTags")), InputType.TYPE_CLASS_TEXT);
        ui.alert().setTitle(existing == null ? "新建文件夹" : "编辑文件夹").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", (d, n) -> {
                    if (!validFolder(folder, Ui.value(name), destination[0])) return;
                    Data.set(folder, "parent", destination[0]);
                    Data.set(folder, "name", Ui.value(name));
                    Data.set(folder, "description", Ui.value(description));
                    Data.set(folder, "autoTags", new JSONArray(Data.tokens(Ui.value(tags))));
                    save("folder", folder);
                }).show();
    }
    private boolean validFolder(JSONObject folder, String name, String parent) {
        if (name.isEmpty() || name.length() > 120) { ui.toast("请输入文件夹名称"); return false; }
        for (JSONObject peer : records("folder"))
            if (!peer.optString("id").equals(folder.optString("id")) && parent.equals(peer.optString("parent"))
                    && Data.fold(name).equals(Data.fold(peer.optString("name")))) { ui.toast("同级已有这个名称"); return false; }
        return true;
    }
    private void folderMenu(JSONObject folder, View anchor, float x, float y) {
        String id = folder.optString("id");
        ui.menu(anchor, x, y, new String[]{"编辑名称、说明和自动标签", "新建子文件夹", "移动文件夹",
                "设置或移除 PIN", "立即锁定", "移除文件夹"}, index -> {
            switch (index) {
                case 0: folderForm(folder, folder.optString("parent")); break;
                case 1: folderForm(null, id); break;
                case 2: moveFolder(folder); break;
                case 3: setPin(folder); break;
                case 4: activity.unlocked.remove(id); activity.refresh(); break;
                case 5: ui.ask("移除文件夹", "将移除此文件夹及其子文件夹。素材会保留在素材库中。", "移除", () -> removeFolders(id)); break;
            }
        });
    }
    private void moveFolder(JSONObject folder) {
        chooseParent("移动到", folder.optString("parent"), folder.optString("id"), parent -> {
            if (!validFolder(folder, folder.optString("name"), parent)) return;
            Data.set(folder, "parent", parent);
            save("folder", folder);
        });
    }
    private void chooseParent(String title, String current, String excluded, Consumer<String> result) {
        List<ChipPicker.Entry> entries = folderEntries(excluded);
        entries.add(0, new ChipPicker.Entry("", "素材库根目录", "", "素材库根目录"));
        new ChipPicker(activity, title, entries, Collections.singletonList(current), true, true, false,
                ids -> { if (!ids.isEmpty()) result.accept(ids.get(0)); }).show();
    }
    List<ChipPicker.Entry> folderEntries(String excluded) {
        List<JSONObject> folders = sortedFolders(records("folder"));
        Set<String> locked = lockedIds();
        Map<String, JSONObject> map = folderMap(folders);
        List<ChipPicker.Entry> entries = new ArrayList<>();
        for (JSONObject folder : folders) {
            String id = folder.optString("id");
            if (!locked.contains(id) && (excluded.isEmpty() || !within(id, excluded, map)))
                entries.add(new ChipPicker.Entry(id, folder.optString("name"), folder.optString("parent"), folderPath(id)));
        }
        return entries;
    }
    List<ChipPicker.Entry> tagEntries(Collection<String> extra) {
        Map<String, String> names = new TreeMap<>();
        Set<String> locked = lockedIds();
        for (JSONObject item : records("item"))
            if (!item.optBoolean("trashed") && Collections.disjoint(locked, Data.list(item, "folders")))
                for (String tag : Data.list(item, "tags")) names.putIfAbsent(Data.fold(tag), tag);
        for (JSONObject tag : records("tag")) names.putIfAbsent(Data.fold(tag.optString("name")), tag.optString("name"));
        for (JSONObject group : records("group")) for (String tag : Data.list(group, "tags")) names.putIfAbsent(Data.fold(tag), tag);
        for (String tag : extra) names.put(Data.fold(tag), tag);
        List<ChipPicker.Entry> entries = new ArrayList<>();
        for (String tag : names.values()) if (!tag.isEmpty()) entries.add(new ChipPicker.Entry(tag, tag, "", tag));
        return entries;
    }
    void pickTags(String title, List<String> selected, boolean add, Consumer<List<String>> completed) {
        new ChipPicker(activity, title, tagEntries(selected), selected, false, false, add, completed).show();
    }
    private void setPin(JSONObject folder) {
        LinearLayout form = ui.dialogPanel();
        EditText value = ui.field(form, "4 至 12 位数字，留空可移除 PIN", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        ui.alert().setTitle("文件夹 PIN").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", (d, n) -> {
                    String text = Ui.value(value), id = folder.optString("id");
                    if (!text.isEmpty() && !text.matches("[0-9]{4,12}")) { ui.toast("请输入 4 至 12 位数字"); return; }
                    Data.set(folder, "pin", text.isEmpty() ? "" : pin(id, text));
                    activity.unlocked.remove(id);
                    save("folder", folder);
                }).show();
    }
    private void removeFolders(String id) {
        Map<String, JSONObject> map = folderMap(records("folder"));
        List<String> removed = new ArrayList<>();
        for (String candidate : map.keySet()) if (within(candidate, id, map)) removed.add(candidate);
        Map<String, List<JSONObject>> writes = new HashMap<>();
        List<JSONObject> items = new ArrayList<>();
        for (JSONObject item : records("item")) {
            List<String> current = Data.list(item, "folders");
            if (current.removeAll(removed)) { Data.set(item, "folders", new JSONArray(current)); items.add(item); }
        }
        writes.put("item", items);
        db.edit(lib(), writes, Collections.singletonMap("folder", removed));
        activity.refresh();
    }
    void pickFolders(String title, List<String> current, Consumer<List<String>> action) {
        List<ChipPicker.Entry> entries = folderEntries("");
        Set<String> locked = lockedIds();
        List<String> visible = new ArrayList<>(), retained = new ArrayList<>();
        for (String id : current) (locked.contains(id) ? retained : visible).add(id);
        new ChipPicker(activity, title, entries, visible, true, false, false, ids -> {
            ids.addAll(retained);
            action.accept(ids);
        }).show();
    }
    void replaceFolders(JSONObject item, List<String> selected) {
        List<String> old = Data.list(item, "folders");
        LinkedHashSet<String> tags = new LinkedHashSet<>(Data.list(item, "tags"));
        for (String id : selected) if (!old.contains(id)) {
            JSONObject folder = db.find(lib(), "folder", id);
            if (folder != null) tags.addAll(Data.list(folder, "autoTags"));
        }
        Data.set(item, "folders", new JSONArray(selected));
        Data.set(item, "tags", new JSONArray(tags));
    }
    void addFolders(JSONObject item, List<String> selected) {
        Set<String> all = new LinkedHashSet<>(Data.list(item, "folders"));
        all.addAll(selected);
        replaceFolders(item, new ArrayList<>(all));
    }
    void newTag() { promptName("新建标签", "", name -> save("tag", Data.obj("id", Data.id(), "name", name))); }
    void renameTag(String tag) {
        promptName("重命名或合并标签", tag, name -> rewriteTag(tag, name));
    }
    void deleteTag(String tag) {
        ui.ask("移除标签", "将从素材、标签组和相关规则中移除 #" + tag, "移除", () -> rewriteTag(tag, ""));
    }
    private boolean rewriteArray(JSONObject record, String field, String old, String replacement) {
        Set<String> values = new LinkedHashSet<>();
        boolean changed = false;
        for (String value : Data.list(record, field)) {
            if (Data.fold(value).equals(Data.fold(old))) {
                changed = true;
                if (!replacement.isEmpty()) values.add(replacement);
            } else values.add(value);
        }
        if (changed) Data.set(record, field, new JSONArray(values));
        return changed;
    }
    private void rewriteTag(String old, String replacement) {
        Map<String, List<JSONObject>> writes = new LinkedHashMap<>();
        for (String kind : new String[]{"item","group","folder","action","smart"}) {
            List<JSONObject> updated = new ArrayList<>();
            for (JSONObject record : records(kind)) {
                boolean changed = rewriteArray(record, "folder".equals(kind) ? "autoTags" : "tags", old, replacement);
                if ("smart".equals(kind)) {
                    JSONArray repaired = new JSONArray();
                    for (JSONObject rule : Data.objects(record.optJSONArray("rules"))) {
                        if ("tag".equals(rule.optString("field")) && Data.fold(old).equals(Data.fold(rule.optString("value")))) {
                            changed = true;
                            if (replacement.isEmpty()) continue;
                            Data.set(rule, "value", replacement);
                        }
                        repaired.put(rule);
                    }
                    if (changed) Data.set(record, "rules", repaired);
                }
                if (changed) updated.add(record);
            }
            writes.put(kind, updated);
        }
        List<String> removed = new ArrayList<>();
        boolean alreadyExists = false;
        for (JSONObject entry : records("tag")) {
            String name = Data.fold(entry.optString("name"));
            if (name.equals(Data.fold(old))) removed.add(entry.optString("id"));
            else if (name.equals(Data.fold(replacement))) alreadyExists = true;
        }
        if (!alreadyExists && !replacement.isEmpty()) writes.put("tag", Collections.singletonList(Data.obj("id", Data.id(), "name", replacement)));
        db.edit(lib(), writes, Collections.singletonMap("tag", removed));
        String key = TagManager.favoriteKey(lib());
        Set<String> favorite = new HashSet<>(db.prefs.getStringSet(key, Collections.emptySet()));
        if (favorite.remove(Data.fold(old))) {
            if (!replacement.isEmpty()) favorite.add(Data.fold(replacement));
            db.prefs.edit().putStringSet(key, favorite).apply();
        }
        activity.refresh();
    }
    void groupForm(JSONObject existing) {
        JSONObject group = existing == null ? Data.obj("id", Data.id()) : existing;
        LinearLayout form = ui.dialogPanel();
        EditText name = ui.field(form, "标签组名称", group.optString("name"), InputType.TYPE_CLASS_TEXT);
        List<String> tags = new ArrayList<>(Data.list(group, "tags"));
        TextView choose = ui.button("选择标签 · " + tags.size(), Ui.MINT, Ui.ACCENT, () -> {});
        choose.setOnClickListener(v -> pickTags("标签组 · 选择标签", tags, true, selected -> {
            tags.clear(); tags.addAll(selected); choose.setText("选择标签 · " + tags.size());
        }));
        form.addView(choose);
        ui.space(form, 8);
        EditText color = ui.field(form, "颜色（如 #175E4B，可留空）", group.optString("color"), InputType.TYPE_CLASS_TEXT);
        ui.alert().setTitle(existing == null ? "新建标签组" : "编辑标签组").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", (d, n) -> {
                    if (Ui.value(name).isEmpty()) { ui.toast("请输入标签组名称"); return; }
                    String tint = Ui.value(color);
                    if (!tint.isEmpty() && !Rules.valid("color", tint)) { ui.toast("颜色格式应为 #RRGGBB"); return; }
                    Data.set(group, "name", Ui.value(name));
                    Data.set(group, "tags", new JSONArray(tags));
                    Data.set(group, "color", tint);
                    save("group", group);
                }).show();
    }
    void batchTags(List<JSONObject> items, boolean remove) {
        if (items.size() == 1 && !remove) {
            JSONObject item = items.get(0);
            pickTags("选择素材标签", Data.list(item, "tags"), true, selected -> {
                Data.set(item, "tags", new JSONArray(selected));
                activity.saveItems(items);
            });
            return;
        }
        pickTags(remove ? "移除标签" : "添加标签", Collections.emptyList(), !remove, selected -> {
            for (JSONObject item : items) {
                Set<String> tags = new LinkedHashSet<>(Data.list(item, "tags"));
                if (remove) tags.removeAll(selected); else tags.addAll(selected);
                Data.set(item, "tags", new JSONArray(tags));
            }
            activity.saveItems(items);
        });
    }
    void rulesDialog(JSONObject smart) {
        List<JSONObject> rules = Data.objects(smart == null ? activity.filters : smart.optJSONArray("rules"));
        editRules(smart, rules, smart == null ? activity.anyFilters : smart.optBoolean("any"), smart == null ? "" : smart.optString("name"));
    }
    private void editRules(JSONObject record, List<JSONObject> rules, boolean any, String initialName) {
        LinearLayout form = ui.dialogPanel();
        EditText name = record == null ? null : ui.field(form, "名称", initialName, InputType.TYPE_CLASS_TEXT);
        Switch all = new Switch(activity);
        all.setText("任一规则符合即可");
        all.setChecked(any);
        form.addView(all);
        ui.space(form, 8);
        AlertDialog[] hold = new AlertDialog[1];
        for (int i = 0; i < rules.size(); i++) {
            JSONObject rule = rules.get(i);
            int index = i;
            String field = rule.optString("field");
            int fieldIndex = Arrays.asList(Rules.FIELDS).indexOf(field);
            String value = "folder".equals(field) ? folderPath(rule.optString("value")) : rule.optString("value");
            ui.option(form, (fieldIndex < 0 ? field : Rules.LABELS[fieldIndex]) + " · " + value,
                    rule.optBoolean("negate") ? "排除" : "符合", () -> {
                        hold[0].dismiss();
                        ui.choose("编辑规则", new String[]{"更改规则","移除此规则"}, which -> {
                            if (which == 0) addRule(next -> { rules.set(index, next); editRules(record, rules, all.isChecked(), name == null ? "" : Ui.value(name)); },
                                    () -> editRules(record, rules, all.isChecked(), name == null ? "" : Ui.value(name)));
                            else { rules.remove(index); editRules(record, rules, all.isChecked(), name == null ? "" : Ui.value(name)); }
                        });
                    }, null);
        }
        form.addView(ui.button("＋ 添加规则", Ui.MINT, Ui.ACCENT, () -> {
            hold[0].dismiss();
            addRule(rule -> { rules.add(rule); editRules(record, rules, all.isChecked(), name == null ? "" : Ui.value(name)); },
                    () -> editRules(record, rules, all.isChecked(), name == null ? "" : Ui.value(name)));
        }));
        AlertDialog.Builder builder = ui.alert().setTitle(record == null ? "筛选素材" : "智能文件夹")
                .setView(ui.scroll(form)).setNegativeButton("取消", null)
                .setPositiveButton(record == null ? "应用" : "保存", (d, n) -> {
                    if (record == null) {
                        activity.filters = new JSONArray(rules);
                        activity.anyFilters = all.isChecked();
                        activity.displayGallery();
                    } else {
                        if (Ui.value(name).isEmpty() || rules.isEmpty()) { ui.toast("请输入名称并添加规则"); return; }
                        Data.set(record, "name", Ui.value(name)); Data.set(record, "any", all.isChecked());
                        Data.set(record, "rules", new JSONArray(rules)); save("smart", record);
                    }
                });
        if (record == null) builder.setNeutralButton("清空", (d, n) -> {
            activity.filters = new JSONArray(); activity.anyFilters = false; activity.displayGallery();
        });
        hold[0] = builder.show();
    }
    private void addRule(Consumer<JSONObject> action, Runnable back) {
        ui.alert().setTitle("选择筛选条件").setItems(Rules.LABELS, (dialog, which) -> {
            String field = Rules.FIELDS[which];
            if ("folder".equals(field)) {
                List<JSONObject> folders = sortedFolders(records("folder"));
                Set<String> locked = lockedIds();
                folders.removeIf(folder -> locked.contains(folder.optString("id")));
                if (folders.isEmpty()) { ui.toast("没有可选择的文件夹"); back.run(); return; }
                String[] paths = folders.stream().map(folder -> folderPath(folder.optString("id"))).toArray(String[]::new);
                ui.alert().setTitle("选择文件夹").setItems(paths, (d, index) ->
                        action.accept(Data.obj("field", field, "value", folders.get(index).optString("id"))))
                        .setNegativeButton("返回", (d, n) -> back.run()).setOnCancelListener(d -> back.run()).show();
                return;
            }
            LinearLayout panel = ui.dialogPanel();
            String type = "color".equals(field) ? "颜色（#RRGGBB）" : "orientation".equals(field) ? "横向 / 竖向 / 正方形" : Rules.LABELS[which];
            EditText text = ui.field(panel, type, "", InputType.TYPE_CLASS_TEXT);
            CheckBox exclude = new CheckBox(activity); exclude.setText("排除此条件"); panel.addView(exclude);
            AlertDialog input = ui.alert().setTitle("添加规则").setView(panel)
                    .setNegativeButton("返回", (d, n) -> back.run()).setOnCancelListener(d -> back.run()).setPositiveButton("添加", null).create();
            input.setOnShowListener(d -> input.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (!Rules.valid(field, Ui.value(text))) { text.setError("请输入有效条件"); return; }
                input.dismiss();
                action.accept(Data.obj("field", field, "value", Ui.value(text), "negate", exclude.isChecked()));
            }));
            input.show();
        }).setNegativeButton("返回", (d, n) -> back.run()).setOnCancelListener(d -> back.run()).show();
    }
    private void actionForm(JSONObject existing) {
        JSONObject action = existing == null ? Data.obj("id", Data.id(), "rating", -1) : existing;
        LinearLayout form = ui.dialogPanel();
        EditText name = ui.field(form, "名称", action.optString("name"), InputType.TYPE_CLASS_TEXT);
        EditText tag = ui.field(form, "添加标签（逗号分隔）", String.join(", ", Data.list(action, "tags")), InputType.TYPE_CLASS_TEXT);
        EditText rating = ui.field(form, "设置评分（0 到 5，留空保留原评分）", action.optInt("rating", -1) < 0 ? "" : action.optString("rating"), InputType.TYPE_CLASS_NUMBER);
        String[] folder = {action.optString("folder")};
        TextView choose = ui.button(folder[0].isEmpty() ? "选择目标文件夹" : folderPath(folder[0]), Ui.MINT, Ui.ACCENT, () -> {});
        choose.setOnClickListener(v -> {
            List<JSONObject> folders = sortedFolders(records("folder"));
            Set<String> locked = lockedIds();
            folders.removeIf(value -> locked.contains(value.optString("id")));
            List<String> paths = new ArrayList<>(Collections.singleton("无目标文件夹"));
            for (JSONObject value : folders) paths.add(folderPath(value.optString("id")));
            ui.choose("目标文件夹", paths.toArray(new String[0]), index -> {
                folder[0] = index == 0 ? "" : folders.get(index - 1).optString("id"); choose.setText(paths.get(index));
            });
        });
        form.addView(choose);
        ui.alert().setTitle(existing == null ? "新建动作" : "编辑动作").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", (d, n) -> {
                    String stars = Ui.value(rating);
                    if (Ui.value(name).isEmpty() || !(stars.isEmpty() || stars.matches("[0-5]"))) { ui.toast("请检查动作名称和评分"); return; }
                    Data.set(action, "name", Ui.value(name)); Data.set(action, "tags", new JSONArray(Data.tokens(Ui.value(tag))));
                    Data.set(action, "rating", stars.isEmpty() ? -1 : Integer.parseInt(stars)); Data.set(action, "folder", folder[0]);
                    save("action", action);
                }).show();
    }
    void runAction(List<JSONObject> items) {
        List<JSONObject> actions = records("action");
        if (actions.isEmpty()) { ui.toast("没有已保存的动作"); return; }
        ui.choose("运行动作", Ui.names(actions).toArray(new String[0]), index -> {
            JSONObject action = actions.get(index);
            String folder = action.optString("folder");
            if (lockedIds().contains(folder)) { ui.toast("请先解锁目标文件夹"); return; }
            for (JSONObject item : items) {
                Set<String> tags = new LinkedHashSet<>(Data.list(item, "tags"));
                tags.addAll(Data.list(action, "tags")); Data.set(item, "tags", new JSONArray(tags));
                if (!folder.isEmpty() && db.find(lib(), "folder", folder) != null) addFolders(item, Collections.singletonList(folder));
                if (action.optInt("rating", -1) >= 0) Data.set(item, "rating", action.optInt("rating"));
            }
            activity.saveItems(items);
        });
    }
}
