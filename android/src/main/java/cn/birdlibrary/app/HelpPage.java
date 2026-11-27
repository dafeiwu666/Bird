package cn.birdlibrary.app;

import android.widget.*;

final class HelpPage {
    static final String NOTES = "搜索和切换素材范围时，素材会淡入淡出。长按时的进度圈填满后会打开菜单。\n\n"
            + "双指张开、捏合或转动可缩放和旋转大图。搜索栏现在横跨主页，工具栏在左侧浮动，两者的不透明度可在设置中调整。\n\n"
            + "主页右下角 ＋ 可从相册导入。也可在系统分享菜单选 Bird，直接收藏分享的图片。";

    static void firstOpen(MainActivity activity) {
        String current = ReleaseUpdates.installed(activity).versionName;
        if (current.equals(activity.db.prefs.getString("seen_notes", "")) || activity.isFinishing() || activity.isDestroyed()) return;
        showNotes(activity);
        activity.db.prefs.edit().putString("seen_notes", current).apply();
    }
    static void showNotes(MainActivity activity) {
        activity.ui.alert().setTitle("Bird " + ReleaseUpdates.installed(activity).versionName + " 更新日志")
                .setMessage(NOTES).setPositiveButton("知道了", null).show();
    }
    static void show(MainActivity activity, FrameLayout host, Runnable back) {
        Ui ui = activity.ui;
        LinearLayout body = ui.column();
        body.setPadding(ui.dp(14), ui.dp(7), ui.dp(14), ui.dp(20));
        body.setBackground(ui.bg(Ui.BG, 0, 0));
        LinearLayout title = ui.row();
        TextView close = ui.button("‹", Ui.BG, Ui.ACCENT, back);
        close.setContentDescription("返回素材库");
        title.addView(close);
        ui.grow(title, ui.text("使用说明", 18, Ui.TEXT, true));
        title.addView(ui.button("更新日志", Ui.MINT, Ui.ACCENT, () -> showNotes(activity)));
        body.addView(title);
        entry(activity, body, "搜索与分类", "主页搜索栏会显示当前文件夹、标签或素材范围。点范围旁的 × 可回到全部素材。点击文件夹会同时展开它的子文件夹。");
        entry(activity, body, "拖动与快捷菜单", "长按到蓝色虚线出现后拖动可重排图片、文件夹和标签。把文件夹拖到另一文件夹中间可设为子文件夹，拖到上下边缘可排在它前后。拖标签到左侧标签组可归组。原地按住，等进度圈填满即可打开菜单。");
        entry(activity, body, "大图与原位编辑", "左右滑动换图，点图外空白返回，双指可以缩放或预览旋转。长按图片可裁剪、旋转或框选批注。裁剪和旋转直接更新 Bird 里的这项素材。");
        entry(activity, body, "工具栏与外观", "拖动左侧按钮可上下移动。打开后可拖动面板标题。设置中可分别调整搜索栏与工具栏的不透明度。");
        entry(activity, body, "导入素材与 Eagle 互导", "右下角 ＋ 打开相册。工具栏的「导入素材」也可选择文件或整个文件夹。Eagle 交换包请从「Eagle 互导」处理。");
        entry(activity, body, "通过分享收藏", "从其他应用的 Android 分享菜单选「Bird」即可收藏图片。如果分享内容只有文字或网址，Bird 会按设定的时间窗口匹配图库。");
        host.addView(ui.scroll(body), new FrameLayout.LayoutParams(-1, -1));
    }
    private static void entry(MainActivity activity, LinearLayout panel, String title, String details) {
        activity.ui.separator(panel);
        activity.section(panel, title);
        TextView body = activity.ui.text(details, 14, Ui.TEXT, false);
        body.setLineSpacing(activity.ui.dp(4), 1);
        panel.addView(body);
        activity.ui.space(panel, 12);
    }
}
