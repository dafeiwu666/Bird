package cn.birdlibrary.app;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ReleaseUpdates {
    private static final String REPO = "dafeiwu666/Bird";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String DOWNLOAD = "https://github.com/" + REPO + "/releases/download/";
    private static final int MAX_APK = 64 * 1024 * 1024;
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();

    static PackageInfo installed(Context context) {
        try { return context.getPackageManager().getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES); }
        catch (PackageManager.NameNotFoundException error) { throw new IllegalStateException(error); }
    }
    static File cached(Context context) { return new File(context.getCacheDir(), "bird-update.apk"); }

    static void check(MainActivity activity) {
        PackageInfo current = installed(activity);
        AlertDialog progress = busy(activity, "正在检查 GitHub 发行版…");
        NETWORK.execute(() -> {
            try {
                JSONObject release = fetchLatest();
                String tag = release.getString("tag_name");
                String version = tag.replaceFirst("^v", "");
                boolean newer = compare(version, current.versionName) > 0;
                String name = "Bird-" + version + ".apk";
                JSONArray assets = release.getJSONArray("assets");
                String address = "";
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.getJSONObject(i);
                    String url = asset.optString("browser_download_url");
                    if (name.equals(asset.optString("name")) && url.equals(DOWNLOAD + tag + "/" + name)) {
                        address = url;
                        break;
                    }
                }
                String apk = address;
                done(activity, progress, () -> {
                    if (!newer) message(activity, "已是最新版本", "当前安装 Bird " + current.versionName);
                    else if (apk.isEmpty()) message(activity, "发现 Bird " + version, "这个发行版暂未提供 Android 安装包。");
                    else new AlertDialog.Builder(activity).setTitle("发现 Bird " + version)
                            .setMessage("当前版本 " + current.versionName + "。覆盖安装会保留 Bird 素材库。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("下载更新", (d, n) -> download(activity, apk, version)).show();
                });
            } catch (Exception e) {
                done(activity, progress, () -> message(activity, "检查更新", reason(e)));
            }
        });
    }

    private static void download(MainActivity activity, String url, String version) {
        AlertDialog progress = busy(activity, "正在下载并验证 Bird " + version + "…");
        NETWORK.execute(() -> {
            File temp = null;
            try {
                temp = File.createTempFile("bird-update-", ".apk", activity.getCacheDir());
                HttpURLConnection connection = connect(url, false);
                try (InputStream input = connection.getInputStream(); OutputStream output = new FileOutputStream(temp)) {
                    copy(input, output, MAX_APK);
                } finally { connection.disconnect(); }
                PackageManager manager = activity.getPackageManager();
                PackageInfo current = installed(activity);
                PackageInfo next = manager.getPackageArchiveInfo(temp.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
                if (next == null || !current.packageName.equals(next.packageName) || !version.equals(next.versionName)
                        || next.getLongVersionCode() <= current.getLongVersionCode() || next.signingInfo == null
                        || !new HashSet<>(Arrays.asList(current.signingInfo.getApkContentsSigners()))
                        .equals(new HashSet<>(Arrays.asList(next.signingInfo.getApkContentsSigners()))))
                    throw new IOException("安装包与当前 Bird 的版本或签名不匹配。");
                Files.move(temp.toPath(), cached(activity).toPath(), StandardCopyOption.REPLACE_EXISTING);
                done(activity, progress, () -> installWhenAllowed(activity));
            } catch (Exception e) {
                done(activity, progress, () -> message(activity, "更新下载失败", reason(e)));
            } finally { if (temp != null) temp.delete(); }
        });
    }

    private static void installWhenAllowed(MainActivity activity) {
        if (activity.getPackageManager().canRequestPackageInstalls()) {
            install(activity);
            return;
        }
        new AlertDialog.Builder(activity).setTitle("允许 Bird 安装更新")
                .setMessage("请在 Android 设置中允许 Bird 安装应用，返回后点「安装」。")
                .setNegativeButton("取消", null).setPositiveButton("前往设置", (d, n) -> {
                    new AlertDialog.Builder(activity).setTitle("更新已下载")
                            .setMessage("授权后可覆盖安装。").setNegativeButton("取消", null)
                            .setPositiveButton("安装", (dialog, button) -> installWhenAllowed(activity)).show();
                    try { activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName()))); }
                    catch (RuntimeException error) { message(activity, "需要安装权限", "请从系统设置允许 Bird 安装应用。"); }
                }).show();
    }

    private static void install(MainActivity activity) {
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(AssetProvider.UPDATE, AssetProvider.APK)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("Bird.apk", AssetProvider.UPDATE));
        try { activity.startActivity(intent); }
        catch (RuntimeException error) { message(activity, "无法打开系统安装界面", "可通过 GitHub Releases 下载 APK。"); }
    }

    private static JSONObject fetchLatest() throws Exception {
        HttpURLConnection connection = connect(API, true);
        try (InputStream input = connection.getInputStream(); ByteArrayOutputStream body = new ByteArrayOutputStream()) {
            copy(input, body, 1024 * 1024);
            return new JSONObject(new String(body.toByteArray(), StandardCharsets.UTF_8));
        } finally { connection.disconnect(); }
    }
    private static HttpURLConnection connect(String address, boolean json) throws IOException {
        for (int redirects = 0; redirects < 5; redirects++) {
            URL url = new URL(address);
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || !(json ? "api.github.com".equals(host)
                    : "github.com".equals(host) || "release-assets.githubusercontent.com".equals(host)
                    || "objects.githubusercontent.com".equals(host))) throw new IOException("GitHub 返回了无法验证的下载地址。");
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(15000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "Bird-Android");
            if (json) connection.setRequestProperty("Accept", "application/vnd.github+json");
            int status = connection.getResponseCode();
            if (status == 200) return connection;
            String destination = connection.getHeaderField("Location");
            connection.disconnect();
            if (!json && status >= 300 && status < 400 && destination != null) {
                address = new URL(url, destination).toString();
            } else if (status == 404) throw new IOException("GitHub 暂无可访问的正式发行版。");
            else throw new IOException("GitHub 返回 HTTP " + status + "。");
        }
        throw new IOException("GitHub 下载地址重定向次数过多。");
    }
    private static void copy(InputStream input, OutputStream output, int limit) throws IOException {
        byte[] buffer = new byte[32768];
        long total = 0;
        for (int count; (count = input.read(buffer)) != -1;) {
            total += count;
            if (total > limit) throw new IOException("下载超出了允许的大小。");
            output.write(buffer, 0, count);
        }
    }
    static int compare(String a, String b) throws IOException {
        if (!a.matches("[0-9]{1,6}(\\.[0-9]{1,6}){2}") || !b.matches("[0-9]{1,6}(\\.[0-9]{1,6}){2}"))
            throw new IOException("GitHub 发行版的版本号格式无效。");
        String[] left = a.split("\\."), right = b.split("\\.");
        for (int i = 0; i < left.length; i++) {
            int difference = Integer.compare(Integer.parseInt(left[i]), Integer.parseInt(right[i]));
            if (difference != 0) return difference;
        }
        return 0;
    }
    private static AlertDialog busy(MainActivity activity, String text) {
        return new AlertDialog.Builder(activity).setMessage(text).setCancelable(false).show();
    }
    private static void done(MainActivity activity, AlertDialog progress, Runnable result) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            progress.dismiss();
            result.run();
        });
    }
    private static String reason(Exception error) {
        if (error instanceof SocketTimeoutException || error instanceof UnknownHostException || error instanceof ConnectException)
            return "暂时无法连接 GitHub。";
        return error instanceof IOException && error.getMessage() != null ? error.getMessage() : "暂时无法读取 GitHub 发行版。";
    }
    private static void message(MainActivity activity, String title, String body) {
        new AlertDialog.Builder(activity).setTitle(title).setMessage(body).setPositiveButton("确定", null).show();
    }
}
