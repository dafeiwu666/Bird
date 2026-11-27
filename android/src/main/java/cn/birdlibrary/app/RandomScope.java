package cn.birdlibrary.app;

import android.app.AlertDialog;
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
        Set<String> locked = activity.organizer.lockedIds();
        LinkedHashMap<String,String> folderOptions = new LinkedHashMap<>();
        for (JSONObject folder : activity.organizer.records("folder")) {
            String id = folder.optString("id");
            if (!locked.contains(id)) folderOptions.put(id, activity.organizer.folderPath(id));
        }
        LinkedHashMap<String,String> tagOptions = new LinkedHashMap<>();
        Set<String> tags = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (JSONObject item : activity.organizer.records("item"))
            if (Collections.disjoint(locked, Data.list(item, "folders"))) tags.addAll(Data.list(item, "tags"));
        for (JSONObject item : activity.organizer.records("tag")) tags.add(item.optString("name"));
        for (String tag : tags) tagOptions.put(tag, tag);
        LinkedHashMap<String,String> groupOptions = new LinkedHashMap<>();
        for (JSONObject group : activity.organizer.records("group"))
            groupOptions.put(group.optString("id"), group.optString("name"));
        list(panel, "文件夹", "folders", folderOptions);
        mode(panel, "所选文件夹需全部符合", "folderAll");
        list(panel, "标签", "tags", tagOptions);
        list(panel, "标签组", "groups", groupOptions);
        mode(panel, "所选标签和标签组需全部符合", "tagAll");
        new AlertDialog.Builder(activity).setTitle("随机模式筛选").setView(ui.scroll(panel))
                .setNegativeButton("关闭", null).setNeutralButton("清空随机筛选", (d,n) -> {
                    activity.db.prefs.edit().remove(key).apply();
                    activity.randomFiltersChanged();
                }).show();
    }
    private void mode(LinearLayout panel, String title, String field) {
        Switch toggle = new Switch(activity);
        toggle.setText(title);
        toggle.setChecked(selection.optBoolean(field));
        toggle.setOnCheckedChangeListener((view, checked) -> { Data.set(selection, field, checked); save(); });
        panel.addView(toggle);
        ui.space(panel, 10);
    }
    private void list(LinearLayout panel, String title, String field, LinkedHashMap<String,String> options) {
        TextView button = ui.button(title + " · " + Data.list(selection, field).size(), Ui.MINT, Ui.TEXT, () -> {});
        panel.addView(button);
        ui.space(panel, 7);
        button.setOnClickListener(v -> {
            if (options.isEmpty()) { ui.toast("此项暂无可选内容"); return; }
            List<String> values = new ArrayList<>(options.keySet());
            Set<String> checked = new LinkedHashSet<>(Data.list(selection, field));
            boolean[] selected = new boolean[values.size()];
            for (int i = 0; i < values.size(); i++) selected[i] = checked.contains(values.get(i));
            new AlertDialog.Builder(activity).setTitle("随机模式 · " + title)
                    .setMultiChoiceItems(options.values().toArray(new String[0]), selected, (d,n,on) -> selected[n] = on)
                    .setNegativeButton("取消", null).setPositiveButton("应用", (d,n) -> {
                        for (int i = 0; i < values.size(); i++)
                            if (selected[i]) checked.add(values.get(i)); else checked.remove(values.get(i));
                        Data.set(selection, field, new JSONArray(checked));
                        button.setText(title + " · " + checked.size());
                        save();
                    }).show();
        });
    }
    private void save() {
        activity.db.prefs.edit().putString(key, selection.toString()).apply();
        activity.randomFiltersChanged();
    }
}
