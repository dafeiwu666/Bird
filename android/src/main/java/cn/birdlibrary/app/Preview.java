package cn.birdlibrary.app;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.pdf.PdfRenderer;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.text.DateFormat;
import java.util.*;

final class Preview {
    final MainActivity activity;
    final Ui ui;
    final Data db;
    final String library;
    String id;
    JSONObject item;
    Dialog dialog;
    LinearLayout content;
    VideoView player;
    int page;
    int pages;
    private List<String> slides;
    private int slide;
    private int generation;
    private FrameLayout slideHost;
    private SlideFrame activeSlide;
    private TextView slideCount;
    private boolean moving;
    private final Map<Integer, SlideFrame> prepared = new HashMap<>();
    private final Set<Integer> loading = new HashSet<>();
    private int waiting = -1, direction;
    private boolean enabled = true;
    private final List<Bitmap> rendered = new ArrayList<>();
    private static final java.util.concurrent.ExecutorService MEDIA = java.util.concurrent.Executors.newFixedThreadPool(2);
    Preview(MainActivity activity, JSONObject item) {
        this.activity = activity; ui = activity.ui; db = activity.db;
        library = activity.library; this.item = item; id = item.optString("id");
    }
    void showImages(List<JSONObject> assets) {
        if (!isImage(item)) { show(); return; }
        slides = new ArrayList<>();
        for (JSONObject asset : assets) if (isImage(asset)) slides.add(asset.optString("id"));
        slide = Math.max(0, slides.indexOf(id));
        dialog = new Dialog(activity, R.style.BirdLightbox);
        dialog.setOnDismissListener(d -> releaseSlide());
        buildViewer();
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) window.setLayout(-1, -1);
        renderSlide();
    }
    private boolean isImage(JSONObject asset) {
        return asset.optString("mime").startsWith("image/") && db.file(asset) != null;
    }
    private void releaseSlide() {
        generation++;
        loading.clear();
        waiting = -1;
        enabled = false;
        for (SlideFrame frame : new HashSet<>(prepared.values())) removeFrame(frame);
        prepared.clear();
        if (activeSlide != null) removeFrame(activeSlide);
        activeSlide = null;
    }
    private void removeFrame(SlideFrame frame) {
        frame.animate().withEndAction(null).cancel();
        slideHost.removeView(frame);
        frame.dispose();
    }
    private int adjacent(int from, int step) {
        int index = from + step;
        return index < 0 || index >= slides.size() ? -1 : index;
    }
    private boolean step(int side) {
        int index = adjacent(slide, side);
        if (index < 0) return false;
        moving = true;
        waiting = index;
        direction = side;
        SlideFrame frame = prepared.get(index);
        if (frame == null) prepare(index);
        else switchSlide(index, frame, side);
        return true;
    }
    private void buildViewer() {
        FrameLayout root = new FrameLayout(activity) {
            private float x, y, rawX, rawY, lastX, lastY;
            private final TwoFingerTransform pinch = new TwoFingerTransform();
            private boolean swipe, dragging, multi, held, pan;
            private final HoldRing holdRing = new HoldRing(ui);
            private final Runnable hold = () -> {
                if (moving || activeSlide == null || !activeSlide.hits(x, y)) return;
                held = true;
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                options(this, rawX, rawY);
            };
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    x = event.getX(); y = event.getY(); rawX = event.getRawX(); rawY = event.getRawY();
                    boolean imageArea = !moving && activeSlide != null && y > ui.dp(52);
                    swipe = imageArea && activeSlide.zoom <= 1.015f;
                    pan = imageArea && !swipe && activeSlide.hits(x, y);
                    pinch.reset();
                    dragging = multi = held = false;
                    lastX = x;
                    lastY = y;
                    if (imageArea && activeSlide.hits(x, y)) holdRing.start(this, rawX, rawY, 240, 880, hold);
                }
                if (action == MotionEvent.ACTION_POINTER_DOWN) {
                    holdRing.cancel();
                    multi = true;
                    pan = swipe = false;
                    if (dragging) { settle(); dragging = false; }
                    pinch.reset();
                    pinch.update(event);
                }
                if (action == MotionEvent.ACTION_POINTER_UP) pinch.reset();
                if (action == MotionEvent.ACTION_MOVE && multi && !moving && activeSlide != null && pinch.update(event))
                    activeSlide.transform(pinch);
                float dx = event.getX() - x, dy = event.getY() - y;
                if (action == MotionEvent.ACTION_MOVE && Math.hypot(dx, dy) > ui.dp(7)) holdRing.cancel();
                if (held) {
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) held = false;
                    return true;
                }
                if (action == MotionEvent.ACTION_MOVE && pan && Math.hypot(dx, dy) > ui.dp(7)) {
                    activeSlide.pan(event.getX() - lastX, event.getY() - lastY);
                    lastX = event.getX();
                    lastY = event.getY();
                    return true;
                }
                if (action == MotionEvent.ACTION_MOVE && swipe) {
                    if (!dragging && Math.abs(dx) > ui.dp(8) && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                        cancelTarget(event);
                        dragging = true;
                        activeSlide.animate().cancel();
                    }
                    if (dragging) {
                        int side = dx < 0 ? 1 : -1;
                        boolean ready = prepared.containsKey(adjacent(slide, side));
                        place(dx * (ready ? 1f : adjacent(slide, side) < 0 ? .25f : .82f));
                        return true;
                    }
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    holdRing.cancel();
                    if (dragging) {
                        if (action != MotionEvent.ACTION_UP || Math.abs(dx) <= ui.dp(44) || !step(dx < 0 ? 1 : -1)) settle();
                        return true;
                    }
                    if (action == MotionEvent.ACTION_UP && !multi && !moving && y > ui.dp(52)
                            && Math.hypot(dx,dy) < ui.dp(9) && activeSlide != null && !activeSlide.hits(event.getX(),event.getY())) {
                        cancelTarget(event);
                        dialog.dismiss();
                        return true;
                    }
                }
                return super.dispatchTouchEvent(event);
            }
            private void cancelTarget(MotionEvent event) {
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
            @Override public boolean onTouchEvent(MotionEvent event) { return true; }
            @Override protected void onDetachedFromWindow() { holdRing.cancel(); super.onDetachedFromWindow(); }
        };
        slideHost = new FrameLayout(activity);
        FrameLayout.LayoutParams imageBounds = new FrameLayout.LayoutParams(-1, -1);
        imageBounds.setMargins(ui.dp(10), ui.dp(53), ui.dp(10), ui.dp(10));
        root.addView(slideHost, imageBounds);
        slideHost.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (!moving && r-l != or-ol) place(0);
        });

        LinearLayout top = ui.row();
        top.setPadding(ui.dp(14), ui.dp(4), ui.dp(8), 0);
        slideCount = ui.text("", 14, Ui.TEXT, true);
        ui.grow(top, slideCount);
        viewerButton(top, "↺", "复原图片位置", () -> { if (!moving && activeSlide != null) activeSlide.resetPosition(); });
        viewerButton(top, "ⓘ", "素材信息", () -> { if (!moving) showInfo(); });
        viewerButton(top, "×", "关闭预览", () -> dialog.dismiss());
        root.addView(top, new FrameLayout.LayoutParams(-1, ui.dp(52), Gravity.TOP));
        dialog.setContentView(root);
        updateCounter();
    }
    private void place(float offset) {
        int width = slideHost.getWidth();
        for (Map.Entry<Integer,SlideFrame> entry : prepared.entrySet())
            entry.getValue().setTranslationX((entry.getKey() - slide) * width + offset);
        if (activeSlide != null) activeSlide.setTranslationX(offset);
    }
    private void settle() {
        if (activeSlide == null) return;
        android.view.animation.DecelerateInterpolator easing = new android.view.animation.DecelerateInterpolator();
        int width = slideHost.getWidth();
        for (Map.Entry<Integer,SlideFrame> entry : prepared.entrySet())
            entry.getValue().animate().translationX((entry.getKey() - slide) * width).setDuration(175).setInterpolator(easing).start();
        if (!prepared.containsValue(activeSlide)) activeSlide.animate().translationX(0).setDuration(175).setInterpolator(easing).start();
    }
    private void updateCounter() { slideCount.setText((slide + 1) + " / " + slides.size()); }
    private void renderSlide() {
        generation++;
        loading.clear();
        for (SlideFrame frame : new HashSet<>(prepared.values())) if (frame != activeSlide) removeFrame(frame);
        prepared.clear();
        if (activeSlide == null) {
            activeSlide = new SlideFrame(item);
            activeSlide.status("正在加载…");
            slideHost.addView(activeSlide, new FrameLayout.LayoutParams(-1, -1));
        }
        waiting = slide;
        direction = 0;
        prepare(slide);
    }
    private void prepare(int index) {
        if (index < 0 || index >= slides.size() || prepared.containsKey(index) || !loading.add(index)) return;
        final int epoch = generation;
        final String assetId = slides.get(index);
        MEDIA.execute(() -> {
            JSONObject asset = db.find(library, "item", assetId);
            Drawable drawable = null;
            Bitmap bitmap = null;
            try {
                if (asset != null) {
                    File file = db.file(asset);
                    String mime = asset.optString("mime");
                    if ("image/gif".equals(mime) || "image/webp".equals(mime)) {
                        drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file), (decoder, info, source) -> {
                            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                            float factor = Math.min(1f, 1500f / Math.max(w, h));
                            decoder.setTargetSize(Math.max(1, Math.round(w * factor)), Math.max(1, Math.round(h * factor)));
                        });
                    } else {
                        bitmap = Data.image(file, 1260);
                        if (bitmap != null) bitmap.prepareToDraw();
                    }
                }
            } catch (Exception ignored) {}
            Bitmap pixels = bitmap;
            Drawable graphic = drawable;
            activity.runOnUiThread(() -> {
                if (epoch != generation || !enabled || !dialog.isShowing() || Math.abs(index - slide) > 1) {
                    if (epoch == generation) loading.remove(index);
                    if (pixels != null) pixels.recycle();
                    return;
                }
                loading.remove(index);
                if (asset == null) {
                    if (waiting == index) { waiting = -1; moving = false; settle(); }
                    return;
                }
                SlideFrame frame = new SlideFrame(asset);
                frame.bind(pixels, graphic);
                prepared.put(index, frame);
                float offset = activeSlide.getTranslationX();
                frame.setTranslationX(offset + (index - slide) * slideHost.getWidth());
                slideHost.addView(frame, new FrameLayout.LayoutParams(-1,-1));
                if (waiting == index) switchSlide(index, frame, direction);
            });
        });
    }
    private void switchSlide(int position, SlideFrame next, int direction) {
        SlideFrame previous = activeSlide;
        waiting = -1;
        for (SlideFrame frame : prepared.values()) frame.animate().cancel();
        previous.animate().cancel();
        activeSlide = next;
        item = next.asset;
        id = item.optString("id");
        int previousIndex = slide;
        slide = position;
        updateCounter();
        if (direction == 0 || slideHost.getWidth() == 0 || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            finishTransition(previous, previousIndex);
            return;
        }
        int width = slideHost.getWidth();
        android.view.animation.DecelerateInterpolator easing = new android.view.animation.DecelerateInterpolator(1.3f);
        for (Map.Entry<Integer,SlideFrame> entry : prepared.entrySet()) if (entry.getValue() != next)
            entry.getValue().animate().translationX((entry.getKey()-slide)*width).setDuration(200).setInterpolator(easing).start();
        next.animate().translationX(0).setDuration(200).setInterpolator(easing).withEndAction(() ->
                finishTransition(previous, previousIndex)).start();
        prepare(adjacent(slide, direction));
    }
    private void finishTransition(SlideFrame previous, int previousIndex) {
        if (!enabled) return;
        if (previous != activeSlide) {
            previous.pause();
            if (prepared.get(previousIndex) != previous) removeFrame(previous);
        }
        Iterator<Map.Entry<Integer,SlideFrame>> entries = prepared.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<Integer,SlideFrame> entry = entries.next();
            if (Math.abs(entry.getKey() - slide) <= 1) continue;
            removeFrame(entry.getValue());
            entries.remove();
        }
        place(0);
        activeSlide.play();
        moving = false;
        prepare(adjacent(slide, -1));
        prepare(adjacent(slide, 1));
    }
    private final class SlideFrame extends FrameLayout {
        final JSONObject asset;
        Picture picture;
        Bitmap pixels;
        AnimatedImageDrawable animation;
        View media;
        float zoom = 1, rotation = 0;
        SlideFrame(JSONObject asset) { super(activity); this.asset = asset; }
        void status(String message) {
            TextView label = ui.text(message, 14, Ui.TEXT, false);
            label.setGravity(Gravity.CENTER);
            addView(label, new FrameLayout.LayoutParams(-1, -1));
        }
        void bind(Bitmap bitmap, Drawable graphic) {
            if (bitmap != null) {
                pixels = bitmap;
                picture = new Picture(activity, bitmap, asset.optJSONArray("comments"),
                        asset.optInt("width"), asset.optInt("height"), false, false);
                media = picture;
            } else if (graphic != null) {
                ImageView image = new ImageView(activity);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                image.setImageDrawable(graphic);
                media = image;
                if (graphic instanceof AnimatedImageDrawable) animation = (AnimatedImageDrawable) graphic;
            } else status("无法预览此图片");
            if (media != null) addView(media, new FrameLayout.LayoutParams(-1, -1));
        }
        boolean hits(float x, float y) {
            if (media == null) return false;
            if (x < slideHost.getLeft() || x > slideHost.getRight() || y < slideHost.getTop() || y > slideHost.getBottom()) return false;
            float[] point = {x - slideHost.getLeft() - getTranslationX(), y - slideHost.getTop()};
            Matrix inverse = new Matrix();
            if (media.getMatrix().invert(inverse)) inverse.mapPoints(point);
            if (picture != null) return picture.image.contains(point[0],point[1]);
            ImageView image = (ImageView) media;
            Drawable drawable = image.getDrawable();
            float width = drawable.getIntrinsicWidth(), height = drawable.getIntrinsicHeight();
            if (width <= 0 || height <= 0) return false;
            RectF area = new RectF(0,0,width,height);
            image.getImageMatrix().mapRect(area);
            return area.contains(point[0],point[1]);
        }
        void transform(TwoFingerTransform gesture) {
            if (media == null) return;
            media.animate().cancel();
            float nextZoom = Math.max(.25f, Math.min(7, zoom * gesture.scale));
            float originX = slideHost.getLeft() + getTranslationX() + media.getWidth() / 2f;
            float originY = slideHost.getTop() + media.getHeight() / 2f;
            float[] center = {originX + media.getTranslationX(), originY + media.getTranslationY()};
            TwoFingerTransform.place(center, gesture.fromX, gesture.fromY, gesture.toX, gesture.toY,
                    nextZoom / zoom, gesture.rotation);
            rotation = (rotation + gesture.rotation) % 360f;
            zoom = nextZoom;
            media.setRotation(rotation);
            media.setScaleX(zoom);
            media.setScaleY(zoom);
            media.setTranslationX(center[0] - originX);
            media.setTranslationY(center[1] - originY);
        }
        void pan(float dx, float dy) {
            media.setTranslationX(media.getTranslationX() + dx);
            media.setTranslationY(media.getTranslationY() + dy);
        }
        void resetPosition() {
            if (media == null) return;
            zoom = 1f;
            rotation = 0f;
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                media.animate().rotation(0f).translationX(0f).translationY(0f)
                        .scaleX(1f).scaleY(1f).setDuration(190).start();
            } else {
                media.setRotation(0f);
                media.setTranslationX(0f);
                media.setTranslationY(0f);
                media.setScaleX(1f);
                media.setScaleY(1f);
            }
        }
        void play() { if (animation != null) animation.start(); }
        void pause() { if (animation != null) animation.stop(); }
        void dispose() {
            pause();
            animation = null;
            if (pixels != null) { pixels.recycle(); pixels = null; }
        }
    }
    private void viewerButton(LinearLayout row, String icon, String name, Runnable action) {
        TextView button = ui.button(icon, 0x002c3147, Ui.TEXT, action);
        button.setTextSize(23);
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription(name);
        row.addView(button, new LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)));
    }
    private LinearLayout infoBody;
    private void showInfo() {
        Dialog info = new Dialog(activity, R.style.BirdDrawer);
        LinearLayout panel = ui.column();
        panel.setPadding(ui.dp(8), ui.dp(7), ui.dp(8), ui.dp(9));
        ui.floatingSurface(panel);
        LinearLayout header = ui.row();
        ui.grow(header, ui.text("素材信息", 16, Ui.TEXT, true));
        header.addView(ui.button("关闭", Ui.MINT, Ui.ACCENT, info::dismiss));
        panel.addView(header);
        ui.separator(panel);
        infoBody = ui.column();
        ui.grow(panel, ui.scroll(infoBody));
        fillInfo();
        info.setContentView(panel);
        info.setOnDismissListener(d -> infoBody = null);
        info.show();
        Window window = info.getWindow();
        Rect visible = new Rect();
        slideHost.getWindowVisibleDisplayFrame(visible);
        window.setGravity(Gravity.TOP | Gravity.LEFT);
        window.setLayout(Math.min(ui.dp(320), visible.width() - ui.dp(20)),
                Math.min(ui.dp(570), visible.height() - ui.dp(57)));
        WindowManager.LayoutParams attrs = window.getAttributes();
        attrs.x = visible.left + ui.dp(10);
        attrs.y = visible.top + ui.dp(53);
        window.setAttributes(attrs);
        window.setDimAmount(.12f);
    }
    private void fillInfo() {
        infoBody.removeAllViews();
        content = infoBody;
        content.addView(ui.text(item.optString("name", "未命名"), 18, Ui.TEXT, true));
        content.addView(ui.text(describe(), 13, Ui.SUB, false));
        ui.space(content, 12);
        content.addView(ui.compact("编辑信息", "", false, this::edit, null));
        metadata();
    }
    void show() {
        dialog = new Dialog(activity, R.style.BirdDetail);
        dialog.setOnDismissListener(d -> {
            if (player != null) player.stopPlayback();
            for (Bitmap bitmap : rendered) if (!bitmap.isRecycled()) bitmap.recycle();
            rendered.clear();
            activity.refresh();
        });
        populate();
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setStatusBarColor(Ui.BG);
            window.setNavigationBarColor(Ui.BG);
            window.getDecorView().setSystemUiVisibility(0);
            window.setLayout(-1, -1);
        }
    }
    private void populate() {
        if (player != null) { player.stopPlayback(); player = null; }
        JSONObject newest = db.find(library, "item", id);
        if (newest != null) item = newest;
        LinearLayout root = ui.column();
        root.setBackgroundColor(ui.color(Ui.BG));
        LinearLayout top = ui.row();
        ui.floatingSurface(top);
        top.setPadding(ui.dp(12), ui.dp(8), ui.dp(15), ui.dp(8));
        top.addView(ui.button("‹ 返回", Ui.MINT, Ui.ACCENT, () -> dialog.dismiss()));
        ui.space(top, 13);
        ui.grow(top, ui.text("素材详情", 17, Ui.TEXT, true));
        top.addView(ui.button("更多", Ui.MINT, Ui.ACCENT, this::options));
        root.addView(top);
        content = ui.column();
        content.setPadding(ui.dp(18), 0, ui.dp(18), ui.dp(24));
        ui.grow(root, ui.scroll(content));
        dialog.setContentView(root);
        for (Bitmap bitmap : rendered) if (!bitmap.isRecycled()) bitmap.recycle();
        rendered.clear();
        media();
        ui.space(content, 11);
        content.addView(ui.text(item.optString("name", "未命名"), 26, Ui.TEXT, true));
        ui.space(content, 3);
        content.addView(ui.text(describe(), 13, Ui.SUB, false));
        ui.space(content, 11);
        LinearLayout actions = ui.row();
        ui.grow(actions, ui.button("编辑信息", Ui.BLUE, 0xffffffff, this::edit));
        ui.space(actions, 8);
        ui.grow(actions, ui.button("文件夹", Ui.MINT, Ui.ACCENT, () ->
                activity.organizer.pickFolders("编辑所属文件夹", Data.list(item, "folders"), values -> {
                    activity.organizer.replaceFolders(item, values); save();
                })));
        ui.space(actions, 8);
        ui.grow(actions, ui.button("分享", Ui.MINT, Ui.ACCENT, this::share));
        content.addView(actions);
        ui.space(content, 14);
        metadata();
    }
    private String describe() {
        List<String> details = new ArrayList<>();
        String ext = item.optString("ext");
        if (!ext.isEmpty()) details.add(ext.toUpperCase(Locale.ROOT));
        int width = item.optInt("width"), height = item.optInt("height");
        if (width > 0 && height > 0) details.add(width + " × " + height);
        long size = item.optLong("size");
        if (size > 0) details.add(android.text.format.Formatter.formatFileSize(activity, size));
        long length = item.optLong("duration") / 1000;
        if (length > 0) details.add(String.format(Locale.ROOT, "%d:%02d", length / 60, length % 60));
        int rating = item.optInt("rating");
        if (rating > 0) details.add(String.join("", Collections.nCopies(rating, "★")));
        return String.join(" · ", details);
    }
    private void media() {
        File file = db.file(item);
        String mime = item.optString("mime");
        if (file == null) {
            String url = item.optString("url");
            ui.option(content, url.isEmpty() ? "文字收藏" : "打开网页 ↗", url.isEmpty() ? item.optString("annotation") : url,
                    url.isEmpty() ? null : () -> open(url), null);
            return;
        }
        if (mime.startsWith("video/") || mime.startsWith("audio/")) {
            player = new VideoView(activity);
            player.setBackgroundColor(0xff14241e);
            player.setVideoURI(AssetProvider.uri(library, item));
            player.setOnErrorListener((v, what, extra) -> { ui.toast("系统无法播放此格式，可用其他应用打开"); return true; });
            LinearLayout controls = ui.row();
            ui.grow(controls, ui.button("播放 / 暂停", Ui.MINT, Ui.ACCENT, () -> {
                if (player.isPlaying()) player.pause(); else player.start();
            }));
            ui.space(controls, 7);
            ui.grow(controls, ui.button("标注当前时间", Ui.MINT, Ui.ACCENT,
                    () -> comment(Data.obj("duration", player.getCurrentPosition() / 1000d), -1)));
            content.addView(player, new LinearLayout.LayoutParams(-1, ui.dp(mime.startsWith("video/") ? 235 : 42)));
            content.addView(controls);
            return;
        }
        if (mime.startsWith("image/") || "application/pdf".equals(mime)) {
            FrameLayout stage = new FrameLayout(activity);
            stage.setBackground(ui.bg(Ui.MINT, 19, 0));
            stage.setClipToOutline(true);
            TextView loading = ui.text("正在加载预览…", 14, Ui.SUB, false);
            loading.setGravity(Gravity.CENTER);
            stage.addView(loading, new FrameLayout.LayoutParams(-1, -1));
            content.addView(stage, new LinearLayout.LayoutParams(-1, ui.dp(300)));
            LinearLayout controls = ui.row();
            if ("application/pdf".equals(mime)) {
                controls.addView(ui.button("上一页", Ui.MINT, Ui.ACCENT, () -> { if (page > 0) { page--; populate(); } }));
                ui.grow(controls, ui.text("  第 " + (page + 1) + " 页" + (pages == 0 ? "" : " / " + pages), 13, Ui.SUB, false));
                controls.addView(ui.button("下一页", Ui.MINT, Ui.ACCENT, () -> { if (page < pages - 1) { page++; populate(); } }));
            } else {
                ui.grow(controls, ui.button("框选标注", Ui.MINT, Ui.ACCENT, () -> region(file, true, false)));
                ui.space(controls, 7);
                ui.grow(controls, ui.button("裁剪", Ui.MINT, Ui.ACCENT, () -> region(file, true, true)));
            }
            content.addView(controls);
            int requestedPage = page;
            JSONArray annotations = item.optJSONArray("comments");
            int fileW = item.optInt("width"), fileH = item.optInt("height");
            MEDIA.execute(() -> {
                Bitmap bitmap = null;
                Drawable gif = null;
                int pageCount = 0;
                try {
                    if ("application/pdf".equals(mime)) {
                        try (PdfRenderer pdf = new PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))) {
                            pageCount = pdf.getPageCount();
                            if (requestedPage < pageCount) bitmap = pdfPage(pdf, requestedPage, 1250);
                        }
                    } else if ("image/gif".equals(mime) || "image/webp".equals(mime)) {
                        gif = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file), (decoder, info, source) -> {
                            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                            float ratio = Math.min(1, 1440f / Math.max(w, h));
                            decoder.setTargetSize(Math.max(1, Math.round(w * ratio)), Math.max(1, Math.round(h * ratio)));
                        });
                    } else bitmap = Data.image(file, 1300);
                } catch (Exception ignored) {}
                Bitmap ready = bitmap;
                Drawable animation = gif;
                int count = pageCount;
                activity.runOnUiThread(() -> {
                    if (!dialog.isShowing() || !stage.isAttachedToWindow()) { if (ready != null) ready.recycle(); return; }
                    if (count > 0) pages = count;
                    if (ready != null) {
                        rendered.add(ready);
                        stage.removeAllViews();
                        stage.addView(new Picture(activity, ready, annotations, fileW, fileH, false, false), new FrameLayout.LayoutParams(-1, -1));
                    } else if (animation != null) {
                        stage.removeAllViews();
                        ImageView image = new ImageView(activity);
                        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        image.setImageDrawable(animation);
                        stage.addView(image, new FrameLayout.LayoutParams(-1, -1));
                        if (animation instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) animation).start();
                    } else loading.setText("可使用其他应用预览此文件");
                });
            });
            return;
        }
        if (mime.startsWith("text/")) {
            try (InputStream input = new FileInputStream(file)) {
                byte[] bytes = new byte[(int) Math.min(file.length(), 32768)];
                int offset = 0;
                while (offset < bytes.length) {
                    int n = input.read(bytes, offset, bytes.length - offset);
                    if (n < 0) break;
                    offset += n;
                }
                String text = new String(bytes, 0, offset, java.nio.charset.StandardCharsets.UTF_8);
                TextView preview = ui.text(text, 14, Ui.TEXT, false);
                preview.setTextIsSelectable(true);
                preview.setMaxLines(24);
                preview.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
                preview.setBackground(ui.bg(Ui.PAPER, 16, Ui.LINE));
                content.addView(preview);
            } catch (IOException ignored) {}
        } else ui.option(content, "用其他应用打开原件 ↗", item.optString("ext").toUpperCase(Locale.ROOT), this::openFile, null);
    }
    private void metadata() {
        String url = item.optString("url"), note = item.optString("annotation");
        if (!url.isEmpty()) ui.option(content, "来源网址 ↗", url, () -> open(url), () -> copy(url));
        String original = item.optString("originalUrl");
        if (!original.isEmpty() && !original.equals(url)) ui.option(content, "素材直链 ↗", original, () -> open(original), () -> copy(original));
        List<String> originalInfo = new ArrayList<>();
        for (String part : new String[]{item.optString("mediaRole"), item.optString("originalName"),
                item.optString("sourceSite"), item.optString("sourceAuthor"), item.optString("sourcePublished"),
                item.optString("camera"), item.optString("takenAt")})
            if (!part.isEmpty()) originalInfo.add(part);
        if (!originalInfo.isEmpty()) ui.option(content, "原件信息", String.join(" · ", originalInfo), null, null);
        if (!note.isEmpty()) ui.option(content, "备注", note, this::edit, () -> copy(note));
        List<String> tags = Data.list(item, "tags");
        ui.option(content, "标签", tags.isEmpty() ? "点按添加" : "#" + String.join("  #", tags), () ->
                activity.organizer.pickTags("编辑素材标签", tags, true, values -> {
                    Data.set(item, "tags", new JSONArray(values)); save();
                }), null);
        List<String> folders = new ArrayList<>();
        for (String id : Data.list(item, "folders")) {
            String path = activity.organizer.folderPath(id);
            if (!path.isEmpty()) folders.add(path);
        }
        ui.option(content, "所属文件夹", folders.isEmpty() ? "点按选择" : String.join("、", folders), () ->
                activity.organizer.pickFolders("编辑所属文件夹", Data.list(item, "folders"), values -> {
                    activity.organizer.replaceFolders(item, values); save();
                }), null);
        List<String> colors = Data.list(item, "palette");
        if (!colors.isEmpty()) {
            activity.section(content, "主要颜色");
            LinearLayout swatches = ui.row();
            for (String hex : colors) {
                int color;
                try { color = Color.parseColor(hex); } catch (IllegalArgumentException error) { continue; }
                TextView swatch = ui.button("", color, Ui.TEXT, () -> copy(hex));
                swatch.setContentDescription(hex);
                swatches.addView(swatch, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(40)));
                ui.space(swatches, 8);
            }
            content.addView(swatches, new LinearLayout.LayoutParams(-1, -2));
            ui.space(content, 8);
        }
        List<JSONObject> comments = Data.objects(item.optJSONArray("comments"));
        if (!comments.isEmpty()) activity.section(content, "批注 · " + comments.size());
        for (int i = 0; i < comments.size(); i++) {
            int index = i;
            JSONObject noteEntry = comments.get(i);
            String highlight = noteEntry.has("duration") ? "时间 " + noteEntry.optDouble("duration") + " 秒" : "画面区域";
            String caption = noteEntry.optString("annotation", "批注"), title = noteEntry.optString("name");
            if (!title.isEmpty() && !title.equals(caption)) highlight += "\n" + caption;
            ui.option(content, title.isEmpty() ? caption : title, highlight, () -> {
                if (noteEntry.has("duration") && player != null) {
                    player.seekTo((int) (noteEntry.optDouble("duration") * 1000)); player.start();
                } else comment(noteEntry, index);
            }, () -> {
                String link = noteEntry.optString("url");
                ui.choose("批注", link.isEmpty() ? new String[]{"编辑", "删除"} : new String[]{"编辑", "打开批注链接", "删除"},
                        choice -> {
                            if (choice == 0) comment(noteEntry, index);
                            else if (choice == 1 && !link.isEmpty()) open(link);
                            else { comments.remove(index); Data.set(item, "comments", new JSONArray(comments)); save(); }
                        });
            });
        }
        long created = item.optLong("created");
        String origin = item.optString("origin");
        if (created > 0 || !origin.isEmpty()) ui.option(content, "采集信息",
                (created > 0 ? DateFormat.getDateTimeInstance().format(new Date(created)) : "") + (origin.isEmpty() ? "" : "\n" + origin), null, null);
    }
    private void edit() {
        LinearLayout form = ui.dialogPanel();
        Map<String,EditText> fields = new LinkedHashMap<>();
        int text = InputType.TYPE_CLASS_TEXT;
        int url = text | InputType.TYPE_TEXT_VARIATION_URI;
        editable(form, fields, "name", "素材名称", text);
        editable(form, fields, "url", "来源网址", url);
        editable(form, fields, "originalUrl", "素材直链", url);
        editable(form, fields, "annotation", "备注（素材注释）", text | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        activity.section(form, "来源信息");
        editable(form, fields, "sourceSite", "来源站点", text);
        editable(form, fields, "sourceAuthor", "作者", text);
        editable(form, fields, "sourcePublished", "来源发布日期", text);
        editable(form, fields, "originalName", "原始文件名", text);
        editable(form, fields, "origin", "采集来源说明", text);
        List<String> tags = new ArrayList<>(Data.list(item, "tags"));
        List<String> folders = new ArrayList<>(Data.list(item, "folders"));
        TextView tagsButton = ui.button("标签 · " + tags.size(), Ui.MINT, Ui.ACCENT, () -> {});
        tagsButton.setOnClickListener(v -> activity.organizer.pickTags("编辑素材标签", tags, true, values -> {
            tags.clear(); tags.addAll(values); tagsButton.setText("标签 · " + tags.size());
        }));
        form.addView(tagsButton);
        TextView foldersButton = ui.button("所属文件夹 · " + folders.size(), Ui.MINT, Ui.ACCENT, () -> {});
        foldersButton.setOnClickListener(v -> activity.organizer.pickFolders("编辑所属文件夹", folders, values -> {
            folders.clear(); folders.addAll(values); foldersButton.setText("所属文件夹 · " + folders.size());
        }));
        form.addView(foldersButton);
        form.addView(ui.text("评分", 13, Ui.SUB, true));
        RatingBar stars = new RatingBar(activity);
        stars.setNumStars(5); stars.setStepSize(1); stars.setRating(item.optInt("rating"));
        form.addView(stars, new LinearLayout.LayoutParams(-2, -2));
        AlertDialog edit = ui.alert().setTitle("编辑素材").setView(ui.scroll(form)).setNegativeButton("取消", null)
                .setPositiveButton("保存", null).create();
        edit.setOnShowListener(d -> edit.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            EditText name = fields.get("name");
            if (Ui.value(name).isEmpty()) { name.setError("请输入素材名称"); name.requestFocus(); return; }
            if (!validWebField(fields.get("url")) || !validWebField(fields.get("originalUrl"))) return;
            fields.forEach((key, field) -> Data.set(item, key, Ui.value(field)));
            Data.set(item, "tags", new JSONArray(tags));
            activity.organizer.replaceFolders(item, folders);
            Data.set(item, "rating", (int) stars.getRating());
            edit.dismiss();
            save();
        }));
        edit.show();
    }
    private void editable(LinearLayout form, Map<String,EditText> fields, String key, String label, int type) {
        fields.put(key, ui.field(form, label, item.optString(key), type));
    }
    private boolean validWebField(EditText field) {
        String value = Ui.value(field);
        if (value.isEmpty()) return true;
        Uri address = Uri.parse(value);
        if (("https".equalsIgnoreCase(address.getScheme()) || "http".equalsIgnoreCase(address.getScheme()))
                && address.getHost() != null && !address.getHost().isEmpty() && !value.matches(".*\\s.*")) return true;
        field.setError("请输入完整的 http 或 https 链接");
        field.requestFocus();
        return false;
    }
    private void options() { options(null, 0, 0); }
    private void choices(View anchor, float x, float y, String title, String[] labels, java.util.function.IntConsumer choice) {
        if (anchor == null) ui.choose(title, labels, choice);
        else ui.menu(anchor, x, y, labels, choice);
    }
    private void options(View anchor, float x, float y) {
        Map<String,Runnable> menu = new LinkedHashMap<>();
        if (anchor != null && activeSlide != null && activeSlide.media != null)
            menu.put("复原图片位置", activeSlide::resetPosition);
        if (item.optBoolean("trashed")) {
            menu.put("恢复", () -> { activity.setTrash(Collections.singletonList(item), false); dialog.dismiss(); });
            menu.put("永久删除", () -> ui.ask("永久删除", item.optString("name"), "删除", () -> {
                activity.job("正在删除…", () -> { db.purge(library, item); return "已永久删除"; }); dialog.dismiss();
            }));
            List<String> labels = new ArrayList<>(menu.keySet());
            choices(anchor, x, y, "回收站", labels.toArray(new String[0]), index -> menu.get(labels.get(index)).run());
            return;
        }
        File file = db.file(item);
        if (isImage(item)) {
            menu.put("框选标注", () -> region(file, true, false));
            menu.put("裁剪", () -> region(file, true, true));
            menu.put("顺时针旋转 90°", () -> transformImage(true));
            menu.put("水平翻转", () -> transformImage(false));
        }
        menu.put("分享", this::share);
        menu.put("运行动作", () -> { activity.organizer.runAction(Collections.singletonList(item)); dialog.dismiss(); });
        if (file != null) {
            menu.put("用其他应用打开", this::openFile);
            menu.put("保存原件到手机", () -> activity.exportFile(item));
            menu.put("替换原件", () -> { activity.replaceFile(item); dialog.dismiss(); });
        }
        menu.put("移到回收站", () -> { activity.setTrash(Collections.singletonList(item), true); dialog.dismiss(); });
        List<String> labels = new ArrayList<>(menu.keySet());
        choices(anchor, x, y, "素材操作", labels.toArray(new String[0]), index -> menu.get(labels.get(index)).run());
    }
    private void save() {
        activity.saveItems(Collections.singletonList(item));
        if (slides == null) populate();
        else {
            renderSlide();
            if (infoBody != null) fillInfo();
        }
    }
    private void open(String url) {
        Uri uri = Uri.parse(url);
        if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) { ui.toast("无法打开此网址"); return; }
        launch(new Intent(Intent.ACTION_VIEW, uri));
    }
    private void openFile() {
        Uri uri = AssetProvider.uri(library, item);
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.optString("mime", "*/*"))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        launch(ShareActivity.externalChooser(activity, view, "用其他应用打开"));
    }
    private void share() {
        Intent share = new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_SUBJECT, item.optString("name"));
        String url = item.optString("url");
        if (db.file(item) != null) {
            Uri uri = AssetProvider.uri(library, item);
            share.setType(item.optString("mime", "application/octet-stream")).putExtra(Intent.EXTRA_STREAM, uri)
                    .setClipData(ClipData.newUri(activity.getContentResolver(), Data.fileName(item), uri));
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (!url.isEmpty()) share.putExtra(Intent.EXTRA_TEXT, url);
        } else share.setType("text/plain").putExtra(Intent.EXTRA_TEXT, url.isEmpty() ? item.optString("annotation") : url);
        launch(Intent.createChooser(share, "分享素材"));
    }
    private void launch(Intent intent) {
        try { activity.startActivity(intent); } catch (ActivityNotFoundException error) { ui.toast("没有可打开此内容的应用"); }
    }
    private void copy(String text) {
        activity.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Bird", text));
        ui.toast("已复制");
    }
    private void comment(JSONObject entry, int index) {
        LinearLayout form = ui.dialogPanel();
        EditText title = ui.field(form, "批注名称", entry.optString("name"), InputType.TYPE_CLASS_TEXT);
        EditText body = ui.field(form, "批注内容", entry.optString("annotation"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        EditText link = ui.field(form, "批注链接", entry.optString("url"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        AlertDialog edit = ui.alert().setTitle(index < 0 ? "新建批注" : "编辑批注").setView(ui.scroll(form))
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        edit.setOnShowListener(d -> edit.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (Ui.value(body).isEmpty()) { body.setError("请输入批注内容"); body.requestFocus(); return; }
            if (!validWebField(link)) return;
            List<JSONObject> comments = Data.objects(item.optJSONArray("comments"));
            Data.set(entry, "name", Ui.value(title));
            Data.set(entry, "annotation", Ui.value(body));
            Data.set(entry, "url", Ui.value(link));
            if (index < 0) { Data.set(entry, "id", Data.id()); comments.add(entry); }
            else comments.set(index, entry);
            Data.set(item, "comments", new JSONArray(comments));
            edit.dismiss();
            save();
        }));
        edit.show();
    }
    private void region(File file, boolean selection, boolean crop) {
        Bitmap bitmap = Data.image(file, 1400);
        if (bitmap == null) { ui.toast("此格式无法在 Bird 中处理"); return; }
        int w = item.optInt("width", bitmap.getWidth()), h = item.optInt("height", bitmap.getHeight());
        Picture picture = new Picture(activity, bitmap, item.optJSONArray("comments"), w, h, selection, !selection);
        LinearLayout layout = ui.column();
        TextView hint = ui.text(selection ? "沿对角线拖动画出区域" : "双指缩放，拖动查看", 13, Ui.SUB, false);
        hint.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        layout.addView(hint);
        layout.addView(picture, new LinearLayout.LayoutParams(-1, ui.dp(Math.min(540, activity.getResources().getConfiguration().screenHeightDp * .64f))));
        AlertDialog.Builder builder = ui.alert().setTitle(crop ? "裁剪图片" : selection ? "框选批注" : item.optString("name"))
                .setView(layout).setNegativeButton("关闭", null).setOnDismissListener(d -> bitmap.recycle());
        if (selection) builder.setPositiveButton(crop ? "应用裁剪" : "写批注", (d, n) -> {
            RectF rect = picture.selection;
            if (rect.width() < .005f || rect.height() < .005f) { ui.toast("请先拖动画出区域"); return; }
            JSONObject geometry = Data.obj("x", Math.round(rect.left * w), "y", Math.round(rect.top * h),
                    "width", Math.max(1, Math.round(rect.width() * w)), "height", Math.max(1, Math.round(rect.height() * h)));
            if (crop) createCrop(geometry);
            else comment(geometry, -1);
        });
        builder.show();
    }
    private void createCrop(JSONObject area) {
        editPixels("裁剪", source -> {
            BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(source.getAbsolutePath(), false);
            if (decoder == null) throw new IOException("此文件无法裁剪");
            try {
                int x = area.optInt("x"), y = area.optInt("y");
                Rect crop = new Rect(x, y, Math.min(decoder.getWidth(), x + area.optInt("width")),
                        Math.min(decoder.getHeight(), y + area.optInt("height")));
                if (crop.width() <= 0 || crop.height() <= 0) throw new IOException("裁剪区域超出图片");
                if ((long) crop.width() * crop.height() > 26000000L) throw new IOException("请缩小裁剪区域");
                Bitmap pixels = decoder.decodeRegion(crop, new BitmapFactory.Options());
                if (pixels == null) throw new IOException("裁剪失败");
                return new PixelChange(pixels, translation(-crop.left, -crop.top));
            } finally {
                decoder.recycle();
            }
        });
    }
    private void transformImage(boolean rotate) {
        editPixels(rotate ? "旋转" : "翻转", source -> {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(source.getPath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("此格式无法处理");
            if ((long) bounds.outWidth * bounds.outHeight > 26000000L) throw new IOException("图片超过当前编辑尺寸上限");
            Bitmap bitmap = BitmapFactory.decodeFile(source.getPath());
            if (bitmap == null) throw new IOException("无法读取原图");
            Bitmap result = null;
            try {
                Matrix operation = new Matrix();
                Matrix coordinates = new Matrix();
                if (rotate) {
                    operation.setRotate(90);
                    coordinates.setRotate(90);
                    coordinates.postTranslate(bitmap.getHeight(), 0);
                } else {
                    operation.setScale(-1, 1);
                    coordinates.setScale(-1, 1);
                    coordinates.postTranslate(bitmap.getWidth(), 0);
                }
                result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), operation, true);
                return new PixelChange(result, coordinates);
            } finally {
                if (bitmap != result) bitmap.recycle();
            }
        });
    }
    private static Matrix translation(int dx, int dy) {
        Matrix matrix = new Matrix();
        matrix.setTranslate(dx,dy);
        return matrix;
    }
    private static final class PixelChange {
        final Bitmap bitmap;
        final Matrix geometry;
        PixelChange(Bitmap bitmap, Matrix geometry) { this.bitmap = bitmap; this.geometry = geometry; }
    }
    private interface PixelEdit { PixelChange edit(File source) throws IOException; }
    private void editPixels(String title, PixelEdit edit) {
        String material = id;
        String version = item.optString("sha256");
        AlertDialog busy = ui.alert().setMessage("正在" + title + "…").setCancelable(false).show();
        Data.IO.execute(() -> {
            String error = null;
            PixelChange change = null;
            try {
                JSONObject current = db.find(library, "item", material);
                if (current == null || !version.equals(current.optString("sha256"))) throw new IOException("素材已经变化，请重新打开");
                File file = db.file(current);
                String mime = current.optString("mime");
                if ("image/gif".equals(mime) || "image/webp".equals(mime)) {
                    Drawable check = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file),
                            (decoder, info, source) -> decoder.setTargetSize(1, 1));
                    if (check instanceof AnimatedImageDrawable) throw new IOException("动图可预览旋转，原件保持原动画");
                }
                change = edit.edit(file);
                writeEdited(current, change);
                db.changed();
            } catch (Exception problem) {
                error = problem.getMessage() == null ? "无法处理图片" : problem.getMessage();
            } finally {
                if (change != null) change.bitmap.recycle();
            }
            String feedback = error;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                busy.dismiss();
                if (feedback != null) { ui.toast(feedback); return; }
                if (dialog.isShowing() && id.equals(material)) {
                    JSONObject updated = db.find(library, "item", material);
                    if (updated != null) { item = updated; renderSlide(); }
                }
                ui.toast("已" + title + "原素材");
            });
        });
    }
    private void writeEdited(JSONObject item, PixelChange change) throws Exception {
        String mime = item.optString("mime");
        Bitmap.CompressFormat format = Bitmap.CompressFormat.PNG;
        String ext = "png";
        if ("image/jpeg".equals(mime)) {
            format = Bitmap.CompressFormat.JPEG;
            ext = "jpeg".equals(item.optString("ext")) ? "jpeg" : "jpg";
        } else if ("image/webp".equals(mime)) {
            format = Bitmap.CompressFormat.WEBP_LOSSLESS;
            ext = "webp";
        } else mime = "image/png";
        File temporary = File.createTempFile("bird-edited-", "." + ext, activity.getCacheDir());
        try {
            try (OutputStream output = new FileOutputStream(temporary)) {
                if (!change.bitmap.compress(format, 97, output)) throw new IOException("无法编码图片");
            }
            JSONObject incoming = Data.obj("ext", ext, "mime", mime);
            try (InputStream input = new FileInputStream(temporary)) { db.ingest(input, incoming, ""); }
            List<JSONObject> adjusted = new ArrayList<>();
            for (JSONObject comment : Data.objects(item.optJSONArray("comments"))) {
                if (comment.has("x") && comment.has("width")) {
                    float x = (float) comment.optDouble("x", 0), y = (float) comment.optDouble("y", 0);
                    RectF rect = new RectF(x, y, x + (float) comment.optDouble("width", 0), y + (float) comment.optDouble("height", 0));
                    change.geometry.mapRect(rect);
                    if (!rect.intersect(0, 0, change.bitmap.getWidth(), change.bitmap.getHeight())) continue;
                    Data.set(comment, "x", Math.round(rect.left)); Data.set(comment, "y", Math.round(rect.top));
                    Data.set(comment, "width", Math.max(1, Math.round(rect.width())));
                    Data.set(comment, "height", Math.max(1, Math.round(rect.height())));
                }
                adjusted.add(comment);
            }
            if (item.has("comments")) Data.set(item, "comments", new JSONArray(adjusted));
            db.replaceAsset(library, item, incoming);
        } finally { temporary.delete(); }
    }
    private static Bitmap pdfPage(PdfRenderer pdf, int index, int size) {
        try (PdfRenderer.Page page = pdf.openPage(index)) {
            float ratio = (float) size / Math.max(page.getWidth(), page.getHeight());
            Bitmap bitmap = Bitmap.createBitmap(Math.max(1, (int) (page.getWidth() * ratio)),
                    Math.max(1, (int) (page.getHeight() * ratio)), Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.WHITE);
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return bitmap;
        }
    }
    static Bitmap thumbnail(File file, String mime, int size) {
        try {
            if (mime.startsWith("image/")) return Data.image(file, size);
            if (mime.startsWith("video/")) {
                try (MediaMetadataRetriever media = new MediaMetadataRetriever()) {
                    media.setDataSource(file.getAbsolutePath());
                    return media.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size, size);
                }
            }
            if ("application/pdf".equals(mime)) try (PdfRenderer pdf = new PdfRenderer(
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))) {
                if (pdf.getPageCount() > 0) return pdfPage(pdf, 0, size);
            }
        } catch (Exception ignored) {}
        return null;
    }
    private static final class Picture extends View {
        final Bitmap bitmap;
        final JSONArray comments;
        final int width, height;
        final boolean select, zoomable;
        final RectF image = new RectF(), selection = new RectF();
        final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final ScaleGestureDetector detector;
        float zoom = 1, shiftX, shiftY, startX, startY, lastX, lastY;
        Picture(Context context, Bitmap bitmap, JSONArray comments, int width, int height, boolean select, boolean zoomable) {
            super(context);
            this.bitmap = bitmap; this.comments = comments; this.width = width; this.height = height;
            this.select = select; this.zoomable = zoomable;
            detector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector gesture) {
                    zoom = Math.min(7, Math.max(1, zoom * gesture.getScaleFactor()));
                    if (zoom <= 1.015f) { zoom = 1; shiftX = 0; shiftY = 0; }
                    invalidate();
                    return true;
                }
            });
        }
        @Override protected void onDraw(Canvas canvas) {
            if (bitmap.isRecycled()) return;
            float scale = Math.min(getWidth() / (float) bitmap.getWidth(), getHeight() / (float) bitmap.getHeight()) * zoom;
            float w = bitmap.getWidth() * scale, h = bitmap.getHeight() * scale;
            float l = (getWidth() - w) / 2 + shiftX, t = (getHeight() - h) / 2 + shiftY;
            image.set(l, t, l + w, t + h);
            canvas.drawBitmap(bitmap, null, image, brush);
            if (width > 0 && height > 0) for (JSONObject entry : Data.objects(comments)) if (entry.has("x") && entry.has("width")) {
                float x = (float) (entry.optDouble("x") / width), y = (float) (entry.optDouble("y") / height);
                float right = x + (float) (entry.optDouble("width") / width), bottom = y + (float) (entry.optDouble("height") / height);
                outline(canvas, new RectF(x, y, right, bottom), 0xffdcf5bd);
            }
            if (select && !selection.isEmpty()) outline(canvas, selection, 0xff53ffad);
        }
        private void outline(Canvas canvas, RectF rect, int color) {
            brush.setStyle(Paint.Style.STROKE); brush.setStrokeWidth(3); brush.setColor(color);
            canvas.drawRect(image.left + rect.left * image.width(), image.top + rect.top * image.height(),
                    image.left + rect.right * image.width(), image.top + rect.bottom * image.height(), brush);
            brush.setStyle(Paint.Style.FILL);
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent event) {
            if (!select && !zoomable) return false;
            float x = event.getX(), y = event.getY();
            int action = event.getActionMasked();
            if (zoomable) {
                detector.onTouchEvent(event);
                if (action == MotionEvent.ACTION_MOVE && !detector.isInProgress() && event.getPointerCount() == 1 && zoom > 1) {
                    shiftX += x - lastX; shiftY += y - lastY; invalidate();
                }
                lastX = x; lastY = y;
                return true;
            }
            if (image.isEmpty()) return false;
            float nx = Math.max(0, Math.min(1, (x - image.left) / image.width()));
            float ny = Math.max(0, Math.min(1, (y - image.top) / image.height()));
            if (action == MotionEvent.ACTION_DOWN) { startX = nx; startY = ny; selection.setEmpty(); }
            else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)
                selection.set(Math.min(startX, nx), Math.min(startY, ny), Math.max(startX, nx), Math.max(startY, ny));
            invalidate();
            return true;
        }
    }
}
