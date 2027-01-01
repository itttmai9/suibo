package app.shipinbofangqi.player

/**
 * 截图检查用的演示数据：只有通过 Intent extra "screenshot" 启动时才用，
 * 正常打开 App 不会走到这里。
 */
fun demoVideos(): List<VideoItem> {
    val base = 1_767_000_000L
    val items = listOf(
        VideoItem(
            id = "demo1", uriString = "demo://1",
            title = "海边旅行记录_2026年跨年.mp4",
            folderName = "旅行", folderPath = "DCIM/旅行",
            durationMs = 2_430_000, sizeBytes = 1_258_291_200,
            width = 3840, height = 2160, dateAddedSec = base,
        ),
        VideoItem(
            id = "demo2", uriString = "demo://2",
            title = "生日聚会全程录像（大家都在）.mp4",
            folderName = "Camera", folderPath = "DCIM/Camera",
            durationMs = 754_000, sizeBytes = 402_653_184,
            width = 1920, height = 1080, dateAddedSec = base - 3600,
        ),
        VideoItem(
            id = "demo3", uriString = "demo://3",
            title = "猫咪第一次自己开门.mkv",
            folderName = "Download", folderPath = "Download",
            durationMs = 96_000, sizeBytes = 58_720_256,
            width = 1280, height = 720, dateAddedSec = base - 7200,
        ),
        VideoItem(
            id = "demo4", uriString = "demo://4",
            title = "老家过年_全家福合影视频.mov",
            folderName = "旅行", folderPath = "DCIM/旅行",
            durationMs = 3_845_000, sizeBytes = 2_147_483_648,
            width = 1920, height = 1080, dateAddedSec = base - 86400,
        ),
        VideoItem(
            id = "demo5", uriString = "demo://5",
            title = "演唱会现场_安可曲.webm",
            folderName = "Music", folderPath = "Music",
            durationMs = 412_000, sizeBytes = 188_743_680,
            width = 2560, height = 1440, dateAddedSec = base - 90000,
        ),
        VideoItem(
            id = "demo6", uriString = "demo://6",
            title = "手机录屏_操作演示.mp4",
            folderName = "Screenshots", folderPath = "DCIM/Screenshots",
            durationMs = 188_000, sizeBytes = 33_554_432,
            width = 1080, height = 2400, dateAddedSec = base - 100000,
        ),
    )
    val colors = listOf(
        0xFF2E7CD6.toInt() to 0xFF7EC8E3.toInt(),
        0xFFE56A00.toInt() to 0xFFFFC46B.toInt(),
        0xFF1E8A4C.toInt() to 0xFF9BE3B4.toInt(),
        0xFF8A4FFF.toInt() to 0xFFFF8AB5.toInt(),
        0xFF243B6B.toInt() to 0xFF6B8AFF.toInt(),
        0xFF546E7A.toInt() to 0xFFB0BEC5.toInt(),
    )
    items.forEachIndexed { idx, item ->
        val (a, b) = colors[idx % colors.size]
        DemoThumbs.map[item.id] = demoThumbBitmap(a, b)
    }
    return items
}

/** 截图场景指定隐私空间演示状态：list / locked / setup（VaultTab 读取）。 */
object VaultDemoState {
    var state: String = "list"
}

fun applyScreenshotScenario(
    scenario: String,
    store: Store,
    setVideos: (List<VideoItem>) -> Unit,
    setTab: (Tab) -> Unit,
    setVideoSub: (VideoSubTab) -> Unit,
    setSettingsGroup: (String?) -> Unit,
    setFolderDetail: (FolderGroup?) -> Unit,
    setBrowserOpen: (Boolean) -> Unit,
) {
    // scenario 形如 "videos-light" / "music-dark" / "settings-privacy-light" / "lock-dark" / "sniff-light"
    val dark = scenario.endsWith("-dark")
    var name = scenario.removeSuffix("-dark").removeSuffix("-light")
    // 界面大小抽查：videos-compact / videos-large / settings-large 等
    val uiScale = when {
        name.endsWith("-compact") -> 0.85f
        name.endsWith("-large") -> 1.15f
        else -> 1.0f
    }
    name = name.removeSuffix("-compact").removeSuffix("-large")
    store.updateSettings {
        it.copy(
            themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT,
            coverMode = CoverMode.BLUR,
            uiScale = uiScale,
        )
    }
    val videos = demoVideos()
    setVideos(videos)
    if (store.progress.isEmpty()) {
        store.saveProgress(videos[0], 754_000, videos[0].durationMs)
        store.saveProgress(videos[3], 1_200_000, videos[3].durationMs)
    }
    if (!store.isFavorite(videos[1].id)) store.toggleFavorite(videos[1])
    if (!store.isFavorite(videos[4].id)) store.toggleFavorite(videos[4])

    when {
        name == "videos" -> { setTab(Tab.VIDEO); setVideoSub(VideoSubTab.ALL) }
        name == "folders" -> { setTab(Tab.VIDEO); setVideoSub(VideoSubTab.FOLDERS) }
        name == "recent" -> { setTab(Tab.VIDEO); setVideoSub(VideoSubTab.RECENT) }
        name == "favorites" -> { setTab(Tab.VIDEO); setVideoSub(VideoSubTab.FAVORITES) }
        name == "vault" -> {
            VaultDemoState.state = "list"
            setTab(Tab.VIDEO); setVideoSub(VideoSubTab.VAULT)
        }
        name == "vault-locked" -> {
            VaultDemoState.state = "locked"
            setTab(Tab.VIDEO); setVideoSub(VideoSubTab.VAULT)
        }
        name == "vault-setup" -> {
            VaultDemoState.state = "setup"
            setTab(Tab.VIDEO); setVideoSub(VideoSubTab.VAULT)
        }
        name == "music" -> setTab(Tab.MUSIC)
        name == "music-sleep" -> { MusicDemoState.openSleep = true; setTab(Tab.MUSIC) }
        name == "download" -> setTab(Tab.DOWNLOAD)
        name == "browser-r18" -> {
            BrowserDemoState.homeR18 = true; setBrowserOpen(true)
        }
        name == "browser-home" -> {
            BrowserDemoState.homeR18 = false; setBrowserOpen(true)
        }
        name == "settings-browser-r18" -> {
            BrowserDemoState.r18 = true
            setTab(Tab.SETTINGS); setSettingsGroup("browser")
        }
        name == "browser" || name == "sniff" -> setBrowserOpen(true)
        name == "settings" -> setTab(Tab.SETTINGS)
        name.startsWith("settings-") -> {
            setTab(Tab.SETTINGS)
            setSettingsGroup(name.removePrefix("settings-"))
        }
        name == "folder-detail" -> {
            setTab(Tab.VIDEO)
            setVideoSub(VideoSubTab.FOLDERS)
            setFolderDetail(groupByFolder(videos).firstOrNull())
        }
        name == "empty" -> {
            setVideos(emptyList())
            setTab(Tab.VIDEO)
            setVideoSub(VideoSubTab.ALL)
        }
        else -> setTab(Tab.VIDEO)
    }
}

object MusicDemoState { var openSleep = false }
