package cn.birdlibrary.app;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
import android.widget.LinearLayout;

public final class ShareActivity extends Activity {
    private Intent job;
    private boolean requesting;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!Intent.ACTION_SEND.equals(getIntent().getAction()) && !Intent.ACTION_SEND_MULTIPLE.equals(getIntent().getAction())) {
            finish(); return;
        }
        job = state == null ? buildJob() : state.getParcelable("job");
        if (!job.getBooleanExtra("before", false) && !job.getBooleanExtra("after", false)) {
            message("两个图库匹配窗口均已关闭"); finish(); return;
        }
        requesting = state != null && state.getBoolean("requesting");
        if (GalleryCapture.allowed(this)) startJob();
        else if (!requesting) permissionPrompt();
    }
    private void permissionPrompt() {
        Ui ui = new Ui(this);
        LinearLayout panel = ui.dialogPanel();
        panel.setPadding(ui.dp(22), ui.dp(12), ui.dp(22), ui.dp(16));
        panel.addView(ui.text("授权后，Bird 会按当前的时间窗口匹配系统图库中的照片。", 15, Ui.SUB, false));
        ui.space(panel, 18);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.BirdDialog).setTitle("允许访问图库")
                .setView(panel).setOnCancelListener(d -> finish()).create();
        panel.addView(ui.button("选择照片权限", Ui.BLUE, Ui.TEXT, () -> {
            dialog.dismiss();
            requesting = true;
            requestPermissions(new String[]{GalleryCapture.permission()}, 41);
        }));
        ui.space(panel, 8);
        panel.addView(ui.button("取消分享", Ui.MINT, Ui.TEXT, () -> { dialog.dismiss(); finish(); }));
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
        if (url.isEmpty() && source.getData() != null) url = Intake.url(source.getDataString());
        String origin = getCallingPackage();
        Uri referrer = getReferrer();
        if (origin == null && referrer != null && "android-app".equals(referrer.getScheme())) origin = referrer.getHost();
        return new Intent(this, GalleryCapture.class).putExtra("id", Data.id()).putExtra("time", time)
                .putExtra("library", db.active()).putExtra("title", title).putExtra("url", url)
                .putExtra("note", note.length() > 8192 ? note.substring(0,8192) : note)
                .putExtra("origin", origin == null ? "系统分享" : origin)
                .putExtra("before", db.prefs.getBoolean("share_before", false))
                .putExtra("after", db.prefs.getBoolean("share_after", true))
                .putExtra("beforeSeconds", GalleryCapture.seconds(db, "before"))
                .putExtra("afterSeconds", GalleryCapture.seconds(db, "after"))
                .putExtra("baseline", GalleryCapture.allowed(this) ? GalleryCapture.sameSecond(this, time) : null);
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
