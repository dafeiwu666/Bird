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
        for (int i = 0; i < slideHost.getChildCount(); i++) {
            View view = slideHost.getChildAt(i);
            view.animate().withEndAction(null).cancel();
            ((SlideFrame) view).dispose();
        }
        slideHost.removeAllViews();
        activeSlide = null;
    }
    private boolean step(int direction) {
        int next = slide + direction;
        while (next >= 0 && next < slides.size()) {
            JSONObject asset = db.find(library, "item", slides.get(next));
            if (asset != null && isImage(asset)) {
                moving = true;
                loadSlide(asset, next, direction);
                return true;
            }
            next += direction;
        }
        return false;
    }
    private void buildViewer() {
        FrameLayout root = new FrameLayout(activity) {
            private float x, y;
            private boolean swipe, dragging;
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    x = event.getX(); y = event.getY();
                    swipe = !moving && activeSlide != null && y > ui.dp(56)
                            && (activeSlide.picture == null || activeSlide.picture.zoom == 1);
                    dragging = false;
                }
                if (action == MotionEvent.ACTION_POINTER_DOWN) {
                    if (dragging) { settle(); dragging = false; swipe = false; return true; }
                    swipe = false;
                }
                float distance = event.getX() - x;
                if (action == MotionEvent.ACTION_MOVE && swipe) {
                    if (!dragging && Math.abs(distance) > ui.dp(8) && Math.abs(distance) > Math.abs(event.getY() - y) * 1.3f) {
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        dragging = true;
                        activeSlide.animate().cancel();
                    }
                    if (dragging) {
                        boolean end = (distance > 0 && slide == 0) || (distance < 0 && slide == slides.size() - 1);
                        activeSlide.setTranslationX(distance * (end ? .25f : .84f));
                        return true;
                    }
                }
                if (action == MotionEvent.ACTION_UP && swipe) {
                    if (Math.abs(distance) > ui.dp(46) && Math.abs(distance) > Math.abs(event.getY() - y) * 1.4f) {
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                        if (!step(distance < 0 ? 1 : -1)) settle();
                        return true;
                    }
                }
                if (dragging && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
                    solveCancelledDrag();
                    return true;
                }
                return super.dispatchTouchEvent(event);
            }
            private void solveCancelledDrag() { dragging = false; settle(); }
            @Override public boolean onTouchEvent(MotionEvent event) { return true; }
        };
        slideHost = new FrameLayout(activity);
        FrameLayout.LayoutParams imageBounds = new FrameLayout.LayoutParams(-1, -1);
        imageBounds.setMargins(ui.dp(10), ui.dp(56), ui.dp(10), ui.dp(12));
        root.addView(slideHost, imageBounds);

        LinearLayout top = ui.row();
        top.setPadding(ui.dp(14), ui.dp(4), ui.dp(8), 0);
        slideCount = ui.text("", 14, Ui.TEXT, true);
        ui.grow(top, slideCount);
        viewerButton(top, "ⓘ", "素材信息", () -> { if (!moving) showInfo(); });
        viewerButton(top, "⋯", "素材操作", () -> { if (!moving) options(); });
        viewerButton(top, "×", "关闭预览", () -> dialog.dismiss());
        root.addView(top, new FrameLayout.LayoutParams(-1, ui.dp(52), Gravity.TOP));
        dialog.setContentView(root);
        updateCounter();
    }
    private void settle() {
        if (activeSlide != null) activeSlide.animate().translationX(0).setDuration(245)
                .setInterpolator(new android.view.animation.OvershootInterpolator(.8f)).start();
    }
    private void updateCounter() { slideCount.setText((slide + 1) + " / " + slides.size()); }
    private void renderSlide() { loadSlide(item, slide, 0); }
    private void loadSlide(JSONObject current, int position, int direction) {
        int request = ++generation;
        if (activeSlide == null) {
            activeSlide = new SlideFrame();
            activeSlide.status("正在加载…");
            slideHost.addView(activeSlide, new FrameLayout.LayoutParams(-1, -1));
        }
        File file = db.file(current);
        String mime = current.optString("mime");
        MEDIA.execute(() -> {
            Drawable drawable = null;
            Bitmap bitmap = null;
            try {
                if ("image/gif".equals(mime) || "image/webp".equals(mime)) {
                    drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file), (decoder, info, source) -> {
                        int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                        float factor = Math.min(1f, 1800f / Math.max(w, h));
                        decoder.setTargetSize(Math.max(1, Math.round(w * factor)), Math.max(1, Math.round(h * factor)));
                    });
                } else bitmap = Data.image(file, 2000);
            } catch (Exception ignored) {}
            Bitmap pixels = bitmap;
            Drawable graphic = drawable;
            activity.runOnUiThread(() -> {
                if (request != generation || !dialog.isShowing()) {
                    if (pixels != null) pixels.recycle();
                    return;
                }
                SlideFrame next = new SlideFrame();
                next.bind(current, pixels, graphic);
                switchSlide(next, position, current, direction);
            });
        });
    }
    private void switchSlide(SlideFrame next, int position, JSONObject current, int direction) {
        SlideFrame previous = activeSlide;
        previous.animate().cancel();
        activeSlide = next;
        slide = position;
        item = current;
        id = current.optString("id");
        updateCounter();
        int width = slideHost.getWidth();
        if (direction == 0 || width == 0 || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            slideHost.removeView(previous);
            previous.dispose();
            slideHost.addView(next, new FrameLayout.LayoutParams(-1, -1));
            moving = false;
            return;
        }
        next.setTranslationX(previous.getTranslationX() + direction * width);
        slideHost.addView(next, new FrameLayout.LayoutParams(-1, -1));
        android.view.animation.DecelerateInterpolator easing = new android.view.animation.DecelerateInterpolator(1.35f);
        previous.animate().translationX(-direction * width).setDuration(240).setInterpolator(easing).start();
        next.animate().translationX(0).setDuration(240).setInterpolator(easing).withEndAction(() -> {
            slideHost.removeView(previous);
            previous.dispose();
            moving = false;
        }).start();
    }
    private final class SlideFrame extends FrameLayout {
        Picture picture;
        Bitmap pixels;
        AnimatedImageDrawable animation;
        SlideFrame() { super(activity); }
        void status(String message) {
            TextView label = ui.text(message, 14, Ui.TEXT, false);
            label.setGravity(Gravity.CENTER);
            addView(label, new FrameLayout.LayoutParams(-1, -1));
        }
        void bind(JSONObject current, Bitmap bitmap, Drawable graphic) {
            if (bitmap != null) {
                pixels = bitmap;
                picture = new Picture(activity, bitmap, current.optJSONArray("comments"),
                        current.optInt("width"), current.optInt("height"), false, true);
                addView(picture, new FrameLayout.LayoutParams(-1, -1));
            } else if (graphic != null) {
                ImageView image = new ImageView(activity);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                image.setImageDrawable(graphic);
                addView(image, new FrameLayout.LayoutParams(-1, -1));
                if (graphic instanceof AnimatedImageDrawable) {
                    animation = (AnimatedImageDrawable) graphic;
                    animation.start();
                }
            } else status("无法预览此图片");
        }
        void dispose() {
            if (animation != null) { animation.stop(); animation = null; }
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
        infoBody = ui.dialogPanel();
        fillInfo();
        AlertDialog info = ui.alert().setTitle("素材信息").setView(ui.scroll(infoBody))
                .setPositiveButton("关闭", null).create();
        info.setOnDismissListener(d -> infoBody = null);
        info.show();
    }
    private void fillInfo() {
        infoBody.removeAllViews();
        content = infoBody;
        content.addView(ui.text(item.optString("name", "未命名"), 23, Ui.TEXT, true));
        content.addView(ui.text(describe(), 13, Ui.SUB, false));
        ui.space(content, 12);
        ui.option(content, "编辑信息", "", this::edit, null);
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
        root.setBackgroundColor(Ui.BG);
        LinearLayout top = ui.row();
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
        if (!original.isEmpty() && !original.equals(url)) ui.option(content, "图片直链 ↗", original, () -> open(original), () -> copy(original));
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
            ui.option(content, noteEntry.optString("annotation", "批注"), highlight, () -> {
                if (noteEntry.has("duration") && player != null) {
                    player.seekTo((int) (noteEntry.optDouble("duration") * 1000)); player.start();
                } else comment(noteEntry, index);
            }, () -> ui.choose("批注", new String[]{"编辑", "删除"}, choice -> {
                if (choice == 0) comment(noteEntry, index);
                else { comments.remove(index); Data.set(item, "comments", new JSONArray(comments)); save(); }
            }));
        }
        long created = item.optLong("created");
        String origin = item.optString("origin");
        if (created > 0 || !origin.isEmpty()) ui.option(content, "采集信息",
                (created > 0 ? DateFormat.getDateTimeInstance().format(new Date(created)) : "") + (origin.isEmpty() ? "" : "\n" + origin), null, null);
    }
    private void edit() {
        LinearLayout form = ui.dialogPanel();
        EditText name = ui.field(form, "名称", item.optString("name"), InputType.TYPE_CLASS_TEXT);
        EditText link = ui.field(form, "来源网址", item.optString("url"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText note = ui.field(form, "备注", item.optString("annotation"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        form.addView(ui.text("评分", 13, Ui.SUB, true));
        RatingBar stars = new RatingBar(activity);
        stars.setNumStars(5); stars.setStepSize(1); stars.setRating(item.optInt("rating"));
        form.addView(stars, new LinearLayout.LayoutParams(-2, -2));
        ui.alert().setTitle("编辑素材").setView(ui.scroll(form)).setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, n) -> {
                    if (Ui.value(name).isEmpty()) { ui.toast("名称不能为空"); return; }
                    String url = Ui.value(link);
                    if (!url.isEmpty() && Intake.url(url).isEmpty()) { ui.toast("来源网址应以 http 或 https 开头"); return; }
                    Data.set(item, "name", Ui.value(name)); Data.set(item, "url", url); Data.set(item, "annotation", Ui.value(note));
                    Data.set(item, "rating", (int) stars.getRating()); save();
                }).show();
    }
    private void options() {
        if (item.optBoolean("trashed")) {
            ui.choose("回收站", new String[]{"恢复", "永久删除"}, choice -> {
                if (choice == 0) { activity.setTrash(Collections.singletonList(item), false); dialog.dismiss(); }
                else ui.ask("永久删除", item.optString("name"), "删除", () -> {
                    activity.job("正在删除…", () -> { db.purge(library, item); return "已永久删除"; }); dialog.dismiss();
                });
            });
            return;
        }
        List<String> labels = new ArrayList<>(Arrays.asList("运行动作", "移到回收站"));
        if (db.file(item) != null) labels.addAll(Arrays.asList("用其他应用打开", "保存原件到手机", "替换原件"));
        if (isImage(item)) labels.addAll(Arrays.asList("框选标注", "裁剪", "顺时针旋转 90°", "水平翻转"));
        labels.add("分享");
        ui.choose("素材操作", labels.toArray(new String[0]), index -> {
            if (index == labels.size() - 1) share();
            else if (index == 0) { activity.organizer.runAction(Collections.singletonList(item)); dialog.dismiss(); }
            else if (index == 1) { activity.setTrash(Collections.singletonList(item), true); dialog.dismiss(); }
            else if (index == 2) openFile();
            else if (index == 3) activity.exportFile(item);
            else if (index == 4) { activity.replaceFile(item); dialog.dismiss(); }
            else if (index == 5 || index == 6) region(db.file(item), true, index == 6);
            else transformImage(index == 7);
        });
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
        launch(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.optString("mime", "*/*")).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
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
        EditText content = ui.field(form, "批注", entry.optString("annotation"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        ui.alert().setTitle(index < 0 ? "新建批注" : "编辑批注").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", (d, n) -> {
                    if (Ui.value(content).isEmpty()) { ui.toast("请输入批注内容"); return; }
                    List<JSONObject> comments = Data.objects(item.optJSONArray("comments"));
                    Data.set(entry, "annotation", Ui.value(content));
                    if (index < 0) { Data.set(entry, "id", Data.id()); comments.add(entry); }
                    else comments.set(index, entry);
                    Data.set(item, "comments", new JSONArray(comments)); save();
                }).show();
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
        if (selection) builder.setPositiveButton(crop ? "另存为新素材" : "写批注", (d, n) -> {
            RectF rect = picture.selection;
            if (rect.width() < .005f || rect.height() < .005f) { ui.toast("请先拖动画出区域"); return; }
            JSONObject geometry = Data.obj("x", Math.round(rect.left * w), "y", Math.round(rect.top * h),
                    "width", Math.max(1, Math.round(rect.width() * w)), "height", Math.max(1, Math.round(rect.height() * h)));
            if (crop) createCrop(file, geometry);
            else comment(geometry, -1);
        });
        builder.show();
    }
    private void createCrop(File file, JSONObject area) {
        activity.job("正在裁剪…", () -> {
            BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(file.getAbsolutePath(), false);
            if (decoder == null) throw new IOException("此文件无法裁剪");
            Bitmap crop = null;
            File temp = File.createTempFile("crop-", ".png", activity.getCacheDir());
            try {
                int x = area.optInt("x"), y = area.optInt("y");
                Rect rect = new Rect(x, y, Math.min(decoder.getWidth(), x + area.optInt("width")),
                        Math.min(decoder.getHeight(), y + area.optInt("height")));
                if (rect.width() <= 0 || rect.height() <= 0) throw new IOException("裁剪区域超出图片");
                if ((long) rect.width() * rect.height() > 26000000L) throw new IOException("请缩小裁剪区域");
                crop = decoder.decodeRegion(rect, new BitmapFactory.Options());
                if (crop == null) throw new IOException("裁剪失败");
                saveImageCopy(crop, temp, "裁剪");
                return "裁剪图已另存";
            } finally {
                if (crop != null) crop.recycle();
                decoder.recycle();
                temp.delete();
            }
        });
    }
    private void transformImage(boolean rotate) {
        String operation = rotate ? "旋转" : "翻转";
        activity.job("正在处理图片…", () -> {
            File source = db.file(item);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(source.getPath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("此格式无法处理");
            if ((long) bounds.outWidth * bounds.outHeight > 26000000L) throw new IOException("原图尺寸过大");
            Bitmap original = BitmapFactory.decodeFile(source.getPath());
            if (original == null) throw new IOException("无法读取原图");
            Bitmap transformed = null;
            File temp = File.createTempFile("transform-", ".png", activity.getCacheDir());
            try {
                Matrix matrix = new Matrix();
                if (rotate) matrix.setRotate(90); else matrix.setScale(-1, 1);
                transformed = Bitmap.createBitmap(original, 0, 0, original.getWidth(), original.getHeight(), matrix, true);
                saveImageCopy(transformed, temp, operation);
                return "已另存" + operation + "后的图片";
            } finally {
                if (transformed != null && transformed != original) transformed.recycle();
                original.recycle();
                temp.delete();
            }
        });
        dialog.dismiss();
    }
    private void saveImageCopy(Bitmap bitmap, File temp, String operation) throws Exception {
        try (OutputStream output = new FileOutputStream(temp)) {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("无法编码图片");
        }
        JSONObject copy = db.item(item.optString("name") + "（" + operation + "）", "png", "image/png",
                item.optString("url"), "Bird " + operation, item.optString("annotation"));
        for (String field : new String[]{"tags","folders","rating"}) if (item.has(field)) Data.set(copy, field, item.opt(field));
        try (InputStream input = new FileInputStream(temp)) { db.ingest(input, copy, ""); }
        db.save(library, "item", copy);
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
                    if (zoom == 1) { shiftX = 0; shiftY = 0; }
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
