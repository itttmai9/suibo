# 随播 AI 接手文档

> 给接手的 AI 看的。先读完再动手。更新日期：2027-01-02。
> 本文档不含任何密钥内容。`release.keystore` 是固定签名密钥，只在本地工程和用户自己的源码 zip 里，**绝不能公开、不能进 GitHub、不能外发**。

## 1. 项目概况

- **随播**：安卓本地媒体 App，视频播放 + 音乐播放 + 下载（含浏览器、资源嗅探、油猴脚本）三合一，MD3 Expressive 界面。
- 作者显示名 **itttmai**（关于页用这个，没有 9）；GitHub 账号 **itttmai9**，公开仓库 https://github.com/itttmai9/suibo 。
- 包名 `app.shipinbofangqi.player`（用户明确决定不改，覆盖安装保留数据和隐私空间）。
- 用户手机：OnePlus Ace 6（PLQ110，Android 17，KernelSU root）。APK 只打 arm64-v8a。
- 当前已交付版本 **v1.5.3**（versionCode 20，2027-01-01 交付）。注意：工作区里可能有已改好但**还没截图确认/还没编译**的改动（播放页按钮、浏览器 R18、脚本重载注入修复、内置脚本更新等），动手前先确认当前文件状态，不要假设工作区等于 v1.5.3。
- GitHub 最新 Release 是 v1.5.0；之后的版本等用户说才发，不要自作主张发新版。
- 无账号、无广告。视频/音乐播本地文件，下载和浏览器联网。
- 许可证 GPL-3.0（因为用了 nextlib 软解库）。

## 2. 工程结构

工程根目录 `~/workspace/projects/video-player`，单模块，Kotlin + Jetpack Compose，代码都在 `app/src/main/java/app/shipinbofangqi/player/`，按功能分文件（没有细分包）：

| 文件 | 管什么 |
|---|---|
| MainActivity.kt / Tabs.kt | 入口、底部四 tab（视频/音乐/下载/设置）、层层返回 |
| Theme.kt / Icons.kt | MD3 Expressive 主题（蓝色）、图标 |
| Library.kt | 视频库扫描（MediaStore）、文件夹、最近、收藏、继续观看 |
| Player.kt / PlayerExtras.kt | 视频播放页、控制栏、手势、更多菜单 |
| SeekPreview.kt | 拖进度预览（第二解码器 + 缩略图条） |
| Music.kt / MusicService.kt / MusicLogic.kt | 音乐页、后台播放服务、迷你播放条 |
| DownloadTab.kt / DownloadEngine.kt / DownloadTasks.kt / DownloadService.kt / DownloadParsers.kt | 下载页、下载引擎（HLS 分片/AES-128/fMP4）、任务、服务、链接解析 |
| Browser.kt / BrowserLogic.kt | 内置浏览器（多标签、无痕、广告拦截、脚本注入） |
| Sniff.kt | 资源嗅探（视频/音频/图片/其他） |
| Scripts.kt / ScriptOnline.kt / ScriptOnlineUi.kt | 油猴脚本管理、联网更新、在线脚本库（脚本猫 ScriptCat） |
| Vault.kt / VaultPublicStore.kt | 隐私空间（加密、指纹、公共目录存放） |
| Settings.kt | 设置页（分组：外观/视频/音乐/下载/浏览器与脚本/隐私/关于） |
| Store.kt / Logic.kt / ToolsLogic.kt | 持久化、通用逻辑 |
| Cast.kt / Cleaner.kt / Convert.kt / Widget.kt / LiveUpdates.kt / CrashLog.kt / DemoData.kt | DLNA 投屏、清理器、提取音频、桌面小部件、流体云通知、崩溃日志、演示数据 |

其他：

- `app/src/main/assets/builtin/xvideos-downloader.user.js`：内置 XVideos 脚本（开关默认关、不可删）。**这个文件不能进公开 GitHub**（见第 7 节）。
- `release.keystore`：固定签名密钥，勿外发（见文首）。
- `screenshots/`：截图测试产出；`scripts/`：辅助脚本。
- `CONTRACT.md`、`README.md`：已有说明，改功能时留意同步。

油猴脚本三份要保持同步（只差版本号、更新地址、转下载文案）：

1. `~/workspace/your_files/xvideos-downloader-suibo.user.js`（随播版，带联网更新地址）
2. `~/workspace/your_files/xvideos-downloader.user.js`（普通版）
3. 工程内 `assets/builtin/xvideos-downloader.user.js`（内置版，随下次 App 编译带上）

脚本版本以文件头 `@version` 为准（写本文档时内置版为 3.9.29，仍在迭代中，以实际文件为准）。

## 3. 构建方法

- 构建环境在 `~/workspace/tools/`：JDK、Android SDK、Gradle、本地 Maven 镜像。动手前读安卓构建技能 `~/workspace/custom-skills/android_app_building/SKILL.md`；改脚本前读 `~/workspace/custom-skills/browser_userscript_building/SKILL.md`。
- 版本组合：AGP 9.1.0、Kotlin 2.4.20、compileSdk 37.1、targetSdk 36、minSdk 26、Media3 1.11.2、nextlib-media3ext 1.11.1-0.19.0。
- targetSdk 36 是为了 ColorOS 流体云（Android 16 Live Updates API + `POST_PROMOTED_NOTIFICATIONS`），不要降。
- 截图测试用 Robolectric 渲染界面图（深/浅色），这是「先截图确认」流程的基础。
- 交付物：APK + 源码 zip 放 `~/workspace/your_files/`。源码 zip 含签名密钥和内置脚本，只能用户自己保存。APK 文件名用英文 + `.apk` 后缀（如 `suibo-v1.5.3.apk`），中文名附件会丢后缀。
- 覆盖安装靠签名一致：不要换 keystore、不要改包名。

## 4. 关键设计

### 隐私空间（最敏感，改动要极小心）

- 入口在视频页分类栏。自设 4–12 位数字密码 + 指纹/面容；已设指纹默认直接弹指纹解锁。指纹只在主动进空间时弹，离开/切页取消。
- 真加密：AES-GCM 分块、随机 vault key、PBKDF2 21 万轮包裹、RSA-2048 公钥支持「锁着移入」（没解锁也能移入，不弹指纹不输密码）、Keystore 指纹包裹。忘记密码不可恢复。
- 加密文件存公共 `Download/随播/`，随机编号 + `.suiboenc` 后缀，不露原标题；清单包 `vault-meta.suiboenc` 也在该文件夹。指纹包裹/试错计数/journal 留私有目录。卸载重装输原密码可认领恢复。
- **铁律：移入流程必须是 空间检查 → 加密 → 整份校验 → 写清单 → 才删原文件。** 任何移动/删除用户文件的功能，副本验证好之前绝不碰原文件（历史上出过移入删原视频的事故）。
- 播放边解密边播、明文不落盘；播放会话保钥匙，返回列表不重锁，离开分类/切后台/手动点锁才上锁。音乐/图片/封面会在私有目录短暂产生明文临时文件，上锁即删。
- 已提醒用户：公共文件夹加密文件可被离线猜密码，建议密码设长。不要重复说教。

### 软解兜底

- nextlib FFmpeg 软解（合法开源）。阶段机 AUTO → FFMPEG_AUDIO → FFMPEG_ALL，记住每视频成功解码阶段，起播前探音轨。转圈播不了的主因是不支持的音轨编码（AC3/EAC3/DTS 等）。
- **禁止复制 XPlayer 的代码/.so/资源**（用户上传的反编译包只作功能参考，参考材料在 `~/workspace/projects/xplayer-ref/`）。

### 拖进度预览

- 主力：第二解码器实时解码（ExoPlayer scrubbing 模式，静音、限 640×360，主播放起播 0.5 秒后后台 prepare，拖到哪 seek 到哪）。用户标准：「指哪打哪，跟正常看视频一样」。
- 兜底：预生成缩略图条（本地 3 取帧器并行、落盘缓存 cacheDir/seekstrips 上限约 48MB；隐私空间/网络不落盘）。
- 拖动期间控制栏不隐藏（松手重启 3.5 秒计时）；手抖死区平滑，时间不乱跳。
- 第二解码器是硬解，软解专属编码回退缩略图条。

### 封面模糊

- 规格：正常 / 模糊（默认）/ 不显示。模糊定版**中间档**：12px + 一遍邻域平均——能看出是画面、保留明暗轮廓，但脸/字/内容看不清。太弱能看清不对，强到纯色块也不对。改算法记得升缓存 key 作废旧图。

### 下载

- 旧「视频下载器」功能全部移植（旧工程 `~/workspace/projects/video-downloader` 不要改坏）。
- 排队、断点续传、关掉重进自动接着下（手动暂停保持暂停）、失败每 5 秒重试上限 60、同时下载数/分片数可自定义、按作者分文件夹、清晰度按任务 targetHeight（最高/720p 没有回退 1080p/低清约 360p）、只用 WiFi、已下过跳过。
- 成品默认 `Download/随播/`；已完成只显示「已完成 · 大小 · 分辨率」。导出记录不含 cookie；任务 cookie 明文存 App 私有目录（已知限制，已向用户披露）。
- `videodl://add` 协议兼容外部脚本转任务，带 quality + targetHeight。

### 浏览器 + 嗅探 + 脚本

- 浏览器：地址/搜索（百度/Bing/Google）+ 联想、书签、历史、多标签+恢复、无痕、电脑版、广告拦截（约 160 域名）+ 拦弹窗、记住登录、页内查找、文件上传、全屏视频。已知限制：无痕 cookie 不完全隔离（WebView 共用 CookieManager）。
- 脚本注入注意：同网址重载必须清注入记录重新注入，否则脚本「一重载就失效」（已修，见 Browser.kt 的 onPageStarted）。
- 嗅探：视频（含 m3u8）/音频/图片/其他，类型多选 + 大小/宽/高自定义范围 + 排序，紧凑折叠，图片点开预览，视频在线播放（本地代理带 Cookie/Referer/UA；已知代价：继续观看里代理地址进程重启后失效）。
- 脚本：@match 自动运行、GM_xmlhttpRequest、GM_download、GM 存值、GM_addStyle、unsafeWindow；联网更新（校验 @name 一致保留开关）；在线脚本库用脚本猫（Greasy Fork 被 Cloudflare 拦，贴直链仍能装），只认 https、上限 3MB。已知限制：document-start 注入时机、blob:/data: 下载、GM 二进制 body 不支持。

### 油猴脚本（XVideos）要点

- 用户偏好：**不屏蔽作者主页**（进主页视频全可见，这条是铁律）；封面控件紧凑不挡站点 UI；标题不带作者名；不解锁付费 RED 内容；面板半透明；设置可导入导出。
- 分类屏蔽：卡片本身不带分类，后台逐个查视频页 `categories` 字段（同时最多 4 个、流式读到就停），命中隐藏并缓存（上限 2000 条）；第一次可能先露一下再消失。分类表 = 网站 38 个 `/c/` 分类 + 变性 `/trans` + 男同 `/gay` 两个分区（别再漏分区）。**分类页不豁免**（用户 2027-01-02 决定取消豁免，选了的分类在分类页里也全屏蔽；作者主页豁免保留）。分类页关无限滚动，用网站原分页；主页/搜索保留无限滚动。
- RED 屏蔽：大卡是网站后插的，名单在页面数据 `xv.conf.data.premium_vids`，按 id 对；红框推广块容器 `.premium-results-line` 整块隐藏。
- 顶栏推广（RED加入/直播/约会/女友）容器 `#mobile-header-links`，横屏底部 `#mobile-footer-links` 一并藏；主菜单里的同类行也藏。
- 作者扫描接口：`/<channels|profiles>/<作者>/videos/<排序>/<页码>`，每页 36 条；`new`=发布时间新到旧，`best`=最近观看，`ut` 是相对时间文本。面板三段布局（顶部控制/中间列表/底部统计+按钮，「更多」覆盖抽屉），新增控件只能进顶部紧凑行或更多抽屉，不要再挤列表。
- 点选分类立刻生效不用点保存；保存只管自定义分类输入框，提示文案必须和实际一致。

### 已删除、不要加回的功能

- 全部翻译功能（字幕翻译、画面文字 OCR、语音转字幕）2027-01-01 用户要求去除，不要再加，除非用户再提。脚本自身的标题翻译是脚本功能，未动。

## 5. 用户规矩（长期有效，违反会返工）

1. **中文大白话**沟通，用户不懂专业术语。不知怎么解决或涉及审美/口味时，先提问、把方案用大白话说清，用户确认后再动手。大决定给编号选项，用户常以 `1A 2C`、报数字方式回答；方向定了就放手细节，不要反复问小事。
2. **先发图片确认再编译**（2027-01-01 定版，适用于他所有 App）：改完先发界面截图（深浅都要看，深色是常用状态），用户确认后才编译打包。脚本改动同理先发模拟图确认。
3. **脚本的问题就改脚本，软件的问题就改软件**：脚本-only 改动不要重构/重发 App，内置脚本等下次 App 改动自然带上；脚本改完同步推 GitHub `userscript/` 让联网更新生效。
4. **调试别猜**：网站问题先实测；浏览器工具无法注入油猴脚本、无控制台，脚本问题用本地模拟真跑代码拿证据，并如实说明没能在真页面/真机验证。用户纠正理解时以他的为准。
5. 界面：控件真实、风格统一、无 emoji 图标；**选项不要堆在脸上**（默认只露最常用的，预设收成紧凑一行，自定义/高级折叠）；**去除多余小字**；常用选项可自定义（预设作快捷 + 自定义值，折叠隐藏）；相关设置分组，不要一长页。
6. 颜色：蓝色主色，**绝不要紫色/洋红文字**；不要红色（脚本面板红色按钮是既有样式，用户未要求改，别自作主张改）。
7. 动效要顺滑（150–350ms），不靠放大图标；切换类操作带动画（如方向锁定点一下直接循环切换，不弹窗）。
8. 交付 APK 英文文件名 + `.apk` 后缀；如实说明哪些没真机验证；随播要快速交付、不做冗长自检清单，但截图确认不能省。
9. 不要在记忆或回复里反复提及用户观看内容类型，只保留功能需求；隐私功能照做不说教；用户拒绝过的方案不要再推。
10. 版权音乐不能帮下盗版。
11. 主聊天主动消息基本无回复，不要重复未答复的提议、不要催试用反馈。

## 6. 其他项目（不要顺手推进）

- **随备**（LiBackupNext fork 改名）：工程 `~/workspace/projects/LiBackupNext`，包名 app.suibei.backup，v0.2.0 已交付。用户明确不发 GitHub，不要推。源码 zip 含签名密钥勿外发。
- **本地阅读** v1.2 已交付等试用（`~/workspace/projects/bendi-yuedu`）；更早「阅读」App 已放弃。
- **万能压缩器** v1.0.1 已交付等复测；用户拒绝与随播联动，不要再推。
- **备份工具箱**已于 2027-01-01 废除并全删（本地 + GitHub 仓库），不要恢复、不要再提，除非用户反悔。
- **随键输入法**已删除，不要重建。
- 旧下载器 `~/workspace/projects/video-downloader` 不要改坏。

## 7. 发布流程（GitHub）

发布前必须：确认仓库名和公开/私有、**剔除签名密钥和内置脚本 assets**、Release 带 APK、更新日志写全。用户喜欢的流程：Muse 打开页面、用户登录、Muse 操作。

- 发布树 `~/workspace/your_files/suibo-github/`（签名密钥和内置脚本已剔除；sync record 在旁边）。脚本单独放仓库 `userscript/` 目录。
- snapshot-push 只支持 UTF-8 文本，二进制图片走浏览器上传。推源码前查远端 head 与 sync base。
- GitHub 集成不能建仓库（403），浏览器建空仓后集成推源码可行。
- README 已按高星项目结构重写（居中图标+徽章+深色截图+功能分块），不要自作主张再改结构。旧版备份 `~/workspace/your_files/suibo-README-old.md`。
- v1.5.0 更新日志全文在 `~/workspace/your_files/suibo-v1.5.0-release-notes.md`，复用措辞前读原文。
- 脚本联网更新地址：`https://raw.githubusercontent.com/itttmai9/suibo/main/userscript/xvideos-downloader-suibo.user.js`（普通版同目录对应文件）。
- 用户 GitHub 两步验证：2027-02-14 前须开启，用户已开始绑定、是否完成未确认（提了再跟，不要催）。

## 8. 已知坑

- biometric 曾拖入旧 fragment，权限请求码 ≥65536 被拒导致 v1.0 启动闪退——加依赖注意版本冲突。
- 隐私空间播放曾因切全屏销毁页面触发 lock 清钥匙而播不了——播放会话保钥匙的逻辑不要动。
- 音乐延迟闪退：最可疑前台服务超时，已在 MusicService onCreate 立刻 startForeground；均衡器探测 catch Throwable。无真机崩溃日志，未真机验证。
- 音乐扫描：系统把 Download 里音频放下载表不进音乐表，要合并下载表；不要加 IS_MUSIC 过滤（只排除铃声/通知/闹钟）。
- 缩略图提速曾让封面模糊变弱（只缩到 18px）——提速和模糊强度要一起验。
- 分类 chip 内边距 12dp，下载页筛选 chip 单独紧凑模式；全局改样式容易误伤相邻界面，改完检查相邻表面。
- 脚本「时生效时不生效」修过多次：链接规范化、节流观察、封面条补回、分段 safe、重复注入守卫、心跳重建、2.5 秒兜底复查。改脚本注入/观察逻辑要格外小心，并本地模拟真跑。
- 软解耗电、个别冷门编码仍可能播不了（已向用户披露）。
- 构建截图测试：JDK 版本不对会原生库加载失败，与代码无关，先查 JDK。

## 9. 未验证项（交付时如实说明，不要声称已修好）

以下均未在用户真机确认（以各版交付说明为准，用户反馈后更新本节）：

- 秒播实际效果、拖进度第二解码器跟手程度、双指缩放手感、封面模糊中间档观感。
- 隐私空间迁移大文件、卸载重装认领恢复。
- 流体云胶囊实际显示、DLNA 投屏、小窗、提取音频、均衡器听感。
- 音乐迷你播放条 ×、定时弹窗、更多菜单、延迟闪退修复。
- 真实站点下载/嗅探/脚本、720p 实际下到分辨率、脚本猫在用户网络可达性。
- 脚本分类屏蔽实际隐藏速度与流量、RED/顶栏/菜单隐藏真机效果、重载恢复（App 修复随下次打包生效）。
