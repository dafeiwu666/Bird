# Bird

Bird 是 Android 素材收集和整理工具。应用保留导入文件的独立副本，可通过普通文件夹、智能文件夹、标签和标签组归类。

## 安装和更新

从 [GitHub Releases](https://github.com/dafeiwu666/Bird/releases) 下载 Bird APK。已有版本可以直接覆盖安装。在应用里，“工具栏 → 设置 → 检查更新”会读取同一地址的正式发行版。

从其他应用的 Android 系统分享菜单选择“Bird”即可直接收藏图片。分享内容只有文字或网址时，可用“设置 → 分享抓图”匹配分享前后下载或截图保存到相册的图片。分享抓图需要读取照片的权限。手动导入的文件访问由系统选择器授权。主页右下角的 ＋ 可以从相册选择图片，“工具栏 → 导入素材”也支持文件和整个文件夹。卸载 Android 应用会删除 Bird 的内部素材库。

## 素材与多图编辑

长按素材会先进入多选。点按可改变选中项，多选后长按拖动可一起排序，拖到页面上下边缘时会自动滚动。文件夹和标签采用相同的长按流程，等进度圈填满即可打开菜单。

主页右下角的画笔可开始多图编辑。点图片选中单层，长按可增减多层选择，点空白处理所有图层。从 Bird 添加图片时会回到主页多选。滑动底部选项选调色项目，拖动滑块调整，按住「对比」查看原图。保存时可另存或覆盖，覆盖会把旧版本移入回收站。关闭时可保留画布草稿。

图片、视频、TXT、PDF 等文件都可从「导入素材」收藏，并通过 Eagle 交换包传输。

## Eagle 互导

在 “工具栏 → Eagle 互导” 使用 `.birdpack` 交换包，在 Bird 和桌面 Eagle 插件之间传输。插件源码位于 `eagle-plugin/`，在该目录运行 `npm ci --omit=dev` 后，可将整目录作为 Eagle 插件导入。

## Android 构建

需要 Windows PowerShell、JDK、Android SDK Platform 35 和 Build Tools 35.0.0。在环境变量 `BIRD_KEYSTORE_PASSWORD` 中设置签名口令：

```powershell
.\android\build.ps1 -Sdk 'D:\Android\Sdk' -KeyStore 'D:\private\bird.p12'
```

升级包需沿用原签名、提高 Android `versionCode`，并将版本推送为 `vX.Y.Z` 正式发行版，上传签名后的 `Bird-X.Y.Z.apk` 附件。签名密钥保存在仓库外。
