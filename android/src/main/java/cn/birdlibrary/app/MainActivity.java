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
    private static final String PICK_IMAGES = "android.provider.action.PICK_IMAGES";
    private static final int UNFILED = 1, UNTAGGED = 2, TRASH = 6;
    private static final String[] VIEWS = {"全部", "未分类", "未标签", "高评分", "重复文件", "相似图片", "回收站"};
    private static final int MANUAL_ORDER = 7;
    private static final String[] ORDERS = {"↓ 添加时间", "↑ 添加时间", "名称", "评分", "文件大小", "最近编辑", "随机", "手动排序"};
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
    private FrameLayout content, pageHost, page, outgoingPage;
    private Insets safe = Insets.NONE;
    private int keyboardBottom;
    private LinearLayout searchBar;
    private View addButton, editorButton;
    private boolean editingSelection;
    static final String CANVAS_LIBRARY = "canvasPickerLibrary", CANVAS_UNLOCKED = "canvasPickerUnlocked",
            CANVAS_ITEMS = "canvasPickerItems";
    private boolean canvasPicker;
    private FrameLayout previewHost, previewToolbar;
    private LinearLayout previewPanel;
    private TextView previewToggle;
    private boolean previewFromTags, previewSaving;
    private int previewSettingsScroll;
    private ImageView backgroundLayer;
    private LinearLayout selectionBar;
    private EditText searchInput;
    private TextView searchScope, searchCount;
    private boolean updatingSearch;
    private final Handler inputHandler = new Handler(Looper.getMainLooper());
    private final Runnable searchRefresh = () -> { updateGrid(); if (this.masonry != null) this.masonry.scrollTo(0, 0); };
    private FrameLayout handle;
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
    private String emptyMessage;
    private List<JSONObject> displayed = new ArrayList<>();
    final Set<String> selected = new LinkedHashSet<>();
    final Set<String> unlocked = new HashSet<>();
    private Set<String> pendingExport;
    private boolean updateImportedMetadata;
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
        Window window = getWindow();
        window.setDecorFitsSystemWindows(false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setNavigationBarContrastEnforced(false);
        window.getDecorView().getWindowInsetsController().setSystemBarsAppearance(0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        String pickerLibrary = getIntent().getStringExtra(CANVAS_LIBRARY);
        ComponentName caller = getCallingActivity();
        canvasPicker = caller != null && getPackageName().equals(caller.getPackageName())
                && CanvasEditor.class.getName().equals(caller.getClassName())
                && pickerLibrary != null && db.find(Data.DEFAULT, "library", pickerLibrary) != null;
        library = canvasPicker ? pickerLibrary : db.active();
        if (canvasPicker) {
            List<String> sessionUnlocked = getIntent().getStringArrayListExtra(CANVAS_UNLOCKED);
            if (sessionUnlocked != null) unlocked.addAll(sessionUnlocked);
        }
        organizer = new Organizer(this);
        order = Math.max(0, Math.min(ORDERS.length - 1, db.prefs.getInt("order", 0)));
        if (state != null) {
            view = state.getInt("view");
            folder = state.getString("folder", "");
            tag = state.getString("tag", "");
            smart = state.getString("smart", "");
            query = state.getString("query", "");
            try { filters = new JSONArray(state.getString("filters", "[]")); }
            catch (JSONException ignored) {}
            anyFilters = state.getBoolean("anyFilters");
            tagsPage = state.getBoolean("tagsPage");
            returnToTags = state.getBoolean("returnToTags");
            tagManagerGroup = state.getString("tagManagerGroup", "");
            pendingFile = state.getString("pendingFile");
            updateImportedMetadata = state.getBoolean("updateImportedMetadata");
            editingSelection = state.getBoolean("editingSelection");
            ArrayList<String> selection = state.getStringArrayList("selected");
            if (selection != null) selected.addAll(selection);
            ArrayList<String> exported = state.getStringArrayList("pendingExport");
            if (exported != null) pendingExport = new LinkedHashSet<>(exported);
        }
        shuffle = !canvasPicker && db.prefs.getBoolean("shuffle_mode", false);
        if (canvasPicker) editingSelection = true;
        render();
        if (!canvasPicker) root.post(() -> {
            checkFirstLaunchPermission();
            if (state == null) ReleaseUpdates.checkOnLaunch(this);
        });
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("view", view);
        state.putString("folder", folder);
        state.putString("tag", tag);
        state.putString("smart", smart);
        state.putString("query", query);
        state.putString("filters", filters.toString());
        state.putBoolean("anyFilters", anyFilters);
        state.putBoolean("tagsPage", tagsPage);
        state.putBoolean("returnToTags", returnToTags);
        state.putString("tagManagerGroup", tagManagerGroup);
        state.putString("pendingFile", pendingFile);
        state.putBoolean("updateImportedMetadata", updateImportedMetadata);
        state.putBoolean("editingSelection", editingSelection);
        state.putStringArrayList("selected", new ArrayList<>(selected));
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
    @Override protected void onDestroy() { inputHandler.removeCallbacksAndMessages(null); previews.shutdownNow(); super.onDestroy(); }

    void render() {
        if (root == null) {
            root = ui.column();
            root.setFocusableInTouchMode(true);
            setContentView(root);
            content = new FrameLayout(this) {
                private final int[] origin = new int[2];
                @Override public boolean dispatchDragEvent(DragEvent event) {
                    if (masonry != null && event.getLocalState() instanceof PressDrag.Item) {
                        getLocationOnScreen(origin);
                        masonry.trackDrag(event, origin[1]);
                    }
                    return super.dispatchDragEvent(event);
                }
            };
            ui.grow(root, content);
            backgroundLayer = new ImageView(this);
            backgroundLayer.setScaleType(ImageView.ScaleType.CENTER_CROP);
            backgroundLayer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            content.addView(backgroundLayer, new FrameLayout.LayoutParams(-1, -1));
            pageHost = new FrameLayout(this);
            content.addView(pageHost, new FrameLayout.LayoutParams(-1, -1));
            mountHandle();
            content.setOnApplyWindowInsetsListener((v, insets) -> {
                safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                keyboardBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
                pageHost.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, keyboardBottom));
                placeAddButton();
                placeHandle();
                placePreviewChrome();
                return WindowInsets.CONSUMED;
            });
            content.requestApplyInsets();
        }
        if (outgoingPage != null) {
            outgoingPage.animate().cancel();
            pageHost.removeView(outgoingPage);
            outgoingPage = null;
        }
        FrameLayout previous = page;
        if (previous != null) previous.animate().cancel();
        tagManager = null;
        masonry = null;
        gridFrame = null;
        empty = null;
        emptyMessage = null;
        searchBar = null;
        searchInput = null;
        if (addButton != null) content.removeView(addButton);
        addButton = null;
        if (editorButton != null) content.removeView(editorButton);
        editorButton = null;
        page = new FrameLayout(this);
        pageHost.addView(page, new FrameLayout.LayoutParams(-1, -1));
        if (tagsPage) showTagManager();
        else assets();
        if (previous != null && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            FrameLayout incoming = page;
            outgoingPage = previous;
            previous.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            ui.enter(incoming, 5);
            previous.animate().alpha(0f).setDuration(160).withEndAction(() -> {
                pageHost.removeView(previous);
                if (outgoingPage == previous) outgoingPage = null;
            }).start();
        } else if (previous != null) pageHost.removeView(previous);
        applyAppearance();
        placeHandle();
        root.requestFocus();
        updateOpenDrawer();
    }
    private static final int FLOATING_BUTTON_SIZE = 51;

    private void mountHandle() {
        FrameLayout toggle = new FrameLayout(this);
        handle = toggle;
        toggle.setElevation(ui.dp(8));
        toggle.setContentDescription("打开工具栏");
        toggle.setFocusable(true);
        toggle.setOnClickListener(v -> { if (drawer != null && drawer.isShowing()) closeDrawer(); else showDrawer(""); });
        FrameLayout.LayoutParams icon = new FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER);
        toggle.addView(new Mark(this, "sliders", ui.color(Ui.TEXT)), icon);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(ui.dp(FLOATING_BUTTON_SIZE), ui.dp(FLOATING_BUTTON_SIZE), Gravity.TOP | Gravity.LEFT);
        content.addView(toggle, position);
        content.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> placeHandle());
        toggle.setOnTouchListener(new View.OnTouchListener() {
            private float x, y, left, top;
            private boolean dragging;
            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        x = event.getRawX(); y = event.getRawY(); left = toggle.getX(); top = toggle.getY(); dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - x, dy = event.getRawY() - y;
                        if (Math.hypot(dx, dy) > ViewConfiguration.get(MainActivity.this).getScaledTouchSlop()) dragging = true;
                        if (dragging) moveHandle(left + dx, top + dy);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (dragging) {
                            Rect limits = handleLimits();
                            appearance.setPosition(Appearance.HANDLE_X, (toggle.getX() - limits.left) / Math.max(1, limits.width()));
                            appearance.setPosition(Appearance.HANDLE_Y, (toggle.getY() - limits.top) / Math.max(1, limits.height()));
                        } else toggle.performClick();
                        return true;
                    case MotionEvent.ACTION_CANCEL: placeHandle(); return true;
                    default: return true;
                }
            }
        });
    }
    private Rect handleLimits() {
        int size = ui.dp(FLOATING_BUTTON_SIZE), edge = ui.dp(8);
        int left = safe.left + edge;
        int top = safe.top + edge + (searchBar == null ? 0 : ui.dp(48));
        return new Rect(left, top, Math.max(left, content.getWidth() - safe.right - edge - size),
                Math.max(top, content.getHeight() - safe.bottom - edge - size));
    }
    private void moveHandle(float x, float y) {
        Rect limits = handleLimits();
        x = clamp(x, limits.left, limits.right);
        y = clamp(y, limits.top, limits.bottom);
        if (addButton != null) {
            int size = ui.dp(FLOATING_BUTTON_SIZE), gap = ui.dp(6);
            float left = content.getWidth() - safe.right - ui.dp(65);
            float top = content.getHeight() - safe.bottom - ui.dp(126);
            float allowedX = left - gap - size, allowedY = top - gap - size;
            if (x > allowedX && y > allowedY) {
                if (x - allowedX < y - allowedY && allowedX >= limits.left) x = allowedX;
                else y = Math.max(allowedY, limits.top);
            }
        }
        handle.setX(x);
        handle.setY(y);
    }
    private void placeHandle() {
        Rect limits = handleLimits();
        moveHandle(limits.left + limits.width() * appearance.position(Appearance.HANDLE_X, 0),
                limits.top + limits.height() * appearance.position(Appearance.HANDLE_Y, 0));
        handle.setVisibility(keyboardBottom > safe.bottom ? View.GONE : View.VISIBLE);
    }
    private static float clamp(float value, float min, float max) { return Math.max(min, Math.min(max, value)); }
    private void applyAppearance() {
        root.setBackgroundColor(appearance.background());
        appearance.bind(backgroundLayer);
        int toolbarOpacity = appearance.percent(Appearance.TOOLBAR_OPACITY);
        handle.setBackground(ui.bgAlpha(Ui.MINT, 26, Ui.LINE, toolbarOpacity));
        if (addButton != null) addButton.setBackground(ui.bgAlpha(Ui.MINT, 26, Ui.LINE, toolbarOpacity));
        if (searchBar != null) searchBar.setBackground(ui.bgAlpha(Ui.PAPER, 14, Ui.LINE,
                appearance.percent(Appearance.SEARCH_OPACITY)));
        if (editorButton != null) editorButton.setBackground(ui.bgAlpha(Ui.MINT, 26, Ui.LINE, toolbarOpacity));
        if (searchScope != null) searchScope.setTextColor(ui.color(Ui.ACCENT));
        if (empty != null) empty.setBackground(ui.bg(Ui.PAPER, 24, Ui.LINE));
    }
    private void mountAddButton() {
        TextView button = ui.button("＋", Ui.MINT, Ui.TEXT, this::addOptions);
        button.setTextSize(27);
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription("导入素材");
        button.setElevation(ui.dp(9));
        addButton = button;
        content.addView(button, new FrameLayout.LayoutParams(ui.dp(FLOATING_BUTTON_SIZE), ui.dp(FLOATING_BUTTON_SIZE), Gravity.BOTTOM | Gravity.RIGHT));
        FrameLayout brush = new FrameLayout(this);
        brush.setFocusable(true);
        brush.setElevation(ui.dp(9));
        brush.setContentDescription("编辑模式");
        brush.setOnClickListener(v -> beginEditor());
        brush.addView(new Mark(this, "brush", ui.color(Ui.TEXT)),
                new FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER));
        editorButton = brush;
        content.addView(brush, new FrameLayout.LayoutParams(ui.dp(FLOATING_BUTTON_SIZE), ui.dp(FLOATING_BUTTON_SIZE), Gravity.BOTTOM | Gravity.RIGHT));
        placeAddButton();
    }
    private void placeAddButton() {
        if (addButton == null) return;
        addButton.setTranslationX(-safe.right - ui.dp(14));
        addButton.setTranslationY(-safe.bottom - ui.dp(14));
        int visible = keyboardBottom > safe.bottom || editingSelection || !selected.isEmpty() || view == TRASH ? View.GONE : View.VISIBLE;
        addButton.setVisibility(visible);
        if (editorButton != null) {
            editorButton.setTranslationX(-safe.right - ui.dp(14));
            editorButton.setTranslationY(-safe.bottom - ui.dp(75));
            editorButton.setVisibility(visible);
        }
    }
    private void beginEditor() {
        if (CanvasEditor.hasDraft(db, library)) {
            CanvasEditor.open(this, library, Collections.emptyList());
            return;
        }
        editingSelection = true;
        selected.clear();
        refreshSelection();
    }
    private void showTagManager() {
        LinearLayout page = ui.column();
        page.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(7));
        this.page.addView(page, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bar = ui.row();
        bar.setPadding(ui.dp(6), 0, 0, 0);
        bar.setBackground(ui.bg(Ui.PAPER, 12, 0));
        TextView back = ui.button("‹", Ui.PAPER, Ui.ACCENT, () -> { tagsPage = false; render(); });
        back.setContentDescription("返回素材库");
        bar.addView(back);
        ui.grow(bar, ui.text("标签管理", 17, Ui.TEXT, true));
        TextView add = ui.button("＋", Ui.PAPER, Ui.ACCENT, () -> {});
        add.setOnClickListener(v -> ui.menu(v, new String[]{"新建标签","新建标签组"},
                choice -> { if (choice == 0) organizer.newTag(); else organizer.groupForm(null); }));
        add.setContentDescription("新建标签");
        bar.addView(add);
        page.addView(bar);
        ui.space(page, 7);
        tagManager = new TagManager(this, page);
    }
    void openTag(String name) { openTags(Collections.singletonList(name)); }
    void openTags(List<String> names) {
        if (names.isEmpty()) return;
        shuffle = false;
        if (!canvasPicker) db.prefs.edit().putBoolean("shuffle_mode", false).apply();
        resetScope();
        if (names.size() == 1) tag = names.get(0);
        else for (String name : names) filters.put(Data.obj("field", "tag", "value", name));
        if (!canvasPicker) selected.clear();
        displayGallery();
        returnToTags = true;
    }
    private void closeDrawer() {
        if (drawer != null) { drawer.dismiss(); drawer = null; drawerScroll = null; }
        organizer.clearFolderSelection();
    }
    private void showDrawer(String screen) {
        boolean opening = drawer == null || !drawer.isShowing();
        boolean changedSection = !screen.equals(drawerSection);
        if (opening) {
            drawer = new Dialog(this, R.style.BirdDrawer);
            Dialog opened = drawer;
            drawer.setOnDismissListener(dialog -> {
                if (drawer != opened) return;
                drawer = null;
                drawerScroll = null;
                organizer.clearFolderSelection();
            });
            drawer.getWindow().setWindowAnimations(0);
            drawerScroll = new ScrollView(this);
            drawerScroll.setFillViewport(true);
            drawer.setContentView(drawerScroll);
        }
        int position = !opening && (!changedSection || screen.equals("folders") || drawerSection.equals("folders"))
                ? drawerScroll.getScrollY() : 0;
        drawerSection = screen;
        if (!"folders".equals(screen)) organizer.clearFolderSelection();
        float zoom = appearance.percent(Appearance.DRAWER) / 100f;
        LinearLayout panel;
        ui.scale = zoom;
        try { panel = drawerPanel(screen); }
        finally { ui.scale = 1f; }
        ui.floatingSurface(drawerScroll);
        drawerScroll.removeAllViews();
        drawerScroll.addView(panel);
        ScrollView scroll = drawerScroll;
        scroll.post(() -> scroll.scrollTo(0, position));
        if (opening) drawer.show();
        else if (changedSection) ui.enter(panel, 5);
        Window window = drawer.getWindow();
        Rect bounds = drawerBounds(zoom);
        window.setGravity(Gravity.LEFT | Gravity.TOP);
        WindowManager.LayoutParams attrs = window.getAttributes();
        boolean reposition = opening || attrs.width != bounds.width() || attrs.height != bounds.height();
        attrs.width = bounds.width();
        attrs.height = bounds.height();
        if (reposition) {
            attrs.x = bounds.left;
            attrs.y = bounds.top;
        }
        window.setAttributes(attrs);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.12f);
        if (opening && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            scroll.setPivotX(clamp(handle.getX() + handle.getWidth() / 2f - bounds.left, 0, bounds.width()));
            scroll.setPivotY(clamp(handle.getY() + handle.getHeight() / 2f - bounds.top, 0, bounds.height()));
            scroll.setAlpha(0f);
            scroll.setScaleX(.12f);
            scroll.setScaleY(.12f);
            scroll.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(235)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f)).start();
        }
    }
    private Rect drawerBounds(float zoom) {
        int edge = ui.dp(8);
        int left = safe.left + edge, right = content.getWidth() - safe.right - edge;
        int top = safe.top + edge + (searchBar == null ? 0 : ui.dp(48));
        int bottom = content.getHeight() - safe.bottom - edge;
        int width = Math.max(1, Math.min(ui.dp(264 * zoom), right - left));
        int height = Math.max(1, Math.min(ui.dp(570), bottom - top));
        float centerX = handle.getX() + handle.getWidth() / 2f;
        float centerY = handle.getY() + handle.getHeight() / 2f;
        float x = centerX < (left + right) / 2f ? handle.getX() : handle.getX() + handle.getWidth() - width;
        float y = centerY < (top + bottom) / 2f ? handle.getY() : handle.getY() + handle.getHeight() - height;
        int panelX = Math.round(clamp(x, left, Math.max(left, right - width)));
        int panelY = Math.round(clamp(y, top, Math.max(top, bottom - height)));
        return new Rect(panelX, panelY, panelX + width, panelY + height);
    }
    private LinearLayout drawerPanel(String screen) {
        LinearLayout panel = ui.column();
        panel.setPadding(ui.dp(8), ui.dp(7), ui.dp(8), ui.dp(10));
        LinearLayout top = ui.row();
        TextView title = ui.text(screen.equals("settings") ? "设置" : screen.equals("exchange") ? "Eagle 互导" : "素材库", 16, Ui.TEXT, true);
        ui.grow(top, title);
        dragDrawer(title);
        top.addView(ui.button(screen.equals("settings") || screen.equals("exchange") ? "返回" : "关闭", Ui.MINT, Ui.ACCENT,
                () -> { if (screen.equals("settings") || screen.equals("exchange")) showDrawer(""); else closeDrawer(); }));
        panel.addView(top);
        ui.separator(panel);
        if (screen.equals("settings")) settings(panel);
        else if (screen.equals("exchange")) exchange(panel);
        else drawerControls(panel);
        return panel;
    }
    private void dragDrawer(View title) {
        title.setContentDescription(title instanceof TextView ? ((TextView) title).getText() + "，拖动面板" : "拖动面板");
        title.setOnTouchListener(new View.OnTouchListener() {
            float x, y;
            int initialX, initialY;
            @Override public boolean onTouch(View v, MotionEvent event) {
                if (drawer == null || drawer.getWindow() == null) return false;
                Window window = drawer.getWindow();
                WindowManager.LayoutParams attrs = window.getAttributes();
                int edge = ui.dp(8);
                int left = safe.left + edge, top = handleLimits().top;
                int right = Math.max(left, content.getWidth() - safe.right - edge - attrs.width);
                int bottom = Math.max(top, content.getHeight() - safe.bottom - edge - attrs.height);
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    x = event.getRawX(); y = event.getRawY(); initialX = attrs.x; initialY = attrs.y;
                    v.getParent().requestDisallowInterceptTouchEvent(true); return true;
                }
                if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    attrs.x = (int) clamp(initialX + event.getRawX() - x, left, right);
                    attrs.y = (int) clamp(initialY + event.getRawY() - y, top, bottom);
                    window.setAttributes(attrs); return true;
                }
                return true;
            }
        });
    }
    private void drawerControls(LinearLayout panel) {
        boolean responsive = db.prefs.getBoolean("responsive_layout", false);
        if (!canvasPicker) {
            menuRow(panel, "布局方式", responsive ? "自适应" : "瀑布流", new String[]{"瀑布流", "自适应"}, choice -> {
                db.prefs.edit().putBoolean("responsive_layout", choice == 1).apply();
                displayGallery();
            });
            menuRow(panel, "排序方式", ORDERS[order], ORDERS, choice -> {
                order = choice;
                db.prefs.edit().putInt("order", order).apply();
                displayGallery();
            });
            ui.separator(panel);
        }
        Set<String> locked = organizer.lockedIds(), known = folderIds();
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
        panel.addView(ui.compact("标签管理", Integer.toString(organizer.tagEntries(Collections.emptyList()).size()), tagsPage,
                () -> { if (!tagsPage) tagManagerGroup = ""; tagsPage = true; returnToTags = false;
                    render(); }, null));
        if (!canvasPicker) {
            drawerView(panel, TRASH, counts[TRASH]);
            ui.separator(panel);
            Switch random = new Switch(this);
            random.setText("随机模式");
            random.setTextColor(ui.color(Ui.TEXT));
            random.setTextSize(14 * ui.scale);
            random.setPadding(ui.dp(7), 0, ui.dp(5), 0);
            random.setMinHeight(ui.dp(36));
            random.setChecked(shuffle);
            random.setOnCheckedChangeListener((button, checked) -> {
                shuffle = checked;
                if (checked) randomSeed = new Random().nextInt();
                db.prefs.edit().putBoolean("shuffle_mode", checked).apply();
                selected.clear();
                displayGallery();
            });
            panel.addView(random);
            if (shuffle) {
                row(panel, "随机筛选", "", () -> new RandomScope(this).show());
                row(panel, "重新随机", "", this::randomFiltersChanged);
            }
            ui.separator(panel);
        }
        LinearLayout foldersRow = ui.row();
        LinearLayout disclosure = ui.compact(drawerSection.equals("folders") ? "▾  文件夹" : "›  文件夹", "", false,
                () -> showDrawer(drawerSection.equals("folders") ? "" : "folders"), null);
        PressDrag.drop(disclosure, ui, PressDrag.FOLDER, (item,x,y) -> organizer.dropFolders(item.ids, "", 0));
        ui.grow(foldersRow, disclosure);
        TextView add = ui.button("＋", Ui.PAPER, Ui.ACCENT, () -> {});
        add.setMinHeight(0); add.setPadding(0, 0, 0, 0);
        add.setContentDescription("新建文件夹");
        add.setOnClickListener(v -> organizer.newGrouping(v));
        foldersRow.addView(add, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(36)));
        panel.addView(foldersRow);
        if (drawerSection.equals("folders")) organizer.folders(panel);
        if (canvasPicker) return;
        ui.separator(panel);
        row(panel, "筛选规则", "", () -> organizer.rulesDialog(null));
        menuRow(panel, "素材范围", VIEWS[view], VIEWS, this::showView);
        row(panel, "导入素材", "", this::addOptions);
        row(panel, "Eagle 互导", "", () -> showDrawer("exchange"));
        row(panel, "使用说明", "", () -> HelpPage.show(this));
        row(panel, "更新日志", "", () -> HelpPage.showNotes(this));
        row(panel, "设置", "", () -> showDrawer("settings"));
    }
    private void row(LinearLayout panel, String title, String value, Runnable action) {
        panel.addView(ui.compact(title, value, false, action, null));
    }
    private void menuRow(LinearLayout panel, String title, String value, String[] labels, java.util.function.IntConsumer action) {
        LinearLayout row = ui.compact(title, value, false, null, null);
        row.setOnClickListener(v -> ui.menu(v, labels, action));
        panel.addView(row);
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
        if (!canvasPicker) db.prefs.edit().putBoolean("shuffle_mode", false).apply();
        resetScope();
        returnToTags = false;
        if (!canvasPicker) selected.clear();
        view = target;
        displayGallery();
    }
    void resetScope() {
        folder = ""; tag = ""; smart = ""; query = ""; view = 0; filters = new JSONArray(); anyFilters = false;
    }
    void scope(String folder, String tag, String smart) {
        shuffle = false;
        if (!canvasPicker) db.prefs.edit().putBoolean("shuffle_mode", false).apply();
        resetScope();
        returnToTags = false;
        this.folder = folder; this.tag = tag; this.smart = smart;
        if (!canvasPicker) selected.clear();
        displayGallery();
    }
    void displayGallery() {
        boolean switchPage = tagsPage;
        tagsPage = false;
        if (switchPage || masonry == null) render();
        else {
            syncSearch();
            updateGrid();
            masonry.scrollTo(0, 0);
            placeAddButton();
        }
        updateOpenDrawer();
    }
    void updateOpenDrawer() {
        if (drawer != null && drawer.isShowing()) content.post(() -> {
            if (drawer != null && drawer.isShowing()) showDrawer(drawerSection);
        });
    }
    void refresh() {
        if (isFinishing() || isDestroyed() || ui == null) return;
        if (backgroundLayer != null) applyAppearance();
        if (masonry != null) { syncSearch(); updateGrid(); }
        if (tagManager != null) tagManager.refresh();
        if (drawer != null && drawer.isShowing()) showDrawer(drawerSection);
    }
    @Override public void onBackPressed() {
        if (previewHost != null) { if (!previewSaving) closePreview(); return; }
        if (canvasPicker && (tagsPage || returnToTags)) {
            if (tagsPage) { tagsPage = false; render(); }
            else { resetScope(); returnToTags = false; tagsPage = true; render(); }
            return;
        }
        if (canvasPicker) { finish(); return; }
        if (organizer.clearFolderSelection()) return;
        if (tagManager != null && tagManager.clearSelection()) return;
        if (editingSelection || !selected.isEmpty()) { clearSelection(); }
        else if (tagsPage) { tagsPage = false; render(); }
        else if (returnToTags) { resetScope(); returnToTags = false; tagsPage = true; render(); }
        else if (shuffle) { shuffle = false; db.prefs.edit().putBoolean("shuffle_mode", false).apply(); updateGrid(); }
        else if (!folder.isEmpty() || !tag.isEmpty() || !smart.isEmpty() || view != 0 || !query.isEmpty()) {
            resetScope(); render();
        } else super.onBackPressed();
    }
    private void assets() {
        LinearLayout column = ui.column();
        page.addView(column, new FrameLayout.LayoutParams(-1, -1));
        addSearch(column);
        selectionBar = ui.row();
        selectionBar.setPadding(ui.dp(10), 0, ui.dp(10), 0);
        column.addView(selectionBar);
        gridFrame = new FrameLayout(this);
        ui.grow(column, gridFrame);
        masonry = new GalleryMasonry(this, ui, new GalleryMasonry.Cells() {
            @Override public View bind(int position, View recycled, int pictureHeight) {
                Card card = recycled instanceof Card ? (Card) recycled : new Card();
                JSONObject item = displayed.get(position);
                card.bind(item);
                String id = item.optString("id");
                PressDrag.bind(card, ui, () -> {
                            if (!editingSelection && selected.add(id)) refreshSelection();
                        }, () -> editingSelection ? null : new PressDrag.Item(PressDrag.IMAGE, id, folder, selected),
                        (anchor, x, y) -> { if (!editingSelection) itemMenu(item, anchor, x, y); });
                PressDrag.drop(card, ui, PressDrag.IMAGE,
                        (source, x, y) -> moveImages(source.ids, id, y > card.getHeight() * .5f));
                card.picture.getLayoutParams().height = Math.max(1, pictureHeight);
                return card;
            }
            @Override public void open(int position) { openItem(position); }
        });
        gridFrame.addView(masonry, new FrameLayout.LayoutParams(-1, -1));
        mountAddButton();
        updateGrid();
    }
    private int columns() {
        float target = 153f * appearance.percent(Appearance.WALL) / 100f;
        return Math.max(1, Math.min(14, (int) (getResources().getConfiguration().screenWidthDp / target)));
    }
    private void addSearch(LinearLayout column) {
        LinearLayout bar = ui.row();
        bar.setPadding(ui.dp(7), 0, ui.dp(8), 0);
        searchBar = bar;
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-1, ui.dp(42));
        bounds.setMargins(ui.dp(6), ui.dp(5), ui.dp(6), ui.dp(6));
        column.addView(bar, bounds);
        searchScope = ui.text("", 12, Ui.ACCENT, true);
        searchScope.setMaxWidth(ui.dp(135));
        searchScope.setSingleLine(true);
        searchScope.setEllipsize(TextUtils.TruncateAt.END);
        searchScope.setPadding(0, 0, ui.dp(8), 0);
        searchScope.setOnClickListener(v -> showView(0));
        bar.addView(searchScope);
        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setTextSize(13);
        searchInput.setHint("搜索素材");
        searchInput.setContentDescription("搜索素材");
        searchInput.setHintTextColor(ui.color(Ui.SUB));
        searchInput.setTextColor(ui.color(Ui.TEXT));
        searchInput.setBackgroundColor(Color.TRANSPARENT);
        searchInput.setPadding(0, 0, 0, 0);
        searchInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchInput.setOnEditorActionListener((v,action,event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(v.getWindowToken(), 0);
            v.clearFocus();
            return true;
        });
        ui.grow(bar, searchInput);
        searchCount = ui.text("", 12, Ui.SUB, false);
        bar.addView(searchCount);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (updatingSearch) return;
                query = s.toString().trim();
                inputHandler.removeCallbacks(searchRefresh);
                inputHandler.postDelayed(searchRefresh, 140);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        syncSearch();
    }
    private void syncSearch() {
        if (searchInput == null) return;
        String name = "";
        if (!folder.isEmpty()) name = organizer.folderPath(folder);
        else if (!tag.isEmpty()) name = "#" + tag;
        else if (!smart.isEmpty()) {
            JSONObject rule = db.find(library, "smart", smart);
            if (rule != null) name = rule.optString("name");
        } else if (view != 0) name = VIEWS[view];
        else if (shuffle) name = "随机模式";
        else if (filters.length() > 0) name = filters.length() + " 条筛选规则";
        searchScope.setEllipsize(folder.isEmpty() ? TextUtils.TruncateAt.END : TextUtils.TruncateAt.START);
        searchScope.setVisibility(name.isEmpty() ? View.GONE : View.VISIBLE);
        searchScope.setContentDescription(name.isEmpty() ? null : "清除范围：" + name);
        searchScope.setText(name.isEmpty() ? "" : name + " ×");
        if (!query.equals(searchInput.getText().toString())) {
            updatingSearch = true;
            searchInput.setText(query);
            updatingSearch = false;
        }
    }
    private String imageOrderKey() { return "image_order_" + library; }
    private boolean moveImages(List<String> sources, String target, boolean after) {
        if (sources.isEmpty() || sources.contains(target)) return false;
        List<String> ids = new ArrayList<>();
        for (JSONObject entry : displayed) ids.add(entry.optString("id"));
        if (!ids.containsAll(sources) || !ids.contains(target)) return false;
        Ordering.move(db.prefs, imageOrderKey(), ids, sources, target, after);
        order = MANUAL_ORDER;
        shuffle = false;
        db.prefs.edit().putInt("order", order).putBoolean("shuffle_mode", false).apply();
        inputHandler.post(() -> { syncSearch(); updateGrid(); updateOpenDrawer(); });
        return true;
    }
    private void itemMenu(JSONObject item, View anchor, float x, float y) {
        List<JSONObject> items = new ArrayList<>();
        for (JSONObject entry : displayed) if (selected.contains(entry.optString("id"))) items.add(entry);
        if (items.isEmpty()) return;
        Map<String, Runnable> menu = new LinkedHashMap<>();
        if (view == TRASH) {
            menu.put("恢复", () -> setTrash(items, false));
            menu.put("永久删除", () -> ui.ask("永久删除", "将永久删除所选 " + items.size() + " 项素材。", "删除", () -> {
                String where = library;
                clearSelection();
                job("正在删除…", () -> {
                    for (JSONObject entry : items) db.purge(where, entry);
                    return "已永久删除 " + items.size() + " 项";
                });
            }));
        } else {
            if (items.size() == 1) menu.put("打开素材", () -> new Preview(this, item).showImages(displayed));
            menu.put("添加标签", () -> organizer.batchTags(items, false));
            menu.put("移除标签", () -> organizer.batchTags(items, true));
            menu.put(items.size() == 1 ? "编辑所属文件夹" : "添加到文件夹", () -> {
                List<String> original = items.size() == 1 ? Data.list(item, "folders") : Collections.emptyList();
                organizer.pickFolders(items.size() == 1 ? "编辑所属文件夹" : "添加到文件夹", original, ids -> {
                    for (JSONObject entry : items) {
                        if (items.size() == 1) organizer.replaceFolders(entry, ids);
                        else organizer.addFolders(entry, ids);
                    }
                    saveItems(items);
                });
            });
            menu.put("设置评分", () -> ui.choose("设置评分", new String[]{"无评分", "★", "★★", "★★★", "★★★★", "★★★★★"}, stars -> {
                for (JSONObject entry : items) Data.set(entry, "rating", stars);
                saveItems(items);
            }));
            menu.put("运行动作", () -> organizer.runAction(items));
            Set<String> ids = new LinkedHashSet<>(selected);
            menu.put("导出到 Eagle", () -> exportPack(ids));
            menu.put("移到回收站", () -> setTrash(items, true));
        }
        List<String> choices = new ArrayList<>(menu.keySet());
        ui.menu(anchor, x, y, choices.toArray(new String[0]), index -> menu.get(choices.get(index)).run());
    }
    void randomFiltersChanged() { randomSeed = new Random().nextInt(); updateGrid(); if (masonry != null) masonry.scrollTo(0, 0); }
    private void openItem(int position) {
        if (position >= displayed.size()) return;
        JSONObject item = displayed.get(position);
        if (editingSelection && !CanvasEditor.canEdit(db, item)) { ui.toast("编辑画布支持图片素材"); return; }
        if (editingSelection || !selected.isEmpty()) {
            if (!selected.add(item.optString("id"))) selected.remove(item.optString("id"));
            refreshSelection();
        } else new Preview(this, item).showImages(displayed);
    }
    private void clearSelection() {
        editingSelection = false;
        selected.clear();
        refreshSelection();
    }
    private void refreshSelection() {
        if (masonry == null) return;
        masonry.eachVisible((position, card) -> {
            if (position < displayed.size()) ((Card) card).selection(displayed.get(position));
        });
        showSelection();
        placeAddButton();
    }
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
            if (canvasPicker && !CanvasEditor.canEdit(db, item)) continue;
            if (random != null) {
                if (!item.optBoolean("trashed") && random.matches(item) && Rules.matches(item, "query", query)) items.add(item);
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
        else if (order == MANUAL_ORDER) Ordering.apply(items, Ordering.read(db.prefs, imageOrderKey()), item -> item.optString("id"));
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
        if (searchCount != null) searchCount.setText(Integer.toString(items.size()));
        Set<String> visibleIds = new HashSet<>();
        for (JSONObject item : displayed) visibleIds.add(item.optString("id"));
        if (!canvasPicker) selected.retainAll(visibleIds);
        masonry.showItems(items, columns(), db.prefs.getBoolean("responsive_layout", false));
        String message = items.isEmpty() ? emptyHeading() : null;
        if (!Objects.equals(emptyMessage, message)) {
            if (empty != null) {
                empty.animate().cancel();
                gridFrame.removeView(empty);
                empty = null;
            }
            emptyMessage = message;
            if (message != null) showEmpty(message);
        }
        showSelection();
        placeAddButton();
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
    private String emptyHeading() {
        if (view == TRASH) return "回收站是空的";
        boolean filtered = shuffle || view != 0 || !query.isEmpty() || filters.length() > 0 || !tag.isEmpty() || !smart.isEmpty() || !folder.isEmpty();
        return filtered ? "没有符合条件的素材" : "收藏第一份素材";
    }
    private void showEmpty(String message) {
        LinearLayout panel = ui.column();
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(ui.dp(15), ui.dp(20), ui.dp(15), ui.dp(20));
        panel.setBackground(ui.bg(Ui.PAPER, 24, Ui.LINE));
        Mark art = new Mark(this, "empty", Ui.ACCENT);
        panel.addView(art, new LinearLayout.LayoutParams(ui.dp(104), ui.dp(88)));
        ui.space(panel, 5);
        TextView heading = ui.text(message, 21, Ui.TEXT, true);
        heading.setGravity(Gravity.CENTER);
        panel.addView(heading);
        if ("收藏第一份素材".equals(message)) {
            ui.space(panel, 7);
            TextView description = ui.text("从相册或文件导入，也可从其他应用分享给 Bird", 13, Ui.SUB, false);
            description.setGravity(Gravity.CENTER);
            panel.addView(description);
            ui.space(panel, 15);
            panel.addView(ui.button("导入素材", Ui.BLUE, 0xffffffff, this::addOptions));
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        lp.setMargins(ui.dp(21), ui.dp(10), ui.dp(21), ui.dp(12));
        gridFrame.addView(panel, lp);
        empty = panel;
        ui.enter(panel, 5, 135);
    }
    private void showSelection() {
        selectionBar.removeAllViews();
        if (!editingSelection && selected.isEmpty()) return;
        String label = editingSelection ? "图片 " + selected.size() : "已选 " + selected.size() + " 项";
        ui.grow(selectionBar, ui.text(label, 13, Ui.ACCENT, true));
        selectionBar.addView(ui.button("全选", Ui.BG, Ui.ACCENT, () -> {
            for (JSONObject item : displayed)
                if (!editingSelection || CanvasEditor.canEdit(db, item)) selected.add(item.optString("id"));
            refreshSelection();
        }));
        selectionBar.addView(ui.button("取消", Ui.BG, Ui.ACCENT, canvasPicker ? this::finish : this::clearSelection));
        if (editingSelection) selectionBar.addView(ui.button(canvasPicker ? "添加到画布" : "开始编辑", Ui.BLUE, 0xffffffff, () -> {
            if (selected.isEmpty()) { ui.toast("请选择至少一张图片"); return; }
            ArrayList<String> ids = new ArrayList<>(selected);
            if (canvasPicker) {
                Set<String> locked = organizer.lockedIds();
                ids.removeIf(id -> {
                    JSONObject item = db.find(library, "item", id);
                    return !CanvasEditor.canEdit(db, item) || !Collections.disjoint(locked, Data.list(item, "folders"));
                });
                if (ids.isEmpty()) { ui.toast("没有可添加的图片"); return; }
                Intent result = new Intent();
                result.putStringArrayListExtra(CANVAS_ITEMS, ids);
                result.putStringArrayListExtra(CANVAS_UNLOCKED, new ArrayList<>(unlocked));
                setResult(RESULT_OK, result);
                finish();
            } else {
                clearSelection();
                CanvasEditor.open(this, library, ids);
            }
        }));
    }
    void setTrash(List<JSONObject> items, boolean state) {
        for (JSONObject item : items) Data.set(item, "trashed", state);
        selected.clear();
        saveItems(items);
        ui.toast(state ? "已移到回收站" : "已恢复");
    }
    void saveItems(List<JSONObject> items) {
        db.saveItemDetails(library, items);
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
        ui.choose("导入素材", new String[]{"从相册选择", "从文件选择", "导入整个文件夹"}, choice -> {
            if (choice == 0) pickPhotos();
            else if (choice == 1) pickFiles();
            else startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_TREE);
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
    private void pickPhotos() {
        if (Build.VERSION.SDK_INT >= 33) {
            Intent picker = new Intent(PICK_IMAGES).setType("image/*")
                    .putExtra(android.provider.MediaStore.EXTRA_PICK_IMAGES_MAX,
                            Math.min(100, android.provider.MediaStore.getPickImagesMaxLimit()));
            try { startActivityForResult(picker, PICK); return; }
            catch (ActivityNotFoundException ignored) {}
        }
        startActivityForResult(document(Intent.ACTION_GET_CONTENT, "image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK);
    }
    private void pickFiles() {
        startActivityForResult(document(Intent.ACTION_OPEN_DOCUMENT, "*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK);
    }
    private void importPack() {
        ui.alert().setTitle("导入 Eagle / Bird 交换包")
                .setMessage("更新模式会同步同一素材的名称、链接、备注、标签、评分和批注。两边的原件不同时会保留当前版本。")
                .setNegativeButton("取消", null)
                .setNeutralButton("只导入新素材", (d, n) -> choosePack(false))
                .setPositiveButton("同时更新已有素材", (d, n) -> choosePack(true)).show();
    }
    private void choosePack(boolean merge) {
        updateImportedMetadata = merge;
        startActivityForResult(document(Intent.ACTION_OPEN_DOCUMENT, "*/*"), IMPORT_PACK);
    }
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
            previewBackground(uri);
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
        } else if (uri != null && code == IMPORT_PACK) {
            boolean update = updateImportedMetadata;
            updateImportedMetadata = false;
            job("正在导入交换包…", () -> Transfer.read(db, where, uri, update));
        } else if (uri != null && code == EXPORT_PACK) {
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
                db.replaceAsset(where, item, incoming);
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
        appearanceScale(panel, "主页图片缩放", Appearance.WALL, 25, 350);
        appearanceScale(panel, "工具栏缩放", Appearance.DRAWER, 55, 165);
        appearanceScale(panel, "搜索栏不透明度", Appearance.SEARCH_OPACITY, 15, 100);
        appearanceScale(panel, "工具栏不透明度", Appearance.TOOLBAR_OPACITY, 15, 100);
        row(panel, "界面颜色", String.format(Locale.ROOT, "#%06X", appearance.background() & 0xffffff), this::chooseColor);
        row(panel, "背景图", appearance.hasImage() ? "已设置" : "选择图片", this::chooseBackground);
        appearanceScale(panel, "背景图透明度", Appearance.OPACITY, 0, 100);
        row(panel, "恢复默认外观", "", () -> ui.ask("恢复默认外观", "将重置颜色、背景图、缩放、透明度和工具栏位置。", "恢复默认", () -> {
            try {
                appearance.reset();
                render();
            } catch (IOException error) { ui.toast("无法恢复默认外观"); }
        }));
        ui.separator(panel);
        section(panel, "分享抓图");
        TextView captureHelp = ui.text("发送单个附件时会先收藏原件。开启抓图后，匹配到的照片会替换原件并保留素材信息。两项都开时优先使用分享后的图片，未匹配到才使用分享前的图片。", 13, Ui.SUB, false);
        captureHelp.setPadding(ui.dp(7), ui.dp(2), ui.dp(7), ui.dp(5));
        panel.addView(captureHelp);
        shareWindow(panel, "before", "分享前抓取最后保存的图片");
        shareWindow(panel, "after", "分享后抓取第一张保存的图片");
        section(panel, "素材库");
        row(panel, "导出素材清单", "保存为 CSV", () ->
                startActivityForResult(document(Intent.ACTION_CREATE_DOCUMENT, "text/csv").putExtra(Intent.EXTRA_TITLE, "Bird 素材清单.csv"), EXPORT_CSV));
        row(panel, "管理素材库", "创建、切换或重命名", this::libraries);
        section(panel, "Bird " + ReleaseUpdates.installed(this).versionName);
        row(panel, "检查更新", "从 GitHub Releases 检查", () -> ReleaseUpdates.check(this));
    }
    private void exchange(LinearLayout panel) {
        section(panel, "下载电脑端 Eagle 插件");
        row(panel, "从 Eagle 插件中心下载安装", "桌面 Eagle", () ->
                ui.alert().setTitle("从 Eagle 插件中心安装")
                        .setMessage("在电脑的 Eagle 插件中心搜索 bird-eagle手机电脑互导。插件上架后可直接安装。")
                        .setNegativeButton("关闭", null)
                        .setPositiveButton("打开插件中心", (d, n) -> openPluginPage("https://community-cn.eagle.cool/plugins")).show());
        row(panel, "从 GitHub 下载", "安装包和源码", () ->
                openPluginPage("https://github.com/dafeiwu666/eagle-bird-desktop/releases"));
        ui.separator(panel);
        row(panel, "导入交换包", "Bird / Eagle .birdpack", this::importPack);
        row(panel, "导出交换包", "导出当前库", () -> exportPack(null));
    }
    private void openPluginPage(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (ActivityNotFoundException error) { ui.toast("无法打开浏览器"); }
    }
    private void appearanceScale(LinearLayout panel, String label, String key, int min, int max) {
        row(panel, label, appearance.percent(key) + "%", () -> {
            LinearLayout controls = openPreview(label);
            int original = appearance.percent(key);
            TextView value = ui.text(original + "%", 18, Ui.ACCENT, true);
            controls.addView(value);
            SeekBar slider = new SeekBar(this);
            slider.setContentDescription(label);
            slider.setMax(max - min);
            slider.setProgress(original - min);
            boolean showToolbar = Appearance.DRAWER.equals(key) || Appearance.TOOLBAR_OPACITY.equals(key);
            updateScalePreview(key, original, showToolbar);
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    value.setText((progress + min) + "%");
                    updateScalePreview(key, progress + min, showToolbar);
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {}
            });
            controls.addView(slider);
            LinearLayout actions = previewActions(controls, () -> {
                appearance.setPercent(key, slider.getProgress() + min);
                closePreview();
            });
            actions.addView(ui.button("默认", Ui.PAPER, Ui.ACCENT,
                    () -> slider.setProgress(Appearance.defaultPercent(key) - min)), 1);
        });
    }
    private void updateScalePreview(String key, int value, boolean showToolbar) {
        appearance.previewPercent(key, value);
        applyAppearance();
        if (Appearance.WALL.equals(key)) updateGrid();
        if (showToolbar) showPreviewToolbar();
    }
    private LinearLayout openPreview(String title) {
        previewSettingsScroll = drawerScroll == null ? 0 : drawerScroll.getScrollY();
        closeDrawer();
        previewFromTags = tagsPage;
        if (tagsPage) {
            tagsPage = false;
            render();
        }
        previewHost = new FrameLayout(this);
        previewHost.setClickable(true);
        previewHost.setElevation(ui.dp(24));
        pageHost.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (addButton != null) addButton.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        content.addView(previewHost, new FrameLayout.LayoutParams(-1, -1));
        previewPanel = ui.column();
        previewPanel.setPadding(ui.dp(12), ui.dp(7), ui.dp(12), ui.dp(9));
        ui.floatingSurface(previewPanel);
        previewPanel.setBackground(ui.bg(Ui.PAPER, 17, Ui.LINE));
        previewHost.addView(previewPanel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        previewToggle = ui.button("隐藏控件", Ui.MINT, Ui.ACCENT, () -> {
            boolean showing = previewPanel.getVisibility() == View.VISIBLE;
            if (showing) getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(previewPanel.getWindowToken(), 0);
            previewPanel.setVisibility(showing ? View.GONE : View.VISIBLE);
            previewToggle.setText(showing ? "显示控件" : "隐藏控件");
        });
        previewHost.addView(previewToggle, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT));
        previewPanel.addView(ui.text(title, 16, Ui.TEXT, true));
        placePreviewChrome();
        return previewPanel;
    }
    private void placePreviewChrome() {
        if (previewHost == null) return;
        int gap = ui.dp(8);
        FrameLayout.LayoutParams panel = (FrameLayout.LayoutParams) previewPanel.getLayoutParams();
        int bottom = Math.max(safe.bottom, keyboardBottom) + gap;
        if (panel.leftMargin != safe.left + gap || panel.rightMargin != safe.right + gap || panel.bottomMargin != bottom) {
            panel.setMargins(safe.left + gap, 0, safe.right + gap, bottom);
            previewPanel.setLayoutParams(panel);
        }
        previewToggle.setTranslationX(-safe.right - gap);
        previewToggle.setTranslationY(safe.top + ui.dp(54));
    }
    private LinearLayout previewActions(LinearLayout controls, Runnable save) {
        LinearLayout actions = ui.row();
        actions.addView(ui.button("取消", Ui.MINT, Ui.TEXT, () -> { if (!previewSaving) closePreview(); }));
        actions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        actions.addView(ui.button("保存", Ui.BLUE, 0xffffffff, save));
        controls.addView(actions);
        return actions;
    }
    private void closePreview() {
        if (previewHost == null) return;
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(previewHost.getWindowToken(), 0);
        content.removeView(previewHost);
        previewHost = null;
        previewToolbar = null;
        previewPanel = null;
        previewToggle = null;
        appearance.clearPreview();
        pageHost.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (addButton != null) addButton.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        tagsPage = previewFromTags;
        if (tagsPage) render();
        else {
            applyAppearance();
            updateGrid();
        }
        showDrawer("settings");
        ScrollView settings = drawerScroll;
        int previousScroll = previewSettingsScroll;
        settings.post(() -> settings.scrollTo(0, previousScroll));
    }
    private void showPreviewToolbar() {
        if (previewToolbar == null) {
            previewToolbar = new FrameLayout(this) {
                @Override public boolean dispatchTouchEvent(MotionEvent event) { return true; }
            };
            previewToolbar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            previewHost.addView(previewToolbar, 0, new FrameLayout.LayoutParams(1, 1));
        }
        float zoom = appearance.percent(Appearance.DRAWER) / 100f;
        Rect bounds = drawerBounds(zoom);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(bounds.width(), bounds.height());
        position.leftMargin = bounds.left;
        position.topMargin = bounds.top;
        previewToolbar.setLayoutParams(position);
        previewToolbar.removeAllViews();
        LinearLayout panel;
        ui.scale = zoom;
        try { panel = drawerPanel(""); }
        finally { ui.scale = 1f; }
        ScrollView surface = ui.scroll(panel);
        ui.floatingSurface(surface);
        previewToolbar.addView(surface, new FrameLayout.LayoutParams(-1, -1));
    }
    private void chooseColor() {
        LinearLayout controls = openPreview("界面颜色");
        EditText code = ui.field(controls, "颜色代码（#RRGGBB）", String.format(Locale.ROOT, "#%06X", appearance.background() & 0xffffff),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        code.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                String hex = s.toString().trim();
                if (!hex.matches("#?[a-fA-F0-9]{6}")) return;
                appearance.previewColor(Color.parseColor(hex.startsWith("#") ? hex : "#" + hex));
                applyAppearance();
                updateGrid();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        LinearLayout swatches = ui.row();
        for (String hex : new String[]{"#222637", "#172D50", "#283D37", "#482B42", "#4B3930", "#E5E0D7"}) {
            TextView sample = ui.button("", Color.parseColor(hex), Ui.TEXT, () -> code.setText(hex));
            sample.setContentDescription(hex);
            sample.setPadding(0, 0, 0, 0);
            ui.grow(swatches, sample);
            ui.space(swatches, 5);
        }
        controls.addView(swatches);
        previewActions(controls, () -> {
            String value = Ui.value(code);
            if (!value.matches("#?[0-9A-Fa-f]{6}")) { code.setError("请输入 6 位十六进制颜色"); return; }
            appearance.setColor(Color.parseColor(value.startsWith("#") ? value : "#" + value));
            closePreview();
        });
        previewPanel.setFocusableInTouchMode(true);
        previewPanel.requestFocus();
    }
    private void previewBackground(Uri uri) {
        AlertDialog loading = ui.alert().setMessage("正在读取背景图…").setCancelable(false).show();
        Data.IO.execute(() -> {
            try {
                Bitmap source = appearance.readCropSource(uri);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    loading.dismiss();
                    editBackground(source);
                });
            } catch (IOException | RuntimeException error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    loading.dismiss();
                    ui.toast("无法读取这张背景图");
                });
            }
        });
    }
    private void editBackground(Bitmap image) {
        LinearLayout controls = openPreview("裁剪背景图");
        BackgroundCrop crop = new BackgroundCrop(this, image);
        previewHost.addView(crop, 0, new FrameLayout.LayoutParams(-1, -1));
        controls.addView(ui.text("拖动调整位置，双指缩放。屏幕范围即为裁剪范围。", 13, Ui.SUB, false));
        LinearLayout actions = previewActions(controls, () -> saveBackground(crop));
        TextView reset = ui.button("复原", Ui.PAPER, Ui.ACCENT, crop::reset);
        actions.addView(reset, 1);
        TextView viewHome = ui.button("预览主页", Ui.PAPER, Ui.ACCENT, () -> {});
        viewHome.setOnClickListener(v -> {
            if (crop.getVisibility() == View.VISIBLE) {
                appearance.previewImage(crop.result());
                crop.setVisibility(View.INVISIBLE);
                viewHome.setText("继续裁剪");
                reset.setEnabled(false);
            } else {
                appearance.previewImage(null);
                crop.setVisibility(View.VISIBLE);
                viewHome.setText("预览主页");
                reset.setEnabled(true);
            }
            applyAppearance();
        });
        actions.addView(viewHome, 2);
    }
    private void saveBackground(BackgroundCrop crop) {
        if (previewSaving || crop.getWidth() == 0 || crop.getHeight() == 0) return;
        Bitmap result = crop.result();
        previewSaving = true;
        AlertDialog loading = ui.alert().setMessage("正在保存背景图…").setCancelable(false).show();
        Data.IO.execute(() -> {
            boolean saved = false;
            try { appearance.saveCrop(result); saved = true; }
            catch (IOException error) { }
            finally { result.recycle(); }
            boolean success = saved;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                loading.dismiss();
                previewSaving = false;
                if (success) {
                    appearance.reloadBackground();
                    closePreview();
                } else ui.toast("无法保存背景图");
            });
        });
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
        row(panel, side.equals("before") ? "分享前抓图时限" : "分享后抓图时限", GalleryCapture.seconds(db, side) + " 秒", () -> {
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
        });
    }
    private void checkFirstLaunchPermission() {
        if (isFinishing() || isDestroyed()) return;
        long version = ReleaseUpdates.installed(this).getLongVersionCode();
        if (db.prefs.getLong("gallery_permission_checked_version", -1) == version) return;
        db.prefs.edit().putLong("gallery_permission_checked_version", version).apply();
        if (GalleryCapture.allowed(this)) return;
        if (GalleryCapture.canRequest(this)) GalleryCapture.request(this, 81);
        else ui.alert().setTitle("允许 Bird 读取照片")
                .setMessage("分享抓图需要读取相册。手动导入图片和文件可直接用系统选择器。")
                .setNegativeButton("暂不授权", null)
                .setPositiveButton("前往系统设置", (d, w) -> startActivity(GalleryCapture.permissionSettings(this))).show();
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
            selection(item);
            setBackground(ui.bg(Ui.PAPER, 11, 0));
            picture.getLayoutParams().height = ui.dp(columns() == 1 ? 210 : columns() >= 3 ? 94 : 127);
            String ext = item.optString("ext", "").toUpperCase(Locale.ROOT);
            String type = ext.isEmpty() ? "文件" : ext;
            glyph.setText("URL".equals(type) ? "↗" : type);
            File file = db.file(item);
            String mime = item.optString("mime");
            String key = file == null ? "" : file.getName() + ":" + mime;
            if (key.equals(image.getTag())) return;
            image.setTag(key);
            image.setImageDrawable(null);
            glyph.setVisibility(VISIBLE);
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
        void selection(JSONObject item) {
            boolean chosen = selected.contains(item.optString("id"));
            check.setVisibility(chosen ? VISIBLE : GONE);
            String ext = item.optString("ext").toUpperCase(Locale.ROOT);
            setContentDescription(item.optString("name", "未命名") + "，" + (ext.isEmpty() ? "文件" : ext)
                    + (chosen ? "，已选" : ""));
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
                case "brush":
                    Path brush = new Path();
                    brush.moveTo(8, 13); brush.lineTo(17, 4); brush.quadTo(19, 2, 21, 4);
                    brush.quadTo(22, 5, 20, 7); brush.lineTo(11, 16); brush.close();
                    c.drawPath(brush, paint);
                    c.drawLine(15, 7, 18, 10, paint);
                    Path bristles = new Path();
                    bristles.moveTo(8, 13); bristles.cubicTo(3, 12, 5, 18, 2, 21);
                    bristles.cubicTo(7, 22, 12, 19, 11, 16);
                    c.drawPath(bristles, paint);
                    break;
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
