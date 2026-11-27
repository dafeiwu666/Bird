package cn.birdlibrary.app;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int PICK = 11, IMPORT_PACK = 12, EXPORT_PACK = 13, EXPORT_FILE = 14, REPLACE_FILE = 15,
            PICK_TREE = 16, EXPORT_CSV = 17, PICK_BACKGROUND = 18;
    private static final int UNFILED = 1, UNTAGGED = 2, TRASH = 6;
    private static final String[] VIEWS = {"全部", "未分类", "未标签", "高评分", "重复文件", "相似图片", "回收站"};
    private static final String[] ORDERS = {"↓ 添加时间", "↑ 添加时间", "名称", "评分", "文件大小", "最近编辑", "随机"};
    Data db;
    Ui ui;
    Appearance appearance;
    Organizer organizer;
    String library;
    String folder = "", tag = "", smart = "", query = "";
    JSONArray filters = new JSONArray();
    boolean anyFilters;
    int view, order;
    private LinearLayout root;
    private FrameLayout content;
    private ImageView backgroundLayer;
    private LinearLayout selectionBar;
    private Dialog drawer;
    private ScrollView drawerScroll;
    private String drawerSection = "";
    private boolean shuffle;
    private boolean tagsPage, returnToTags;
    String tagManagerGroup = "";
    private TagManager tagManager;
    private GalleryMasonry masonry;
    private FrameLayout gridFrame;
    private View empty;
    private List<JSONObject> displayed = new ArrayList<>();
    final Set<String> selected = new LinkedHashSet<>();
    final Set<String> unlocked = new HashSet<>();
    private Set<String> pendingExport;
    private String pendingFile;
    private boolean registered;
    private int randomSeed = new Random().nextInt();
    private final android.util.LruCache<String, Bitmap> thumbs = new android.util.LruCache<String, Bitmap>(20 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getByteCount(); }
    };
    private final java.util.concurrent.ExecutorService previews = Executors.newFixedThreadPool(2);
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refresh(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        db = Data.get(this);
        appearance = new Appearance(this, db.prefs);
        ui.appearance = appearance;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        getWindow().getDecorView().setSystemUiVisibility(0);
        library = db.active();
        organizer = new Organizer(this);
        order = db.prefs.getInt("order", 0);
        if (state != null) {
            view = state.getInt("view");
            folder = state.getString("folder", "");
            tag = state.getString("tag", "");
            smart = state.getString("smart", "");
            query = state.getString("query", "");
            tagsPage = state.getBoolean("tagsPage");
            returnToTags = state.getBoolean("returnToTags");
            tagManagerGroup = state.getString("tagManagerGroup", "");
            pendingFile = state.getString("pendingFile");
            ArrayList<String> exported = state.getStringArrayList("pendingExport");
            if (exported != null) pendingExport = new LinkedHashSet<>(exported);
        }
        shuffle = db.prefs.getBoolean("shuffle_mode", false);
        render();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("view", view);
        state.putString("folder", folder);
        state.putString("tag", tag);
        state.putString("smart", smart);
        state.putString("query", query);
        state.putBoolean("tagsPage", tagsPage);
        state.putBoolean("returnToTags", returnToTags);
        state.putString("tagManagerGroup", tagManagerGroup);
        state.putString("pendingFile", pendingFile);
        if (pendingExport != null) state.putStringArrayList("pendingExport", new ArrayList<>(pendingExport));
    }
    @Override protected void onResume() {
        super.onResume();
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, new IntentFilter(Data.CHANGE), Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, new IntentFilter(Data.CHANGE));
        registered = true;
        refresh();
    }
    @Override protected void onPause() {
        if (registered) { unregisterReceiver(receiver); registered = false; }
        super.onPause();
    }
    @Override protected void onDestroy() { previews.shutdownNow(); super.onDestroy(); }

    void render() {
        closeDrawer();
        tagManager = null;
        masonry = null;
        gridFrame = null;
        empty = null;
        root = ui.column();
        setContentView(root);
        content = new FrameLayout(this);
        ui.grow(root, content);
        backgroundLayer = new ImageView(this);
        backgroundLayer.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backgroundLayer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        content.addView(backgroundLayer, new FrameLayout.LayoutParams(-1, -1));
        applyAppearance();
        if (tagsPage) { showTagManager(); return; }
        assets();
        FrameLayout toggle = new FrameLayout(this);
        toggle.setBackground(ui.bg(Ui.MINT, 22, Ui.LINE));
        toggle.setContentDescription("打开工具栏");
        toggle.setFocusable(true);
        toggle.setOnClickListener(v -> showDrawer(""));
        FrameLayout.LayoutParams icon = new FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER);
        toggle.addView(new Mark(this, "sliders", ui.color(Ui.ACCENT)), icon);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.TOP | Gravity.START);
        position.setMargins(ui.dp(10), ui.dp(10), 0, 0);
        content.addView(toggle, position);
    }
    private void applyAppearance() {
        root.setBackgroundColor(appearance.background());
        appearance.bind(backgroundLayer);
        getWindow().setStatusBarColor(ui.color(Ui.BG));
        getWindow().setNavigationBarColor(ui.color(Ui.BG));
    }
    private void showTagManager() {
        LinearLayout page = ui.column();
        page.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(7));
        content.addView(page, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bar = ui.row();
        bar.setBackground(ui.bg(Ui.PAPER, 12, 0));
        TextView back = ui.button("‹", Ui.PAPER, Ui.ACCENT, () -> { tagsPage = false; render(); });
        back.setContentDescription("返回素材库");
        bar.addView(back);
        ui.grow(bar, ui.text("标签管理", 17, Ui.TEXT, true));
        TextView add = ui.button("＋", Ui.PAPER, Ui.ACCENT, organizer::newTag);
        add.setContentDescription("新建标签");
        bar.addView(add);
        page.addView(bar);
        ui.space(page, 7);
        tagManager = new TagManager(this, page);
    }
    void openTag(String name) {
        scope("", name, "");
        returnToTags = true;
    }
    private void closeDrawer() {
        if (drawer != null) { drawer.dismiss(); drawer = null; drawerScroll = null; }
    }
    private void showDrawer(String screen) {
        boolean opening = drawer == null || !drawer.isShowing();
        if (opening) {
            drawer = new Dialog(this, R.style.BirdDrawer);
            drawerScroll = new ScrollView(this);
            drawerScroll.setFillViewport(true);
            drawer.setContentView(drawerScroll);
        }
        int position = !opening && screen.equals("settings") == drawerSection.equals("settings")
                ? drawerScroll.getScrollY() : 0;
        drawerSection = screen;
        float zoom = appearance.percent(Appearance.DRAWER) / 100f;
        LinearLayout panel;
        ui.scale = zoom;
        try { panel = drawerPanel(screen); }
        finally { ui.scale = 1f; }
        drawerScroll.setBackgroundColor(ui.color(Ui.PAPER));
        drawerScroll.removeAllViews();
        drawerScroll.addView(panel);
        ScrollView scroll = drawerScroll;
        scroll.post(() -> scroll.scrollTo(0, position));
        if (opening) drawer.show();
        Window window = drawer.getWindow();
        int width = getResources().getConfiguration().screenWidthDp;
        window.setGravity(Gravity.START | Gravity.TOP);
        window.setLayout(ui.dp(Math.min(324 * zoom, width - 28)), -1);
        window.setDimAmount(.56f);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    }
    private LinearLayout drawerPanel(String screen) {
        LinearLayout panel = ui.column();
        panel.setPadding(ui.dp(14), ui.dp(13), ui.dp(14), ui.dp(14));
        panel.setBackgroundColor(ui.color(Ui.PAPER));
        LinearLayout top = ui.row();
        ui.grow(top, ui.text(screen.equals("settings") ? "设置与互导" : "素材库", 18, Ui.TEXT, true));
        top.addView(ui.button(screen.equals("settings") ? "返回" : "关闭", Ui.MINT, Ui.ACCENT,
                () -> { if (screen.equals("settings")) showDrawer(""); else closeDrawer(); }));
        panel.addView(top);
        ui.space(panel, 10);
        if (screen.equals("settings")) settings(panel);
        else drawerControls(panel);
        return panel;
    }
    private void drawerControls(LinearLayout panel) {
        LinearLayout layout = ui.row();
        ui.grow(layout, ui.text("布局方式", 14, Ui.TEXT, true));
        boolean responsive = db.prefs.getBoolean("responsive_layout", false);
        for (int i = 0; i < 2; i++) {
            boolean useRows = i == 1;
            layout.addView(ui.button(useRows ? "自适应" : "瀑布流", useRows == responsive ? Ui.BLUE : Ui.MINT, Ui.TEXT,
                    () -> { db.prefs.edit().putBoolean("responsive_layout", useRows).apply(); updateGrid(); showDrawer(drawerSection); }));
        }
        panel.addView(layout);
        ui.space(panel, 8);
        ui.option(panel, "排序方式", ORDERS[Math.min(order, ORDERS.length-1)], () -> ui.choose("排序方式", ORDERS, choice -> {
            order = choice; db.prefs.edit().putInt("order", order).apply(); updateGrid(); showDrawer(drawerSection);
        }), null);
        Set<String> locked = organizer.lockedIds();
        Set<String> known = folderIds();
        int[] counts = new int[VIEWS.length];
        for (JSONObject item : db.all(library, "item")) {
            if (!Collections.disjoint(locked, Data.list(item, "folders"))) continue;
            if (item.optBoolean("trashed")) counts[TRASH]++;
            else {
                counts[0]++;
                if (matchesQuickView(item, UNFILED, known)) counts[UNFILED]++;
                if (matchesQuickView(item, UNTAGGED, known)) counts[UNTAGGED]++;
            }
        }
        for (int target : new int[]{0, UNFILED, UNTAGGED}) drawerView(panel, target, counts[target]);
        panel.addView(ui.compact("标签管理", Integer.toString(organizer.tagEntries(Collections.emptyList()).size()), false,
                () -> { tagsPage = true; returnToTags = false; tagManagerGroup = ""; render(); }, null));
        drawerView(panel, TRASH, counts[TRASH]);
        ui.space(panel, 7);
        Switch random = new Switch(this);
        random.setText("随机模式");
        random.setTextColor(ui.color(Ui.TEXT));
        random.setTextSize(14 * ui.scale);
        random.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        random.setMinHeight(ui.dp(48));
        random.setChecked(shuffle);
        random.setOnCheckedChangeListener((button, checked) -> {
            shuffle = checked;
            if (checked) randomSeed = new Random().nextInt();
            db.prefs.edit().putBoolean("shuffle_mode", checked).apply();
            selected.clear();
            updateGrid();
            if (masonry != null) masonry.scrollTo(0, 0);
            showDrawer("");
        });
        panel.addView(random);
        ui.space(panel, 8);
        if (shuffle) {
            ui.option(panel, "随机筛选", "标签组、标签与文件夹", () -> new RandomScope(this).show(), null);
            ui.option(panel, "重新随机", "", () -> { randomSeed = new Random().nextInt(); updateGrid(); masonry.scrollTo(0, 0); closeDrawer(); }, null);
        }
        expand(panel, "标签", "tags", organizer::newTagMenu);
        if (drawerSection.equals("tags")) organizer.tags(panel);
        expand(panel, "文件夹", "folders", organizer::newGrouping);
        if (drawerSection.equals("folders")) organizer.folders(panel);
        ui.option(panel, "搜索", query, this::searchDialog, null);
        ui.option(panel, "筛选规则", "", () -> organizer.rulesDialog(null), null);
        ui.option(panel, "素材范围", VIEWS[view], () -> ui.choose("素材范围", VIEWS, this::showView), null);
        ui.option(panel, "手动导入与互导", "", () -> { closeDrawer(); addOptions(); }, null);
        ui.option(panel, "设置", "", () -> showDrawer("settings"), null);
    }
    private Set<String> folderIds() {
        Set<String> known = new HashSet<>();
        for (JSONObject row : organizer.records("folder")) known.add(row.optString("id"));
        return known;
    }
    private boolean matchesQuickView(JSONObject item, int kind, Set<String> known) {
        if (kind != UNFILED && kind != UNTAGGED) return true;
        if (!item.optString("mime").startsWith("image/")) return false;
        return kind == UNFILED ? Collections.disjoint(known, Data.list(item, "folders")) : Data.list(item, "tags").isEmpty();
    }
    private void drawerView(LinearLayout panel, int target, int count) {
        panel.addView(ui.compact(VIEWS[target], Integer.toString(count),
                !shuffle && view == target && folder.isEmpty() && tag.isEmpty() && smart.isEmpty(),
                () -> showView(target), null));
    }
    private void showView(int target) {
        shuffle = false;
        db.prefs.edit().putBoolean("shuffle_mode", false).apply();
        resetScope();
        tagsPage = false;
        returnToTags = false;
        selected.clear();
        view = target;
        render();
    }
    private void expand(LinearLayout panel, String label, String key, Runnable add) {
        LinearLayout line = ui.row();
        line.setBackground(ui.bg(Ui.BG, 13, Ui.LINE));
        TextView disclosure = ui.button((drawerSection.equals(key) ? "▾  " : "›  ") + label, Ui.BG, Ui.TEXT,
                () -> showDrawer(drawerSection.equals(key) ? "" : key));
        disclosure.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ui.grow(line, disclosure);
        TextView plus = ui.button("＋", Ui.MINT, Ui.ACCENT, add);
        plus.setContentDescription("新建" + label);
        LinearLayout.LayoutParams addButton = new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48));
        addButton.setMarginStart(ui.dp(6));
        line.addView(plus, addButton);
        panel.addView(line);
        ui.space(panel, 8);
    }
    private void searchDialog() {
        LinearLayout form = ui.dialogPanel();
        EditText input = ui.field(form, "搜索素材、标签或网址", query, InputType.TYPE_CLASS_TEXT);
        ui.alert().setTitle("搜索").setView(form).setNegativeButton("取消", null)
                .setPositiveButton("应用", (d,n) -> { query = Ui.value(input); closeDrawer(); updateGrid(); }).show();
    }
    void resetScope() {
        folder = ""; tag = ""; smart = ""; query = ""; view = 0; filters = new JSONArray(); anyFilters = false;
    }
    void scope(String folder, String tag, String smart) {
        shuffle = false;
        db.prefs.edit().putBoolean("shuffle_mode", false).apply();
        resetScope();
        tagsPage = false;
        returnToTags = false;
        this.folder = folder; this.tag = tag; this.smart = smart;
        selected.clear();
        render();
    }
    void refresh() {
        if (isFinishing() || isDestroyed() || ui == null) return;
        if (backgroundLayer != null) applyAppearance();
        if (masonry != null) updateGrid();
        if (tagManager != null) tagManager.refresh();
        if (drawer != null && drawer.isShowing()) showDrawer(drawerSection);
    }
    @Override public void onBackPressed() {
        if (!selected.isEmpty()) { selected.clear(); updateGrid(); }
        else if (tagsPage) { tagsPage = false; render(); }
        else if (returnToTags) { resetScope(); returnToTags = false; tagsPage = true; render(); }
        else if (shuffle) { shuffle = false; db.prefs.edit().putBoolean("shuffle_mode", false).apply(); updateGrid(); }
        else if (!folder.isEmpty() || !tag.isEmpty() || !smart.isEmpty() || view != 0 || !query.isEmpty()) {
            resetScope(); render();
        } else super.onBackPressed();
    }
    private void assets() {
        LinearLayout column = ui.column();
        content.addView(column, new FrameLayout.LayoutParams(-1, -1));
        selectionBar = ui.row();
        selectionBar.setPadding(ui.dp(61), 0, ui.dp(10), 0);
        column.addView(selectionBar);
        gridFrame = new FrameLayout(this);
        ui.grow(column, gridFrame);
        masonry = new GalleryMasonry(this, ui, new GalleryMasonry.Cells() {
            @Override public View bind(int position, View recycled, int pictureHeight) {
                Card card = recycled instanceof Card ? (Card) recycled : new Card();
                card.bind(displayed.get(position));
                card.picture.getLayoutParams().height = Math.max(1, pictureHeight);
                return card;
            }
            @Override public void open(int position) { openItem(position); }
            @Override public void select(int position) { if (position < displayed.size()) toggle(displayed.get(position).optString("id")); }
        });
        gridFrame.addView(masonry, new FrameLayout.LayoutParams(-1, -1));
        updateGrid();
    }
    private int columns() {
        float target = 153f * appearance.percent(Appearance.WALL) / 100f;
        return Math.max(1, Math.min(10, (int) (getResources().getConfiguration().screenWidthDp / target)));
    }
    void randomFiltersChanged() { randomSeed = new Random().nextInt(); updateGrid(); masonry.scrollTo(0, 0); }
    private void openItem(int position) {
        if (position >= displayed.size()) return;
        JSONObject item = displayed.get(position);
        if (!selected.isEmpty()) toggle(item.optString("id"));
        else new Preview(this, item).showImages(displayed);
    }
    private void toggle(String id) { if (!selected.add(id)) selected.remove(id); updateGrid(); }
    private void updateGrid() {
        if (gridFrame == null) return;
        List<JSONObject> all = db.all(library, "item");
        Set<String> known = view == UNFILED ? folderIds() : Collections.emptySet();
        Set<String> locked = organizer.lockedIds();
        List<JSONObject> accessible = new ArrayList<>();
        for (JSONObject item : all) {
            boolean visible = true;
            for (String id : Data.list(item, "folders")) if (locked.contains(id)) { visible = false; break; }
            if (visible) accessible.add(item);
        }
        Set<String> matches = view == 4 || view == 5 ? duplicates(accessible, view == 5) : Collections.emptySet();
        JSONObject smartFolder = smart.isEmpty() ? null : db.find(library, "smart", smart);
        List<JSONObject> items = new ArrayList<>();
        RandomScope random = shuffle ? new RandomScope(this) : null;
        for (JSONObject item : accessible) {
            if (random != null) {
                if (!item.optBoolean("trashed") && random.matches(item)) items.add(item);
                continue;
            }
            if (item.optBoolean("trashed") != (view == TRASH)) continue;
            if (!folder.isEmpty() && !Data.list(item, "folders").contains(folder)) continue;
            if (!tag.isEmpty() && !Rules.matches(item, "tag", tag)) continue;
            if (smartFolder != null && !Rules.matches(item, smartFolder.optJSONArray("rules"), smartFolder.optBoolean("any"))) continue;
            if (!matchesQuickView(item, view, known)) continue;
            if (view == 3 && item.optInt("rating") < 4) continue;
            if ((view == 4 || view == 5) && !matches.contains(item.optString("id"))) continue;
            if (!Rules.matches(item, "query", query) || !Rules.matches(item, filters, anyFilters)) continue;
            items.add(item);
        }
        if (shuffle) Collections.shuffle(items, new Random(randomSeed));
        else if (view == 4) items.sort(Comparator.comparing(item -> item.optString("sha256")));
        else if (order == 6) items.sort(Comparator.comparingInt(item -> (randomSeed + item.optString("id")).hashCode()));
        else {
            Comparator<JSONObject> comparator;
            switch (order) {
                case 1: comparator = Comparator.comparingLong(o -> o.optLong("created")); break;
                case 2: comparator = Comparator.comparing(o -> Data.fold(o.optString("name"))); break;
                case 3: comparator = Comparator.<JSONObject>comparingInt(o -> o.optInt("rating")).reversed(); break;
                case 4: comparator = Comparator.<JSONObject>comparingLong(o -> o.optLong("size")).reversed(); break;
                case 5: comparator = Comparator.<JSONObject>comparingLong(o -> o.optLong("modified")).reversed(); break;
                default: comparator = Comparator.<JSONObject>comparingLong(o -> o.optLong("created")).reversed();
            }
            items.sort(comparator);
        }
        displayed = items;
        Set<String> visibleIds = new HashSet<>();
        for (JSONObject item : displayed) visibleIds.add(item.optString("id"));
        selected.retainAll(visibleIds);
        masonry.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        masonry.showItems(items, columns(), db.prefs.getBoolean("responsive_layout", false));
        if (empty != null) { gridFrame.removeView(empty); empty = null; }
        if (items.isEmpty()) showEmpty();
        showSelection();
    }
    private Set<String> duplicates(List<JSONObject> items, boolean visual) {
        Set<String> results = new HashSet<>();
        if (!visual) {
            Map<String, String> hashes = new HashMap<>();
            for (JSONObject item : items) {
                String hash = item.optString("sha256");
                if (hash.isEmpty() || item.optBoolean("trashed")) continue;
                String id = item.optString("id");
                String first = hashes.putIfAbsent(hash, id);
                if (first != null) { results.add(first); results.add(id); }
            }
            return results;
        }
        Map<Integer, List<Integer>> buckets = new HashMap<>();
        List<Long> hashes = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (JSONObject item : items) {
            if (!item.has("visualHash") || item.optBoolean("trashed")) continue;
            long hash;
            try { hash = Long.parseUnsignedLong(item.optString("visualHash"), 16); } catch (NumberFormatException error) { continue; }
            String id = item.optString("id");
            for (int chunk = 0; chunk < 8; chunk++) {
                int bucket = chunk * 256 + (int) ((hash >>> (chunk * 8)) & 255);
                List<Integer> prior = buckets.computeIfAbsent(bucket, key -> new ArrayList<>());
                for (int index = prior.size() - 1; index >= 0; index--) {
                    int candidate = prior.get(index);
                    if (Long.bitCount(hashes.get(candidate) ^ hash) <= 7) {
                        results.add(ids.get(candidate));
                        results.add(id);
                        if (hashes.get(candidate) == hash) break;
                    }
                }
                prior.add(ids.size());
            }
            hashes.add(hash); ids.add(id);
        }
        return results;
    }
    private void showEmpty() {
        LinearLayout panel = ui.column();
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(ui.dp(15), ui.dp(20), ui.dp(15), ui.dp(20));
        panel.setBackground(ui.bg(Ui.PAPER, 24, Ui.LINE));
        Mark art = new Mark(this, "empty", Ui.ACCENT);
        panel.addView(art, new LinearLayout.LayoutParams(ui.dp(104), ui.dp(88)));
        ui.space(panel, 5);
        boolean filtered = shuffle || view != 0 || !query.isEmpty() || filters.length() > 0 || !tag.isEmpty() || !smart.isEmpty() || !folder.isEmpty();
        TextView heading = ui.text(view == 6 ? "回收站是空的" : filtered ? "没有符合条件的素材" : "收藏第一份素材", 21, Ui.TEXT, true);
        heading.setGravity(Gravity.CENTER);
        panel.addView(heading);
        if (!filtered) {
            ui.space(panel, 7);
            TextView description = ui.text("从文件导入，或在其他应用里分享给 Bird", 13, Ui.SUB, false);
            description.setGravity(Gravity.CENTER);
            panel.addView(description);
            ui.space(panel, 15);
            panel.addView(ui.button("选择文件", Ui.BLUE, 0xffffffff, this::pickFiles));
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        lp.setMargins(ui.dp(21), ui.dp(10), ui.dp(21), ui.dp(12));
        gridFrame.addView(panel, lp);
        empty = panel;
    }
    private void showSelection() {
        selectionBar.removeAllViews();
        if (selected.isEmpty()) {
            if (view != 0 || !folder.isEmpty() || !tag.isEmpty() || !smart.isEmpty()) {
                String label = !folder.isEmpty() ? organizer.folderPath(folder) : !tag.isEmpty() ? "#" + tag : VIEWS[view];
                if (!smart.isEmpty()) {
                    JSONObject record = db.find(library, "smart", smart);
                    if (record != null) label = record.optString("name");
                }
                selectionBar.addView(ui.compact(label, Integer.toString(displayed.size()), true, null, null),
                        new LinearLayout.LayoutParams(-1, ui.dp(42)));
            }
            return;
        }
        ui.grow(selectionBar, ui.text("已选 " + selected.size() + " 项", 13, Ui.ACCENT, true));
        selectionBar.addView(ui.button("全选", Ui.BG, Ui.ACCENT, () -> {
            for (JSONObject item : displayed) selected.add(item.optString("id"));
            updateGrid();
        }));
        selectionBar.addView(ui.button("取消", Ui.BG, Ui.ACCENT, () -> { selected.clear(); updateGrid(); }));
        selectionBar.addView(ui.button("操作", Ui.BLUE, 0xffffffff, this::selectionOptions));
    }
    private void selectionOptions() {
        List<JSONObject> items = new ArrayList<>();
        for (JSONObject item : displayed) if (selected.contains(item.optString("id"))) items.add(item);
        if (view == 6) ui.choose("回收站", new String[]{"恢复", "永久删除"}, index -> {
            if (index == 0) setTrash(items, false);
            else ui.ask("永久删除", "将永久删除所选素材。", "删除", () -> {
                String where = library;
                job("正在删除…", () -> {
                    for (JSONObject item : items) db.purge(where, item);
                    return "已永久删除 " + items.size() + " 项";
                });
                selected.clear();
            });
        });
        else ui.choose("批量操作", new String[]{"添加标签", "移除标签", "添加到文件夹", "设置评分", "运行动作", "导出到 Eagle", "移到回收站"},
                index -> {
                    switch (index) {
                        case 0: organizer.batchTags(items, false); break;
                        case 1: organizer.batchTags(items, true); break;
                        case 2: organizer.pickFolders("添加到文件夹", Collections.emptyList(), ids -> {
                            for (JSONObject item : items) organizer.addFolders(item, ids);
                            saveItems(items);
                        }); break;
                        case 3: ui.choose("设置评分", new String[]{"无评分","★","★★","★★★","★★★★","★★★★★"}, star -> {
                            for (JSONObject item : items) Data.set(item, "rating", star);
                            saveItems(items);
                        }); break;
                        case 4: organizer.runAction(items); break;
                        case 5: exportPack(new LinkedHashSet<>(selected)); break;
                        case 6: setTrash(items, true); break;
                    }
                });
    }
    void setTrash(List<JSONObject> items, boolean state) {
        for (JSONObject item : items) Data.set(item, "trashed", state);
        selected.clear();
        saveItems(items);
        ui.toast(state ? "已移到回收站" : "已恢复");
    }
    void saveItems(List<JSONObject> items) {
        for (JSONObject item : items) Data.set(item, "modified", System.currentTimeMillis());
        db.batch(library, Collections.singletonMap("item", items));
        refresh();
    }
    private void libraries() {
        List<JSONObject> libraries = db.all(Data.DEFAULT, "library");
        List<String> labels = Ui.names(libraries);
        labels.add("＋ 新建素材库");
        labels.add("重命名当前素材库");
        ui.choose("素材库", labels.toArray(new String[0]), index -> {
            if (index < libraries.size()) {
                library = libraries.get(index).optString("id");
                db.setActive(library);
                unlocked.clear();
                resetScope();
                render();
            } else {
                boolean create = index == libraries.size();
                JSONObject active = db.find(Data.DEFAULT, "library", library);
                organizer.promptName(create ? "新建素材库" : "重命名素材库", create ? "" : active.optString("name"), name -> {
                    if (create) { activeLibrary(Data.id(), name); resetScope(); render(); }
                    else { activeLibrary(library, name); render(); }
                });
            }
        });
    }
    private void activeLibrary(String id, String name) {
        db.save(Data.DEFAULT, "library", Data.obj("id", id, "name", name));
        library = id;
        db.setActive(id);
    }
    private void addOptions() {
        ui.choose("导入素材", new String[]{"选择文件", "导入整个文件夹", "导入 Bird / Eagle 交换包"}, choice -> {
            if (choice == 0) pickFiles();
            else if (choice == 1) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_TREE);
            else importPack();
        });
    }
    private void assign(String where, String target, JSONObject item) {
        if (target.isEmpty()) return;
        JSONObject record = db.find(where, "folder", target);
        if (record == null) return;
        Data.set(item, "folders", new JSONArray(Collections.singleton(target)));
        Data.set(item, "tags", new JSONArray(Data.list(record, "autoTags")));
    }
    private Intent document(String action, String type) {
        return new Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType(type);
    }
    private void pickFiles() {
        startActivityForResult(document(Intent.ACTION_OPEN_DOCUMENT, "*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK);
    }
    private void importPack() { startActivityForResult(document(Intent.ACTION_OPEN_DOCUMENT, "*/*"), IMPORT_PACK); }
    private void exportPack(Set<String> ids) {
        Set<String> locked = organizer.lockedIds();
        if (!locked.isEmpty() && ids == null) {
            ids = new LinkedHashSet<>();
            for (JSONObject item : db.all(library, "item"))
                if (!item.optBoolean("trashed") && Collections.disjoint(locked, Data.list(item, "folders"))) ids.add(item.optString("id"));
            if (ids.isEmpty()) { ui.toast("当前没有可导出的已解锁素材"); return; }
        }
        pendingExport = ids;
        String date = new java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(new Date());
        startActivityForResult(document(Intent.ACTION_CREATE_DOCUMENT, "application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, "Bird-" + date + ".birdpack"), EXPORT_PACK);
    }
    void exportFile(JSONObject item) {
        pendingFile = item.optString("id");
        startActivityForResult(document(Intent.ACTION_CREATE_DOCUMENT, item.optString("mime", "application/octet-stream"))
                .putExtra(Intent.EXTRA_TITLE, Data.fileName(item)), EXPORT_FILE);
    }
    void replaceFile(JSONObject item) {
        pendingFile = item.optString("id");
        startActivityForResult(document(Intent.ACTION_OPEN_DOCUMENT, "*/*"), REPLACE_FILE);
    }
    @Override protected void onActivityResult(int code, int result, Intent intent) {
        super.onActivityResult(code, result, intent);
        if (result != RESULT_OK || intent == null) return;
        String where = library, destination = folder;
        Uri uri = intent.getData();
        if (uri != null && code == PICK_BACKGROUND) {
            job("正在处理背景图…", () -> { appearance.importImage(uri); return "背景图已应用"; });
        } else if (code == PICK) {
            List<Uri> sources = Intake.streams(intent);
            job("正在导入文件…", () -> {
                int count = 0;
                List<String> errors = new ArrayList<>();
                for (Uri source : sources) try {
                    JSONObject item = Intake.file(db, source, "", "", "本地文件", "", null);
                    assign(where, destination, item);
                    db.save(where, "item", item);
                    count++;
                } catch (Exception error) { errors.add(Intake.displayName(this, source)); }
                return "已导入 " + count + " 项" + (errors.isEmpty() ? "" : "，失败 " + errors.size() + " 项：" + errors.get(0));
            });
        } else if (uri != null && code == PICK_TREE) {
            job("正在导入整个文件夹…", () -> DirectoryImport.read(db, where, destination, uri));
        } else if (uri != null && code == EXPORT_CSV) {
            Set<String> locked = organizer.lockedIds();
            job("正在导出素材清单…", () -> {
                try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new IOException("无法写入 CSV");
                    return DirectoryImport.writeCsv(db, where, locked, output);
                }
            });
        } else if (uri != null && code == IMPORT_PACK) job("正在导入交换包…", () -> Transfer.read(db, where, uri));
        else if (uri != null && code == EXPORT_PACK) {
            Set<String> ids = pendingExport;
            pendingExport = null;
            job("正在导出交换包…", () -> { Transfer.write(db, where, uri, ids); return "交换包已保存"; });
        } else if (uri != null && (code == EXPORT_FILE || code == REPLACE_FILE)) {
            String id = pendingFile;
            pendingFile = null;
            JSONObject item = id == null ? null : db.find(where, "item", id);
            if (item == null) return;
            if (code == EXPORT_FILE) job("正在保存原件…", () -> {
                try (InputStream input = new FileInputStream(db.file(item));
                     OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new IOException("无法保存原件");
                    Data.copy(input, output, Data.MAX_FILE, null);
                }
                return "原件已保存";
            }); else job("正在更换原件…", () -> {
                JSONObject incoming = Intake.file(db, uri, "", "", "", "", null);
                for (String key : new String[]{"ext","mime","sha256","size","width","height","duration","palette","visualHash"}) {
                    item.remove(key);
                    if (incoming.has(key)) Data.set(item, key, incoming.opt(key));
                }
                Data.set(item, "modified", System.currentTimeMillis());
                db.save(where, "item", item);
                return "原件已更换";
            });
        }
    }
    interface Job { String run() throws Exception; }
    void job(String message, Job worker) {
        AlertDialog progress = ui.alert().setMessage(message).setCancelable(false).show();
        Data.IO.execute(() -> {
            String status;
            try { status = worker.run(); db.changed(); }
            catch (Exception error) { status = "操作失败：" + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()); }
            String feedback = status;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                refresh();
                ui.alert().setMessage(feedback).setPositiveButton("好", null).show();
            });
        });
    }
    private void settings(LinearLayout panel) {
        section(panel, "外观");
        appearanceScale(panel, "主页图片缩放", Appearance.WALL, 60, 180);
        appearanceScale(panel, "工具栏缩放", Appearance.DRAWER, 75, 125);
        ui.option(panel, "界面颜色", String.format(Locale.ROOT, "#%06X", appearance.background() & 0xffffff), this::chooseColor, null);
        ui.option(panel, "背景图", appearance.hasImage() ? "已设置" : "选择图片", this::chooseBackground, null);
        appearanceScale(panel, "背景图透明度", Appearance.OPACITY, 0, 100);
        section(panel, "分享与图库匹配");
        ui.option(panel, "照片读取权限", GalleryCapture.allowed(this) ? "已授权" : "允许读取分享时间窗口内的图片", () ->
                requestPermissions(new String[]{GalleryCapture.permission()}, 81), null);
        shareWindow(panel, "before", "分享前 · 最后一张");
        shareWindow(panel, "after", "分享后 · 第一张");
        section(panel, "Eagle 互导与素材库");
        ui.option(panel, "导入交换包", "Bird / Eagle .birdpack", () -> { closeDrawer(); importPack(); }, null);
        ui.option(panel, "导出交换包", "导出当前库", () -> { closeDrawer(); exportPack(null); }, null);
        ui.option(panel, "导出素材清单", "保存为 CSV", () ->
                startActivityForResult(document(Intent.ACTION_CREATE_DOCUMENT, "text/csv").putExtra(Intent.EXTRA_TITLE, "Bird 素材清单.csv"), EXPORT_CSV), null);
        ui.option(panel, "管理素材库", "创建、切换或重命名", this::libraries, null);
        section(panel, "Bird " + ReleaseUpdates.installed(this).versionName);
        ui.option(panel, "检查更新", "从 GitHub Releases 检查", () -> ReleaseUpdates.check(this), null);
    }
    private void appearanceScale(LinearLayout panel, String label, String key, int min, int max) {
        ui.option(panel, label, appearance.percent(key) + "%", () -> {
            LinearLayout body = ui.dialogPanel();
            TextView value = ui.text(appearance.percent(key) + "%", 21, Ui.ACCENT, true);
            body.addView(value);
            SeekBar slider = new SeekBar(this);
            slider.setContentDescription(label);
            slider.setMax(max - min);
            slider.setProgress(appearance.percent(key) - min);
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    value.setText((progress + min) + "%");
                    if (Appearance.OPACITY.equals(key)) backgroundLayer.setAlpha((progress + min) / 100f);
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {}
            });
            body.addView(slider);
            if (Appearance.OPACITY.equals(key)) body.addView(ui.text("0% 隐藏图片，100% 完整显示", 12, Ui.SUB, false));
            AlertDialog dialog = ui.alert().setTitle(label).setView(body)
                    .setNegativeButton("取消", null).setNeutralButton("默认", (d,n) -> {
                        storeScale(key, Appearance.OPACITY.equals(key) ? 32 : 100);
                    }).setPositiveButton("保存", (d,n) -> storeScale(key, slider.getProgress() + min)).create();
            dialog.setOnDismissListener(d -> applyAppearance());
            dialog.show();
        }, null);
    }
    private void storeScale(String key, int number) {
        appearance.setPercent(key, number);
        if (Appearance.WALL.equals(key)) updateGrid();
        showDrawer("settings");
    }
    private void chooseColor() {
        LinearLayout body = ui.dialogPanel();
        EditText code = ui.field(body, "颜色代码（#RRGGBB）", String.format(Locale.ROOT, "#%06X", appearance.background() & 0xffffff),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        LinearLayout swatches = ui.row();
        String[] colors = {"#222637", "#172D50", "#283D37", "#482B42", "#4B3930", "#E5E0D7"};
        for (String hex : colors) {
            TextView sample = ui.button("", Color.parseColor(hex), Ui.TEXT, () -> code.setText(hex));
            sample.setContentDescription(hex);
            sample.setPadding(0, 0, 0, 0);
            ui.grow(swatches, sample);
            ui.space(swatches, 5);
        }
        body.addView(swatches);
        AlertDialog dialog = ui.alert().setTitle("界面颜色").setView(body).setNegativeButton("取消", null)
                .setPositiveButton("保存", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = Ui.value(code);
            if (!value.matches("#?[0-9A-Fa-f]{6}")) { code.setError("请输入 6 位十六进制颜色"); return; }
            appearance.setColor(Color.parseColor(value.startsWith("#") ? value : "#" + value));
            applyAppearance();
            dialog.dismiss();
            showDrawer("settings");
        }));
        dialog.show();
    }
    private void chooseBackground() {
        String[] options = appearance.hasImage() ? new String[]{"更换背景图", "移除背景图"} : new String[]{"选择背景图"};
        ui.choose("背景图", options, choice -> {
            if (choice == 0) startActivityForResult(document(Intent.ACTION_OPEN_DOCUMENT, "image/*"), PICK_BACKGROUND);
            else {
                try { appearance.removeImage(); applyAppearance(); showDrawer("settings"); }
                catch (IOException error) { ui.toast("无法移除背景图"); }
            }
        });
    }
    private void shareWindow(LinearLayout panel, String side, String label) {
        String enabled = "share_" + side, seconds = enabled + "_seconds";
        boolean on = db.prefs.getBoolean(enabled, side.equals("after"));
        Switch toggle = new Switch(this);
        toggle.setText(label);
        toggle.setTextColor(ui.color(Ui.TEXT));
        toggle.setTextSize(14 * ui.scale);
        toggle.setChecked(on);
        toggle.setPadding(ui.dp(10), 0, ui.dp(10), 0);
        toggle.setMinHeight(ui.dp(46));
        toggle.setOnCheckedChangeListener((button, checked) -> db.prefs.edit().putBoolean(enabled, checked).apply());
        panel.addView(toggle);
        ui.option(panel, label + "的时间窗口", GalleryCapture.seconds(db, side) + " 秒", () -> {
            LinearLayout form = ui.dialogPanel();
            EditText input = ui.field(form, "秒（1–1800）", Integer.toString(GalleryCapture.seconds(db, side)), InputType.TYPE_CLASS_NUMBER);
            AlertDialog dialog = ui.alert().setTitle(label).setView(form).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
            dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                try {
                    int value = Integer.parseInt(Ui.value(input));
                    if (value < 1 || value > 1800) throw new NumberFormatException();
                    db.prefs.edit().putInt(seconds, value).apply();
                    dialog.dismiss(); showDrawer("settings");
                } catch (NumberFormatException error) { input.setError("请输入 1 到 1800"); }
            }));
            dialog.show();
        }, null);
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] result) {
        super.onRequestPermissionsResult(code, permissions, result);
        if (code == 81) showDrawer("settings");
    }
    void section(LinearLayout panel, String label) {
        TextView title = ui.text(label, 14, Ui.ACCENT, true);
        title.setPadding(0, ui.dp(8), 0, ui.dp(8));
        panel.addView(title);
    }
    private final class Card extends LinearLayout {
        final FrameLayout picture;
        final ImageView image;
        final TextView glyph, check;
        Card() {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            setPadding(0, 0, 0, 0);
            setClipToOutline(true);
            picture = new FrameLayout(MainActivity.this);
            picture.setBackground(ui.bg(Ui.MINT, 0, 0));
            image = new ImageView(MainActivity.this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            picture.addView(image, new FrameLayout.LayoutParams(-1, -1));
            glyph = ui.text("", 20, Ui.ACCENT, true);
            glyph.setGravity(Gravity.CENTER);
            picture.addView(glyph, new FrameLayout.LayoutParams(-1, -1));
            check = ui.text("✓", 17, 0xffffffff, true);
            check.setGravity(Gravity.CENTER);
            check.setBackground(ui.bg(Ui.ACCENT, 20, 0));
            FrameLayout.LayoutParams label = new FrameLayout.LayoutParams(ui.dp(28), ui.dp(28), Gravity.TOP | Gravity.END);
            label.setMargins(0, ui.dp(7), ui.dp(7), 0);
            picture.addView(check, label);
            addView(picture, new LinearLayout.LayoutParams(-1, ui.dp(118)));
        }
        void bind(JSONObject item) {
            boolean chosen = selected.contains(item.optString("id"));
            setBackground(ui.bg(Ui.PAPER, 11, 0));
            check.setVisibility(chosen ? VISIBLE : GONE);
            picture.getLayoutParams().height = ui.dp(columns() == 1 ? 210 : columns() >= 3 ? 94 : 127);
            String title = item.optString("name", "未命名");
            String ext = item.optString("ext", "").toUpperCase(Locale.ROOT);
            String type = ext.isEmpty() ? "文件" : ext;
            setContentDescription(title + "，" + type + (chosen ? "，已选" : ""));
            image.setImageDrawable(null);
            glyph.setText("URL".equals(type) ? "↗" : type);
            glyph.setVisibility(VISIBLE);
            File file = db.file(item);
            String mime = item.optString("mime");
            String key = file == null ? "" : file.getName() + ":" + mime;
            image.setTag(key);
            if (file == null || !(mime.startsWith("image/") || mime.startsWith("video/") || mime.equals("application/pdf"))) return;
            Bitmap cached = thumbs.get(key);
            if (cached != null) { showThumb(cached); return; }
            previews.execute(() -> {
                Bitmap bitmap = Preview.thumbnail(file, mime, 260);
                if (bitmap == null) return;
                thumbs.put(key, bitmap);
                runOnUiThread(() -> { if (key.equals(image.getTag())) showThumb(bitmap); });
            });
        }
        private void showThumb(Bitmap bitmap) { image.setImageBitmap(bitmap); glyph.setVisibility(GONE); }
    }
    static final class Mark extends View {
        final String type;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int ink;
        Mark(Context context, String type, int ink) { super(context); this.type = type; this.ink = ink; }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            paint.setColor(ink);
            if ("empty".equals(type)) {
                c.save();
                c.scale(getWidth() / 104f, getHeight() / 88f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Ui.MINT);
                c.drawCircle(51, 43, 40, paint);
                c.save(); c.rotate(-14, 49, 43);
                paint.setColor(0xff5d76ac); c.drawRoundRect(22, 17, 74, 65, 7, 7, paint); c.restore();
                c.save(); c.rotate(11, 58, 45);
                paint.setColor(Ui.PAPER); c.drawRoundRect(35, 23, 85, 66, 7, 7, paint);
                paint.setColor(Ui.ACCENT); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.4f);
                c.drawRoundRect(35, 23, 85, 66, 7, 7, paint);
                paint.setStyle(Paint.Style.FILL); paint.setColor(Ui.LIME); c.drawCircle(69, 37, 4.7f, paint);
                Path hill = new Path(); hill.moveTo(41, 59); hill.lineTo(52, 44); hill.lineTo(61, 52); hill.lineTo(69, 46);
                hill.lineTo(79, 59); hill.close(); paint.setColor(Ui.ACCENT); c.drawPath(hill, paint);
                c.restore(); c.restore(); return;
            }
            c.save(); c.scale(getWidth() / 24f, getHeight() / 24f);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.7f); paint.setStrokeJoin(Paint.Join.ROUND); paint.setStrokeCap(Paint.Cap.ROUND);
            switch (type) {
                case "grid":
                    for (int y = 4; y < 20; y += 9) for (int x = 4; x < 20; x += 9)
                        c.drawRoundRect(x, y, x + 6, y + 6, 1.4f, 1.4f, paint);
                    break;
                case "folders":
                    Path folder = new Path(); folder.moveTo(3, 7); folder.lineTo(3, 19); folder.lineTo(21, 19);
                    folder.lineTo(21, 8); folder.lineTo(12, 8); folder.lineTo(10, 5); folder.lineTo(5, 5); folder.close();
                    c.drawPath(folder, paint); break;
                case "tag":
                    Path tag = new Path(); tag.moveTo(4, 4); tag.lineTo(12, 4); tag.lineTo(21, 13); tag.lineTo(13, 21);
                    tag.lineTo(4, 12); tag.close(); c.drawPath(tag, paint); c.drawCircle(9, 9, 1.1f, paint); break;
                case "sliders":
                    for (int y = 6; y <= 18; y += 6) {
                        int x = y == 12 ? 14 : 8;
                        c.drawLine(3, y, x - 2, y, paint); c.drawLine(x + 2, y, 21, y, paint); c.drawCircle(x, y, 2, paint);
                    } break;
                default:
                    c.drawCircle(10.5f, 10.5f, 5.8f, paint); c.drawLine(15.1f, 15.1f, 20, 20, paint);
            }
            c.restore();
        }
    }
}
