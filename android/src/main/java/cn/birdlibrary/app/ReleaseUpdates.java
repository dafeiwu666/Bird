package cn.birdlibrary.app;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.util.Xml;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONException;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

final class ReleaseUpdates {
    private static final String REPO = "dafeiwu666/eagle-bird";
    private static final String RELEASES = "https://github.com/" + REPO + "/releases/";
    private static final String RELEASE_API = "https://api.github.com/repos/" + REPO + "/releases";
    private static final int MAX_APK = 64 * 1024 * 1024;
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();

    static PackageInfo installed(Context context) {
        try { return context.getPackageManager().getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES); }
        catch (PackageManager.NameNotFoundException error) { throw new IllegalStateException(error); }
    }
    static String notesUrl() { return RELEASES; }

    static void loadNotes(MainActivity activity, java.util.function.Consumer<JSONArray> result) {
        NETWORK.execute(() -> {
            JSONArray notes = null;
            try {
                notes = fetchNotes();
                activity.db.prefs.edit().putString("release_notes_cache", notes.toString()).apply();
            } catch (IOException | JSONException ignored) {}
            JSONArray loaded = notes;
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) result.accept(loaded);
            });
        });
    }

    private static JSONArray fetchNotes() throws IOException, JSONException {
        HttpURLConnection connection = open(new URL(RELEASE_API + "?per_page=20"));
        try {
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            if (connection.getResponseCode() != 200) throw new IOException("无法读取 GitHub 更新日志");
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream response = new ByteArrayOutputStream();
                copy(input, response, 4 * 1024 * 1024);
                JSONArray releases = new JSONArray(response.toString(StandardCharsets.UTF_8.name()));
                JSONArray notes = new JSONArray();
                for (int i = 0; i < releases.length(); i++) {
                    JSONObject release = releases.optJSONObject(i);
                    if (release == null || release.optBoolean("draft") || release.optBoolean("prerelease")) continue;
                    String tag = release.optString("tag_name");
                    if (releaseTag(tag)) notes.put(Data.obj("version", tag.replaceFirst("^v", ""),
                            "title", release.optString("name"), "body", release.optString("body", "")));
                }
                return notes;
            }
        } finally { connection.disconnect(); }
    }

    static File cached(Context context) { return new File(context.getCacheDir(), "bird-update.apk"); }

    static void check(MainActivity activity) { check(activity, false); }
    static void checkOnLaunch(MainActivity activity) { check(activity, true); }

    private static void check(MainActivity activity, boolean automatic) {
        String current = installed(activity).versionName;
        AlertDialog progress = automatic ? null : busy(activity, "正在检查 GitHub 发行版…");
        NETWORK.execute(() -> {
            try {
                JSONObject release = latestRelease();
                String tag = release.optString("tag_name");
                String version = tag.replaceFirst("^v", "");
                boolean newer = compare(version, current) > 0;
                done(activity, progress, () -> {
                    if (newer) {
                        if (!automatic || !version.equals(activity.db.prefs.getString("ignored_update", "")))
                            promptUpdate(activity, current, tag, version, release.optString("body", ""));
                    } else if (!automatic) message(activity, "已是最新版本", "当前安装 Bird " + current);
                });
            } catch (Exception error) {
                if (!automatic) done(activity, progress, () -> activity.ui.alert().setTitle("检查更新").setMessage(reason(error))
                        .setNegativeButton("关闭", null)
                        .setPositiveButton("打开发布页", (d, which) -> {
                            try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES))); }
                            catch (ActivityNotFoundException unavailable) { activity.ui.toast("无法打开浏览器"); }
                        }).show());
            }
        });
    }

    private static void promptUpdate(MainActivity activity, String current, String tag, String version, String notes) {
        String apk = RELEASES + "download/" + tag + "/Bird-" + version + ".apk";
        String details = notes.trim();
        activity.ui.alert().setTitle("发现 Bird " + version)
                .setMessage("当前版本 Bird " + current + "。确认后下载更新。"
                        + (details.isEmpty() ? "" : "\n\n" + details))
                .setNeutralButton("不再提示", (d, n) ->
                        activity.db.prefs.edit().putString("ignored_update", version).apply())
                .setNegativeButton("取消", null)
                .setPositiveButton("确认", (d, n) -> download(activity, apk, version)).show();
    }

    private static void download(MainActivity activity, String url, String version) {
        AlertDialog progress = busy(activity, "正在下载并验证 Bird " + version + "…");
        NETWORK.execute(() -> {
            File temp = null;
            try {
                temp = File.createTempFile("bird-update-", ".apk", activity.getCacheDir());
                HttpURLConnection connection = connectDownload(url);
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
        activity.ui.alert().setTitle("允许 Bird 安装更新")
                .setMessage("请在 Android 设置中允许 Bird 安装应用，返回后点「安装」。")
                .setNegativeButton("取消", null).setPositiveButton("前往设置", (d, n) -> {
                    activity.ui.alert().setTitle("更新已下载")
                            .setMessage("授权后可覆盖安装。").setNegativeButton("取消", null)
                            .setPositiveButton("安装", (dialog, button) -> installWhenAllowed(activity)).show();
                    try { activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName()))); }
                    catch (RuntimeException error) { message(activity, "需要安装权限", "请从系统设置允许 Bird 安装应用。"); }
                }).show();
    }

    private static void install(MainActivity activity) {
        Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE, AssetProvider.UPDATE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("Bird.apk", AssetProvider.UPDATE));
        try { activity.startActivity(intent); }
        catch (ActivityNotFoundException unavailable) {
            intent.setAction(Intent.ACTION_VIEW).setDataAndType(AssetProvider.UPDATE, AssetProvider.APK);
            try { activity.startActivity(ShareActivity.externalChooser(activity, intent, "打开系统安装器")); }
            catch (RuntimeException error) { unavailableInstaller(activity); }
        } catch (RuntimeException error) { unavailableInstaller(activity); }
    }

    private static void unavailableInstaller(MainActivity activity) {
        message(activity, "无法打开系统安装界面", "可通过 GitHub Releases 下载 APK。");
    }

    private static JSONObject latestRelease() throws IOException {
        try {
            return apiRelease();
        } catch (IOException apiError) {
            try { return Data.obj("tag_name", redirectTag()); }
            catch (IOException redirectError) {
                try { return Data.obj("tag_name", feedTag()); }
                catch (IOException feedError) {
                    apiError.addSuppressed(redirectError);
                    apiError.addSuppressed(feedError);
                    throw apiError;
                }
            }
        }
    }
    private static JSONObject apiRelease() throws IOException {
        HttpURLConnection connection = open(new URL(RELEASE_API + "/latest"));
        try {
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("Cache-Control", "no-cache");
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("GitHub 更新接口返回 HTTP " + status + "。");
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream response = new ByteArrayOutputStream();
                copy(input, response, 512 * 1024);
                JSONObject release = new JSONObject(response.toString(StandardCharsets.UTF_8.name()));
                String tag = release.optString("tag_name");
                if (release.optBoolean("draft") || release.optBoolean("prerelease") || !releaseTag(tag))
                    throw new IOException("GitHub 未返回有效的正式发行版。");
                return release;
            } catch (JSONException error) {
                throw new IOException("GitHub 返回的发行版信息格式无效。", error);
            }
        } finally { connection.disconnect(); }
    }
    private static boolean releaseTag(String tag) {
        return tag.matches("v?[0-9]{1,6}(\\.[0-9]{1,6}){2}");
    }
    private static String redirectTag() throws IOException {
        URL latest = new URL(RELEASES + "latest");
        HttpURLConnection connection = open(latest);
        try {
            int status = connection.getResponseCode();
            String location = connection.getHeaderField("Location");
            if (status >= 300 && status < 400 && location != null) {
                String tag = tagFromLink(new URL(latest, location));
                if (tag != null) return tag;
            }
            throw new IOException("无法从 GitHub 读取正式发行版（HTTP " + status + "）。");
        } finally { connection.disconnect(); }
    }
    private static String feedTag() throws IOException {
        URL feed = new URL(RELEASES.substring(0, RELEASES.length() - 1) + ".atom");
        HttpURLConnection connection = open(feed);
        try {
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("GitHub 发行版订阅源返回 HTTP " + status + "。");
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                copy(input, body, 512 * 1024);
                XmlPullParser xml = Xml.newPullParser();
                xml.setInput(new ByteArrayInputStream(body.toByteArray()), "UTF-8");
                int entryDepth = -1;
                for (int event = xml.next(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
                    if (event == XmlPullParser.START_TAG && "entry".equals(xml.getName())) {
                        entryDepth = xml.getDepth();
                    } else if (event == XmlPullParser.END_TAG && xml.getDepth() == entryDepth) {
                        entryDepth = -1;
                    } else if (event == XmlPullParser.START_TAG && entryDepth > 0
                            && xml.getDepth() == entryDepth + 1 && "link".equals(xml.getName())
                            && "alternate".equals(xml.getAttributeValue(null, "rel"))) {
                        String target = xml.getAttributeValue(null, "href");
                        if (target != null) {
                            String tag = tagFromLink(new URL(feed, target));
                            if (tag != null) return tag;
                        }
                    }
                }
            } catch (XmlPullParserException error) {
                throw new IOException("GitHub 发行版订阅源格式无效。", error);
            }
            throw new IOException("GitHub 发行版订阅源中没有可用版本。");
        } finally { connection.disconnect(); }
    }
    private static String tagFromLink(URL target) {
        String prefix = "/" + REPO + "/releases/tag/";
        String path = target.getPath();
        if (!"https".equals(target.getProtocol()) || !"github.com".equalsIgnoreCase(target.getHost())
                || !path.startsWith(prefix)) return null;
        String tag = path.substring(prefix.length());
        return releaseTag(tag) ? tag : null;
    }
    private static String fresh(String address) {
        return address + "?bird-check=" + System.currentTimeMillis();
    }
    private static HttpURLConnection open(URL url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(15000);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setRequestProperty("User-Agent", "Bird-Android");
        return connection;
    }
    private static HttpURLConnection connectDownload(String address) throws IOException {
        try { return followDownload(address); }
        catch (IOException first) {
            try { return followDownload(fresh(address)); }
            catch (IOException retry) { first.addSuppressed(retry); throw first; }
        }
    }
    private static HttpURLConnection followDownload(String address) throws IOException {
        for (int redirects = 0; redirects < 5; redirects++) {
            URL url = new URL(address);
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || !("github.com".equals(host) || "release-assets.githubusercontent.com".equals(host)
                    || "objects.githubusercontent.com".equals(host))) throw new IOException("GitHub 返回了无法验证的下载地址。");
            HttpURLConnection connection = open(url);
            int status = connection.getResponseCode();
            if (status == 200) return connection;
            String destination = connection.getHeaderField("Location");
            connection.disconnect();
            if (status >= 300 && status < 400 && destination != null) {
                address = new URL(url, destination).toString();
            } else if (status == 404) throw new IOException("这个 GitHub 发行版暂未提供 Android 安装包。");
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
        return activity.ui.alert().setMessage(text).setCancelable(false).show();
    }
    private static void done(MainActivity activity, AlertDialog progress, Runnable result) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (progress != null) progress.dismiss();
            result.run();
        });
    }
    private static String reason(Exception error) {
        if (error instanceof SocketTimeoutException || error instanceof UnknownHostException || error instanceof ConnectException)
            return "暂时无法连接 GitHub。";
        return error instanceof IOException && error.getMessage() != null ? error.getMessage() : "暂时无法读取 GitHub 发行版。";
    }
    private static void message(MainActivity activity, String title, String body) {
        activity.ui.alert().setTitle(title).setMessage(body).setPositiveButton("确定", null).show();
    }
}
