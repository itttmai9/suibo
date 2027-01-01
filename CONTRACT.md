# 随播 合并版模块约定（内部开发用）

包名 `app.shipinbofangqi.player`，全部文件在 `app/src/main/java/app/shipinbofangqi/player/`，同一 package。
Kotlin + Compose Material3 1.5.0（MD3 Expressive 已由外壳主题提供：`MaterialExpressiveTheme` + `MotionScheme.expressive()`，
蓝色主色，深浅跟随设置）。**不要**自己再包 MaterialTheme，不要紫色文字，不要 emoji 图标，
图标用 `AppIcons.*`（见 Icons.kt），设置卡片风格参考 Settings.kt（圆角 20dp、surface 卡片、无阴影），
空状态用 MainActivity.kt 里的 `EmptyState(icon,title,subtitle)`，页头用 `PageHeader(title){actions}`。
中文大白话文案，不堆多余小字，列表行不重复标题。

已有共享代码（直接用，不要重写）：
- Logic.kt：VideoItem、formatDuration、formatSize、formatResolution、SortMode、LoopMode、clampSpeed、formatSpeed、SPEED_STEPS、isVideoFile、subtitleMimeType 等
- Store.kt：`Store`（settings/favorites/progress，Compose state）、Settings 数据类
- Library.kt：queryMediaStoreVideos、scanTreeVideos、querySingleVideo、ThumbnailCache、DemoThumbs、demoThumbBitmap、decodeSampled、loadThumbnail、blurredThumbnail
- Player.kt：PlayRequest、PlayerScreen（视频播放页）
- Tabs.kt：CoverImage、VideoRow、各视频标签页
- Theme.kt / Icons.kt

依赖已就绪：compose ui/foundation 1.13.0、material3 1.5.0、activity-compose 1.13.0、
core-ktx 1.19.0、documentfile 1.0.0、media3 exoplayer/ui/session 1.11.2、biometric 1.1.0、
kotlinx-coroutines-android 1.9.0。不要改 build.gradle.kts / AndroidManifest.xml（外壳负责）；
如果确实需要新依赖或清单项，在最终报告里写明，由外壳加。

每个模块都要支持截图检查的 demo 模式：demo=true 时不申请权限、不起服务、不联网，
用假数据渲染真实界面（封面用 demoThumbBitmap 渐变图）。

## 音乐模块（Music.kt / MusicService.kt / MusicLogic.kt + 测试 MusicLogicTest.kt）
对外接口（外壳按此调用，签名不要改）：
```kotlin
@Composable fun MusicTab(store: Store, demo: Boolean, onExpectExternalUi: (Boolean) -> Unit)
@Composable fun MusicSettingsGroup()   // 设置「音乐」组内容
object MusicEngine {
    fun playExternal(context: Context, uriString: String, title: String) // 下载完成的音乐/外部音频点开播
}
```
要求：扫描本地音乐（MediaStore Audio，READ_MEDIA_AUDIO，自己处理权限拒绝界面），
歌曲/专辑/歌手/文件夹分类（顶部 chips 切换），搜索、排序（时间/名称/时长），
自建歌单（新建/改名/删除/加歌/移歌，持久化），收藏，最近播放，播放队列（查看/点播/移除），
后台播放 + 通知栏/锁屏控制（MusicService : MediaSessionService + ExoPlayer，清单已声明），
歌词（同名 .lrc 文件 + 内嵌歌词 ID3 USLT/Vorbis LYRICS 能读则读，滚动高亮当前行），
随机/循环（关/单曲/列表），定时关闭，倍速 0.5–3，均衡器（系统 Equalizer 波段滑杆+预设，真实生效并持久化），
迷你播放条（在 MusicTab 底部）+ 全屏播放页（封面/歌词切换/队列/均衡器入口）。
封面：MediaStore 专辑图下采样 + LruCache。纯逻辑（LRC 解析、队列下一首决策、排序搜索、歌单增删）
放 MusicLogic.kt 并写单测。设置（倍速/随机/循环/均衡器开关等）持久化到自己的 prefs 文件 "music"。

## 下载模块（DownloadTasks.kt / DownloadParsers.kt / DownloadEngine.kt / DownloadService.kt / DownloadTab.kt + 测试 DownloadLogicTest.kt）
把 ~/workspace/projects/video-downloader 的 Tasks.kt / Parsers.kt / Engine.kt / DownloadService.kt
复制移植（不要改旧工程），改 package，类名保持 DownloadTask / TaskStore / Parsers / Engine / DownloadService。
对外接口：
```kotlin
@Composable fun DownloadTab(store: Store, demo: Boolean, onOpenBrowser: () -> Unit,
    onPlayDownloaded: (DownloadTask) -> Unit, onExpectExternalUi: (Boolean) -> Unit)
@Composable fun DownloadSettingsGroup(onExpectExternalUi: (Boolean) -> Unit)  // 设置「下载」组
object DownloadActions {
    fun add(context: Context, tasks: List<DownloadTask>): Pair<Int, Int>  // 查重添加+起服务，返回(新增,跳过)
    fun addFromVideodlData(context: Context, data: String): Pair<Int, Int> // videodl://add?data= 兼容
    fun exportRecords(context: Context)
}
```
DownloadTask 增加字段：directUrl、kind（"video"/"audio"/"image"/"file"）、mimeType、referer、cookie、
savedUri、fileName（都进 JSON，旧字段全保留）。
Engine 扩展：directUrl 直下任意文件（扩展名从 fileName/url/mime 推断）；page 是直链媒体
（mp4/m3u8/mp3/flac/jpg/png/pdf/zip 等）直接下；page 是网页走原解析（XVideos + 通用 og:video 兜底）。
保存到 Download/随播/（按作者分文件夹逻辑保留），savedUri 存 MediaStore uri（或自定义文件夹 uri），
通知标题用「随播」。设置沿用旧 prefs 文件名 "settings" 和旧键名
（quality/wifi_only/concurrency/segment_threads/author_folder/save_dir_uri/save_dir_name/auto_retry），
DownloadSettingsGroup 提供全部设置 UI（清晰度、同时下载数、分片并行、按作者分文件夹、只用WiFi、
失败自动重试、自定义文件夹、电池白名单、导出记录）。
DownloadTab：任务列表（进度/速度/百分比/分片数/剩余时间）、暂停/继续/重试/删除、
搜索+状态筛选（等宽不挤压：筛选行 weight(1f) 等分）、长按多选批量暂停/继续/删除、
全部删除（确认，不删成品）、清空已完成、添加链接对话框、剪贴板链接识别弹窗（同链接不重复弹）、
封面图（下采样缓存）、已完成显示文件大小+分辨率、标题不重复、无「已保存」多余字、
点已完成任务回调 onPlayDownloaded。顶部有「浏览器」入口按钮（onOpenBrowser）。
失败每 5 秒自动重试上限 60 次（旧版逻辑保留），空间不足提醒，汇总通知+震动，息屏保活 WakeLock。

## 浏览器+嗅探+脚本模块（Browser.kt / Sniff.kt / Scripts.kt + 测试 SniffScriptsTest.kt）
对外接口：
```kotlin
@Composable fun BrowserTab(store: Store, demo: Boolean, sniffSheetInitiallyOpen: Boolean = false,
    onAddDownloadTasks: (List<DownloadTask>) -> Unit, onOpenDownloads: () -> Unit,
    onExpectExternalUi: (Boolean) -> Unit)
@Composable fun BrowserScriptsSettingsGroup(demo: Boolean, onExpectExternalUi: (Boolean) -> Unit)
    // 设置「浏览器与脚本」组：浏览器设置 + 脚本管理（列表/启停/删除/查看/导入）
```
浏览器：地址栏（网址/搜索，搜索引擎可选 百度/Bing/Google 存 prefs "browser"）、
书签、历史、多标签页（状态在 object 里保留，切走标签页不丢）、无痕标签（不记历史、
不缓存、关掉清 session cookie；cookie 隔离的限度在代码注释和报告里如实写）、
桌面版网页切换、拦弹窗（onCreateWindow 拒绝）和常见广告域名（内置小名单，可开关）、
普通模式 cookie 持久化（CookieManager flush）。
嗅探：shouldInterceptRequest 记录 + 页面 JS 扫描（video/audio/img/a/performance）结合，
分类 视频/音频/图片/其他，去重（规范化 URL），过滤碎片（data:、图标/追踪像素命名、极小图），
明显入口按钮带数量徽标，列表显示类型/大小（HEAD 异步补）/清晰度线索（URL 里的 1080p 等、m3u8 标「分片流」），
单个下载 + 一键全下同类，下载走 onAddDownloadTasks（DownloadTask directUrl/kind/referer/cookie 填好）。
脚本：.user.js 元数据解析（@name/@version/@match/@include/@exclude/@grant/@run-at），
匹配规则（match pattern + include glob，纯逻辑可测），导入（文件/粘贴/网址，UI 提醒只导入可信脚本）、
管理列表启停/删除/查看，匹配页面自动注入（document-start 尽量早、document-idle 在 onPageFinished），
GM 能力经原生桥：GM_xmlhttpRequest（跨域，method/headers/data/timeout/onload/onerror/ontimeout，
回调 responseText/status/responseHeaders/finalUrl）、GM_download（进下载引擎，onprogress/onload/onerror，
返回对象带 abort）、GM_setValue/getValue/deleteValue/listValues（按脚本持久化）、GM_addStyle、
GM_log、unsafeWindow（注入在页面上下文，unsafeWindow=window）。
拦截 videodl://add?data= 导航，直接转成下载任务（不跳出 App），toast 提示。
用户现有脚本 ~/workspace/your_files/xvideos-downloader.user.js（@match xvideos，
用 unsafeWindow/GM_xmlhttpRequest/GM_download + videodl:// 转任务）在内置浏览器应能运行。
demo 模式：假浏览器界面（地址栏+页面占位+嗅探徽标），sniffSheetInitiallyOpen=true 时嗅探列表展开，
脚本管理 demo 假列表（含 XVideos 脚本一条）。
纯逻辑（嗅探分类/去重/过滤、脚本匹配、元数据解析）放 Sniff.kt/Scripts.kt 并写单测。
