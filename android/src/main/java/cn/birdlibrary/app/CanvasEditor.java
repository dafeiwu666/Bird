package cn.birdlibrary.app;

import android.app.*;
import android.content.Intent;
import android.graphics.PointF;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.File;
import java.util.*;

public final class CanvasEditor extends Activity {
    private static final int PICK = 31, PICK_LIBRARY = 32;
    Ui ui;
    private Data db;
    private String library;
    private CanvasStore store;
    private final List<CanvasLayer> layers = new ArrayList<>();
    private final Set<String> lockedFolders = new HashSet<>();
    private final Set<CanvasLayer> selected = new LinkedHashSet<>();
    private final Set<String> unlockedFolders = new HashSet<>();
    private PictureCanvas stage;
    private TextView status;
    private TextView[] tools;
    private SeekBar slider;
    private int tool;
    private boolean busy, syncingSlider;

    static boolean canEdit(Data db, JSONObject item) {
        if (item == null || item.optBoolean("trashed")) return false;
        String mime = item.optString("mime");
        if (!mime.startsWith("image/") || mime.equals("image/svg+xml")) return false;
        File file = db.file(item);
        return file != null && file.isFile();
    }
    static boolean hasDraft(Data db, String library) {
        return !db.prefs.getString(CanvasStore.key(library), "").isEmpty();
    }
    static void open(MainActivity activity, String library, Collection<String> selected) {
        Intent intent = new Intent(activity, CanvasEditor.class).putExtra("library", library);
        intent.putStringArrayListExtra("items", new ArrayList<>(selected));
        intent.putStringArrayListExtra(MainActivity.CANVAS_UNLOCKED, new ArrayList<>(activity.unlocked));
        activity.startActivity(intent);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        db = Data.get(this);
        ui = new Ui(this);
        ui.appearance = new Appearance(this, db.prefs);
        library = getIntent().getStringExtra("library");
        if (library == null || !library.matches("[a-zA-Z0-9_-]+")) { finish(); return; }
        store = new CanvasStore(db, library);
        List<String> unlocked = state == null ? getIntent().getStringArrayListExtra(MainActivity.CANVAS_UNLOCKED)
                : state.getStringArrayList(MainActivity.CANVAS_UNLOCKED);
        if (unlocked != null) unlockedFolders.addAll(unlocked);
        refreshLocks();
        List<String> initial = getIntent().getStringArrayListExtra("items");
        if (state != null) {
            if (!restore(state.getString("canvas", ""))) return;
        } else if (initial != null && !initial.isEmpty()) {
            List<CanvasLayer> opened = new ArrayList<>();
            for (String id : initial) {
                JSONObject record = db.find(library, "item", id);
                if (accessible(record)) opened.add(new CanvasLayer(record, ""));
            }
            arrange(opened);
        } else if (!store.draft().isEmpty() && !restore(store.draft())) return;
        build();
    }
    private void refreshLocks() {
        lockedFolders.clear();
        lockedFolders.addAll(Organizer.lockedIds(db.all(library, "folder"), unlockedFolders));
    }
    private boolean accessible(JSONObject item) {
        return canEdit(db, item) && Collections.disjoint(Data.list(item, "folders"), lockedFolders);
    }
    private boolean restore(String json) {
        try {
            JSONObject scene = new JSONObject(json);
            if (scene.optInt("version") != 1) throw new JSONException("version");
            List<String> chosen = Data.list(scene, "selectedLayers");
            if (chosen.isEmpty() && !scene.optString("selected").isEmpty()) chosen.add(scene.optString("selected"));
            for (JSONObject item : Data.objects(scene.optJSONArray("layers"))) {
                CanvasLayer layer = CanvasLayer.read(item);
                if (layer == null) continue;
                JSONObject latest = layer.sourceId().isEmpty() ? null : db.find(library, "item", layer.sourceId());
                if (!Collections.disjoint(Data.list(layer.source, "folders"), lockedFolders)
                        || latest != null && !Collections.disjoint(Data.list(latest, "folders"), lockedFolders)) {
                    ui.toast("请先解锁草稿中的素材文件夹");
                    finish();
                    return false;
                }
                layers.add(layer);
                if (chosen.contains(layer.id)) selected.add(layer);
            }
            tool = Math.max(0, Math.min(ImageTone.COUNT - 1, scene.optInt("tool")));
            return true;
        } catch (JSONException failure) {
            ui.toast("无法读取画布草稿");
            finish();
            return false;
        }
    }
    private String snapshot() {
        JSONArray serialized = new JSONArray();
        for (CanvasLayer layer : layers) serialized.put(layer.json());
        JSONArray chosen = new JSONArray();
        for (CanvasLayer layer : selected) chosen.put(layer.id);
        return Data.obj("version", 1, "layers", serialized, "tool", tool, "selectedLayers", chosen).toString();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (store != null) state.putString("canvas", snapshot());
        state.putStringArrayList(MainActivity.CANVAS_UNLOCKED, new ArrayList<>(unlockedFolders));
    }

    private void build() {
        Window window = getWindow();
        window.setStatusBarColor(ui.color(Ui.BG));
        window.setNavigationBarColor(ui.color(Ui.BG));
        LinearLayout root = ui.column();
        root.setBackgroundColor(ui.color(Ui.BG));
        setContentView(root);
        LinearLayout top = ui.row();
        top.setPadding(ui.dp(5), ui.dp(4), ui.dp(5), ui.dp(5));
        header(top, "复原", this::reset);
        header(top, "保存", this::savePrompt);
        header(top, "复制", this::duplicate);
        header(top, "添加", this::chooseAdd);
        header(top, "删除", this::deletePrompt);
        header(top, "关闭", this::closePrompt);
        root.addView(top);

        FrameLayout center = new FrameLayout(this);
        center.setBackgroundColor(0xff111622);
        stage = new PictureCanvas(this, store, layers);
        center.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        TextView compare = ui.button("◧  对比", Ui.MINT, Ui.TEXT, () -> {});
        compare.setContentDescription("按住对比原图");
        compare.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                if (!busy && !layers.isEmpty()) { stage.compare(true); view.setPressed(true); }
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                stage.compare(false);
                view.setPressed(false);
            }
            return true;
        });
        FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.RIGHT);
        bounds.setMargins(0, 0, ui.dp(12), ui.dp(10));
        center.addView(compare, bounds);
        ui.grow(root, center);

        LinearLayout adjust = ui.column();
        adjust.setPadding(ui.dp(11), ui.dp(7), ui.dp(11), ui.dp(4));
        adjust.setBackgroundColor(ui.color(Ui.PAPER));
        status = ui.text("", 13, Ui.TEXT, true);
        status.setSingleLine(true);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        adjust.addView(status);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout options = ui.row();
        tools = new TextView[ImageTone.COUNT];
        for (int i = 0; i < tools.length; i++) {
            int index = i;
            TextView button = ui.button(ImageTone.LABELS[i], Ui.PAPER, Ui.TEXT, () -> {
                tool = index;
                refreshControls();
            });
            tools[i] = button;
            button.setTextSize(13);
            options.addView(button);
            ui.space(options, 4);
        }
        scroll.addView(options);
        adjust.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        slider = new SeekBar(this);
        slider.setMax(200);
        slider.setSplitTrack(false);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser || syncingSlider || busy) return;
                for (CanvasLayer layer : targets()) {
                    if (layer.tone[tool] == progress - 100) continue;
                    layer.tone[tool] = progress - 100;
                    layer.revision++;
                }
                updateStatus(progress - 100, false);
                stage.invalidate();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        adjust.addView(slider, new LinearLayout.LayoutParams(-1, ui.dp(43)));
        root.addView(adjust);
        refreshControls();
    }
    private void header(LinearLayout top, String title, Runnable next) {
        TextView button = ui.button(title, Ui.PAPER, Ui.TEXT, () -> { if (!busy) next.run(); });
        button.setPadding(0, 0, 0, 0);
        button.setTextSize(13);
        top.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        if (!"关闭".equals(title)) ui.space(top, 3);
    }
    boolean isSelected(CanvasLayer layer) { return selected.contains(layer); }
    boolean hasSelection() { return !selected.isEmpty(); }
    boolean isBusy() { return busy; }
    List<CanvasLayer> targets() {
        return new ArrayList<>(selected.isEmpty() ? layers : selected);
    }
    void select(CanvasLayer layer) {
        selected.clear();
        if (layer != null) selected.add(layer);
        refreshControls();
    }
    void toggleSelection(CanvasLayer layer) {
        if (!selected.add(layer)) selected.remove(layer);
        refreshControls();
    }
    private void refreshControls() {
        List<CanvasLayer> target = targets();
        int value = target.isEmpty() ? 0 : target.get(0).tone[tool];
        boolean mixed = false;
        for (CanvasLayer layer : target) if (layer.tone[tool] != value) mixed = true;
        syncingSlider = true;
        slider.setEnabled(!target.isEmpty() && !busy);
        slider.setContentDescription(ImageTone.LABELS[tool]);
        slider.setProgress(mixed ? 100 : value + 100);
        syncingSlider = false;
        updateStatus(value, mixed);
        for (int i = 0; i < tools.length; i++) {
            tools[i].setBackground(ui.bg(i == tool ? Ui.LIME : Ui.PAPER, 12, 0));
            tools[i].setTextColor(ui.color(i == tool ? Ui.ACCENT : Ui.TEXT));
            tools[i].setSelected(i == tool);
        }
        stage.invalidate();
    }
    private void updateStatus(int value, boolean mixed) {
        String scope = selected.isEmpty() ? "全部 " + layers.size() + " 张"
                : selected.size() == 1 ? selected.iterator().next().name() : "已选 " + selected.size() + " 张";
        String number = mixed ? "混合" : value > 0 ? "+" + value : Integer.toString(value);
        status.setText(scope + "  ·  " + ImageTone.LABELS[tool] + " " + number);
    }
    private void arrange(List<CanvasLayer> added) {
        int count = added.size();
        if (count == 0) return;
        int columns = count > 8 ? 3 : count > 1 || !layers.isEmpty() ? 2 : 1;
        int rows = (count + columns - 1) / columns;
        float spacing = .91f / columns;
        float start = 0;
        if (!layers.isEmpty()) {
            for (CanvasLayer layer : layers)
                start = Math.max(start, layer.y + layer.size * layer.zoom / 2f);
            start += .12f + spacing * rows / 2f;
        }
        for (int i = 0; i < count; i++) {
            int inRow = Math.min(columns, count - i / columns * columns);
            float x = (i % columns - (inRow - 1) / 2f) * spacing;
            float y = start + (i / columns - (rows - 1) / 2f) * spacing;
            added.get(i).locate(x, y, count == 1 && layers.isEmpty() ? .83f : spacing * .90f);
        }
        layers.addAll(added);
    }
    private void reset() {
        for (CanvasLayer layer : targets()) layer.reset();
        refreshControls();
    }
    private void duplicate() {
        List<CanvasLayer> target = targets();
        if (target.isEmpty()) return;
        List<CanvasLayer> copies = new ArrayList<>();
        PointF offset = stage.copyOffset(target);
        for (CanvasLayer layer : target) copies.add(layer.copy(offset.x, offset.y));
        layers.addAll(copies);
        if (!selected.isEmpty()) {
            selected.clear();
            selected.addAll(copies);
        }
        refreshControls();
    }
    private void deletePrompt() {
        List<CanvasLayer> target = targets();
        if (target.isEmpty()) return;
        ui.ask("删除画布图层", "从画布移除 " + target.size() + " 张图片？素材库中的原图会保留。", "删除", () -> {
            layers.removeAll(target);
            selected.removeAll(target);
            refreshControls();
        });
    }
    private void chooseAdd() {
        ui.choose("添加图片", new String[]{"从 Bird 素材库选择", "从相册或文件选择"}, index -> {
            if (index == 0) chooseLibraryImages();
            else startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK);
        });
    }
    private void chooseLibraryImages() {
        Intent picker = new Intent(this, MainActivity.class).putExtra(MainActivity.CANVAS_LIBRARY, library);
        picker.putStringArrayListExtra(MainActivity.CANVAS_UNLOCKED, new ArrayList<>(unlockedFolders));
        startActivityForResult(picker, PICK_LIBRARY);
    }
    @Override protected void onActivityResult(int code, int result, Intent intent) {
        super.onActivityResult(code, result, intent);
        if (result != RESULT_OK || intent == null) return;
        if (code == PICK_LIBRARY) {
            List<String> ids = intent.getStringArrayListExtra(MainActivity.CANVAS_ITEMS);
            List<String> unlocked = intent.getStringArrayListExtra(MainActivity.CANVAS_UNLOCKED);
            if (unlocked != null) {
                unlockedFolders.clear();
                unlockedFolders.addAll(unlocked);
            }
            refreshLocks();
            List<CanvasLayer> added = new ArrayList<>();
            if (ids != null) for (String id : ids) {
                JSONObject item = db.find(library, "item", id);
                if (accessible(item)) added.add(new CanvasLayer(item, ""));
            }
            arrange(added);
            refreshControls();
            return;
        }
        if (code != PICK) return;
        List<Uri> sources = Intake.streams(intent);
        if (sources.isEmpty()) return;
        AlertDialog progress = progress("正在添加图片…");
        Data.IO.execute(() -> {
            List<CanvasLayer> added = new ArrayList<>();
            for (Uri uri : sources) {
                try { added.add(store.importImage(uri)); }
                catch (Exception ignored) {}
            }
            runOnUiThread(() -> {
                if (!end(progress)) return;
                arrange(added);
                refreshControls();
                if (added.size() != sources.size()) ui.toast("无法读取 " + (sources.size() - added.size()) + " 张图片");
            });
        });
    }
    private void savePrompt() {
        List<CanvasLayer> target = targets();
        if (target.isEmpty()) return;
        ui.alert().setTitle("保存 " + target.size() + " 张图片")
                .setMessage("覆盖保存会把旧原图移入回收站；无原件或重复来源的图层会另存。")
                .setNegativeButton("取消", null)
                .setNeutralButton("另存", (d, n) -> save(target, false))
                .setPositiveButton("覆盖原图", (d, n) -> save(target, true)).show();
    }
    private void save(List<CanvasLayer> target, boolean overwrite) {
        List<CanvasLayer> copies = new ArrayList<>();
        for (CanvasLayer layer : target) copies.add(CanvasLayer.read(layer.json()));
        AlertDialog progress = progress("正在保存图片…");
        Data.IO.execute(() -> {
            try {
                CanvasStore.Saved results = store.save(copies, overwrite);
                runOnUiThread(() -> {
                    if (!end(progress)) return;
                    for (CanvasLayer layer : layers)
                        if (results.replaced.containsKey(layer.sourceId()))
                            layer.expectedHash = results.replaced.get(layer.sourceId());
                    String message = "已保存 " + results.count + " 张";
                    if (overwrite && results.copies > 0) message += "，其中另存 " + results.copies + " 张";
                    ui.toast(message);
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (end(progress)) ui.alert().setTitle("保存失败").setMessage(failure.getMessage())
                            .setPositiveButton("关闭", null).show();
                });
            }
        });
    }
    private AlertDialog progress(String message) {
        busy = true;
        refreshControls();
        return ui.alert().setMessage(message).setCancelable(false).show();
    }
    private boolean end(AlertDialog progress) {
        if (isFinishing() || isDestroyed()) return false;
        busy = false;
        progress.dismiss();
        refreshControls();
        return true;
    }
    @Override public void onBackPressed() { if (!busy) closePrompt(); }
    private void closePrompt() {
        if (busy) return;
        ui.alert().setTitle("关闭编辑画布").setMessage("下次打开编辑模式时要恢复此画布吗？")
                .setNegativeButton("取消", null)
                .setNeutralButton("不保留", (d, n) -> {
                    store.clearDraft();
                    Data.IO.execute(() -> store.pruneImports(Collections.emptyList()));
                    finish();
                })
                .setPositiveButton("保留草稿", (d, n) -> keepDraft()).show();
    }
    private void keepDraft() {
        String draft = snapshot();
        List<CanvasLayer> saved = new ArrayList<>(layers);
        AlertDialog progress = progress("正在保留画布…");
        Data.IO.execute(() -> {
            try {
                store.saveDraft(draft);
                store.pruneImports(saved);
                runOnUiThread(() -> { if (end(progress)) finish(); });
            } catch (Exception failure) {
                runOnUiThread(() -> { if (end(progress)) ui.toast("无法保留画布草稿"); });
            }
        });
    }
}
