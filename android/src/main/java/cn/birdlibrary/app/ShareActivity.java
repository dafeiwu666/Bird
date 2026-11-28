package cn.birdlibrary.app;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.Toast;
import org.json.JSONObject;
import java.util.*;

public final class ShareActivity extends Activity {
    private Intent job;
    private boolean requesting, attachmentsFinished;
    private String packResult;
    private AlertDialog progress;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String action = getIntent().getAction();
        boolean openFile = Intent.ACTION_VIEW.equals(action);
        if (!openFile && !Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            finish(); return;
        }
        List<Uri> streams;
        try { streams = Intake.streams(getIntent()); }
        catch (RuntimeException error) { message("无法读取分享内容"); finish(); return; }
        if (openFile && streams.isEmpty()) {
            message("没有可收藏的文件，请从右下角 ＋ 导入");
            finish();
            return;
        }
        job = state == null ? null : state.getParcelable("job");
        if (job == null) job = buildJob();
        requesting = state != null && state.getBoolean("requesting");
        attachmentsFinished = state != null && state.getBoolean("attachmentsFinished");
        packResult = state == null ? null : state.getString("packResult");
        if (packResult != null) showPackResult();
        else if (!streams.isEmpty() && !attachmentsFinished) importStreams(streams);
        else continueCapture();
    }

    private void continueCapture() {
        if (!job.getBooleanExtra("before", false) && !job.getBooleanExtra("after", false)) {
            if (!attachmentsFinished) message("两个图库匹配窗口均已关闭");
            finish();
        } else if (attachmentsFinished && !job.hasExtra("attachmentSha256")) {
            finish();
        } else if (GalleryCapture.allowed(this)) startJob();
        else if (!requesting) permissionPrompt();
    }

    static Intent externalChooser(Context context, Intent intent, CharSequence title) {
        return Intent.createChooser(intent, title).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                new ComponentName[]{new ComponentName(context, ShareActivity.class)});
    }

    private void importStreams(List<Uri> streams) {
        Ui ui = new Ui(this);
        progress = ui.alert().setMessage("正在处理分享内容…").setCancelable(false).show();
        Data db = Data.get(this);
        String library = job.getStringExtra("library"), shareId = job.getStringExtra("id");
        String title = streams.size() == 1 ? job.getStringExtra("title") : "";
        String url = job.getStringExtra("url"), origin = job.getStringExtra("origin");
        String note = job.getStringExtra("note"), fallbackMime = getIntent().getType();
        Data.IO.execute(() -> {
            int count = 0;
            boolean importedPack = false;
            List<String> packReports = new ArrayList<>();
            String attachmentHash = "";
            String firstError = null;
            for (int i = 0; i < streams.size(); i++) {
                Uri source = streams.get(i);
                String id = shareId + "-" + i;
                try {
                    String name = Intake.displayName(this, source);
                    if (Transfer.isSharedPack(db, source, name, fallbackMime)) {
                        String report;
                        try {
                            report = Transfer.read(db, library, source, false);
                            importedPack = true;
                        } catch (SecurityException error) {
                            report = "导入失败：来源应用未授权读取交换包";
                        } catch (Exception error) {
                            report = "导入失败：" + (error.getMessage() == null ? "无法读取交换包" : error.getMessage());
                        }
                        packReports.add(name + "\n" + report);
                        continue;
                    }
                    JSONObject item = db.find(library, "item", id);
                    if (item == null) {
                        item = Intake.file(db, source, title, url, origin, note, fallbackMime);
                        Data.set(item, "id", id);
                        db.save(library, "item", item);
                    }
                    if (streams.size() == 1) attachmentHash = item.optString("sha256");
                    count++;
                } catch (SecurityException error) {
                    if (firstError == null) firstError = "来源应用未授权读取文件，请保存到本机后导入";
                } catch (Exception error) {
                    if (firstError == null) firstError = error.getMessage();
                }
            }
            if (count > 0 || importedPack) db.changed();
            int failed = streams.size() - count - packReports.size();
            String fileReport = count > 0 ? "已收藏 " + count + " 项到 Bird" + (failed == 0 ? "" : "，失败 " + failed + " 项")
                    : firstError == null || firstError.isEmpty() ? "无法读取分享的文件" : firstError;
            String exchangeReport = packReports.isEmpty() ? null : String.join("\n\n", packReports)
                    + (packReports.size() == streams.size() ? "" : "\n\n" + fileReport);
            String originalHash = attachmentHash;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (progress != null && progress.isShowing()) progress.dismiss();
                attachmentsFinished = true;
                if (exchangeReport != null) {
                    packResult = exchangeReport;
                    showPackResult();
                    return;
                }
                message(fileReport);
                if (!originalHash.isEmpty()) job.putExtra("attachmentSha256", originalHash);
                continueCapture();
            });
        });
    }

    private void showPackResult() {
        progress = new Ui(this).alert().setTitle("Eagle / Bird 交换包导入结果").setMessage(packResult)
                .setPositiveButton("完成", (dialog, button) -> finish()).setOnCancelListener(dialog -> finish()).show();
    }

    private String resolveOrigin() {
        String origin = getCallingPackage();
        Uri referrer = getReferrer();
        if (origin == null && referrer != null && "android-app".equals(referrer.getScheme())) origin = referrer.getHost();
        return origin == null ? "系统分享" : origin;
    }

    private void permissionPrompt() {
        Ui ui = new Ui(this);
        LinearLayout panel = ui.dialogPanel();
        panel.setPadding(ui.dp(22), ui.dp(12), ui.dp(22), ui.dp(16));
        panel.addView(ui.text("授权后，Bird 会按当前的时间窗口匹配系统图库中的照片。", 15, Ui.SUB, false));
        ui.space(panel, 18);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.BirdDialog).setTitle("允许访问图库")
                .setView(panel).setOnCancelListener(d -> finish()).create();
        boolean canRequest = GalleryCapture.canRequest(this);
        panel.addView(ui.button(canRequest ? "授予照片读取权限" : "前往系统设置", Ui.BLUE, Ui.TEXT, () -> {
            dialog.dismiss();
            requesting = true;
            if (canRequest) GalleryCapture.request(this, 41);
            else startActivityForResult(GalleryCapture.permissionSettings(this), 42);
        }));
        ui.space(panel, 8);
        panel.addView(ui.button(attachmentsFinished ? "跳过抓图" : "取消分享", Ui.MINT, Ui.TEXT, () -> { dialog.dismiss(); finish(); }));
        dialog.show();
    }

    private Intent buildJob() {
        long time = System.currentTimeMillis();
        Data db = Data.get(this);
        Intent source = getIntent();
        String title = Intake.plain(source.getCharSequenceExtra(Intent.EXTRA_SUBJECT));
        if (title.isEmpty()) title = Intake.plain(source.getCharSequenceExtra(Intent.EXTRA_TITLE));
        Object raw = source.getExtras() == null ? null : source.getExtras().get(Intent.EXTRA_TEXT);
        String note = raw instanceof CharSequence ? raw.toString() : "";
        String url = Intake.url(note);
        if (url.isEmpty() && source.getData() != null && !"content".equals(source.getData().getScheme()))
            url = Intake.url(source.getDataString());
        boolean before = db.prefs.getBoolean("share_before", false), after = db.prefs.getBoolean("share_after", true);
        return new Intent(this, GalleryCapture.class).putExtra("id", Data.id()).putExtra("time", time)
                .putExtra("library", db.active()).putExtra("title", title).putExtra("url", url)
                .putExtra("note", note.length() > 8192 ? note.substring(0, 8192) : note)
                .putExtra("origin", resolveOrigin())
                .putExtra("before", before)
                .putExtra("after", after)
                .putExtra("beforeSeconds", GalleryCapture.seconds(db, "before"))
                .putExtra("afterSeconds", GalleryCapture.seconds(db, "after"))
                .putExtra("baseline", (before || after) && GalleryCapture.allowed(this) ? GalleryCapture.sameSecond(this, time) : null);
    }

    private void startJob() {
        try { startForegroundService(job); }
        catch (RuntimeException error) { message("图库任务未能启动，请重新分享"); }
        finish();
    }

    private void message(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putParcelable("job", job);
        state.putBoolean("requesting", requesting);
        state.putBoolean("attachmentsFinished", attachmentsFinished);
        state.putString("packResult", packResult);
    }

    @Override protected void onDestroy() {
        if (progress != null && progress.isShowing()) progress.dismiss();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != 42 || isFinishing()) return;
        requesting = false;
        if (GalleryCapture.allowed(this)) startJob();
        else finish();
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] result) {
        super.onRequestPermissionsResult(code, permissions, result);
        if (code != 41) return;
        requesting = false;
        if (isFinishing()) return;
        if (GalleryCapture.allowed(this)) startJob();
        else { message("需要照片读取权限才能匹配图库"); finish(); }
    }
}
