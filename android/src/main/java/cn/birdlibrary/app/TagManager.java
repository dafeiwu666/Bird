package cn.birdlibrary.app;

import android.icu.text.AlphabeticIndex;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import org.json.JSONObject;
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
        tags.addView(search, new LinearLayout.LayoutParams(-1, ui.dp(45)));
        results = new ListView(activity);
        results.setDivider(null);
        results.setItemsCanFocus(true);
        results.setPadding(0, ui.dp(6), 0, ui.dp(14));
        adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public TagRow getItem(int index) { return rows.get(index); }
            @Override public long getItemId(int index) { return index; }
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int index) { return getItem(index).tap != null; }
            @Override public View getView(int index, View previous, ViewGroup parent) {
                TagRow item = getItem(index);
                if (item.tap != null) return ui.compact(item.title, item.count, false, item.tap, item.hold);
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
        groupsTitle.addView(plus("新建标签组", () -> organizer.groupForm(null)),
                new LinearLayout.LayoutParams(ui.dp(32), ui.dp(34)));
        rail.addView(groupsTitle);
        for (JSONObject group : groups) groupRow(group.optString("name"), group.optString("id"), Data.list(group, "tags").size(),
                () -> ui.choose(group.optString("name"), new String[]{"编辑标签组", "移除标签组"}, index -> {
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
        AlphabeticIndex<String> index = new AlphabeticIndex<String>(Locale.SIMPLIFIED_CHINESE).addLabels(Locale.ENGLISH);
        for (String key : scoped) if (tags.containsKey(key) && key.contains(query)) index.addRecord(tags.get(key), key);
        int found = 0;
        for (AlphabeticIndex.Bucket<String> bucket : index) {
            if (bucket.size() == 0) continue;
            found += bucket.size();
            rows.add(new TagRow(bucket.getLabel() + "  " + bucket.size(), "", null, null));
            for (AlphabeticIndex.Record<String> record : bucket) {
                String name = record.getName().toString();
                String key = record.getData();
                rows.add(new TagRow(name, Integer.toString(counts.getOrDefault(key, 0)),
                        () -> activity.openTag(name),
                        () -> ui.choose(name, new String[]{favorite.contains(key) ? "移出常用标签" : "设为常用标签", "管理标签"}, option -> {
                            if (option == 0) {
                                if (!favorite.add(key)) favorite.remove(key);
                                saveFavorites(favorite);
                                refresh();
                            } else organizer.editTag(name);
                        })));
            }
        }
        if (found == 0) rows.add(new TagRow(query.isEmpty() ? "暂无标签" : "没有匹配的标签", "", null, null));
        adapter.notifyDataSetChanged();
    }
    private void groupRow(String title, String key, int count, Runnable hold) {
        rail.addView(ui.compact(title, Integer.toString(count), activity.tagManagerGroup.equals(key), () -> {
            activity.tagManagerGroup = key;
            refresh();
            results.setSelection(0);
        }, hold));
    }
    private static final class TagRow {
        final String title, count;
        final Runnable tap, hold;
        TagRow(String title, String count, Runnable tap, Runnable hold) {
            this.title = title;
            this.count = count;
            this.tap = tap;
            this.hold = hold;
        }
    }
    TextView plus(String label, Runnable action) {
        TextView add = ui.button("＋", Ui.PAPER, Ui.ACCENT, action);
        add.setContentDescription(label);
        add.setMinHeight(0);
        add.setPadding(0, 0, 0, 0);
        return add;
    }
    private Set<String> favorites() { return new HashSet<>(activity.db.prefs.getStringSet(favoriteKey(activity.library), Collections.emptySet())); }
    private void saveFavorites(Set<String> names) { activity.db.prefs.edit().putStringSet(favoriteKey(activity.library), names).apply(); }
    static String favoriteKey(String library) { return "tag_favorites_" + library; }
}
