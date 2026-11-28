package cn.birdlibrary.app;

import android.widget.*;

final class HelpPage {
    static final String NOTES = "素材信息可以编辑名称、来源网址、原件直链、备注和来源详情。右下角 ＋ 支持从相册、文件或文件夹导入，长按进度圈移到触点右上方。\n\n"
            + "Bird 和 Eagle 可以用交换包传输原文件和分类，也可选择更新原件相同的已有素材信息。";

    static void firstOpen(MainActivity activity, Runnable after) {
        String current = ReleaseUpdates.installed(activity).versionName;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (current.equals(activity.db.prefs.getString("seen_notes", ""))) { after.run(); return; }
        activity.db.prefs.edit().putString("seen_notes", current).apply();
        activity.ui.alert().setTitle("Bird " + current + " 更新日志").setMessage(NOTES)
                .setPositiveButton("知道了", null).setOnDismissListener(dialog -> after.run()).show();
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
        entry(activity, body, "拖动与快捷菜单", "长按到蓝色虚线出现后拖动可重排图片、文件夹和标签。把文件夹拖到另一文件夹中间可设为子文件夹，拖到上下边缘可排在它前后。拖标签到左侧标签组可归组。长按素材先选中，点按其他素材可多选。多选后长按拖动可一起排序，按到进度圈填满会打开菜单。");
        entry(activity, body, "大图与原位编辑", "左右滑动换图，点图外空白返回，双指可以移动、缩放或预览旋转。长按图片可复原画面位置，也可裁剪、旋转或框选批注。裁剪和旋转直接更新 Bird 里的这项素材。");
        entry(activity, body, "多图编辑", "点主页右下角的画笔选择图片。单点图层编辑一张，点空白切换到全部。长按图片可增减选中的图层。选调色项目后拖动滑块，长按「对比」查看原图。从 Bird 添加图片时可在主页多选，关闭时可保留草稿。");
        entry(activity, body, "工具栏与外观", "工具栏按钮可在主页拖动，避开搜索栏和 ＋。菜单从按钮位置展开。设置中可全屏预览外观并裁剪背景。");
        entry(activity, body, "导入素材与 Eagle 互导", "右下角 ＋ 和工具栏的「导入素材」都可选择相册、文件或整个文件夹。通过「Eagle 互导」导出或导入交换包，导入时可选择是否更新已有素材信息。");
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
