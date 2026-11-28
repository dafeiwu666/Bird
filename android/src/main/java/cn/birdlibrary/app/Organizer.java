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
    private final Set<String> selectedFolders = new LinkedHashSet<>();
    private final Map<String,View> visibleFolders = new LinkedHashMap<>();
    private TextView folderSelection;
    private String folderQuery = "";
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
        Map<String,JSONObject> catalogById = folderMap(catalog);
        selectedFolders.retainAll(catalogById.keySet());
        selectedFolders.removeAll(locked);
        catalog.sort(Comparator.comparing(folder -> Data.fold(folder.optString("name"))));
        EditText search = ui.searchField("搜索文件夹");
        search.setText(folderQuery);
        search.setTextSize(13);
        panel.addView(search, new LinearLayout.LayoutParams(-1, ui.dp(Ui.COMPACT_SEARCH_HEIGHT)));
        folderSelection = ui.text("", 12, Ui.ACCENT, true);
        folderSelection.setOnClickListener(v -> clearFolderSelection());
        panel.addView(folderSelection, new LinearLayout.LayoutParams(-1, ui.dp(24)));
        LinearLayout tree = ui.column();
        panel.addView(tree);
        Runnable drawTree = () -> {
            tree.removeAllViews();
            visibleFolders.clear();
            String query = Data.fold(folderQuery);
            Set<String> matched = new HashSet<>();
            Map<String, List<JSONObject>> children = new LinkedHashMap<>();
            for (JSONObject entry : catalog) {
                String id = entry.optString("id");
                if (!Data.fold(folderPath(id, catalogById)).contains(query)) continue;
                while (!id.isEmpty() && matched.add(id) && catalogById.containsKey(id))
                    id = catalogById.get(id).optString("parent");
            }
            for (JSONObject folder : catalog) {
                if (!matched.contains(folder.optString("id"))) continue;
                String parent = folder.optString("parent");
                children.computeIfAbsent(catalogById.containsKey(parent) ? parent : "", key -> new ArrayList<>()).add(folder);
            }
            folderTree(tree, "", children, counts, locked, 0);
            if (catalog.isEmpty()) compactHeading(tree, "文件夹", "新建普通文件夹", () -> folderForm(null, ""));
            else if (tree.getChildCount() == 0) tree.addView(ui.text("没有匹配的文件夹", 13, Ui.SUB, false));
            refreshFolderSelection();
        };
        ui.watchSearch(search, () -> { folderQuery = Ui.value(search); drawTree.run(); });
        drawTree.run();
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
            boolean expanded = !folderQuery.isEmpty() || openFolders.contains(id);
            if (expandable) {
                TextView disclosure = ui.button(expanded ? "▾" : "▸", Ui.PAPER, Ui.ACCENT, () -> {
                    if (!openFolders.add(id)) openFolders.remove(id);
                    activity.updateOpenDrawer();
                });
                disclosure.setEnabled(folderQuery.isEmpty());
                disclosure.setContentDescription((expanded ? "折叠 " : "展开 ") + folder.optString("name"));
                disclosure.setPadding(0, 0, 0, 0);
                disclosure.setMinHeight(0);
                row.addView(disclosure, new LinearLayout.LayoutParams(ui.dp(32), ui.dp(36)));
            } else ui.space(row, 32);
            LinearLayout select = ui.compact(folder.optString("name"),
                    locked.contains(id) ? "锁定" : Integer.toString(counts.getOrDefault(id, 0)), id.equals(activity.folder),
                    () -> {
                        if (selectedFolders.isEmpty()) withFolder(folder, () -> { openFolders.add(id); activity.scope(id, "", ""); });
                        else if (!locked.contains(id)) toggleFolder(id);
                    }, null);
            View icon = new MainActivity.Mark(activity, "folders", ui.color(Ui.SUB));
            LinearLayout.LayoutParams glyph = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
            glyph.setMarginEnd(ui.dp(6));
            select.addView(icon, 0, glyph);
            if (locked.contains(id)) {
                PressDrag.bind(select, ui, null, (v,x,y) -> withFolder(folder, () -> {
                    selectedFolders.add(id);
                    folderMenu(folder, v, x, y);
                }));
            } else {
                PressDrag.bind(select, ui, () -> {
                    if (selectedFolders.add(id)) refreshFolderSelection();
                }, () -> new PressDrag.Item(PressDrag.FOLDER, id, parent, selectedFolders),
                        (v,x,y) -> folderMenu(folder, v, x, y));
                PressDrag.drop(select, ui, PressDrag.FOLDER, (source,x,y) ->
                        dropFolders(source.ids, id, y < select.getHeight() * .27f ? -1 : y > select.getHeight() * .73f ? 1 : 0));
            }
            visibleFolders.put(id, select);
            ui.grow(row, select);
            panel.addView(row);
            if (expandable && expanded) folderTree(panel, id, children, counts, locked, depth + 1);
        }
    }
    private void toggleFolder(String id) {
        if (!selectedFolders.add(id)) selectedFolders.remove(id);
        refreshFolderSelection();
    }
    private void refreshFolderSelection() {
        if (folderSelection != null) {
            folderSelection.setVisibility(selectedFolders.isEmpty() ? View.GONE : View.VISIBLE);
            folderSelection.setText("已选 " + selectedFolders.size() + " 个文件夹  ·  清除");
        }
        visibleFolders.forEach((id, row) -> {
            boolean checked = selectedFolders.contains(id);
            row.setSelected(checked);
            row.setBackground(checked || id.equals(activity.folder) ? ui.bg(checked ? Ui.LIME : Ui.MINT, 8, 0) : null);
        });
    }
    boolean clearFolderSelection() {
        if (selectedFolders.isEmpty()) return false;
        selectedFolders.clear();
        refreshFolderSelection();
        return true;
    }
    void newGrouping(View anchor) {
        ui.menu(anchor, new String[]{"文件夹","智能文件夹","动作"}, choice -> {
            if (choice == 0) folderForm(null, "");
            else if (choice == 1) rulesDialog(Data.obj("id", Data.id()));
            else actionForm(null);
        });
    }
    private String folderOrderKey(String parent) { return "folder_order_" + lib() + "_" + parent; }
    boolean dropFolders(Collection<String> sources, String target, int position) {
        Map<String,JSONObject> folders = folderMap(records("folder"));
        JSONObject peer = folders.get(target);
        if (sources.isEmpty() || sources.contains(target) || !target.isEmpty() && peer == null) return false;
        Set<String> locked = lockedIds();
        if (locked.contains(target) || !Collections.disjoint(locked, sources)) return false;
        List<JSONObject> moving = new ArrayList<>();
        for (String id : sources) {
            JSONObject folder = folders.get(id);
            if (folder == null) return false;
            if (sources.stream().noneMatch(parent -> !id.equals(parent) && within(id, parent, folders))) moving.add(folder);
        }
        if (moving.isEmpty()) return false;
        String parent = position == 0 || peer == null ? target : peer.optString("parent");
        Set<String> movingIds = new LinkedHashSet<>();
        for (JSONObject item : moving) {
            String id = item.optString("id");
            if (within(parent, id, folders)) { ui.toast("请选择此文件夹以外的位置"); return false; }
            movingIds.add(id);
        }
        List<JSONObject> peers = new ArrayList<>();
        Set<String> occupied = new HashSet<>();
        for (JSONObject row : folders.values()) if (parent.equals(row.optString("parent"))) {
            peers.add(row);
            if (!movingIds.contains(row.optString("id"))) occupied.add(Data.fold(row.optString("name")));
        }
        for (JSONObject row : moving) if (!occupied.add(Data.fold(row.optString("name")))) {
            ui.toast("目标位置已有同名文件夹");
            return false;
        }
        peers.sort(Comparator.comparing(row -> Data.fold(row.optString("name"))));
        String key = folderOrderKey(parent);
        Ordering.apply(peers, Ordering.read(db.prefs, key), row -> row.optString("id"));
        List<String> ids = new ArrayList<>();
        for (JSONObject row : peers) ids.add(row.optString("id"));
        for (String id : movingIds) if (!ids.contains(id)) ids.add(id);
        for (JSONObject row : moving) Data.set(row, "parent", parent);
        db.batch(lib(), Collections.singletonMap("folder", moving));
        if (position != 0) Ordering.move(db.prefs, key, ids, movingIds, target, position > 0);
        openFolders.add(parent);
        activity.getWindow().getDecorView().post(activity::refresh);
        return true;
    }
    String folderPath(String id) { return folderPath(id, folderMap(records("folder"))); }
    private static String folderPath(String id, Map<String,JSONObject> choices) {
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
        Map<String,JSONObject> byId = folderMap(folders);
        Map<String,String> paths = new HashMap<>();
        for (String id : byId.keySet()) paths.put(id, Data.fold(folderPath(id, byId)));
        folders.sort(Comparator.comparing(folder -> paths.get(folder.optString("id"))));
        return folders;
    }
    private static boolean within(String id, String ancestor, Map<String, JSONObject> choices) {
        Set<String> seen = new HashSet<>();
        while (!id.isEmpty() && seen.add(id)) {
            if (id.equals(ancestor)) return true;
            JSONObject current = choices.get(id);
            if (current == null) break;
            id = current.optString("parent");
        }
        return false;
    }
    Set<String> lockedIds() { return lockedIds(records("folder"), activity.unlocked); }
    static Set<String> lockedIds(List<JSONObject> files, Set<String> unlocked) {
        Map<String, JSONObject> choices = folderMap(files);
        Set<String> result = new HashSet<>();
        for (JSONObject folder : choices.values()) {
            String locked = folder.optString("id");
            if (folder.optString("pin").isEmpty() || unlocked.contains(locked)) continue;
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
        Set<String> batch = new LinkedHashSet<>(selectedFolders);
        if (batch.isEmpty()) batch.add(id);
        Map<String,Runnable> options = new LinkedHashMap<>();
        if (batch.size() == 1) {
            options.put("打开文件夹", () -> {
                clearFolderSelection();
                openFolders.add(id);
                activity.scope(id, "", "");
            });
            options.put("编辑名称、说明和自动标签", () -> folderForm(folder, folder.optString("parent")));
            options.put("新建子文件夹", () -> folderForm(null, id));
            options.put("设置或移除 PIN", () -> setPin(folder));
            options.put("立即锁定", () -> { activity.unlocked.remove(id); clearFolderSelection(); activity.refresh(); });
        }
        options.put("移动文件夹", () -> chooseMove(batch));
        options.put("移除文件夹", () -> ui.ask("移除文件夹", "将移除所选文件夹和它们的子文件夹，素材会保留在库中。", "移除", () -> {
            clearFolderSelection();
            removeFolders(batch);
        }));
        List<String> labels = new ArrayList<>(options.keySet());
        ui.searchableMenu(anchor, x, y, labels.toArray(new String[0]), action -> options.get(labels.get(action)).run());
    }
    private void chooseMove(Set<String> batch) {
        List<ChipPicker.Entry> entries = folderEntries("");
        Map<String,JSONObject> map = folderMap(records("folder"));
        entries.removeIf(entry -> batch.stream().anyMatch(id -> within(entry.id, id, map)));
        entries.add(0, new ChipPicker.Entry("", "素材库根目录", "", "素材库根目录"));
        new ChipPicker(activity, "移动文件夹", entries, Collections.emptyList(), true, true, false,
                ids -> { if (!ids.isEmpty()) dropFolders(batch, ids.get(0), 0); }).asList("搜索移动位置").show();
    }
    private void chooseParent(String title, String current, String excluded, Consumer<String> result) {
        List<ChipPicker.Entry> entries = folderEntries(excluded);
        entries.add(0, new ChipPicker.Entry("", "素材库根目录", "", "素材库根目录"));
        new ChipPicker(activity, title, entries, Collections.singletonList(current), true, true, false,
                ids -> { if (!ids.isEmpty()) result.accept(ids.get(0)); }).asList("搜索文件夹").show();
    }
    List<ChipPicker.Entry> folderEntries(String excluded) {
        List<JSONObject> folders = sortedFolders(records("folder"));
        Set<String> locked = lockedIds();
        Map<String, JSONObject> map = folderMap(folders);
        List<ChipPicker.Entry> entries = new ArrayList<>();
        for (JSONObject folder : folders) {
            String id = folder.optString("id");
            if (!locked.contains(id) && (excluded.isEmpty() || !within(id, excluded, map)))
                entries.add(new ChipPicker.Entry(id, folder.optString("name"), folder.optString("parent"), folderPath(id, map)));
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
        new ChipPicker(activity, title, tagEntries(selected), selected, false, false, add, completed).asList("搜索标签").show();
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
    private void removeFolders(Collection<String> ids) {
        Map<String, JSONObject> map = folderMap(records("folder"));
        List<String> removed = new ArrayList<>();
        for (String candidate : map.keySet()) if (ids.stream().anyMatch(id -> within(candidate, id, map))) removed.add(candidate);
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
        }).asList("搜索文件夹").show();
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
        promptName("重命名或合并标签", tag, name -> rewriteTags(Collections.singleton(Data.fold(tag)), name));
    }
    void deleteTags(Collection<String> tags) {
        if (tags.isEmpty()) return;
        Set<String> keys = new HashSet<>();
        for (String tag : tags) keys.add(Data.fold(tag));
        ui.ask("删除标签", "将从素材、标签组和相关规则中移除 " + keys.size() + " 个标签。",
                "删除", () -> rewriteTags(keys, ""));
    }
    private boolean rewriteArray(JSONObject record, String field, Set<String> old, String replacement) {
        Set<String> values = new LinkedHashSet<>();
        boolean changed = false;
        for (String value : Data.list(record, field)) {
            if (old.contains(Data.fold(value))) {
                changed = true;
                if (!replacement.isEmpty()) values.add(replacement);
            } else values.add(value);
        }
        if (changed) Data.set(record, field, new JSONArray(values));
        return changed;
    }
    private void rewriteTags(Set<String> old, String replacement) {
        Map<String, List<JSONObject>> writes = new LinkedHashMap<>();
        for (String kind : new String[]{"item","group","folder","action","smart"}) {
            List<JSONObject> updated = new ArrayList<>();
            for (JSONObject record : records(kind)) {
                boolean changed = rewriteArray(record, "folder".equals(kind) ? "autoTags" : "tags", old, replacement);
                if ("smart".equals(kind)) {
                    JSONArray repaired = new JSONArray();
                    for (JSONObject rule : Data.objects(record.optJSONArray("rules"))) {
                        if ("tag".equals(rule.optString("field")) && old.contains(Data.fold(rule.optString("value")))) {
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
            if (old.contains(name)) removed.add(entry.optString("id"));
            else if (name.equals(Data.fold(replacement))) alreadyExists = true;
        }
        if (!alreadyExists && !replacement.isEmpty()) writes.put("tag", Collections.singletonList(Data.obj("id", Data.id(), "name", replacement)));
        db.edit(lib(), writes, Collections.singletonMap("tag", removed));
        String key = TagManager.favoriteKey(lib());
        Set<String> favorite = new HashSet<>(db.prefs.getStringSet(key, Collections.emptySet()));
        if (favorite.removeAll(old)) {
            if (!replacement.isEmpty()) favorite.add(Data.fold(replacement));
            db.prefs.edit().putStringSet(key, favorite).apply();
        }
        String randomKey = "random_scope_" + lib();
        try {
            JSONObject scope = new JSONObject(db.prefs.getString(randomKey, "{}"));
            if (rewriteArray(scope, "tags", old, replacement)) db.prefs.edit().putString(randomKey, scope.toString()).apply();
        } catch (JSONException ignored) {}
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
