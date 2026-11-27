package cn.birdlibrary.app;

import android.icu.text.AlphabeticIndex;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import org.json.JSONObject;
import org.json.JSONArray;
import java.util.*;

final class TagManager {
    private static final String ALL = "", UNGROUPED = "ungrouped", FAVORITES = "favorites";
    private final MainActivity activity;
    private final Ui ui;
    private final Organizer organizer;
    private final LinearLayout rail;
    private final ListView results;
    private final List<TagRow> rows = new ArrayList<>();
    private final BaseAdapter adapter;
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
        EditText search = new EditText(activity);
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(ui.color(Ui.TEXT));
        search.setHintTextColor(ui.color(Ui.SUB));
        search.setHint("搜索标签");
        LinearLayout searchRow = ui.row();
        search.setTextSize(13);
        ui.grow(searchRow, search);
        TextView alphabetic = ui.button("A–Z", Ui.BG, Ui.ACCENT, () -> {
            activity.db.prefs.edit().remove(orderKey()).apply();
            refresh();
        });
        alphabetic.setContentDescription("恢复标签字母排序");
        searchRow.addView(alphabetic);
        tags.addView(searchRow, new LinearLayout.LayoutParams(-1, ui.dp(36)));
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
                    LinearLayout row = ui.compact(item.title, item.count, false, () -> activity.openTag(item.title), null);
                    PressDrag.bind(row, ui, new PressDrag.Item(PressDrag.TAG, item.key, activity.tagManagerGroup),
                            (anchor,x,y) -> tagMenu(item, anchor, x, y));
                    PressDrag.drop(row, ui, PressDrag.TAG, (source,x,y) -> {
                        if (source.id.equals(item.key) || !visibleKeys.contains(source.id)) return false;
                        Ordering.move(activity.db.prefs, orderKey(), visibleKeys, source.id, item.key, y > row.getHeight() * .5f);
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
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = Data.fold(s.toString().trim());
                refresh();
                results.setSelection(0);
            }
            @Override public void afterTextChanged(Editable s) {}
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
                    rows.add(new TagRow(record.getName().toString(), Integer.toString(counts.getOrDefault(key, 0)), key));
            }
        }
        if (!custom.isEmpty()) {
            Ordering.apply(visibleKeys, custom, value -> value);
            for (String key : visibleKeys)
                rows.add(new TagRow(tags.get(key), Integer.toString(counts.getOrDefault(key, 0)), key));
        }
        if (visibleKeys.isEmpty()) rows.add(new TagRow(query.isEmpty() ? "暂无标签" : "没有匹配的标签", "", null));
        adapter.notifyDataSetChanged();
    }
    private String orderKey() { return "tag_order_" + activity.library + "_" + activity.tagManagerGroup; }
    private void groupRow(String title, String key, int count, PressDrag.Menu hold) {
        LinearLayout row = ui.compact(title, Integer.toString(count), activity.tagManagerGroup.equals(key), () -> {
            activity.tagManagerGroup = key;
            refresh();
            results.setSelection(0);
        }, null);
        if (hold != null) PressDrag.bind(row, ui, null, hold);
        if (!key.equals(ALL)) PressDrag.drop(row, ui, PressDrag.TAG, (source,x,y) -> moveTag(source,key));
        rail.addView(row);
    }
    private boolean moveTag(PressDrag.Item source, String target) {
        if (target.equals(source.scope) || !names.containsKey(source.id)) return false;
        if (target.equals(FAVORITES)) {
            Set<String> saved = favorites();
            saved.add(source.id);
            saveFavorites(saved);
        } else {
            List<JSONObject> changed = new ArrayList<>();
            for (JSONObject group : organizer.records("group")) {
                String id = group.optString("id");
                List<String> tags = Data.list(group, "tags");
                boolean found = tags.stream().anyMatch(name -> Data.fold(name).equals(source.id));
                if (id.equals(target) && !found) tags.add(names.get(source.id));
                else if (found && (target.equals(UNGROUPED) || id.equals(source.scope))) tags.removeIf(name -> Data.fold(name).equals(source.id));
                else continue;
                Data.set(group, "tags", new JSONArray(tags));
                changed.add(group);
            }
            activity.db.batch(activity.library, Collections.singletonMap("group", changed));
        }
        results.post(this::refresh);
        return true;
    }
    private void tagMenu(TagRow item, View anchor, float x, float y) {
        Set<String> favorite = favorites();
        ui.menu(anchor,x,y,new String[]{favorite.contains(item.key) ? "移出常用标签" : "设为常用标签", "重命名或合并", "移除标签"}, option -> {
            if (option == 0) {
                if (!favorite.add(item.key)) favorite.remove(item.key);
                saveFavorites(favorite);
                refresh();
            } else if (option == 1) organizer.renameTag(item.title);
            else organizer.deleteTag(item.title);
        });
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
