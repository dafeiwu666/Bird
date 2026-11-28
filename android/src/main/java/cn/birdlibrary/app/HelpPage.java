package cn.birdlibrary.app;

import android.app.AlertDialog;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class HelpPage {
    private static final String[][] CURRENT = {
            {"工具栏按钮", "工具栏按钮与右下角按钮大小相同，图标统一为白色。"}
    };
    private static final String[][] HISTORY = {
            {"0.8.7 · 从分享直接导入 Eagle 交换包", "把电脑导出的 .birdpack 通过系统分享或「用其他应用打开」发送给 Bird，即可导入当前素材库。导入结果会显示新增和跳过的素材数量。"},
            {"0.8.6 · 更新地址", "GitHub 仓库改名为 eagle-bird，检查更新和下载安装已使用新地址。"},
            {"0.8.5 · 分享抓图替换原件", "单个附件命中抓图时，在同一条素材中更换文件，保留名称、链接、备注、标签、文件夹和评分。两个时间窗同时打开时，优先用分享后的图片。跳过照片授权或没有匹配时，保留原附件。"},
            {"0.8.4 · 分享抓图、使用说明和更新日志", "系统分享和「用其他应用打开」也能使用分享前后抓图。使用说明改为可滑动弹窗，工具栏新增独立的更新日志，可查看本次和近期版本改动。"},
            {"0.8.3 · 系统打开方式", "Bird 加入 Android 的文件打开方式，可从其他应用接收图片、视频、TXT、PDF 等文件，也支持系统分享和多份附件。"},
            {"0.8.2 · 素材信息与 Eagle 互导", "可编辑素材名称、来源网址、直链、备注、作者、站点、发布日期和原始文件名。框选批注可编辑名称、正文和链接。主页 ＋ 支持相册、文件及文件夹，长按进度圈移到触点右上方。\n\nBird 和 Eagle 通过 .birdpack 交换原件、标签、标签组、文件夹层级、评分和批注。重复导入默认跳过，可选更新原件相同的素材。"},
            {"0.8.1 · 拖动、多选与分类", "素材拖到列表上下边缘会自动滚动。文件夹和标签支持先长按多选，再拖动或唤出菜单。文件夹树可搜索，随机模式支持按条件筛选。标签支持查找素材、设为常用、重命名、加入或移动到组、移出组和删除。画布中长按可多选图层，从 Bird 添加图片可回主页多选后返回画布。"},
            {"0.8.0 · 大图与多图画布", "大图模式支持双指平移、缩放和旋转，可从长按菜单复原图片位置。主页和回收站长按先选中，再长按拖动或打开操作菜单。可收藏图片、视频和文档。\n\n主页画笔入口支持多图画布，每张图片独立成层。可移动、旋转、缩放、调色、长按对比、还原、复制、添加或删除图层，也可另存、覆盖原图并保留回收站版本，以及关闭时保存画布草稿。"},
            {"0.7.0–0.7.1 · 工具栏、权限与外观", "工具栏可在屏幕内拖动，会避开搜索栏和 ＋，菜单从工具栏当前位置展开。新增外观全屏预览和背景裁剪，支持调整颜色、透明度和缩放。按安装版本在首次进入时检查照片权限，后续在用到抓图时按需申请。修复 GitHub 更新检查，设置中增加更直白的分享抓图说明。"},
            {"0.6.0 · 搜索、预览和整理", "支持按当前文件夹、标签或素材范围搜索，侧边工具栏会保留状态。可拖放素材及分类，进行随机浏览、查看原图、原位裁剪和旋转，以及通过分享收藏。"}
    };

    static void firstOpen(MainActivity activity, Runnable after) {
        String current = ReleaseUpdates.installed(activity).versionName;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (current.equals(activity.db.prefs.getString("seen_notes", ""))) { after.run(); return; }
        activity.db.prefs.edit().putString("seen_notes", current).apply();
        LinearLayout body = panel(activity.ui);
        entries(activity, body, CURRENT);
        scrollDialog(activity, "Bird " + current + " 更新日志", body, "知道了")
                .setOnDismissListener(dialog -> after.run());
    }

    static void showNotes(MainActivity activity) {
        LinearLayout body = panel(activity.ui);
        activity.section(body, "本次更新 · Bird " + ReleaseUpdates.installed(activity).versionName);
        entries(activity, body, CURRENT);
        activity.ui.separator(body);
        activity.section(body, "最近版本");
        entries(activity, body, HISTORY);
        scrollDialog(activity, "更新日志", body, "关闭");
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

    private static void entries(MainActivity activity, LinearLayout body, String[][] sections) {
        for (String[] section : sections) entry(activity, body, section[0], section[1]);
    }

    private static void entry(MainActivity activity, LinearLayout panel, String title, String details) {
        activity.section(panel, title);
        TextView text = activity.ui.text(details, 14, Ui.TEXT, false);
        text.setLineSpacing(activity.ui.dp(4), 1);
        panel.addView(text);
        activity.ui.space(panel, 9);
    }
}
