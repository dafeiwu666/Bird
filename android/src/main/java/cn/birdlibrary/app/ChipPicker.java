package cn.birdlibrary.app;

import android.app.*;
import android.content.Context;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;

final class ChipPicker {
    static final class Entry {
        final String id, label, parent, path;
        Entry(String id, String label, String parent, String path) {
            this.id = id; this.label = label; this.parent = parent; this.path = path;
        }
    }
    private final MainActivity activity;
    private final Ui ui;
    private final String title;
    private final List<Entry> entries;
    private final Set<String> chosen;
    private final boolean folders, single, addTags;
    private final Consumer<List<String>> completed;
    private final Map<String, Entry> byId = new HashMap<>();
    private final Set<String> branch = new HashSet<>();
    private String parent = "";
    private EditText search;
    private Flow flow;
    private TextView crumb, count;
    private ScrollView scroll;

    ChipPicker(MainActivity activity, String title, List<Entry> entries, List<String> current,
               boolean folders, boolean single, boolean addTags, Consumer<List<String>> completed) {
        this.activity = activity;
        ui = activity.ui;
        this.title = title;
        this.entries = new ArrayList<>(entries);
        chosen = new LinkedHashSet<>(current);
        this.folders = folders;
        this.single = single;
        this.addTags = addTags;
        this.completed = completed;
        for (Entry entry : entries) {
            byId.put(entry.id, entry);
            if (!entry.parent.isEmpty()) branch.add(entry.parent);
        }
    }
    void show() {
        LinearLayout body = ui.dialogPanel();
        search = new EditText(activity);
        search.setSingleLine(true);
        search.setHint(folders ? "搜索文件夹或路径" : "搜索标签");
        search.setContentDescription(folders ? "搜索文件夹" : "搜索标签");
        body.addView(search);
        if (folders) {
            crumb = ui.button("根目录", Ui.MINT, Ui.TEXT, () -> {
                Entry current = parent.isEmpty() ? null : byId.get(parent);
                parent = current == null ? "" : current.parent;
                search.setText("");
                refresh(true);
            });
            body.addView(crumb);
        }
        flow = new Flow(activity, ui.dp(7), folders && single);
        int maxHeight = ui.dp(Math.min(360, Math.max(100, activity.getResources().getConfiguration().screenHeightDp / 2 - 75)));
        scroll = new ScrollView(activity) {
            @Override protected void onMeasure(int width, int height) {
                int allowed = MeasureSpec.getMode(height) == MeasureSpec.UNSPECIFIED ? maxHeight
                        : Math.min(maxHeight, MeasureSpec.getSize(height));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(allowed, MeasureSpec.AT_MOST));
            }
        };
        scroll.setFillViewport(false);
        scroll.addView(flow);
        body.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        count = ui.text("", 13, Ui.SUB, false);
        body.addView(count);
        if (addTags) body.addView(ui.button("＋ 新标签", Ui.MINT, Ui.ACCENT, this::createTag));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int length, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { refresh(true); }
            @Override public void afterTextChanged(Editable value) {}
        });
        body.setFocusableInTouchMode(true);
        body.requestFocus();
        AlertDialog dialog = ui.alert().setTitle(title).setView(body)
                .setNegativeButton("取消", null)
                .setPositiveButton("完成", (d,n) -> completed.accept(new ArrayList<>(chosen))).create();
        if (dialog.getWindow() != null)
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        refresh(false);
        dialog.show();
    }
    private void createTag() {
        activity.organizer.promptName("新标签", "", name -> {
            for (Entry entry : entries) if (Data.fold(entry.id).equals(Data.fold(name))) {
                chosen.add(entry.id); search.setText(""); refresh(true); return;
            }
            entries.add(new Entry(name, name, "", name));
            entries.sort(Comparator.comparing(entry -> Data.fold(entry.label)));
            chosen.add(name); search.setText(""); refresh(true);
        });
    }
    private void refresh(boolean top) {
        String needle = Data.fold(Ui.value(search));
        flow.removeAllViews();
        if (crumb != null) {
            Entry current = parent.isEmpty() ? null : byId.get(parent);
            crumb.setVisibility(needle.isEmpty() ? View.VISIBLE : View.GONE);
            crumb.setText(current == null ? "根目录" : "‹ " + current.path);
            crumb.setEnabled(current != null);
        }
        for (Entry entry : entries) {
            if (needle.isEmpty() ? folders && !entry.parent.equals(parent)
                    : !Data.fold(entry.path).contains(needle)) continue;
            flow.addView(chip(entry, !needle.isEmpty()));
        }
        if (flow.getChildCount() == 0) flow.addView(ui.text("没有匹配项", 14, Ui.SUB, false));
        count.setText("已选 " + chosen.size() + " 项");
        if (top) scroll.scrollTo(0, 0);
    }
    private View chip(Entry entry, boolean fullPath) {
        LinearLayout cell = ui.row();
        boolean selected = chosen.contains(entry.id);
        cell.setBackground(ui.bg(selected ? Ui.MINT : Ui.PAPER, 16, selected ? Ui.ACCENT : Ui.LINE));
        TextView tag = ui.text(entry.id.isEmpty() ? "素材库根目录" : fullPath ? entry.path : entry.label,
                14, selected ? Ui.ACCENT : Ui.TEXT, selected);
        tag.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        tag.setMaxWidth(ui.dp(225));
        tag.setSingleLine(true);
        tag.setMinHeight(ui.dp(44));
        tag.setEllipsize(TextUtils.TruncateAt.END);
        tag.setGravity(Gravity.CENTER_VERTICAL);
        tag.setSelected(selected);
        tag.setFocusable(true);
        tag.setOnClickListener(v -> {
            if (single) {
                chosen.clear();
                chosen.add(entry.id);
            } else if (!chosen.add(entry.id)) chosen.remove(entry.id);
            refresh(false);
        });
        if (folders && single) cell.addView(tag, new LinearLayout.LayoutParams(0, ui.dp(44), 1));
        else cell.addView(tag);
        if (folders && branch.contains(entry.id)) {
            TextView more = ui.button("›", Ui.BG, Ui.ACCENT, () -> {
                parent = entry.id;
                search.setText("");
                refresh(true);
            });
            more.setContentDescription("打开子文件夹 " + entry.label);
            more.setPadding(0, 0, 0, 0);
            cell.addView(more, new LinearLayout.LayoutParams(ui.dp(42), ui.dp(44)));
        }
        return cell;
    }
    private static final class Flow extends ViewGroup {
        private final int gap;
        private final boolean onePerRow;
        private final List<android.graphics.Rect> cells = new ArrayList<>();
        Flow(Context context, int gap, boolean onePerRow) { super(context); this.gap = gap; this.onePerRow = onePerRow; }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec), x = 0, y = 0, row = 0;
            cells.clear();
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                v.measure(MeasureSpec.makeMeasureSpec(width, onePerRow ? MeasureSpec.EXACTLY : MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
                if (x > 0 && (onePerRow || x + w > width)) { x = 0; y += row + gap; row = 0; }
                cells.add(new android.graphics.Rect(x, y, x + w, y + h));
                x += w + gap;
                row = Math.max(row, h);
            }
            setMeasuredDimension(width, resolveSize(y + row, heightSpec));
        }
        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            for (int i = 0; i < getChildCount(); i++) {
                android.graphics.Rect cell = cells.get(i);
                getChildAt(i).layout(cell.left, cell.top, cell.right, cell.bottom);
            }
        }
    }
}
