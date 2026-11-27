package cn.birdlibrary.app;

import android.widget.*;
import org.json.*;
import java.util.*;

final class RandomScope {
    private final MainActivity activity;
    private final Ui ui;
    private final String key;
    private final JSONObject selection;
    private final Map<String, List<String>> groups = new LinkedHashMap<>();

    RandomScope(MainActivity activity) {
        this.activity = activity;
        ui = activity.ui;
        key = "random_scope_" + activity.library;
        JSONObject saved;
        try { saved = new JSONObject(activity.db.prefs.getString(key, "{}")); }
        catch (JSONException error) { saved = new JSONObject(); }
        selection = saved;
        for (JSONObject group : activity.organizer.records("group"))
            groups.put(group.optString("id"), Data.list(group, "tags"));
    }
    private boolean matchesConditions(List<Boolean> conditions, String mode) {
        if (conditions.isEmpty()) return true;
        return selection.optBoolean(mode) ? !conditions.contains(false) : conditions.contains(true);
    }
    boolean matches(JSONObject item) {
        List<Boolean> folderMatches = new ArrayList<>(), tagMatches = new ArrayList<>();
        List<String> membership = Data.list(item, "folders");
        for (String folder : Data.list(selection, "folders")) folderMatches.add(membership.contains(folder));
        for (String name : Data.list(selection, "tags")) tagMatches.add(Rules.matches(item, "tag", name));
        for (String id : Data.list(selection, "groups")) {
            List<String> group = groups.get(id);
            if (group != null) tagMatches.add(group.stream().anyMatch(name -> Rules.matches(item, "tag", name)));
        }
        return matchesConditions(folderMatches, "folderAll") && matchesConditions(tagMatches, "tagAll");
    }
    void show() {
        LinearLayout panel = ui.dialogPanel();
        List<ChipPicker.Entry> folders = activity.organizer.folderEntries("");
        List<ChipPicker.Entry> tags = activity.organizer.tagEntries(Collections.emptyList());
        List<ChipPicker.Entry> tagGroups = new ArrayList<>();
        for (JSONObject group : activity.organizer.records("group")) {
            String name = group.optString("name");
            tagGroups.add(new ChipPicker.Entry(group.optString("id"), name, "", name));
        }
        tagGroups.sort(Comparator.comparing(entry -> Data.fold(entry.label)));
        activity.section(panel, "文件夹范围");
        list(panel, "文件夹", "folders", folders);
        mode(panel, "文件夹匹配", "folderAll");
        ui.separator(panel);
        activity.section(panel, "标签范围");
        list(panel, "标签", "tags", tags);
        list(panel, "标签组", "groups", tagGroups);
        mode(panel, "标签与标签组匹配", "tagAll");
        ui.alert().setTitle("随机模式筛选").setView(ui.scroll(panel))
                .setNegativeButton("关闭", null).setNeutralButton("清空随机筛选", (d,n) -> {
                    activity.db.prefs.edit().remove(key).apply();
                    activity.randomFiltersChanged();
                }).show();
    }
    private void mode(LinearLayout panel, String title, String field) {
        LinearLayout row = ui.row();
        ui.grow(row, ui.text(title, 13, Ui.SUB, true));
        TextView any = ui.button("任一", Ui.MINT, Ui.TEXT, () -> {});
        TextView all = ui.button("全部", Ui.MINT, Ui.TEXT, () -> {});
        Runnable update = () -> {
            boolean matchAll = selection.optBoolean(field);
            any.setSelected(!matchAll);
            all.setSelected(matchAll);
            any.setBackground(ui.bg(matchAll ? Ui.PAPER : Ui.LIME, 10, 0));
            all.setBackground(ui.bg(matchAll ? Ui.LIME : Ui.PAPER, 10, 0));
        };
        any.setOnClickListener(v -> { Data.set(selection, field, false); update.run(); save(); });
        all.setOnClickListener(v -> { Data.set(selection, field, true); update.run(); save(); });
        row.addView(any);
        ui.space(row, 4);
        row.addView(all);
        panel.addView(row);
        update.run();
    }
    private void list(LinearLayout panel, String title, String field, List<ChipPicker.Entry> options) {
        TextView button = ui.button("", Ui.MINT, Ui.TEXT, () -> {});
        Runnable update = () -> {
            int count = Data.list(selection, field).size();
            button.setText((count == 0 ? "选择" : "") + title + (count == 0 ? "  ›" : "  ·  已选 " + count + "  ›"));
        };
        panel.addView(button);
        update.run();
        ui.space(panel, 6);
        button.setOnClickListener(v -> new ChipPicker(activity, "随机筛选 · " + title, options,
                Data.list(selection, field), "folders".equals(field), false, false, checked -> {
            Data.set(selection, field, new JSONArray(checked));
            update.run();
            save();
        }).asList("搜索" + title).show());
    }
    private void save() {
        activity.db.prefs.edit().putString(key, selection.toString()).apply();
        activity.randomFiltersChanged();
    }
}
