package cn.birdlibrary.app;

import android.graphics.*;
import android.util.LruCache;
import android.view.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class PictureCanvas extends View {
    private static final ExecutorService PREVIEWS = Executors.newFixedThreadPool(2);
    private final CanvasEditor editor;
    private final CanvasStore store;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final PathEffect dash;
    private final List<CanvasLayer> layers;
    private final LruCache<String, Bitmap> images = new LruCache<String, Bitmap>(28 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    private final Map<String,Integer> rendered = new HashMap<>();
    private final Set<String> pending = new HashSet<>(), unavailable = new HashSet<>();
    private final TwoFingerTransform pinch = new TwoFingerTransform();
    private boolean comparing, dragged, multi, held;
    private float startX, startY, lastX, lastY;
    private List<CanvasLayer> gestureLayers = Collections.emptyList();
    private final Runnable selectOnHold = this::toggleHeldLayer;

    private void toggleHeldLayer() {
        CanvasLayer layer = hit(startX, startY);
        if (layer == null) return;
        held = true;
        editor.toggleSelection(layer);
        gestureLayers = editor.targets();
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    PictureCanvas(CanvasEditor editor, CanvasStore store, List<CanvasLayer> layers) {
        super(editor);
        this.editor = editor;
        this.store = store;
        this.layers = layers;
        setContentDescription("图片编辑画布");
        setFocusable(true);
        dash = new DashPathEffect(new float[]{editor.ui.dp(6), editor.ui.dp(4)}, 0);
    }
    void compare(boolean active) { comparing = active; invalidate(); }
    private float basis() { return Math.max(1, Math.min(getWidth(), getHeight())); }
    private float px(float x) { return getWidth() / 2f + x * basis(); }
    private float py(float y) { return getHeight() / 2f + y * basis(); }
    private String sourceKey(CanvasLayer layer) {
        return layer.imported.isEmpty() ? "source:" + layer.source.optString("sha256") : "import:" + layer.imported;
    }
    private RectF rect(CanvasLayer layer, Bitmap original) {
        float w = original == null ? layer.source.optInt("width", 1) : original.getWidth();
        float h = original == null ? layer.source.optInt("height", 1) : original.getHeight();
        float size = basis() * layer.size * layer.zoom / Math.max(1f, Math.max(w, h));
        return new RectF(-w * size / 2f, -h * size / 2f, w * size / 2f, h * size / 2f);
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (layers.isEmpty()) {
            paint.setColor(editor.ui.color(Ui.SUB));
            paint.setTextSize(editor.ui.dp(16));
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("点「添加」选择图片", getWidth() / 2f, getHeight() / 2f, paint);
            return;
        }
        for (CanvasLayer layer : layers) drawLayer(canvas, layer, false);
        for (CanvasLayer layer : layers) if (editor.isSelected(layer)) drawLayer(canvas, layer, true);
    }
    private void drawLayer(Canvas canvas, CanvasLayer layer, boolean outline) {
        String source = sourceKey(layer);
        Bitmap original = images.get(source);
        RectF area = rect(layer, original);
        float x = px(layer.x), y = py(layer.y), radius = (float) Math.hypot(area.right, area.bottom);
        if (x + radius < 0 || y + radius < 0 || x - radius > getWidth() || y - radius > getHeight()) return;
        canvas.save();
        canvas.translate(x, y);
        canvas.rotate(layer.angle);
        if (outline) {
            area.inset(-editor.ui.dp(2), -editor.ui.dp(2));
            paint.setColor(0xd9001025);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(editor.ui.dp(3.8f));
            canvas.drawRect(area, paint);
            paint.setColor(editor.ui.color(Ui.ACCENT));
            paint.setStrokeWidth(editor.ui.dp(2));
            paint.setPathEffect(dash);
            canvas.drawRect(area, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
        } else {
            boolean showTone = ImageTone.edited(layer.tone) && (!comparing || editor.hasSelection() && !editor.isSelected(layer));
            Bitmap adjusted = showTone ? images.get(layer.id) : null;
            if (original == null || showTone && (adjusted == null || rendered.getOrDefault(layer.id, -1) != layer.revision))
                request(layer, source, showTone);
            Bitmap displayed = adjusted != null ? adjusted : original;
            if (displayed != null) {
                paint.setColor(Color.WHITE);
                canvas.drawBitmap(displayed, null, area, paint);
            } else {
                paint.setColor(editor.ui.color(Ui.PAPER));
                canvas.drawRect(area, paint);
                if (unavailable.contains(source)) {
                    paint.setColor(editor.ui.color(Ui.SUB));
                    paint.setTextSize(editor.ui.dp(13));
                    paint.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText("原图不可用", 0, 0, paint);
                }
            }
        }
        canvas.restore();
    }
    private void request(CanvasLayer layer, String source, boolean showTone) {
        if (unavailable.contains(source) || !pending.add(layer.id)) return;
        File file = store.source(layer);
        int revision = layer.revision;
        int[] tone = showTone ? layer.tone.clone() : null;
        PREVIEWS.execute(() -> {
            Bitmap original = images.get(source);
            if (original == null && file != null) original = Data.image(file, 640);
            if (original != null) images.put(source, original);
            Bitmap adjusted = null;
            if (original != null && tone != null) {
                try {
                    adjusted = original.copy(Bitmap.Config.ARGB_8888, true);
                    if (adjusted != null) ImageTone.apply(adjusted, tone);
                } catch (RuntimeException | OutOfMemoryError ignored) { adjusted = null; }
            }
            Bitmap done = adjusted;
            boolean missing = original == null;
            editor.runOnUiThread(() -> {
                pending.remove(layer.id);
                if (editor.isDestroyed()) return;
                if (missing || tone != null && done == null) unavailable.add(source);
                if (done != null) {
                    images.put(layer.id, done);
                    rendered.put(layer.id, revision);
                }
                invalidate();
            });
        });
    }
    PointF copyOffset(List<CanvasLayer> target) {
        RectF group = new RectF();
        for (CanvasLayer layer : target) {
            RectF entry = rect(layer, images.get(sourceKey(layer)));
            Matrix transform = new Matrix();
            transform.setRotate(layer.angle);
            transform.postTranslate(px(layer.x), py(layer.y));
            transform.mapRect(entry);
            group.union(entry);
        }
        float gap = basis() * .045f;
        float dx = group.width() + gap, dy = group.height() + gap;
        if (group.right + dx <= getWidth()) return new PointF(dx / basis(), 0);
        if (group.left - dx >= 0) return new PointF(-dx / basis(), 0);
        if (group.bottom + dy <= getHeight() || group.top - dy < 0) return new PointF(0, dy / basis());
        return new PointF(0, -dy / basis());
    }
    private CanvasLayer hit(float x, float y) {
        for (int i = layers.size() - 1; i >= 0; i--) {
            CanvasLayer layer = layers.get(i);
            float dx = x - px(layer.x), dy = y - py(layer.y);
            double a = Math.toRadians(-layer.angle);
            float rx = (float) (dx * Math.cos(a) - dy * Math.sin(a));
            float ry = (float) (dx * Math.sin(a) + dy * Math.cos(a));
            if (rect(layer, images.get(sourceKey(layer))).contains(rx, ry)) return layer;
        }
        return null;
    }
    private void transform(TwoFingerTransform gesture) {
        float limitLow = 0, limitHigh = Float.POSITIVE_INFINITY;
        for (CanvasLayer layer : gestureLayers) {
            limitLow = Math.max(limitLow, .13f / layer.zoom);
            limitHigh = Math.min(limitHigh, 12f / layer.zoom);
        }
        float factor = Math.max(limitLow, Math.min(limitHigh, gesture.scale));
        float[] center = new float[2];
        for (CanvasLayer layer : gestureLayers) {
            center[0] = px(layer.x);
            center[1] = py(layer.y);
            TwoFingerTransform.place(center, gesture.fromX, gesture.fromY, gesture.toX, gesture.toY, factor, gesture.rotation);
            layer.x = (center[0] - getWidth() / 2f) / basis();
            layer.y = (center[1] - getHeight() / 2f) / basis();
            layer.zoom *= factor;
            layer.angle = (layer.angle + gesture.rotation) % 360f;
        }
    }
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (editor.isBusy()) return true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = lastX = event.getX();
                startY = lastY = event.getY();
                dragged = multi = held = false;
                gestureLayers = editor.targets();
                pinch.reset();
                if (hit(startX, startY) != null) postDelayed(selectOnHold, 430);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                removeCallbacks(selectOnHold);
                multi = true;
                pinch.reset();
                pinch.update(event);
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                pinch.reset();
                int kept = event.getActionIndex() == 0 ? 1 : 0;
                lastX = event.getX(kept);
                lastY = event.getY(kept);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() > 1) {
                    if (pinch.update(event)) transform(pinch);
                } else if (multi || dragged || Math.hypot(event.getX() - startX, event.getY() - startY)
                        > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                    removeCallbacks(selectOnHold);
                    dragged = true;
                    float dx = (event.getX() - lastX) / basis(), dy = (event.getY() - lastY) / basis();
                    for (CanvasLayer layer : gestureLayers) { layer.x += dx; layer.y += dy; }
                    lastX = event.getX();
                    lastY = event.getY();
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(selectOnHold);
                if (!dragged && !multi && !held) {
                    editor.select(hit(event.getX(), event.getY()));
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(selectOnHold);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }
    @Override protected void onDetachedFromWindow() {
        removeCallbacks(selectOnHold);
        super.onDetachedFromWindow();
    }
    @Override public boolean performClick() { super.performClick(); return true; }
}
