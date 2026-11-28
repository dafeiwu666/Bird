package cn.birdlibrary.app;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class HelpPage {
    static void showNotes(MainActivity activity) {
        LinearLayout body = panel(activity.ui);
        JSONArray cached;
        try { cached = new JSONArray(activity.db.prefs.getString("release_notes_cache", "[]")); }
        catch (JSONException ignored) { cached = new JSONArray(); }
        renderNotes(activity, body, cached, "正在读取 GitHub Release…");
        AlertDialog dialog = activity.ui.alert()
                .setTitle("更新日志")
                .setView(activity.ui.scroll(body)).setPositiveButton("关闭", null)
                .setNeutralButton("打开 GitHub", (d, button) -> {
                    try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(ReleaseUpdates.notesUrl()))); }
                    catch (ActivityNotFoundException error) { activity.ui.toast("无法打开浏览器"); }
                }).show();
        JSONArray previous = cached;
        ReleaseUpdates.loadNotes(activity, notes -> {
            if (!dialog.isShowing()) return;
            if (notes == null) renderNotes(activity, body, previous, "暂时无法读取 GitHub，显示已缓存的记录");
            else renderNotes(activity, body, notes, "");
        });
    }

    private static void renderNotes(MainActivity activity, LinearLayout body, JSONArray notes, String status) {
        body.removeAllViews();
        if (!status.isEmpty()) body.addView(activity.ui.text(status, 13, Ui.SUB, false));
        for (int i = 0; i < notes.length(); i++) {
            JSONObject release = notes.optJSONObject(i);
            if (release == null) continue;
            String title = release.optString("title").trim();
            String details = release.optString("body").trim()
                    .replaceAll("(?m)^\\s{0,3}#{1,6}[ \\t]+", "")
                    .replaceAll("(?m)^([ \\t]*)[-*] ", "$1• ");
            entry(activity, body, title.isEmpty() ? "Bird " + release.optString("version") : title,
                    details.isEmpty() ? "该版本没有填写更新说明。" : details);
        }
        if (body.getChildCount() == (status.isEmpty() ? 0 : 1)) {
            String empty = status.startsWith("正在") ? "" : "暂无更新说明，可在 GitHub 查看。";
            if (!empty.isEmpty()) body.addView(activity.ui.text(empty, 14, Ui.TEXT, false));
        }
    }

    static void show(MainActivity activity) {
        LinearLayout body = panel(activity.ui);
        entry(activity, body, "导入素材与分享抓图", "右下角 ＋ 可从相册、文件或整个文件夹导入。也可从其他应用的系统分享或「用其他应用打开」选择 Bird。到「设置 → 分享抓图」设置前后时间窗。发单个附件时，匹配图片会替换同一项的原件，而名称、链接和备注等信息会保留。跳过照片授权或未匹配时，保留原附件。");
        entry(activity, body, "搜索与分类", "主页搜索栏显示当前搜索范围，点 × 可回到全部素材。文件夹、标签、标签组和智能筛选可从工具栏管理。随机模式可按条件限制浏览范围。");
        entry(activity, body, "多选、拖动与快捷菜单", "长按素材先选中，点按其他素材可多选。短按住选中项并拖动可一起移动，靠近列表上下边缘会自动滚动。继续按住到进度圈填满会打开菜单。文件夹可拖成子文件夹或重排，标签可拖到标签组。");
        entry(activity, body, "大图与素材信息", "左右滑动换图，点图片外空白返回。双指可移动、缩放和预览旋转。长按可以复原位置、裁剪、旋转或框选批注。素材详情里可修改名称、来源、链接、备注、标签、文件夹和评分。");
        entry(activity, body, "多图画布", "点击右下角画笔，在主页选图后开始编辑。单击选一层，长按增减多层，点空白处理全体。选调色项目后拖动滑块，可调明度、饱和度、自然饱和度、色相、对比度、色调、色温、阴影和高光。长按「对比」查看原图。");
        entry(activity, body, "画布保存", "顶部可还原、保存、复制、添加、删除和关闭。可用「从 Bird 素材库选择」追加多张图片。保存可以另存或覆盖原图，覆盖时旧版本进入回收站。关闭时可保留草稿，下次接着编辑。");
        entry(activity, body, "Eagle 互导", "桌面 Eagle 导出的 .birdpack 可以通过其他应用的系统分享或「用其他应用打开」发给 Bird，直接导入当前素材库并跳过已有素材。需要更新已有素材信息时，可从工具栏的「Eagle 互导」手动导入。");
        entry(activity, body, "工具栏、外观与更新", "工具栏按钮可拖动，松开后菜单从它所在位置展开。设置中可调整界面颜色、透明度和缩放，或全屏预览并裁剪背景。点「检查更新」获取新版，点工具栏里的「更新日志」查看改动。");
        scrollDialog(activity, "使用说明", body, "关闭");
    }

    private static LinearLayout panel(Ui ui) {
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(22), ui.dp(6), ui.dp(22), ui.dp(12));
        return body;
    }

    private static AlertDialog scrollDialog(MainActivity activity, String title, LinearLayout body, String button) {
        ScrollView scroll = activity.ui.scroll(body);
        scroll.setFillViewport(false);
        return activity.ui.alert().setTitle(title).setView(scroll).setPositiveButton(button, null).show();
    }

    private static void entry(MainActivity activity, LinearLayout panel, String title, String details) {
        activity.section(panel, title);
        TextView text = activity.ui.text(details, 14, Ui.TEXT, false);
        text.setLineSpacing(activity.ui.dp(4), 1);
        panel.addView(text);
        activity.ui.space(panel, 9);
    }
}
