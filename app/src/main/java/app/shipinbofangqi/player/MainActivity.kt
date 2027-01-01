package app.shipinbofangqi.player

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

enum class Tab(val label: String) {
    VIDEO("视频"), MUSIC("音乐"), DOWNLOAD("下载"), SETTINGS("设置")
}

enum class VideoSubTab(val label: String) {
    ALL("全部"), FOLDERS("文件夹"), RECENT("最近"), FAVORITES("收藏"), VAULT("隐私空间")
}

/** 按返回时该退到哪一层（纯逻辑，可单测）。播放器/浏览器全屏页的返回由它们自己处理，不走这里。 */
enum class BackAction {
    CLOSE_SETTINGS_GROUP,   // 设置子页 -> 设置列表
    CLOSE_FOLDER_DETAIL,    // 文件夹详情 -> 文件夹列表
    CLOSE_SEARCH,           // 视频搜索打开 -> 先关搜索
    BACK_TO_ALL_VIDEOS,     // 视频子分类 -> 全部
    BACK_TO_VIDEO_TAB,      // 音乐/下载/设置列表 -> 视频页（最外层）
    CONFIRM_EXIT,           // 已经在最外层：再按一次才退出
}

fun backAction(
    tab: Tab,
    settingsGroup: String?,
    folderDetailOpen: Boolean,
    searchOpen: Boolean,
    videoSub: VideoSubTab,
    videoLocked: Boolean = false,
): BackAction = when {
    tab == Tab.SETTINGS && settingsGroup != null -> BackAction.CLOSE_SETTINGS_GROUP
    tab != Tab.VIDEO -> BackAction.BACK_TO_VIDEO_TAB
    videoLocked -> BackAction.CONFIRM_EXIT
    folderDetailOpen -> BackAction.CLOSE_FOLDER_DETAIL
    searchOpen && videoSub == VideoSubTab.ALL -> BackAction.CLOSE_SEARCH
    videoSub != VideoSubTab.ALL -> BackAction.BACK_TO_ALL_VIDEOS
    else -> BackAction.CONFIRM_EXIT
}

/** 最外层防误退：2 秒内按第二次才真退出。 */
fun shouldExitOnBack(nowMs: Long, lastBackMs: Long, windowMs: Long = 2_000L): Boolean =
    lastBackMs > 0 && nowMs - lastBackMs in 0..windowMs

class MainActivity : FragmentActivity() {

    private lateinit var store: Store

    // 应用锁只管视频：解锁状态；从后台回来重新锁（预期跳转除外）
    private val videoUnlocked = mutableStateOf(false)
    private var expectingExternalUi = false
    private var pendingViewUri = mutableStateOf<Uri?>(null)
    private var pendingViewIsAudio = false
    private val externalTabRequest = mutableStateOf<Tab?>(null)

    // 截图检查模式（Robolectric 测试通过 Intent extra 触发，正常使用不会有）
    private var screenshotScenario: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        // v1.4.8 起翻译/语音转字幕已去除：清掉旧版下载的语音模型、
        // OCR 数据和翻译缓存，用户不用手动清（后台删，不挡启动）
        Thread {
            runCatching { java.io.File(filesDir, "asr").deleteRecursively() }
            runCatching { java.io.File(filesDir, "tessdata").deleteRecursively() }
            runCatching { deleteSharedPreferences("subtitle_translate_cache") }
        }.start()
        TaskStore.init(this)
        screenshotScenario = intent?.getStringExtra("screenshot")
        // 关掉重进自动接着下未完成任务（手动暂停的保持暂停）；截图模式不拉服务
        if (screenshotScenario == null) DownloadService.resumeIfNeeded(this)
        handleIntent(intent)
        applyRecentsPrivacy()
        setContent {
            VideoPlayerTheme(store.settings) {
                // 界面大小：用户在外观设置里调，整体缩放字号和控件
                val baseDensity = LocalDensity.current
                val scale = store.settings.uiScale
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = baseDensity.density * scale,
                        fontScale = baseDensity.fontScale * scale,
                    )
                ) {
                AppRoot(
                    activity = this,
                    store = store,
                    videoUnlocked = videoUnlocked.value,
                    onUnlockRequest = { authenticate { videoUnlocked.value = true } },
                    pendingViewUri = pendingViewUri.value,
                    pendingViewIsAudio = pendingViewIsAudio,
                    onPendingViewConsumed = { pendingViewUri.value = null },
                    externalTabRequest = externalTabRequest.value,
                    onExternalTabConsumed = { externalTabRequest.value = null },
                    onExpectExternalUi = { expectingExternalUi = it },
                    screenshotScenario = screenshotScenario,
                )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        if (screenshotScenario == null && !expectingExternalUi) {
            videoUnlocked.value = false
            // 切后台隐私空间也重新上锁
            Vault.lock()
        }
        expectingExternalUi = false
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        // 桌面小部件点击：直达播放最近一条
        if (intent.getStringExtra("widget_action") == "play_recent") {
            val uri = intent.getStringExtra("widget_video_uri")
            if (!uri.isNullOrBlank()) {
                pendingViewIsAudio = false
                pendingViewUri.value = Uri.parse(uri)
                externalTabRequest.value = Tab.VIDEO
                return
            }
        }
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                if (data.scheme == "videodl") {
                    // 油猴脚本转任务（兼容旧下载器协议）
                    val payload = data.getQueryParameter("data")
                    if (!payload.isNullOrBlank()) {
                        val (added, skipped) =
                            DownloadActions.addFromVideodlData(this, payload)
                        Toast.makeText(
                            this,
                            when {
                                added > 0 && skipped > 0 ->
                                    "已添加 $added 个，跳过重复的 $skipped 个"
                                added > 0 -> "已添加 $added 个下载任务"
                                skipped > 0 -> "这 $skipped 个已经下过或在列表里，跳过了"
                                else -> "这个链接里的数据读不了，没添加任务"
                            },
                            Toast.LENGTH_SHORT,
                        ).show()
                        externalTabRequest.value = Tab.DOWNLOAD
                    }
                } else {
                    val type = intent.type
                        ?: runCatching { contentResolver.getType(data) }.getOrNull()
                        ?: ""
                    pendingViewIsAudio = type.startsWith("audio/")
                    pendingViewUri.value = data
                    externalTabRequest.value =
                        if (pendingViewIsAudio) Tab.MUSIC else Tab.VIDEO
                }
            }
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: ""
                val urls = Parsers.extractUrls(text)
                if (urls.isNotEmpty()) {
                    val (added, skipped) = DownloadActions.add(
                        this, urls.map { DownloadTask(page = it) }
                    )
                    Toast.makeText(
                        this,
                        if (added > 0) "已添加 $added 个下载任务"
                        else "这 $skipped 个已经下过或在列表里，跳过了",
                        Toast.LENGTH_SHORT,
                    ).show()
                    externalTabRequest.value = Tab.DOWNLOAD
                }
            }
        }
    }

    fun applyRecentsPrivacy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { setRecentsScreenshotEnabled(!store.settings.hideRecents) }
        }
    }

    /** 系统验证：指纹 / 面容 / 锁屏密码。 */
    fun authenticate(onSuccess: () -> Unit) {
        expectingExternalUi = true
        val prompt = BiometricPrompt(
            this,
            Executors.newSingleThreadExecutor(),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult
                ) {
                    runOnUiThread {
                        expectingExternalUi = false
                        onSuccess()
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    runOnUiThread { expectingExternalUi = false }
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("解锁随播")
            .setSubtitle("验证指纹、面容或锁屏密码")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        runCatching { prompt.authenticate(info) }
            .onFailure { expectingExternalUi = false }
    }

    /** 手机有没有锁屏密码/指纹等验证方式。 */
    fun canUseAppLock(): Boolean {
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!keyguard.isDeviceSecure) return false
        val result = BiometricManager.from(this).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }
}

private fun videoPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_VIDEO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

private fun hasVideoPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, videoPermission()) ==
        PackageManager.PERMISSION_GRANTED

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppRoot(
    activity: MainActivity,
    store: Store,
    videoUnlocked: Boolean,
    onUnlockRequest: () -> Unit,
    pendingViewUri: Uri?,
    pendingViewIsAudio: Boolean,
    onPendingViewConsumed: () -> Unit,
    externalTabRequest: Tab?,
    onExternalTabConsumed: () -> Unit,
    onExpectExternalUi: (Boolean) -> Unit,
    screenshotScenario: String?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = store.settings
    val demo = screenshotScenario != null
    val scenarioName = screenshotScenario
        ?.removeSuffix("-dark")?.removeSuffix("-light") ?: ""

    var tab by remember { mutableStateOf(Tab.VIDEO) }
    var videoSub by remember { mutableStateOf(VideoSubTab.ALL) }
    // 只有用户主动点「隐私空间」分类才生成自动指纹请求；处理过的请求不再重复弹。
    var vaultAutoUnlockRequest by remember { mutableIntStateOf(0) }
    var handledVaultAutoUnlockRequest by remember { mutableIntStateOf(0) }
    var browserOpen by remember { mutableStateOf(false) }
    var videos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var loading by remember { mutableStateOf(!demo) }
    var permissionGranted by remember {
        mutableStateOf(demo || hasVideoPermission(context))
    }
    var permissionAsked by remember { mutableStateOf(false) }
    var playRequest by remember { mutableStateOf<PlayRequest?>(null) }
    var folderDetail by remember { mutableStateOf<FolderGroup?>(null) }
    var settingsGroup by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }

    // 隐私空间一解锁就把旧版普通记录里的进度迁进加密清单，并删明文标题记录。
    val vaultUnlocked = Vault.unlocked.value
    LaunchedEffect(vaultUnlocked) {
        if (vaultUnlocked && !demo) {
            val legacy = store.vaultProgressRecords()
            if (legacy.isNotEmpty() && Vault.importLegacyProgress(context, legacy)) {
                store.removeProgressRecords(legacy.map { it.item.id }.toSet())
            }
        }
    }

    // 应用锁只管视频页和视频播放
    val videoLocked = (settings.appLockEnabled && !videoUnlocked && !demo) ||
        scenarioName == "lock"

    // 截图场景预置
    LaunchedEffect(screenshotScenario) {
        if (screenshotScenario != null) {
            applyScreenshotScenario(
                scenario = screenshotScenario,
                store = store,
                setVideos = { videos = it },
                setTab = { tab = it },
                setVideoSub = { videoSub = it },
                setSettingsGroup = { settingsGroup = it },
                setFolderDetail = { folderDetail = it },
                setBrowserOpen = { browserOpen = it },
            )
            loading = false
        }
    }

    // 外部 Intent 要求切标签
    LaunchedEffect(externalTabRequest) {
        if (externalTabRequest != null) {
            tab = externalTabRequest
            onExternalTabConsumed()
        }
    }

    fun reloadLibrary() {
        if (demo) return
        loading = true
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                val folderUri = store.settings.specifiedFolderUri
                if (folderUri.isNotEmpty()) {
                    runCatching {
                        scanTreeVideos(context, Uri.parse(folderUri))
                    }.getOrDefault(emptyList())
                } else {
                    queryMediaStoreVideos(context)
                }
            }
            videos = list
            loading = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        onExpectExternalUi(false)
        permissionAsked = true
        permissionGranted = granted
        if (granted) reloadLibrary()
    }

    // 通知权限（下载/音乐通知用），拒绝也不崩
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { onExpectExternalUi(false) }
    LaunchedEffect(Unit) {
        if (!demo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            // 等界面先出来再请求通知权限；请求失败也不能影响启动
            kotlinx.coroutines.delay(800)
            onExpectExternalUi(true)
            val launched = runCatching {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }.isSuccess
            if (!launched) onExpectExternalUi(false)
        }
    }

    val openFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        onExpectExternalUi(false)
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            scope.launch {
                val item = withContext(Dispatchers.IO) { querySingleVideo(context, uri) }
                playRequest = PlayRequest(listOf(item), 0)
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        onExpectExternalUi(false)
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val name = androidx.documentfile.provider.DocumentFile
                .fromTreeUri(context, uri)?.name ?: "指定文件夹"
            store.updateSettings {
                it.copy(specifiedFolderUri = uri.toString(), specifiedFolderName = name)
            }
            folderDetail = null
            reloadLibrary()
            Toast.makeText(context, "只显示「$name」里的视频", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(permissionGranted, settings.specifiedFolderUri) {
        if (permissionGranted && !demo) reloadLibrary()
    }

    // 外部 App 传进来的媒体：视频要先解锁，音乐直接播
    LaunchedEffect(pendingViewUri, videoLocked) {
        val uri = pendingViewUri ?: return@LaunchedEffect
        if (pendingViewIsAudio) {
            onPendingViewConsumed()
            tab = Tab.MUSIC
            MusicEngine.playExternal(context, uri.toString(), "音乐")
        } else if (!videoLocked) {
            onPendingViewConsumed()
            tab = Tab.VIDEO
            val item = withContext(Dispatchers.IO) { querySingleVideo(context, uri) }
            playRequest = PlayRequest(listOf(item), 0)
        } else {
            tab = Tab.VIDEO
        }
    }

    LaunchedEffect(settings.hideRecents) {
        activity.applyRecentsPrivacy()
    }

    // 切到模糊/隐藏封面：清掉内存和磁盘里的清晰版封面，不留明文
    LaunchedEffect(settings.coverMode) {
        if (settings.coverMode != CoverMode.NORMAL && !demo) {
            ThumbnailCache.clear()
            withContext(Dispatchers.IO) { clearClearCoverDiskCache(context) }
        }
    }

    if (playRequest != null && scenarioName != "player") {
        PlayerScreen(
            activity = activity,
            store = store,
            request = playRequest!!,
            onExit = {
                if (playRequest?.queue?.any {
                        it.uriString.startsWith("vault://")
                    } == true
                ) {
                    Vault.endPlaybackSession()
                }
                playRequest = null
            },
            onExpectExternalUi = onExpectExternalUi,
        )
        return
    }

    if (browserOpen) {
        BrowserTab(
            store = store,
            demo = demo,
            sniffSheetInitiallyOpen = scenarioName == "sniff",
            onAddDownloadTasks = { tasks ->
                val (added, skipped) = DownloadActions.add(context, tasks)
                Toast.makeText(
                    context,
                    when {
                        added > 0 && skipped > 0 ->
                            "已添加到下载 $added 个，$skipped 个已在列表跳过"
                        added > 0 -> "已添加到下载"
                        skipped > 0 -> "已在下载列表，跳过"
                        else -> "没添加成功，链接读不了"
                    },
                    Toast.LENGTH_SHORT,
                ).show()
            },
            onOpenDownloads = {
                browserOpen = false
                tab = Tab.DOWNLOAD
            },
            onExpectExternalUi = onExpectExternalUi,
            onClose = { browserOpen = false },
        )
        return
    }

    // 层层返回：子页先退回上一层，只有视频「全部」页再按一次才退出。
    // 播放器/浏览器是上面的全屏分支，这里不组合，不会抢它们的返回；
    // 多选、音乐内部页等子页面注册得更晚，会先于这里处理。
    var lastBackPressedAt by remember { mutableLongStateOf(0L) }
    BackHandler {
        when (
            backAction(
                tab = tab,
                settingsGroup = settingsGroup,
                folderDetailOpen = folderDetail != null,
                searchOpen = searchOpen,
                videoSub = videoSub,
                videoLocked = videoLocked,
            )
        ) {
            BackAction.CLOSE_SETTINGS_GROUP -> settingsGroup = null
            BackAction.CLOSE_FOLDER_DETAIL -> folderDetail = null
            BackAction.CLOSE_SEARCH -> {
                searchOpen = false
                searchQuery = ""
            }
            BackAction.BACK_TO_ALL_VIDEOS -> {
                if (videoSub == VideoSubTab.VAULT) Vault.lock()
                videoSub = VideoSubTab.ALL
                folderDetail = null
                searchOpen = false
                searchQuery = ""
            }
            BackAction.BACK_TO_VIDEO_TAB -> {
                tab = Tab.VIDEO
                videoSub = VideoSubTab.ALL
                folderDetail = null
                settingsGroup = null
                searchOpen = false
                searchQuery = ""
            }
            BackAction.CONFIRM_EXIT -> {
                val now = System.currentTimeMillis()
                if (shouldExitOnBack(now, lastBackPressedAt)) {
                    activity.finish()
                } else {
                    lastBackPressedAt = now
                    Toast.makeText(context, "再按一次退出随播", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val sortedVideos = remember(videos, settings.sortMode) {
        sortVideos(videos, settings.sortMode)
    }
    val folders = remember(videos) { groupByFolder(videos) }

    // 设置子页面隐藏底栏，内容占满；回设置列表再滑回来
    val showBottomBar = !(tab == Tab.SETTINGS && settingsGroup != null)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            AnimatedVisibility(
                visible = showBottomBar,
                enter = slideInVertically(tween(240)) { it } + fadeIn(tween(200)),
                exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(160)),
            ) {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
            ) {
                val icons = mapOf(
                    Tab.VIDEO to AppIcons.VideoLibrary,
                    Tab.MUSIC to AppIcons.MusicNote,
                    Tab.DOWNLOAD to AppIcons.Download,
                    Tab.SETTINGS to AppIcons.Settings,
                )
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = {
                            if (t != Tab.VIDEO) Vault.lock()
                            tab = t
                            folderDetail = null
                            settingsGroup = null
                        },
                        icon = { Icon(icons.getValue(t), contentDescription = t.label) },
                        label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
            }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            // 切页动效：按底栏顺序方向轻滑+淡入，260ms 内结束，不拖沓
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (slideInHorizontally(tween(260)) { it / 6 * dir } + fadeIn(tween(220))) togetherWith
                        (slideOutHorizontally(tween(260)) { -it / 6 * dir } + fadeOut(tween(180)))
                },
                label = "tabSwitch",
                modifier = Modifier.fillMaxSize(),
            ) { currentTab ->
            when {
                scenarioName == "player-more" -> {
                    PlayerPreview()
                    MoreMenuDialog(
                        items = listOf(
                            Triple("画面大小", "完整显示") {},
                            Triple("循环播放", "列表循环") {},
                            Triple("定时关闭", "") {},
                            Triple("收藏", "") {},
                            Triple("锁定屏幕防误触", "") {},
                            Triple("音轨与字幕", "") {},
                            Triple("字幕设置", "开") {},
                            Triple("均衡器", "") {},
                            Triple("投屏到电视", "") {},
                            Triple("提取音频", "") {},
                            Triple("AB 循环与书签", "2 个书签") {},
                            Triple("解码方式", "自动") {},
                            Triple("播放网络地址", "") {},
                        ),
                        onDismiss = {},
                    )
                }
                scenarioName == "player-speed" -> {
                    PlayerPreview()
                    SpeedDialog(speed = 1.25f, onSelect = {}, onDismiss = {})
                }
                scenarioName == "player" -> PlayerPreview()
                currentTab == Tab.VIDEO && videoLocked -> LockScreen(onUnlock = onUnlockRequest)
                currentTab == Tab.VIDEO -> Column(Modifier.fillMaxSize()) {
                    // 和音乐/下载/设置一致的大标题
                    PageHeader("视频")
                    // 视频页内分：全部 / 文件夹 / 最近 / 收藏
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        VideoSubTab.entries.forEach { sub ->
                            AppChip(
                                selected = videoSub == sub,
                                onClick = {
                                    if (videoSub == VideoSubTab.VAULT &&
                                        sub != VideoSubTab.VAULT
                                    ) {
                                        Vault.lock()
                                    }
                                    if (sub == VideoSubTab.VAULT &&
                                        (videoSub != VideoSubTab.VAULT ||
                                            !Vault.unlocked.value)
                                    ) {
                                        vaultAutoUnlockRequest++
                                    }
                                    videoSub = sub
                                    folderDetail = null
                                },
                                label = sub.label,
                            )
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        AnimatedContent(
                            targetState = videoSub,
                            transitionSpec = {
                                val dir =
                                    if (targetState.ordinal > initialState.ordinal) 1 else -1
                                (slideInHorizontally(tween(220)) { it / 8 * dir } +
                                    fadeIn(tween(180))) togetherWith
                                    (slideOutHorizontally(tween(220)) { -it / 8 * dir } +
                                        fadeOut(tween(150)))
                            },
                            label = "videoSubSwitch",
                            modifier = Modifier.fillMaxSize(),
                        ) { sub ->
                        when {
                            sub == VideoSubTab.VAULT -> VaultTab(
                                store = store,
                                demo = demo,
                                active = tab == Tab.VIDEO &&
                                    videoSub == VideoSubTab.VAULT &&
                                    playRequest == null && !browserOpen,
                                autoUnlockRequest = vaultAutoUnlockRequest,
                                handledAutoUnlockRequest =
                                    handledVaultAutoUnlockRequest,
                                onAutoUnlockHandled = { request ->
                                    if (request > handledVaultAutoUnlockRequest) {
                                        handledVaultAutoUnlockRequest = request
                                    }
                                },
                                onPlayVideo = { entry ->
                                    // 先开播放会话：离开隐私空间页触发的锁定
                                    // 不能在播放中途销毁钥匙
                                    Vault.beginPlaybackSession()
                                    playRequest = PlayRequest(
                                        listOf(
                                            VideoItem(
                                                id = "vault:" + entry.id,
                                                uriString = Vault.playbackUri(entry)
                                                    .toString(),
                                                title = entry.name,
                                                folderName = "隐私空间",
                                                folderPath = "vault",
                                                durationMs = entry.durationMs,
                                                sizeBytes = entry.sizeBytes,
                                                width = entry.width,
                                                height = entry.height,
                                                dateAddedSec = entry.addedAt / 1000,
                                                mimeType = entry.mimeType,
                                            )
                                        ),
                                        0,
                                    )
                                },
                                onPlayMusic = { entry ->
                                    scope.launch {
                                        val file = Vault.decryptToTempFile(context, entry)
                                        if (file != null) {
                                            tab = Tab.MUSIC
                                            MusicEngine.playExternal(
                                                context,
                                                android.net.Uri.fromFile(file).toString(),
                                                entry.name,
                                            )
                                        } else {
                                            Toast.makeText(
                                                context,
                                                "这个文件打不开",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    }
                                },
                                onExpectExternalUi = onExpectExternalUi,
                            )
                            !permissionGranted && sub != VideoSubTab.RECENT &&
                                sub != VideoSubTab.FAVORITES -> PermissionScreen(
                                permanentlyDenied = permissionAsked &&
                                    !activity.shouldShowRequestPermissionRationale(
                                        videoPermission()
                                    ),
                                onRequest = {
                                    onExpectExternalUi(true)
                                    runCatching { permissionLauncher.launch(videoPermission()) }
                                },
                                onOpenSettings = {
                                    onExpectExternalUi(true)
                                    val intent = Intent(
                                        AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${context.packageName}"),
                                    )
                                    context.startActivity(intent)
                                },
                            )
                            sub == VideoSubTab.ALL -> VideosTab(
                                videos = searchVideos(sortedVideos, searchQuery),
                                totalCount = videos.size,
                                loading = loading,
                                searchOpen = searchOpen,
                                searchQuery = searchQuery,
                                onSearchQueryChange = { searchQuery = it },
                                onToggleSearch = {
                                    searchOpen = !searchOpen
                                    if (!searchOpen) searchQuery = ""
                                },
                                sortMode = settings.sortMode,
                                onSortChange = { mode ->
                                    store.updateSettings { it.copy(sortMode = mode) }
                                },
                                specifiedFolderName = settings.specifiedFolderName,
                                onClearSpecifiedFolder = {
                                    store.updateSettings {
                                        it.copy(
                                            specifiedFolderUri = "",
                                            specifiedFolderName = "",
                                        )
                                    }
                                },
                                onOpenFile = {
                                    onExpectExternalUi(true)
                                    runCatching { openFileLauncher.launch(arrayOf("video/*")) }
                                },
                                onRefresh = { reloadLibrary() },
                                store = store,
                                onPlay = { queue, index ->
                                    playRequest = PlayRequest(queue, index)
                                },
                                onExpectExternalUi = onExpectExternalUi,
                                onVideosRemoved = { ids ->
                                    store.removeVideoRecords(ids)
                                    reloadLibrary()
                                },
                            )
                            sub == VideoSubTab.FOLDERS -> {
                                AnimatedContent(
                                    targetState = folderDetail,
                                    transitionSpec = {
                                        val dir = if (targetState != null) 1 else -1
                                        (slideInHorizontally(tween(240)) { it / 6 * dir } +
                                            fadeIn(tween(200))) togetherWith
                                            (slideOutHorizontally(tween(240)) { -it / 6 * dir } +
                                                fadeOut(tween(160)))
                                    },
                                    label = "folderDetail",
                                    modifier = Modifier.fillMaxSize(),
                                ) { detail ->
                                if (detail == null) {
                                    FoldersTab(
                                        folders = folders,
                                        loading = loading,
                                        coverMode = settings.coverMode,
                                        onOpenFolder = { folderDetail = it },
                                        store = store,
                                    )
                                } else {
                                    FolderDetailTab(
                                        folder = detail,
                                        store = store,
                                        onBack = { folderDetail = null },
                                        onPlay = { queue, index ->
                                            playRequest = PlayRequest(queue, index)
                                        },
                                        onExpectExternalUi = onExpectExternalUi,
                                        onVideosRemoved = { ids ->
                                            store.removeVideoRecords(ids)
                                            folderDetail = null
                                            reloadLibrary()
                                        },
                                    )
                                }
                                }
                            }
                            sub == VideoSubTab.RECENT -> RecentTab(
                                store = store,
                                onPlay = { queue, index ->
                                    playRequest = PlayRequest(queue, index)
                                },
                                onExpectExternalUi = onExpectExternalUi,
                                onVideosRemoved = { ids ->
                                    store.removeVideoRecords(ids)
                                    reloadLibrary()
                                },
                            )
                            sub == VideoSubTab.FAVORITES -> FavoritesTab(
                                store = store,
                                onPlay = { queue, index ->
                                    playRequest = PlayRequest(queue, index)
                                },
                                onExpectExternalUi = onExpectExternalUi,
                                onVideosRemoved = { ids ->
                                    store.removeVideoRecords(ids)
                                    reloadLibrary()
                                },
                            )
                        }
                        }
                    }
                }
                currentTab == Tab.MUSIC -> MusicTab(
                    store = store,
                    demo = demo,
                    onExpectExternalUi = onExpectExternalUi,
                )
                currentTab == Tab.DOWNLOAD -> DownloadTab(
                    store = store,
                    demo = demo,
                    onOpenBrowser = { browserOpen = true },
                    onPlayDownloaded = { task ->
                        playDownloaded(
                            context = context,
                            task = task,
                            videoLocked = videoLocked,
                            onPlayVideo = { item ->
                                tab = Tab.VIDEO
                                playRequest = PlayRequest(listOf(item), 0)
                            },
                            onPlayAudio = { uri, title ->
                                tab = Tab.MUSIC
                                MusicEngine.playExternal(context, uri, title)
                            },
                            scope = scope,
                        )
                    },
                    onExpectExternalUi = onExpectExternalUi,
                )
                currentTab == Tab.SETTINGS -> SettingsTab(
                    activity = activity,
                    store = store,
                    group = settingsGroup,
                    onOpenGroup = { settingsGroup = it },
                    onBack = { settingsGroup = null },
                    onPickFolder = {
                        onExpectExternalUi(true)
                        runCatching { folderPickerLauncher.launch(null) }
                    },
                    onLibraryChanged = { reloadLibrary() },
                    demo = demo,
                    onExpectExternalUi = onExpectExternalUi,
                )
            }
            }
        }
    }
}

/** 点已完成任务：视频用内置播放器（要先解锁），音乐用音乐播放器，其他交给系统打开。 */
private fun playDownloaded(
    context: Context,
    task: DownloadTask,
    videoLocked: Boolean,
    onPlayVideo: (VideoItem) -> Unit,
    onPlayAudio: (String, String) -> Unit,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    val uriString = task.savedUri
    if (uriString.isBlank()) {
        Toast.makeText(context, "找不到这个文件了，可能被移走或删掉了", Toast.LENGTH_SHORT).show()
        return
    }
    when (task.kind) {
        "audio" -> onPlayAudio(uriString, task.displayTitle())
        "video" -> {
            if (videoLocked) {
                Toast.makeText(context, "视频已锁定，先到视频页解锁", Toast.LENGTH_SHORT).show()
                return
            }
            scope.launch {
                val item = withContext(Dispatchers.IO) {
                    querySingleVideo(context, Uri.parse(uriString))
                }
                onPlayVideo(item.copy(title = task.displayTitle()))
            }
        }
        else -> {
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(
                        Uri.parse(uriString),
                        task.mimeType.ifBlank { "*/*" },
                    )
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
            }.onFailure {
                Toast.makeText(context, "没有能打开这个文件的应用", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    var prompted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!prompted) {
            prompted = true
            onUnlock()
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            modifier = Modifier.size(96.dp),
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    AppIcons.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(44.dp),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        Text("视频已锁定", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onUnlock,
            modifier = Modifier.height(52.dp),
            shape = RoundedCornerShape(26.dp),
        ) {
            Text("解锁", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun PermissionScreen(
    permanentlyDenied: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            modifier = Modifier.size(88.dp),
            shape = RoundedCornerShape(30.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    AppIcons.VideoLibrary,
                    contentDescription = null,
                    modifier = Modifier.size(42.dp),
                )
            }
        }
        Spacer(Modifier.height(22.dp))
        Text("需要读取视频的权限", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "视频只在本机播放，不会上传",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(26.dp))
        if (permanentlyDenied) {
            Button(
                onClick = onOpenSettings,
                modifier = Modifier.height(52.dp),
                shape = RoundedCornerShape(26.dp),
            ) { Text("去系统设置里允许") }
        } else {
            Button(
                onClick = onRequest,
                modifier = Modifier.height(52.dp),
                shape = RoundedCornerShape(26.dp),
            ) { Text("允许读取视频") }
        }
    }
}

@Composable
fun PageHeader(
    title: String,
    actions: @Composable () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.headlineLarge,
        )
        actions()
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, subtitle: String = "") {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            modifier = Modifier.size(80.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(38.dp))
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (subtitle.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

