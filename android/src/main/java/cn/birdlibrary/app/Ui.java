package cn.birdlibrary.app;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;

final class Ui {
    static final int BG = 0xff222637, PAPER = 0xff2c3147, TEXT = 0xfff2f5ff, SUB = 0xffadb9d5,
            ACCENT = 0xffa5bcff, BLUE = 0xff486cc7, MINT = 0xff353e5c, LIME = 0xff3c4d72, LINE = 0xff414a67, RED = 0xffffa8b2;
    final Activity activity;
    Appearance appearance;
    float scale = 1f;
    Ui(Activity activity) { this.activity = activity; }
    int dp(float n) { return Math.round(n * scale * activity.getResources().getDisplayMetrics().density); }
    int color(int token) { return appearance == null ? token : appearance.tint(token); }
    GradientDrawable bg(int colour, int radius, int stroke) {
        return bgAlpha(colour, radius, stroke, 100);
    }
    GradientDrawable bgAlpha(int colour, int radius, int stroke, int alphaPercent) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(Appearance.withAlpha(color(colour), alphaPercent));
        result.setCornerRadius(dp(radius));
        if (stroke != 0) result.setStroke(dp(1), Appearance.withAlpha(color(stroke), Math.min(100, alphaPercent + 15)));
        return result;
    }
    void enter(View view, int distance) { enter(view, distance, 0); }
    void enter(View view, int distance, int delay) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        view.setAlpha(0f);
        view.setTranslationY(dp(distance));
        view.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }
    void floatingSurface(View view) {
        int opacity = appearance == null ? 84 : appearance.percent(Appearance.TOOLBAR_OPACITY);
        view.setBackground(bgAlpha(PAPER, 18, LINE, opacity));
        view.setClipToOutline(true);
        view.setElevation(dp(10));
    }
    TextView text(String content, int size, int colour, boolean bold) {
        TextView label = new TextView(activity);
        label.setText(content);
        label.setTextSize(size * scale);
        label.setTextColor(color(colour));
        label.setFontFeatureSettings("kern");
        if (bold) label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return label;
    }
    TextView button(String content, int fill, int colour, Runnable callback) {
        TextView button = text(content, 14, colour, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(44));
        button.setPadding(dp(13), dp(4), dp(13), dp(4));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x32ffffff), bg(fill, 12, 0), bg(0xffffffff, 12, 0)));
        button.setOnClickListener(view -> callback.run());
        button.setFocusable(true);
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
        return button;
    }
    LinearLayout column() {
        LinearLayout view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }
    LinearLayout row() {
        LinearLayout view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }
    void space(LinearLayout layout, int size) {
        boolean row = layout.getOrientation() == LinearLayout.HORIZONTAL;
        layout.addView(new View(activity), new LinearLayout.LayoutParams(row ? dp(size) : 1, row ? 1 : dp(size)));
    }
    void grow(LinearLayout layout, View view) {
        boolean row = layout.getOrientation() == LinearLayout.HORIZONTAL;
        layout.addView(view, new LinearLayout.LayoutParams(row ? 0 : -1, row ? -2 : 0, 1));
    }
    ScrollView scroll(LinearLayout content) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.addView(content);
        return scroll;
    }
    TextView option(LinearLayout panel, String title, String sub, Runnable click, Runnable hold) {
        LinearLayout card = column();
        card.setPadding(dp(15), dp(12), dp(15), dp(12));
        card.setBackground(bg(PAPER, 17, LINE));
        TextView heading = text(title, 16, TEXT, true);
        card.addView(heading);
        if (!sub.isEmpty()) {
            TextView detail = text(sub, 13, SUB, false);
            detail.setPadding(0, dp(4), 0, 0);
            card.addView(detail);
        }
        if (click != null) { card.setOnClickListener(v -> click.run()); card.setFocusable(true); }
        if (hold != null) {
            card.setClickable(true);
            PressDrag.bind(card, this, null, (v, x, y) -> hold.run());
        }
        panel.addView(card, new LinearLayout.LayoutParams(-1, -2));
        space(panel, 8);
        return heading;
    }
    LinearLayout compact(String title, String count, boolean active, Runnable click, Runnable hold) {
        LinearLayout row = row();
        row.setMinimumHeight(dp(36));
        row.setPadding(dp(7), 0, dp(7), 0);
        if (active) row.setBackground(bg(MINT, 7, 0));
        TextView name = text(title, 14, TEXT, active);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        grow(row, name);
        if (!count.isEmpty()) {
            space(row, 4);
            TextView detail = text(count, 12, SUB, true);
            detail.setMaxWidth(dp(96));
            detail.setSingleLine(true);
            detail.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(detail);
        }
        if (click != null) {
            row.setOnClickListener(v -> click.run());
            row.setFocusable(true);
        }
        if (hold != null) {
            row.setClickable(true);
            PressDrag.bind(row, this, null, (v, x, y) -> hold.run());
        }
        return row;
    }
    void separator(LinearLayout panel) {
        View line = new View(activity);
        line.setBackgroundColor(color(LINE));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        layout.setMargins(dp(6), dp(4), dp(6), dp(4));
        panel.addView(line, layout);
    }
    void menu(View anchor, String[] labels, java.util.function.IntConsumer choice) {
        int[] origin = new int[2];
        anchor.getLocationOnScreen(origin);
        menu(anchor, origin[0] + anchor.getWidth() / 2f, origin[1] + anchor.getHeight() / 2f, labels, choice);
    }
    void menu(View anchor, float x, float y, String[] labels, java.util.function.IntConsumer choice) {
        menu(anchor, x, y, labels, false, choice);
    }
    void searchableMenu(View anchor, float x, float y, String[] labels, java.util.function.IntConsumer choice) {
        menu(anchor, x, y, labels, true, choice);
    }
    private void menu(View anchor, float x, float y, String[] labels, boolean searchable,
                      java.util.function.IntConsumer choice) {
        if (!anchor.isAttachedToWindow()) return;
        Rect visible = new Rect();
        anchor.getWindowVisibleDisplayFrame(visible);
        int width = Math.min(dp(searchable ? 268 : 234), visible.width() - dp(14));
        if (width <= 0) return;
        LinearLayout content = column();
        content.setPadding(dp(5), dp(5), dp(5), dp(5));
        ScrollView scroll = scroll(content);
        LinearLayout menu = column();
        menu.setFocusableInTouchMode(true);
        EditText search = searchable ? searchField("搜索菜单") : null;
        if (search != null) {
            LinearLayout.LayoutParams field = new LinearLayout.LayoutParams(-1, dp(41));
            field.setMargins(dp(5), dp(5), dp(5), 0);
            menu.addView(search, field);
        }
        grow(menu, scroll);
        PopupWindow popup = new PopupWindow(menu, width, -2, true);
        int opacity = appearance == null ? 92 : Math.max(60, appearance.percent(Appearance.TOOLBAR_OPACITY));
        popup.setBackgroundDrawable(bgAlpha(PAPER, 14, LINE, opacity));
        popup.setElevation(dp(12));
        popup.setAnimationStyle(R.style.BirdPopupMotion);
        popup.setOutsideTouchable(true);
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            content.addView(compact(labels[i], "", false, () -> { popup.dismiss(); choice.accept(index); }, null));
        }
        if (search != null) {
            watchSearch(search, () -> {
                String query = Data.fold(value(search));
                for (int i = 0; i < labels.length; i++)
                    content.getChildAt(i).setVisibility(Data.fold(labels[i]).contains(query) ? View.VISIBLE : View.GONE);
                scroll.scrollTo(0, 0);
            });
            popup.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            menu.requestFocus();
        }
        int height = Math.min(visible.height() - dp(14), dp(10 + labels.length * 36 + (searchable ? 46 : 0)));
        popup.setHeight(height);
        int left = Math.max(visible.left + dp(7), Math.min((int) x + dp(7), visible.right - width - dp(7)));
        int top = (int) y + dp(10);
        if (top + height > visible.bottom - dp(7)) top = (int) y - dp(10) - height;
        top = Math.max(visible.top + dp(7), Math.min(top, visible.bottom - height - dp(7)));
        // Popup coordinates are screen-relative, even when the handle is in the drawer's window.
        popup.setIsLaidOutInScreen(true);
        popup.showAtLocation(anchor, Gravity.TOP | Gravity.LEFT, left, top);
    }
    static final int COMPACT_SEARCH_HEIGHT = 34;

    EditText searchField(String label) {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setTextSize(14 * scale);
        input.setTextColor(color(TEXT));
        input.setHintTextColor(color(SUB));
        input.setHint(label);
        input.setContentDescription(label);
        input.setPadding(dp(12), 0, dp(9), 0);
        input.setBackground(bg(BG, 11, LINE));
        return input;
    }
    void watchSearch(EditText input, Runnable changed) {
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { changed.run(); }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
    }
    EditText field(LinearLayout panel, String name, String initial, int type) {
        panel.addView(text(name, 13, SUB, true));
        EditText input = new EditText(activity);
        input.setText(initial);
        input.setTextColor(color(TEXT));
        input.setTextSize(16 * scale);
        input.setInputType(type);
        input.setSingleLine((type & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0);
        input.setSelectAllOnFocus(type != android.text.InputType.TYPE_CLASS_TEXT);
        panel.addView(input, new LinearLayout.LayoutParams(-1, -2));
        space(panel, 9);
        return input;
    }
    LinearLayout dialogPanel() {
        LinearLayout panel = column();
        panel.setPadding(dp(22), dp(10), dp(22), dp(5));
        return panel;
    }
    AlertDialog.Builder alert() {
        return new AlertDialog.Builder(activity, R.style.BirdDialog) {
            @Override public AlertDialog create() {
                AlertDialog dialog = super.create();
                Window window = dialog.getWindow();
                if (window != null && appearance != null && appearance.background() != BG)
                    window.setBackgroundDrawable(new InsetDrawable(bg(PAPER, 18, LINE), dp(12)));
                return dialog;
            }
        };
    }
    void choose(String title, String[] labels, java.util.function.IntConsumer callback) {
        alert().setTitle(title).setItems(labels, (d, index) -> callback.accept(index))
                .setNegativeButton("取消", null).show();
    }
    void ask(String title, String message, String button, Runnable action) {
        alert().setTitle(title).setMessage(message)
                .setNegativeButton("取消", null).setPositiveButton(button, (d, n) -> action.run()).show();
    }
    void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
    static String value(EditText input) { return input.getText().toString().trim(); }
    static List<String> names(List<org.json.JSONObject> records) {
        List<String> names = new ArrayList<>();
        for (org.json.JSONObject object : records) names.add(object.optString("name"));
        return names;
    }
}
