<div align="center">

<img src="docs/images/icon.png" width="96" alt="随播图标">

# 随播

看本地视频、听本地音乐、下载、内置浏览器，一个 App 搞定。

[![Release](https://img.shields.io/github/v/release/itttmai9/suibo)](https://github.com/itttmai9/suibo/releases)
[![许可证](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)
![Android](https://img.shields.io/badge/Android-8.0%2B-green)
![架构](https://img.shields.io/badge/arch-arm64--v8a-orange)

</div>

## 截图

<p align="center">
  <img src="docs/images/videos.png" width="200" alt="视频页">
  <img src="docs/images/music.png" width="200" alt="音乐页">
  <img src="docs/images/download.png" width="200" alt="下载页">
  <img src="docs/images/settings.png" width="200" alt="设置页">
</p>

界面是 Material 3 Expressive，蓝色主色，深浅色跟随系统，也能自己固定。

## 功能

### 视频

- 全部 / 文件夹 / 最近 / 收藏 / 隐私空间，继续观看，搜索、排序、网格和列表
- 播放手势：左滑亮度、右滑音量、横滑进度、双击快进退、长按倍速
- 拖进度条时显示那一刻的画面，提前生成缩略图，拖动秒显
- 倍速、静音和默认静音、字幕（同名自动加载、手动选、内嵌轨）、音轨选择
- AB 循环、视频书签、方向锁定、定时关闭、提取音频、清理大文件和重复文件
- 硬解优先，系统解不了的自动切 FFmpeg 软解，并记住每个视频的解码方式
- 网络地址播放（含 m3u8）、DLNA 投屏、桌面小部件

### 音乐

- 歌曲 / 专辑 / 歌手 / 文件夹 / 歌单 / 收藏 / 最近
- 后台播放，通知栏和锁屏控制
- 歌词（同名 .lrc 和内嵌歌词）、随机和循环、定时关闭、均衡器

### 下载

- 排队下载，进度、速度、预估剩余时间，暂停、继续、断点续传
- 失败自动重试，关掉 App 重进自动接着下，手动暂停的保持暂停
- 同时下载数、分块数、保存文件夹都能自己改
- 清晰度按任务选：最高 / 720p（没有 720 时回退 1080p）/ 低清
- 下载进度上 ColorOS 流体云，状态栏胶囊显示百分比（需 ColorOS 16 / Android 16，老系统是普通进度通知）
- 只用 WiFi、已下过跳过、按作者分文件夹、导出和导入下载记录

成品默认存在 `Download/随播/`。

### 浏览器与脚本

- 地址栏网址和搜索、书签、历史、多标签、无痕、电脑版、页内查找、广告拦截
- 资源嗅探：视频、音频、图片、其他文件，类型和大小、分辨率范围都能筛
- 嗅探到的视频可在线播放，图片可点开预览
- 油猴脚本导入、管理、运行，支持联网检查更新
- 在线脚本库（脚本猫）搜装脚本，也能贴链接安装
- 兼容 `videodl://add` 转任务协议

### 隐私空间

- 在视频页分类里，数字密码加指纹 / 面容解锁
- 视频、音乐、图片、其他文件都能移入：真移动、真加密（AES-GCM），原位置和相册看不到
- 加密文件存在 `Download/随播/` 并改后缀，只有随播能解能放，文件名不露原标题
- 没解锁也能先把文件移入，下载也能直接存进隐私空间
- 卸载重装后输原密码可认领回来，备份 `Download/随播/` 就能带走
- 忘记密码文件无法恢复，密码建议设长一点

另有应用锁、封面模糊 / 隐藏、最近任务不显示画面。

## 下载安装

到 [Releases](https://github.com/itttmai9/suibo/releases) 下载 APK 安装。

- 仅 arm64-v8a（绝大多数近几年的安卓手机都是）
- Android 8.0 以上
- 新版直接覆盖安装，数据和隐私空间保留

## 油猴脚本

配套脚本在仓库 [`userscript/`](userscript/) 目录，带联网更新地址，油猴和随播里都能检查新版。

## 隐私

无账号、无广告、无统计上报。视频和音乐播本地文件，只有下载和浏览器联网。

已知限制：

- 无痕标签与普通标签共用 WebView 的 Cookie 存储，不能完全隔离
- 广告拦截是基础域名名单，拦不住全部广告
- 投屏是 DLNA 自实现，电视不支持的格式播不了
- 个别冷门编码靠软解兜底，仍可能播不了

## 自己编译

需要 JDK 17、Android SDK（compileSdk 37.1 / targetSdk 36 / minSdk 26）。

gradle-wrapper.jar 在仓库里以 base64 文本存放，编译前先解码一次：

```sh
./decode-wrapper.sh
./gradlew :app:assembleRelease
```

仓库不含签名密钥。用自己的密钥时在根目录建 `local.properties`：

```properties
signing.storeFile=/path/to/your.keystore
signing.storePassword=...
signing.keyAlias=...
signing.keyPassword=...
```

没配置签名时可用 `./gradlew :app:assembleDebug` 先试用。

可选的内置脚本资源文件未随公开源码提供，缺失时该入口自动隐藏，不影响其他功能。

## 致谢

- [nextlib-media3ext](https://github.com/anilbeesetti/nextlib) — FFmpeg 软解兜底
- AndroidX Media3 / ExoPlayer、Compose、Material3
- Apache Commons Compress

第三方组件和许可证见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 许可证

GPL-3.0，见 [LICENSE](LICENSE)。

作者：itttmai
