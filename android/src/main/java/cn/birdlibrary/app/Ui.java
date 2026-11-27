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
        GradientDrawable result = new GradientDrawable();
        result.setColor(color(colour));
        result.setCornerRadius(dp(radius));
        if (stroke != 0) result.setStroke(dp(1), color(stroke));
        return result;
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
        if (hold != null) card.setOnLongClickListener(v -> { hold.run(); return true; });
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
            row.addView(text(count, 12, SUB, true));
        }
        if (click != null) {
            row.setOnClickListener(v -> click.run());
            row.setFocusable(true);
        }
        if (hold != null) row.setOnLongClickListener(v -> { hold.run(); return true; });
        return row;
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
