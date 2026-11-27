package cn.birdlibrary.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.DragEvent;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.ScrollView;
import org.json.JSONObject;
import java.util.*;

final class GalleryMasonry extends ScrollView {
    interface Cells {
        View bind(int position, View recycled, int pictureHeight);
        void open(int position);
    }
    private final Wall wall;
    private final int margin, gap;
    private final Cells cells;
    private List<JSONObject> items = Collections.emptyList();
    private int columns = 2;
    private boolean updating;
    private boolean responsive;
    private int dragSpeed;
    private final int dragEdge;
    private final int[] dragOrigin = new int[2];
    private final Runnable autoScroll = new Runnable() {
        @Override public void run() {
            if (dragSpeed == 0 || !isAttachedToWindow() || !canScrollVertically(Integer.signum(dragSpeed))) return;
            scrollBy(0, dragSpeed);
            postOnAnimation(this);
        }
    };

    GalleryMasonry(Context context, Ui ui, Cells cells) {
        super(context);
        this.cells = cells;
        margin = ui.dp(5);
        gap = ui.dp(5);
        dragEdge = ui.dp(76);
        setVerticalScrollBarEnabled(false);
        setClipToPadding(false);
        setPadding(0, 0, 0, ui.dp(76));
        setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        wall = new Wall(context);
        addView(wall, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }
    void showItems(List<JSONObject> entries, int columns, boolean responsive) {
        boolean animate = wall.lastWidth > 0 && ValueAnimator.areAnimatorsEnabled()
                && (!this.items.isEmpty() || !entries.isEmpty());
        this.items = entries;
        this.columns = columns;
        this.responsive = responsive;
        wall.animateNext = animate;
        wall.reset = true;
        wall.requestLayout();
    }
    void eachVisible(java.util.function.BiConsumer<Integer, View> callback) {
        wall.children.forEach(callback);
    }
    void trackDrag(DragEvent event, int contentTop) {
        if (!(event.getLocalState() instanceof PressDrag.Item)
                || !PressDrag.IMAGE.equals(((PressDrag.Item) event.getLocalState()).kind)) return;
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_LOCATION:
                getLocationOnScreen(dragOrigin);
                int edge = Math.min(dragEdge, getHeight() / 3);
                if (edge <= 0) return;
                float at = event.getY() + contentTop - dragOrigin[1];
                float speed = at < edge ? -(edge - at) / edge : at > getHeight() - edge
                        ? (at - getHeight() + edge) / edge : 0f;
                int next = Math.round(Math.max(-1f, Math.min(1f, speed)) * Math.max(1, dragEdge / 6));
                if (dragSpeed != next) {
                    dragSpeed = next;
                    removeCallbacks(autoScroll);
                    if (next != 0) postOnAnimation(autoScroll);
                }
                break;
            case DragEvent.ACTION_DRAG_EXITED:
            case DragEvent.ACTION_DROP:
            case DragEvent.ACTION_DRAG_ENDED:
                stopDragScroll();
                break;
        }
    }
    private void stopDragScroll() { dragSpeed = 0; removeCallbacks(autoScroll); }
    @Override protected void onDetachedFromWindow() {
        stopDragScroll();
        super.onDetachedFromWindow();
    }
    @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
        super.onScrollChanged(x, y, oldX, oldY);
        if (!updating && y != oldY) {
            updating = true;
            postOnAnimation(() -> { updating = false; wall.requestLayout(); });
        }
    }
    private final class Wall extends ViewGroup {
        private Rect[] rectangles = new Rect[0];
        private String[] ids = new String[0];
        private final Map<Integer, View> children = new LinkedHashMap<>();
        private final Map<View, Rect> departing = new LinkedHashMap<>();
        private final ArrayDeque<View> recycle = new ArrayDeque<>();
        private int height, lastWidth;
        private boolean reset = true;
        boolean animateNext;

        Wall(Context context) { super(context); }
        private float aspect(JSONObject item) {
            int w = item.optInt("width"), h = item.optInt("height");
            return w > 0 && h > 0 ? Math.max(.28f, Math.min(4f, w / (float) h)) : 1f;
        }
        private void rows(int width) {
            int available = Math.max(1, width - margin * 2);
            float target = (float) available / columns;
            int top = 0;
            for (int start = 0; start < items.size();) {
                int end = start;
                float sum = 0;
                do { sum += aspect(items.get(end++)); }
                while (end < items.size() && sum * target + gap * (end - start - 1) < available);
                int space = Math.max(1, available - gap * (end - start - 1));
                float rowHeight = space / sum;
                boolean filled = end < items.size() || rowHeight <= target * 1.17f;
                int h = Math.max(1, Math.round(filled ? rowHeight : target));
                int left = margin;
                float cumulative = 0;
                for (int i = start; i < end; i++) {
                    cumulative += aspect(items.get(i));
                    int right = margin + Math.round(cumulative * (filled ? rowHeight : target)) + gap * (i - start);
                    rectangles[i] = new Rect(left, top, Math.max(left + 1, right), top + h);
                    left = right + gap;
                }
                top += h + gap;
                start = end;
            }
            height = top;
        }
        private void positions(int width) {
            rectangles = new Rect[items.size()];
            ids = new String[items.size()];
            lastWidth = width;
            for (int i = 0; i < items.size(); i++) ids[i] = items.get(i).optString("id");
            if (responsive) { rows(width); return; }
            int[] bottom = new int[columns];
            int cellWidth = Math.max(1, (width - margin * 2 - gap * (columns - 1)) / columns);
            for (int i = 0; i < items.size(); i++) {
                JSONObject item = items.get(i);
                int column = 0;
                for (int col = 1; col < columns; col++) if (bottom[col] < bottom[column]) column = col;
                int picture = Math.max(1, Math.round(cellWidth / aspect(item)));
                int x = margin + column * (cellWidth + gap);
                int y = bottom[column];
                rectangles[i] = new Rect(x, y, x + cellWidth, y + picture);
                bottom[column] = rectangles[i].bottom + gap;
            }
            height = 0;
            for (int bottomOfColumn : bottom) height = Math.max(height, bottomOfColumn);
            lastWidth = width;
        }
        private void clearDeparting() {
            if (departing.isEmpty()) return;
            for (View view : new ArrayList<>(departing.keySet())) {
                view.animate().withEndAction(null).cancel();
                removeViewInLayout(view);
                resetViewState(view);
                recycle.add(view);
            }
            departing.clear();
        }
        private void resetViewState(View view) {
            view.setAlpha(1f);
            view.setScaleX(1f);
            view.setScaleY(1f);
            view.setTranslationX(0f);
            view.setTranslationY(0f);
            view.setClickable(true);
            view.setEnabled(true);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int viewport = GalleryMasonry.this.getHeight();
            if (viewport == 0) viewport = getResources().getDisplayMetrics().heightPixels;
            int firstY = Math.max(0, getScrollYOfWall() - viewport / 2);
            int lastY = getScrollYOfWall() + viewport + viewport / 2;
            boolean animatingReset = false;
            Map<String, View> reusedViews = null;
            Map<String, Rect> reusedRects = null;
            if (reset || width != lastWidth) {
                animatingReset = animateNext && width == lastWidth;
                animateNext = false;
                Rect[] oldRects = rectangles;
                String[] oldIds = ids;
                Map<Integer, View> oldChildren = new LinkedHashMap<>(children);
                children.clear();
                clearDeparting();
                for (View v : oldChildren.values()) {
                    v.animate().withEndAction(null).cancel();
                    removeViewInLayout(v);
                }
                positions(width);
                reset = false;
                if (animatingReset) {
                    reusedViews = new HashMap<>();
                    reusedRects = new HashMap<>();
                    Set<String> nextVisible = new HashSet<>();
                    int lo = firstCandidate(firstY, width);
                    for (int i = lo; i < rectangles.length && rectangles[i].top <= lastY; i++) {
                        if (rectangles[i].bottom >= firstY) nextVisible.add(ids[i]);
                    }
                    for (Map.Entry<Integer, View> entry : oldChildren.entrySet()) {
                        int oldPos = entry.getKey();
                        View oldView = entry.getValue();
                        String oldId = oldPos < oldIds.length ? oldIds[oldPos] : "";
                        if (!oldId.isEmpty() && nextVisible.contains(oldId) && !reusedViews.containsKey(oldId)) {
                            reusedViews.put(oldId, oldView);
                            reusedRects.put(oldId, oldRects[oldPos]);
                        } else if (!oldId.isEmpty() && oldPos < oldRects.length) {
                            Rect oldRect = oldRects[oldPos];
                            oldView.setOnClickListener(null);
                            oldView.setClickable(false);
                            oldView.setEnabled(false);
                            oldView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                            addViewInLayout(oldView, -1, new ViewGroup.LayoutParams(oldRect.width(), oldRect.height()), true);
                            departing.put(oldView, oldRect);
                            oldView.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(180)
                                    .setInterpolator(new AccelerateInterpolator())
                                    .withEndAction(() -> {
                                        if (departing.remove(oldView) != null) {
                                            removeView(oldView);
                                            resetViewState(oldView);
                                            recycle.add(oldView);
                                            requestLayout();
                                        }
                                    }).start();
                        } else {
                            resetViewState(oldView);
                            recycle.add(oldView);
                        }
                    }
                } else {
                    for (View oldView : oldChildren.values()) {
                        resetViewState(oldView);
                        recycle.add(oldView);
                    }
                }
            }
            Iterator<Map.Entry<Integer, View>> visible = children.entrySet().iterator();
            while (visible.hasNext()) {
                Map.Entry<Integer, View> entry = visible.next();
                Rect rect = rectangles[entry.getKey()];
                if (rect.bottom >= firstY && rect.top <= lastY) continue;
                View out = entry.getValue();
                out.animate().withEndAction(null).cancel();
                removeViewInLayout(out);
                resetViewState(out);
                recycle.add(out);
                visible.remove();
            }
            int lo = firstCandidate(firstY, width);
            DecelerateInterpolator enterEase = animatingReset ? new DecelerateInterpolator(1.3f) : null;
            for (int i = lo; i < rectangles.length && rectangles[i].top <= lastY; i++) {
                Rect rect = rectangles[i];
                if (rect.bottom < firstY) continue;
                View view = children.get(i);
                if (view == null) {
                    int index = i;
                    String id = ids[i];
                    View reused = reusedViews == null ? null : reusedViews.remove(id);
                    View pool = reused != null ? reused : recycle.pollFirst();
                    if (pool != null) {
                        pool.animate().withEndAction(null).cancel();
                        resetViewState(pool);
                    }
                    view = cells.bind(i, pool, rect.height());
                    view.setOnClickListener(v -> cells.open(index));
                    addViewInLayout(view, -1, new ViewGroup.LayoutParams(rect.width(), rect.height()), true);
                    children.put(i, view);
                    if (animatingReset) {
                        if (reused != null) {
                            Rect oldRect = reusedRects.get(id);
                            if (oldRect != null && (oldRect.left != rect.left || oldRect.top != rect.top)) {
                                view.setTranslationX(oldRect.left - rect.left);
                                view.setTranslationY(oldRect.top - rect.top);
                                view.animate().translationX(0f).translationY(0f).setDuration(230)
                                        .setInterpolator(enterEase).start();
                            }
                        } else {
                            view.setAlpha(0f);
                            view.setScaleX(0.92f);
                            view.setScaleY(0.92f);
                            view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
                                    .setInterpolator(enterEase).start();
                        }
                    }
                }
                view.measure(MeasureSpec.makeMeasureSpec(rect.width(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(rect.height(), MeasureSpec.EXACTLY));
            }
            if (reusedViews != null) {
                for (View unused : reusedViews.values()) {
                    resetViewState(unused);
                    recycle.add(unused);
                }
            }
            for (Map.Entry<View, Rect> entry : departing.entrySet()) {
                Rect dRect = entry.getValue();
                entry.getKey().measure(MeasureSpec.makeMeasureSpec(dRect.width(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(dRect.height(), MeasureSpec.EXACTLY));
            }
            while (recycle.size() > 48) recycle.removeLast();
            int measuredHeight = height;
            for (Rect dRect : departing.values()) measuredHeight = Math.max(measuredHeight, dRect.bottom);
            setMeasuredDimension(width, measuredHeight);
        }
        private int firstCandidate(int firstY, int width) {
            int lo = 0, hi = rectangles.length;
            int searchFloor = firstY - Math.round(width / .28f);
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (rectangles[mid].top < searchFloor) lo = mid + 1; else hi = mid;
            }
            return lo;
        }
        private int getScrollYOfWall() { return GalleryMasonry.this.getScrollY(); }
        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            for (Map.Entry<View, Rect> entry : departing.entrySet()) {
                Rect rect = entry.getValue();
                entry.getKey().layout(rect.left, rect.top, rect.right, rect.bottom);
            }
            for (Map.Entry<Integer, View> entry : children.entrySet()) {
                Rect rect = rectangles[entry.getKey()];
                entry.getValue().layout(rect.left, rect.top, rect.right, rect.bottom);
            }
        }
    }
}
