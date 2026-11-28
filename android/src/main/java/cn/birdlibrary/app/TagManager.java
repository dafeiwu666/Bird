package cn.birdlibrary.app;

import android.icu.text.AlphabeticIndex;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import org.json.JSONObject;
import org.json.JSONArray;
import java.util.*;

final class TagManager {
    private static final String ALL = "", UNGROUPED = "ungrouped", FAVORITES = "favorites";
    private enum GroupChange { ADD, MOVE, REMOVE }
    private final MainActivity activity;
    private final Ui ui;
    private final Organizer organizer;
    private final LinearLayout rail;
    private final ListView results;
    private final List<TagRow> rows = new ArrayList<>();
    private final BaseAdapter adapter;
    private final Set<String> selected = new LinkedHashSet<>();
    private final TextView selectionCount;
    private String query = "";
    private final List<String> visibleKeys = new ArrayList<>();
    private Map<String,String> names = Collections.emptyMap();

    TagManager(MainActivity activity, LinearLayout page) {
        this.activity = activity;
        this.ui = activity.ui;
        organizer = activity.organizer;
        LinearLayout split = ui.row();
        ui.grow(page, split);
        rail = ui.column();
        rail.setPadding(ui.dp(5), ui.dp(6), ui.dp(4), ui.dp(12));
        rail.setBackground(ui.bg(Ui.PAPER, 12, 0));
        ScrollView groups = ui.scroll(rail);
        int width = activity.getResources().getConfiguration().screenWidthDp;
        split.addView(groups, new LinearLayout.LayoutParams(ui.dp(Math.min(195, Math.max(106, width / 3))), -1));
        ui.space(split, 6);

        LinearLayout tags = ui.column();
        tags.setPadding(ui.dp(7), 0, ui.dp(9), ui.dp(6));
        tags.setBackground(ui.bg(Ui.BG, 12, 0));
        split.addView(tags, new LinearLayout.LayoutParams(0, -1, 1));
        EditText search = ui.searchField("搜索标签");
        LinearLayout searchRow = ui.row();
        search.setTextSize(13);
        searchRow.addView(search, new LinearLayout.LayoutParams(0, ui.dp(Ui.COMPACT_SEARCH_HEIGHT), 1));
        TextView alphabetic = ui.button("A–Z", Ui.BG, Ui.ACCENT, () -> {
            activity.db.prefs.edit().remove(orderKey()).apply();
            refresh();
        });
        alphabetic.setContentDescription("恢复标签字母排序");
        searchRow.addView(alphabetic);
        tags.addView(searchRow, new LinearLayout.LayoutParams(-1, ui.dp(43)));
        selectionCount = ui.text("", 12, Ui.ACCENT, true);
        selectionCount.setOnClickListener(v -> clearSelection());
        tags.addView(selectionCount, new LinearLayout.LayoutParams(-1, ui.dp(24)));
        results = new ListView(activity);
        results.setDivider(null);
        results.setItemsCanFocus(true);
        results.setPadding(0, ui.dp(6), 0, ui.dp(14));
        adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public TagRow getItem(int index) { return rows.get(index); }
            @Override public long getItemId(int index) { return index; }
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int index) { return getItem(index).key != null; }
            @Override public View getView(int index, View previous, ViewGroup parent) {
                TagRow item = getItem(index);
                if (item.key != null) {
                    LinearLayout row = ui.compact(item.title, item.count, false, () -> {
                        if (selected.isEmpty()) activity.openTag(item.title);
                        else {
                            if (!selected.add(item.key)) selected.remove(item.key);
                            paintSelection();
                        }
                    }, null);
                    row.setTag(item.key);
                    paintRow(row, item.key);
                    PressDrag.bind(row, ui, () -> {
                                if (selected.add(item.key)) paintSelection();
                            }, () -> new PressDrag.Item(PressDrag.TAG, item.key, activity.tagManagerGroup, selected),
                            (anchor,x,y) -> tagMenu(item, anchor, x, y));
                    PressDrag.drop(row, ui, PressDrag.TAG, (source,x,y) -> {
                        if (source.ids.contains(item.key) || !visibleKeys.containsAll(source.ids)) return false;
                        Ordering.move(activity.db.prefs, orderKey(), visibleKeys, source.ids, item.key, y > row.getHeight() * .5f);
                        results.post(TagManager.this::refresh);
                        return true;
                    });
                    return row;
                }
                TextView heading = ui.text(item.title, 13, Ui.SUB, true);
                heading.setPadding(ui.dp(7), ui.dp(11), 0, ui.dp(5));
                return heading;
            }
        };
        results.setAdapter(adapter);
        ui.grow(tags, results);
        ui.watchSearch(search, () -> {
            query = Data.fold(Ui.value(search));
            refresh();
            results.setSelection(0);
        });
        refresh();
    }

    void refresh() {
        String selection = activity.tagManagerGroup;
        Set<String> locked = organizer.lockedIds();
        LinkedHashMap<String, String> tags = new LinkedHashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (JSONObject item : organizer.records("item")) {
            if (item.optBoolean("trashed") || !Collections.disjoint(locked, Data.list(item, "folders"))) continue;
            for (String name : Data.list(item, "tags")) {
                tags.putIfAbsent(Data.fold(name), name);
                counts.merge(Data.fold(name), 1, Integer::sum);
            }
        }
        for (JSONObject tag : organizer.records("tag")) {
            String name = tag.optString("name");
            if (!name.isEmpty()) tags.putIfAbsent(Data.fold(name), name);
        }
        List<JSONObject> groups = organizer.records("group");
        groups.sort(Comparator.comparing(group -> Data.fold(group.optString("name"))));
        Set<String> grouped = new HashSet<>();
        Set<String> scoped = new HashSet<>();
        for (JSONObject group : groups) {
            for (String name : Data.list(group, "tags")) {
                String key = Data.fold(name);
                grouped.add(key);
                tags.putIfAbsent(key, name);
                if (selection.equals(group.optString("id"))) scoped.add(key);
            }
        }
        if (!(selection.equals(ALL) || selection.equals(UNGROUPED) || selection.equals(FAVORITES))
                && groups.stream().noneMatch(group -> selection.equals(group.optString("id")))) activity.tagManagerGroup = ALL;
        names = tags;
        selected.retainAll(tags.keySet());
        Set<String> favorite = favorites();
        Set<String> ungrouped = new HashSet<>(tags.keySet());
        ungrouped.removeAll(grouped);
        rail.removeAllViews();
        groupRow("全部", ALL, tags.size(), null);
        groupRow("未分组", UNGROUPED, ungrouped.size(), null);
        groupRow("常用标签", FAVORITES, (int) favorite.stream().filter(tags::containsKey).count(), null);
        LinearLayout groupsTitle = ui.row();
        groupsTitle.setPadding(ui.dp(7), ui.dp(9), 0, 0);
        ui.grow(groupsTitle, ui.text("标签组", 13, Ui.SUB, true));
        groupsTitle.addView(plus("新建标签组", v -> ui.menu(v, new String[]{"新建标签组"}, i -> organizer.groupForm(null))),
                new LinearLayout.LayoutParams(ui.dp(32), ui.dp(34)));
        rail.addView(groupsTitle);
        for (JSONObject group : groups) groupRow(group.optString("name"), group.optString("id"), Data.list(group, "tags").size(),
                (anchor,x,y) -> ui.menu(anchor,x,y,new String[]{"编辑标签组", "移除标签组"}, index -> {
                    if (index == 0) organizer.groupForm(group);
                    else ui.ask("移除标签组", group.optString("name"), "移除", () -> {
                        activity.db.remove(activity.library, "group", group.optString("id"));
                        refresh();
                    });
                }));

        if (activity.tagManagerGroup.equals(UNGROUPED)) scoped = ungrouped;
        else if (activity.tagManagerGroup.equals(FAVORITES)) scoped = favorite;
        else if (activity.tagManagerGroup.equals(ALL)) scoped = tags.keySet();
        rows.clear();
        visibleKeys.clear();
        List<String> custom = Ordering.read(activity.db.prefs, orderKey());
        AlphabeticIndex<String> index = new AlphabeticIndex<String>(Locale.SIMPLIFIED_CHINESE).addLabels(Locale.ENGLISH);
        for (String key : scoped) if (tags.containsKey(key) && key.contains(query)) index.addRecord(tags.get(key), key);
        for (AlphabeticIndex.Bucket<String> bucket : index) {
            if (bucket.size() == 0) continue;
            if (custom.isEmpty()) rows.add(new TagRow(bucket.getLabel() + "  " + bucket.size(), "", null));
            for (AlphabeticIndex.Record<String> record : bucket) {
                String key = record.getData();
                visibleKeys.add(key);
                if (custom.isEmpty())
                    rows.add(new TagRow(record.getName().toString(), (favorite.contains(key) ? "★ " : "") + counts.getOrDefault(key, 0), key));
            }
        }
        if (!custom.isEmpty()) {
            Ordering.apply(visibleKeys, custom, value -> value);
            for (String key : visibleKeys)
                rows.add(new TagRow(tags.get(key), (favorite.contains(key) ? "★ " : "") + counts.getOrDefault(key, 0), key));
        }
        if (visibleKeys.isEmpty()) rows.add(new TagRow(query.isEmpty() ? "暂无标签" : "没有匹配的标签", "", null));
        adapter.notifyDataSetChanged();
        paintSelection();
    }
    private void paintRow(View row, String key) {
        boolean checked = selected.contains(key);
        row.setSelected(checked);
        row.setBackground(checked ? ui.bg(Ui.LIME, 8, 0) : null);
    }
    private void paintSelection() {
        selectionCount.setText(selected.isEmpty() ? "" : "已选 " + selected.size() + " 个标签  ·  清除");
        selectionCount.setVisibility(selected.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        for (int i = 0; i < results.getChildCount(); i++) {
            View row = results.getChildAt(i);
            if (row.getTag() instanceof String) paintRow(row, (String) row.getTag());
        }
    }
    boolean clearSelection() {
        if (selected.isEmpty()) return false;
        selected.clear();
        paintSelection();
        return true;
    }
    private String orderKey() { return "tag_order_" + activity.library + "_" + activity.tagManagerGroup; }
    private void groupRow(String title, String key, int count, PressDrag.Menu hold) {
        LinearLayout row = ui.compact(title, Integer.toString(count), activity.tagManagerGroup.equals(key), () -> {
            activity.tagManagerGroup = key;
            selected.clear();
            refresh();
            results.setSelection(0);
        }, null);
        if (hold != null) PressDrag.bind(row, ui, null, hold);
        if (!key.equals(ALL)) PressDrag.drop(row, ui, PressDrag.TAG, (source,x,y) -> moveTag(source,key));
        rail.addView(row);
    }
    private boolean moveTag(PressDrag.Item source, String target) {
        if (target.equals(source.scope) || !names.keySet().containsAll(source.ids)) return false;
        Set<String> keys = new LinkedHashSet<>(source.ids);
        if (target.equals(FAVORITES)) changeFavorites(keys, true);
        else if (target.equals(UNGROUPED)) changeMembership(keys, Collections.emptySet(), GroupChange.REMOVE, ALL);
        else changeMembership(keys, Collections.singleton(target), GroupChange.MOVE, source.scope);
        results.post(this::refresh);
        return true;
    }
    private void changeFavorites(Set<String> keys, boolean add) {
        Set<String> saved = favorites();
        if (add) saved.addAll(keys); else saved.removeAll(keys);
        saveFavorites(saved);
    }
    private boolean realGroup(String key) {
        return !key.equals(ALL) && !key.equals(UNGROUPED) && !key.equals(FAVORITES);
    }
    private void changeMembership(Set<String> keys, Set<String> destinations, GroupChange operation, String origin) {
        List<JSONObject> changed = new ArrayList<>();
        for (JSONObject group : organizer.records("group")) {
            String id = group.optString("id");
            List<String> tags = Data.list(group, "tags");
            List<String> before = new ArrayList<>(tags);
            boolean destination = destinations.contains(id);
            if (operation != GroupChange.REMOVE && destination) {
                Set<String> present = new HashSet<>();
                for (String tag : tags) present.add(Data.fold(tag));
                for (String key : keys) if (names.containsKey(key) && present.add(key)) tags.add(names.get(key));
            } else if ((operation == GroupChange.MOVE && (!realGroup(origin) || id.equals(origin)))
                    || operation == GroupChange.REMOVE && (destinations.isEmpty() || destination)) {
                tags.removeIf(tag -> keys.contains(Data.fold(tag)));
            }
            if (before.equals(tags)) continue;
            Data.set(group, "tags", new JSONArray(tags));
            changed.add(group);
        }
        activity.db.batch(activity.library, Collections.singletonMap("group", changed));
    }
    private void pickGroups(String title, Set<String> keys, GroupChange operation) {
        List<ChipPicker.Entry> entries = new ArrayList<>();
        String origin = activity.tagManagerGroup;
        for (JSONObject group : organizer.records("group")) {
            String id = group.optString("id"), name = group.optString("name");
            if (operation == GroupChange.MOVE && id.equals(origin)) continue;
            if (operation == GroupChange.REMOVE && Data.list(group, "tags").stream().noneMatch(tag -> keys.contains(Data.fold(tag)))) continue;
            entries.add(new ChipPicker.Entry(id, name, "", name));
        }
        if (entries.isEmpty()) { ui.toast("没有可选的标签组"); return; }
        entries.sort(Comparator.comparing(entry -> Data.fold(entry.label)));
        new ChipPicker(activity, title, entries, Collections.emptyList(), false, operation == GroupChange.MOVE, false, ids -> {
            if (ids.isEmpty()) return;
            changeMembership(keys, new LinkedHashSet<>(ids), operation, origin);
            refresh();
        }).asList("搜索标签组").show();
    }
    private void tagMenu(TagRow item, View anchor, float x, float y) {
        Set<String> keys = selected.isEmpty() ? Collections.singleton(item.key) : new LinkedHashSet<>(selected);
        List<String> tags = new ArrayList<>();
        for (String key : keys) if (names.containsKey(key)) tags.add(names.get(key));
        Set<String> favorite = favorites();
        Map<String,Runnable> menu = new LinkedHashMap<>();
        menu.put("搜索包含标签的素材", () -> { clearSelection(); activity.openTags(tags); });
        if (!favorite.containsAll(keys)) menu.put("设为常用标签", () -> { changeFavorites(keys, true); refresh(); });
        if (!Collections.disjoint(favorite, keys)) menu.put("取消常用标签", () -> { changeFavorites(keys, false); refresh(); });
        if (tags.size() == 1) menu.put("重命名或合并", () -> organizer.renameTag(tags.get(0)));
        menu.put("添加到标签组", () -> pickGroups("添加到标签组", keys, GroupChange.ADD));
        menu.put("移动到标签组", () -> pickGroups("移动到标签组", keys, GroupChange.MOVE));
        menu.put("从标签组移除", () -> {
            String group = activity.tagManagerGroup;
            if (realGroup(group)) {
                changeMembership(keys, Collections.singleton(group), GroupChange.REMOVE, group);
                refresh();
            } else pickGroups("从标签组移除", keys, GroupChange.REMOVE);
        });
        menu.put("删除标签", () -> organizer.deleteTags(tags));
        List<String> labels = new ArrayList<>(menu.keySet());
        ui.searchableMenu(anchor, x, y, labels.toArray(new String[0]), choice -> menu.get(labels.get(choice)).run());
    }
    private static final class TagRow {
        final String title, count, key;
        TagRow(String title, String count, String key) { this.title = title; this.count = count; this.key = key; }
    }
    private TextView plus(String label, View.OnClickListener action) {
        TextView add = ui.button("＋", Ui.PAPER, Ui.ACCENT, () -> {});
        add.setOnClickListener(action);
        add.setContentDescription(label);
        add.setMinHeight(0);
        add.setPadding(0, 0, 0, 0);
        return add;
    }
    private Set<String> favorites() { return new HashSet<>(activity.db.prefs.getStringSet(favoriteKey(activity.library), Collections.emptySet())); }
    private void saveFavorites(Set<String> names) { activity.db.prefs.edit().putStringSet(favoriteKey(activity.library), names).apply(); }
    static String favoriteKey(String library) { return "tag_favorites_" + library; }
}
