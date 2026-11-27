package cn.birdlibrary.app;

import android.graphics.*;
import android.view.View;
import java.util.List;

final class AppearancePreview extends View {
    private final Appearance appearance;
    private final List<Bitmap> tiles;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private int wall, drawer, opacity, searchOpacity, toolbarOpacity, color;
    private Bitmap backdrop;
    private boolean showDrawer;
    AppearancePreview(MainActivity activity, List<Bitmap> tiles) {
        super(activity);
        this.tiles = tiles;
        appearance = activity.appearance;
        color = appearance.background();
        wall = appearance.percent(Appearance.WALL);
        drawer = appearance.percent(Appearance.DRAWER);
        opacity = appearance.percent(Appearance.OPACITY);
        searchOpacity = appearance.percent(Appearance.SEARCH_OPACITY);
        toolbarOpacity = appearance.percent(Appearance.TOOLBAR_OPACITY);
        backdrop = appearance.backdrop();
        setContentDescription("外观实时预览");
    }
    void color(int color) { this.color = color; invalidate(); }
    void image(Bitmap bitmap) { backdrop = bitmap; invalidate(); }
    void set(String key, int value) {
        if (Appearance.WALL.equals(key)) wall = value;
        else if (Appearance.DRAWER.equals(key)) { drawer = value; showDrawer = true; }
        else if (Appearance.SEARCH_OPACITY.equals(key)) searchOpacity = value;
        else if (Appearance.TOOLBAR_OPACITY.equals(key)) { toolbarOpacity = value; showDrawer = true; }
        else opacity = value;
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        box(canvas, color, 0, 0, w, h, 0);
        if (backdrop != null) {
            float ratio = Math.max(w / backdrop.getWidth(), h / backdrop.getHeight());
            float bw = backdrop.getWidth() * ratio, bh = backdrop.getHeight() * ratio;
            paint.setAlpha(Math.round(255 * opacity / 100f));
            canvas.drawBitmap(backdrop, null, new RectF((w-bw)/2, (h-bh)/2, (w+bw)/2, (h+bh)/2), paint);
            paint.setAlpha(255);
        }
        float gap = w * .018f;
        box(canvas, Appearance.withAlpha(0xff2b3046, searchOpacity), gap, gap, w-gap, h*.17f, gap);
        int cols = Math.max(1, Math.min(12, (int) (2.7f * 100 / wall)));
        float size = (w - (cols + 1) * gap) / cols;
        int total = Math.min(tiles.size(), cols * 2);
        for (int i = 0; i < Math.max(cols * 2, total); i++) {
            float x = gap + (i % cols) * (size + gap);
            float y = h * .21f + (i / cols) * (size * .7f + gap);
            RectF tile = new RectF(x, y, x + size, y + size * .7f);
            if (i < total) {
                int save = canvas.save();
                Path clip = new Path();
                clip.addRoundRect(tile, gap, gap, Path.Direction.CW);
                canvas.clipPath(clip);
                Bitmap bitmap = tiles.get(i);
                float scale = Math.max(tile.width()/bitmap.getWidth(), tile.height()/bitmap.getHeight());
                float bw = bitmap.getWidth()*scale, bh = bitmap.getHeight()*scale;
                canvas.drawBitmap(bitmap, null, new RectF(tile.centerX()-bw/2, tile.centerY()-bh/2,
                        tile.centerX()+bw/2, tile.centerY()+bh/2), paint);
                canvas.restoreToCount(save);
            } else if (tiles.isEmpty()) box(canvas, 0x805e7199, tile.left, tile.top, tile.right, tile.bottom, gap);
        }
        if (showDrawer) {
            float panel = Math.min(w * .88f, w * .64f * drawer / 100f);
            box(canvas, Appearance.withAlpha(0xff292e43, toolbarOpacity), gap, h * .21f, panel, h - gap * 1.5f, gap * 1.3f);
            paint.setColor(0xffe4ecff);
            paint.setTextSize(Math.max(9, h*.075f*drawer/100f));
            String[] labels = {"素材库", "全部", "未分类", "未标签", "文件夹"};
            for (int i = 0; i < labels.length; i++) canvas.drawText(labels[i], gap*2.2f, h*.31f + i*h*.132f, paint);
        }
    }
    private void box(Canvas canvas, int color, float left, float top, float right, float bottom, float corner) {
        paint.setColor(color);
        canvas.drawRoundRect(left, top, right, bottom, corner, corner, paint);
    }
}
