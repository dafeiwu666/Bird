package cn.birdlibrary.app;

import android.content.ClipData;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.*;
import java.util.*;
import java.util.function.Supplier;

final class PressDrag implements View.OnTouchListener, View.OnAttachStateChangeListener {
    static final String IMAGE = "image", FOLDER = "folder", TAG = "tag";
    static final class Item {
        final String kind, id, scope;
        final List<String> ids;
        Item(String kind, String id, String scope) { this(kind, id, scope, Collections.singletonList(id)); }
        Item(String kind, String id, String scope, Collection<String> ids) {
            this.kind = kind; this.id = id; this.scope = scope;
            this.ids = new ArrayList<>(ids);
        }
    }
    interface Menu { void open(View view, float x, float y); }
    interface Drop { boolean take(Item item, float x, float y); }
    private final View view;
    private final Ui ui;
    private final Supplier<Item> dragItem;
    private final Runnable select;
    private final Menu menu;
    private final Drawable normal;
    private final int slop;
    private final HoldRing holdRing;
    private boolean down, lifted, consumed;
    private float x, y;
    private final Runnable lift = this::lift;

    private PressDrag(View view, Ui ui, Runnable select, Supplier<Item> dragItem, Menu menu) {
        this.view = view; this.ui = ui; this.dragItem = dragItem; this.select = select; this.menu = menu;
        this.holdRing = new HoldRing(ui);
        normal = view.getForeground();
        slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        view.addOnAttachStateChangeListener(this);
        view.setOnTouchListener(this);
    }
    static void bind(View view, Ui ui, Item item, Menu menu) {
        bind(view, ui, null, item == null ? null : () -> item, menu);
    }
    static void bind(View view, Ui ui, Runnable select, Supplier<Item> dragItem, Menu menu) {
        Object prior = view.getTag(R.id.press_drag);
        if (prior instanceof PressDrag) ((PressDrag) prior).detach();
        PressDrag press = new PressDrag(view, ui, select, dragItem, menu);
        view.setTag(R.id.press_drag, press);
    }
    private void detach() {
        finish();
        view.removeOnAttachStateChangeListener(this);
    }
    private void lift() {
        if (!down) return;
        lifted = true;
        if (select != null) select.run();
        view.setPressed(false);
        if (view.getParent() != null) view.getParent().requestDisallowInterceptTouchEvent(true);
        view.setForeground(new Outline(ui));
        view.animate().scaleX(1.035f).scaleY(1.035f).setDuration(125).start();
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        consumed = true;
    }
    private void show() {
        if (!down || menu == null) return;
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        finish();
        consumed = true;
        menu.open(view, x, y);
    }
    private void finish() {
        view.removeCallbacks(lift);
        holdRing.cancel();
        if (lifted) {
            view.animate().scaleX(1).scaleY(1).setDuration(125).start();
            view.setForeground(normal);
        }
        lifted = false;
        down = false;
    }
    @Override public boolean onTouch(View v, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                x = event.getRawX(); y = event.getRawY(); down = true; consumed = false;
                boolean lifts = dragItem != null || select != null;
                if (lifts) v.postDelayed(lift, 430);
                if (menu != null) {
                    long delay = lifts ? 430 : 240;
                    long fill = lifts ? 1120 : 880;
                    holdRing.start(v, x, y, delay, fill, this::show);
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!down) return consumed;
                if (Math.hypot(event.getRawX() - x, event.getRawY() - y) <= slop) return lifted;
                Item item = lifted && dragItem != null ? dragItem.get() : null;
                if (item != null) {
                    float hotX = event.getX(), hotY = event.getY();
                    View.DragShadowBuilder shadow = new View.DragShadowBuilder(v) {
                        @Override public void onProvideShadowMetrics(Point size, Point anchor) {
                            size.set(v.getWidth(), v.getHeight());
                            anchor.set(Math.max(0, Math.min(size.x - 1, (int) hotX)),
                                    Math.max(0, Math.min(size.y - 1, (int) hotY)));
                        }
                        @Override public void onDrawShadow(Canvas canvas) {
                            super.onDrawShadow(canvas);
                            if (item.ids.size() < 2) return;
                            Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
                            float radius = ui.dp(16), inset = ui.dp(6);
                            float cx = v.getWidth() - radius - inset, cy = radius + inset;
                            ink.setColor(ui.color(Ui.BLUE));
                            canvas.drawCircle(cx, cy, radius, ink);
                            ink.setColor(Color.WHITE);
                            ink.setTextSize(ui.dp(15));
                            ink.setTextAlign(Paint.Align.CENTER);
                            canvas.drawText(Integer.toString(item.ids.size()), cx, cy - (ink.ascent() + ink.descent()) / 2f, ink);
                        }
                    };
                    boolean started = v.startDragAndDrop(ClipData.newPlainText("Bird", ""), shadow, item, 0);
                    if (!started) v.performHapticFeedback(HapticFeedbackConstants.REJECT);
                }
                finish();
                return consumed;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                finish();
                if (consumed) v.setPressed(false);
                return consumed;
            default: return false;
        }
    }
    @Override public void onViewAttachedToWindow(View view) {}
    @Override public void onViewDetachedFromWindow(View view) { finish(); }
    static void drop(View view, Ui ui, String kind, Drop action) {
        Drawable normal = view.getForeground();
        view.setOnDragListener((target, event) -> {
            if (!(event.getLocalState() instanceof Item)) return false;
            Item item = (Item) event.getLocalState();
            if (!kind.equals(item.kind)) return false;
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED: view.setForeground(new Outline(ui)); break;
                case DragEvent.ACTION_DRAG_LOCATION:
                    if (FOLDER.equals(kind)) {
                        float portion = event.getY() / Math.max(1f, view.getHeight());
                        int zone = portion < .27f ? -1 : portion > .73f ? 1 : 0;
                        Drawable mark = view.getForeground();
                        if (!(mark instanceof Outline) || ((Outline) mark).zone != zone) view.setForeground(new Outline(ui, zone));
                    }
                    break;
                case DragEvent.ACTION_DRAG_EXITED:
                case DragEvent.ACTION_DRAG_ENDED: view.setForeground(normal); break;
                case DragEvent.ACTION_DROP:
                    view.setForeground(normal);
                    return action.take(item, event.getX(), event.getY());
                default: break;
            }
            return true;
        });
    }
    static final class Outline extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int zone;
        Outline(Ui ui) { this(ui, 0); }
        Outline(Ui ui, int zone) {
            this.zone = zone;
            paint.setColor(0xff7ea5ff);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ui.dp(2));
            paint.setPathEffect(new DashPathEffect(new float[]{ui.dp(5), ui.dp(4)}, 0));
        }
        @Override public void draw(Canvas canvas) {
            RectF box = new RectF(getBounds());
            box.inset(paint.getStrokeWidth(), paint.getStrokeWidth());
            if (zone == 0) canvas.drawRoundRect(box, 9, 9, paint);
            else {
                float y = zone < 0 ? box.top : box.bottom;
                canvas.drawLine(box.left, y, box.right, y, paint);
            }
        }
        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
