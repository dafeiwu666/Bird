package cn.birdlibrary.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.view.View;
import android.widget.ImageView;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

final class Appearance {
    static final String WALL = "appearance_wall", DRAWER = "appearance_drawer", OPACITY = "appearance_opacity";
    static final String SEARCH_OPACITY = "appearance_search_opacity", TOOLBAR_OPACITY = "appearance_toolbar_opacity";
    static final String HANDLE_X = "handle_x", HANDLE_Y = "handle_y", PANEL_X = "panel_x", PANEL_Y = "panel_y";
    private static final String COLOR = "appearance_color";
    private final Context context;
    private final SharedPreferences prefs;
    private final File image;
    private Bitmap preview;
    private Bitmap demoImage;
    private String demoKey;
    private int demoValue;
    private Integer demoColor;
    private long loaded = -1;

    Appearance(Context context, SharedPreferences prefs) {
        this.context = context;
        this.prefs = prefs;
        image = new File(context.getFilesDir(), "bird-background.png");
    }
    int background() { return demoColor == null ? prefs.getInt(COLOR, Ui.BG) : demoColor; }
    void setColor(int color) { prefs.edit().putInt(COLOR, color).apply(); }
    int percent(String key) {
        return key.equals(demoKey) ? demoValue : prefs.getInt(key, defaultPercent(key));
    }
    static int defaultPercent(String key) {
        if (OPACITY.equals(key)) return 32;
        if (SEARCH_OPACITY.equals(key)) return 78;
        if (TOOLBAR_OPACITY.equals(key)) return 84;
        return 100;
    }
    void previewPercent(String key, int value) { demoKey = key; demoValue = value; }
    void previewColor(int color) { demoColor = color; }
    void previewImage(Bitmap bitmap) { demoImage = bitmap; }
    void clearPreview() { demoKey = null; demoColor = null; demoImage = null; }
    void setPercent(String key, int progress) { prefs.edit().putInt(key, progress).apply(); }
    float position(String key, float fallback) { return Math.max(0, Math.min(1, prefs.getFloat(key, fallback))); }
    void setPosition(String key, float value) { prefs.edit().putFloat(key, Math.max(0, Math.min(1, value))).apply(); }
    static int withAlpha(int color, int percent) {
        int clamped = Math.max(0, Math.min(100, percent));
        int alpha = Math.round(Color.alpha(color) * clamped / 100f);
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }
    boolean hasImage() { return image.isFile(); }
    void bind(ImageView layer) {
        Bitmap bitmap = demoImage == null ? backdrop() : demoImage;
        layer.setImageBitmap(bitmap);
        layer.setVisibility(bitmap == null ? View.GONE : View.VISIBLE);
        layer.setAlpha(percent(OPACITY) / 100f);
    }
    Bitmap backdrop() {
        long stamp = image.lastModified();
        if (loaded != stamp) {
            loaded = stamp;
            preview = stamp == 0 ? null : Data.image(image, 1800);
        }
        return preview;
    }
    void removeImage() throws IOException {
        Files.deleteIfExists(image.toPath());
    }
    void reset() throws IOException {
        removeImage();
        prefs.edit().remove(COLOR).remove(WALL).remove(DRAWER).remove(OPACITY)
                .remove(SEARCH_OPACITY).remove(TOOLBAR_OPACITY)
                .remove(HANDLE_X).remove(HANDLE_Y).remove(PANEL_X).remove(PANEL_Y).apply();
    }
    Bitmap readCropSource(Uri uri) throws IOException {
        File raw = File.createTempFile("bird-background-source-", ".image", context.getCacheDir());
        try {
            try (InputStream input = context.getContentResolver().openInputStream(uri);
                 OutputStream output = new FileOutputStream(raw)) {
                if (input == null) throw new IOException("无法打开背景图");
                Data.copy(input, output, 48L * 1024 * 1024, null);
            }
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(raw), (decoder, info, source) -> {
                int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                float scale = Math.min(1f, 2600f / Math.max(width, height));
                decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        } finally { raw.delete(); }
    }
    void saveCrop(Bitmap bitmap) throws IOException {
        File staged = File.createTempFile("bird-background-", ".png", context.getFilesDir());
        try {
            try (OutputStream output = new FileOutputStream(staged)) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("无法保存背景图");
            }
            Files.move(staged.toPath(), image.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { staged.delete(); }
    }
    void reloadBackground() { loaded = -1; }
    int tint(int token) {
        int base = background();
        if (base == Ui.BG) return token;
        if (token == Ui.BG || token == Ui.PAPER || token == Ui.MINT || token == Ui.LINE || token == Ui.LIME)
            return blend(token, base, .27f);
        if (token == Ui.BLUE) return blend(token, base, .18f);
        if (token == Ui.ACCENT) return blend(token, blend(base, Color.WHITE, .64f), .45f);
        return token;
    }
    private static int blend(int from, int to, float amount) {
        return Color.rgb(
                Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * amount),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * amount),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * amount));
    }
}
