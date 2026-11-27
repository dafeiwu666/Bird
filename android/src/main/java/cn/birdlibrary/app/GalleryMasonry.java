package cn.birdlibrary.app;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import org.json.JSONObject;
import java.util.*;

final class GalleryMasonry extends ScrollView {
    interface Cells {
        View bind(int position, View recycled, int pictureHeight);
        void open(int position);
        void select(int position);
    }
    private final Wall wall;
    private final int margin, gap;
    private final Cells cells;
    private List<JSONObject> items = Collections.emptyList();
    private int columns = 2;
    private boolean updating;
    private boolean responsive;

    GalleryMasonry(Context context, Ui ui, Cells cells) {
        super(context);
        this.cells = cells;
        margin = ui.dp(5);
        gap = ui.dp(5);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        wall = new Wall(context);
        addView(wall, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }
    void showItems(List<JSONObject> entries, int columns, boolean responsive) {
        this.items = entries;
        this.columns = columns;
        this.responsive = responsive;
        wall.reset = true;
        wall.requestLayout();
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
        private final Map<Integer, View> children = new LinkedHashMap<>();
        private final ArrayDeque<View> recycle = new ArrayDeque<>();
        private int height, lastWidth;
        private boolean reset = true;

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
            lastWidth = width;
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
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            if (reset || width != lastWidth) {
                recycle.addAll(children.values());
                children.clear();
                removeAllViewsInLayout();
                positions(width);
                reset = false;
            }
            int viewport = GalleryMasonry.this.getHeight();
            if (viewport == 0) viewport = getResources().getDisplayMetrics().heightPixels;
            int firstY = Math.max(0, getScrollYOfWall() - viewport / 2);
            int lastY = getScrollYOfWall() + viewport + viewport / 2;
            Iterator<Map.Entry<Integer, View>> visible = children.entrySet().iterator();
            while (visible.hasNext()) {
                Map.Entry<Integer, View> entry = visible.next();
                Rect rect = rectangles[entry.getKey()];
                if (rect.bottom >= firstY && rect.top <= lastY) continue;
                removeViewInLayout(entry.getValue());
                recycle.add(entry.getValue());
                visible.remove();
            }
            int lo = 0, hi = rectangles.length;
            int searchFloor = firstY - Math.round(width / .28f);
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (rectangles[mid].top < searchFloor) lo = mid + 1; else hi = mid;
            }
            for (int i = lo; i < rectangles.length && rectangles[i].top <= lastY; i++) {
                Rect rect = rectangles[i];
                if (rect.bottom < firstY) continue;
                View view = children.get(i);
                if (view == null) {
                    int index = i;
                    view = cells.bind(i, recycle.pollFirst(), rect.height());
                    view.setOnClickListener(v -> cells.open(index));
                    view.setOnLongClickListener(v -> { cells.select(index); return true; });
                    addViewInLayout(view, -1, new ViewGroup.LayoutParams(rect.width(), rect.height()), true);
                    children.put(i, view);
                }
                view.measure(MeasureSpec.makeMeasureSpec(rect.width(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(rect.height(), MeasureSpec.EXACTLY));
            }
            while (recycle.size() > 48) recycle.removeLast();
            setMeasuredDimension(width, height);
        }
        private int getScrollYOfWall() { return GalleryMasonry.this.getScrollY(); }
        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            for (Map.Entry<Integer, View> entry : children.entrySet()) {
                Rect rect = rectangles[entry.getKey()];
                entry.getValue().layout(rect.left, rect.top, rect.right, rect.bottom);
            }
        }
    }
}
