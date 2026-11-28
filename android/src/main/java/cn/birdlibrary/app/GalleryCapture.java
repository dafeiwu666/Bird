package cn.birdlibrary.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import java.util.*;
import org.json.JSONObject;

public final class GalleryCapture extends Service {
    private static final String CHANNEL = "gallery_import";
    private static final Uri IMAGES = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    private static final String ID = MediaStore.MediaColumns._ID, DATE = MediaStore.MediaColumns.DATE_ADDED;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Job> jobs = new LinkedHashMap<>();
    private boolean busy;
    private boolean destroyed;
    private int newestStart;
    private final Runnable tick = this::runJobs;
    private static final class Job {
        final Intent info;
        boolean beforeDone;
        Job(Intent info) { this.info = info; }
    }
    static String permission() { return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE; }
    static boolean allowed(Context context) { return context.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED; }
    static boolean canRequest(Activity activity) {
        return !Data.get(activity).prefs.getBoolean("gallery_permission_requested_" + permission(), false)
                || activity.shouldShowRequestPermissionRationale(permission());
    }
    static void request(Activity activity, int requestCode) {
        Data.get(activity).prefs.edit().putBoolean("gallery_permission_requested_" + permission(), true).apply();
        activity.requestPermissions(new String[]{permission()}, requestCode);
    }
    static Intent permissionSettings(Context context) {
        return new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.getPackageName(), null));
    }
    static int seconds(Data db, String side) {
        String key = "share_" + side;
        return Math.max(1, Math.min(1800, db.prefs.getInt(key + "_seconds", db.prefs.getInt(key + "_minutes", 3) * 60)));
    }
    static String[] sameSecond(Context context, long time) {
        List<String> ids = new ArrayList<>();
        try (Cursor rows = context.getContentResolver().query(IMAGES, new String[]{ID}, DATE + "=?",
                new String[]{Long.toString(time / 1000)}, null)) {
            if (rows != null) while (rows.moveToNext()) ids.add(rows.getString(0));
        } catch (RuntimeException ignored) { return null; }
        return ids.toArray(new String[0]);
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        newestStart = startId;
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "分享图库导入", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        startForeground(903, new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.bird_mark)
                .setContentTitle("Bird 正在匹配图库").setContentText("等待本次分享时间窗口内的图片")
                .setContentIntent(open).setOngoing(true).build());
        if (intent != null && intent.hasExtra("id")) jobs.putIfAbsent(intent.getStringExtra("id"), new Job(intent));
        runJobs();
        return START_REDELIVER_INTENT;
    }
    private void runJobs() {
        if (busy) return;
        main.removeCallbacks(tick);
        if (jobs.isEmpty()) { stopSelf(newestStart); return; }
        busy = true;
        List<Job> batch = new ArrayList<>(jobs.values());
        Data.IO.execute(() -> {
            Map<Job,String> completed = new LinkedHashMap<>();
            Data db = Data.get(this);
            for (Job job : batch) {
                try {
                    String status = advance(db, job);
                    if (status != null) completed.put(job, status);
                } catch (Exception error) { completed.put(job, "图库图片读取失败"); }
            }
            main.post(() -> {
                if (destroyed) return;
                busy = false;
                for (Map.Entry<Job,String> entry : completed.entrySet()) {
                    jobs.remove(entry.getKey().info.getStringExtra("id"));
                    android.widget.Toast.makeText(this, entry.getValue(), android.widget.Toast.LENGTH_SHORT).show();
                }
                if (jobs.isEmpty()) stopSelf(newestStart); else main.postDelayed(tick, 650);
            });
        });
    }
    private String advance(Data db, Job job) throws Exception {
        if (!allowed(this)) return "请授予 Bird 照片读取权限";
        Intent info = job.info;
        long time = info.getLongExtra("time", 0);
        long secs = time / 1000;
        long end = time + info.getIntExtra("afterSeconds", 180) * 1000L;
        String id = info.getStringExtra("id"), library = info.getStringExtra("library");
        if (info.hasExtra("attachmentSha256")) return advanceReplacement(db, info, secs, end);
        if (!job.beforeDone && info.getBooleanExtra("before", false)) {
            Uri before = match(info, secs - info.getIntExtra("beforeSeconds", 180), secs, false);
            if (before != null) save(db, info, before, id + "-before");
            job.beforeDone = true;
        }
        if (info.getBooleanExtra("after", false)) {
            if (db.find(library, "item", id + "-after") != null) return "已收藏分享后保存的图片";
            Uri after = match(info, secs, end / 1000, true);
            if (after != null) { save(db, info, after, id + "-after"); return "已收藏分享后保存的图片"; }
            if (System.currentTimeMillis() < end) return null;
        }
        return db.find(library, "item", id + "-before") == null ? "时间窗口内没有匹配到图片" : "已收藏分享前最后保存的图片";
    }
    private String advanceReplacement(Data db, Intent info, long seconds, long end) throws Exception {
        String library = info.getStringExtra("library"), id = info.getStringExtra("id") + "-0";
        String expected = info.getStringExtra("attachmentSha256");
        JSONObject target = db.find(library, "item", id);
        if (target == null || target.optBoolean("trashed")) return "本次分享的素材已移除";
        if (!expected.equals(target.optString("sha256"))) return "素材原件已变更，保留当前版本";

        Uri photo = null;
        if (info.getBooleanExtra("after", false)) {
            photo = match(info, seconds, end / 1000, true);
            if (photo == null && System.currentTimeMillis() < end) return null;
        }
        boolean matchedAfter = photo != null;
        if (photo == null && info.getBooleanExtra("before", false))
            photo = match(info, seconds - info.getIntExtra("beforeSeconds", 180), seconds, false);
        if (photo == null) return "时限内未匹配到图片，已保留原附件";

        JSONObject incoming = Intake.file(db, photo, "", "", "", "", null);
        boolean updated = false;
        try {
            if (!incoming.optString("mime").startsWith("image/") || incoming.optInt("width") <= 0)
                return "无法读取匹配图片，已保留原附件";
            if (expected.equals(incoming.optString("sha256"))) return "匹配图片与原附件相同";
            updated = db.replaceSharedAsset(library, id, expected, incoming);
            if (!updated) return "素材已变更，保留当前版本";
            db.changed();
            return matchedAfter ? "已用分享后保存的图片替换原附件" : "已用分享前保存的图片替换原附件";
        } finally {
            if (!updated && !expected.equals(incoming.optString("sha256"))) db.removeUnused(db.file(incoming));
        }
    }

    private Uri match(Intent info, long from, long to, boolean after) {
        String[] baseline = info.getStringArrayExtra("baseline");
        Set<String> existing = baseline == null ? Collections.emptySet() : new HashSet<>(Arrays.asList(baseline));
        long boundary = info.getLongExtra("time", 0) / 1000;
        String sort = after ? " ASC" : " DESC";
        try (Cursor rows = getContentResolver().query(IMAGES, new String[]{ID, DATE},
                DATE + ">=? AND " + DATE + "<=? AND " + MediaStore.MediaColumns.IS_PENDING + "=0",
                new String[]{Long.toString(from), Long.toString(to)}, DATE + sort + ", " + ID + sort)) {
            while (rows != null && rows.moveToNext()) {
                if (rows.getLong(1) == boundary) {
                    boolean wasPresent = baseline == null || existing.contains(rows.getString(0));
                    if (wasPresent == after) continue;
                }
                return ContentUris.withAppendedId(IMAGES, rows.getLong(0));
            }
        }
        return null;
    }
    private void save(Data db, Intent info, Uri file, String id) throws Exception {
        String library = info.getStringExtra("library");
        if (db.find(library, "item", id) != null) return;
        JSONObject item = Intake.file(db, file, info.getStringExtra("title"), info.getStringExtra("url"),
                info.getStringExtra("origin"), info.getStringExtra("note"), null);
        Data.set(item, "id", id);
        Data.set(item, "originalName", Intake.displayName(this, file));
        Data.set(item, "mediaRole", "图库原文件");
        db.save(library, "item", item);
        db.changed();
        if (id.endsWith("-before") && info.getBooleanExtra("after", false)) main.post(() -> android.widget.Toast.makeText(this,
                "已收藏分享前最后保存的图片", android.widget.Toast.LENGTH_SHORT).show());
    }
    @Override public void onDestroy() { destroyed = true; main.removeCallbacks(tick); super.onDestroy(); }
}
