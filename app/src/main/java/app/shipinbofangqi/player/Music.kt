package app.shipinbofangqi.player

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings as AndroidSettings
import android.util.LruCache
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 音乐页：本地音乐库（歌曲/专辑/歌手/文件夹/歌单/收藏/最近）、搜索排序、
 * 迷你播放条 + 全屏播放页（封面/歌词/队列/均衡器/定时关闭）。
 * 真实播放走 MusicEngine（MusicService.kt）；demo=true 时用假数据假播放渲染真实界面，
 * 不申请权限、不起服务。
 */

private enum class MusicCategory(val label: String) {
    SONGS("歌曲"), ALBUMS("专辑"), ARTISTS("歌手"), FOLDERS("文件夹"),
    PLAYLISTS("歌单"), FAVORITES("收藏"), RECENT("最近"),
}

/** 排序方式的短说法，顶栏按钮和排序弹窗共用。 */
private fun sortModeShortLabel(mode: MusicSortMode): String = when (mode) {
    MusicSortMode.TIME -> "时间"
    MusicSortMode.NAME -> "名称"
    MusicSortMode.DURATION -> "时长"
}

/**
 * 列表底部留白：最后一行不要紧贴迷你播放条 / 底部导航栏，
 * 滑到底时和它们之间留一截空隙，看得清也点得准。
 */
private val MusicListBottomPadding = PaddingValues(bottom = 20.dp)

/**
 * 横向标签行两端渐隐：右边还有没露出来的标签时，右边缘渐隐提示可以横滑，
 * 不再像被切掉一块。滑到头渐隐消失。用遮罩实现，深浅色和任何底色都对。
 */
private fun Modifier.horizontalFadeEdges(showStart: Boolean, showEnd: Boolean): Modifier {
    if (!showStart && !showEnd) return this
    return this
        .graphicsLayer { alpha = 0.99f }
        .drawWithContent {
            drawContent()
            val fadePx = 28.dp.toPx().coerceAtMost(size.width / 2f)
            if (fadePx <= 0f) return@drawWithContent
            val startFraction = if (showStart) fadePx / size.width else 0f
            val endFraction = if (showEnd) 1f - fadePx / size.width else 1f
            val brush = Brush.horizontalGradient(
                colorStops = arrayOf(
                    0f to if (showStart) Color.Transparent else Color.Black,
                    startFraction to Color.Black,
                    endFraction to Color.Black,
                    1f to if (showEnd) Color.Transparent else Color.Black,
                ),
            )
            drawRect(brush = brush, size = size, blendMode = BlendMode.DstIn)
        }
}

/** 可横滑的标签行：末尾留白 + 两端渐隐提示，标签再多也都能滑到。 */
@Composable
private fun ScrollableChipRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scrollState = rememberScrollState()
    val showStart by remember { derivedStateOf { scrollState.canScrollBackward } }
    val showEnd by remember { derivedStateOf { scrollState.canScrollForward } }
    Row(
        modifier
            .horizontalFadeEdges(showStart, showEnd)
            .horizontalScroll(scrollState)
            .padding(end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        content()
    }
}

private fun audioPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

private fun hasAudioPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, audioPermission()) ==
        PackageManager.PERMISSION_GRANTED

@Composable
fun MusicTab(store: Store, demo: Boolean, onExpectExternalUi: (Boolean) -> Unit) {
    // store 是视频模块的存储，音乐自己的数据在 prefs "music"（MusicStore），这里不用它
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val musicStore = remember { if (demo) null else MusicStore.get(context) }

    // ---- 权限与曲库 ----
    var permissionGranted by remember { mutableStateOf(demo || hasAudioPermission(context)) }
    var permissionAsked by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        onExpectExternalUi(false)
        permissionAsked = true
        permissionGranted = granted
    }
    // 从系统设置里回来时自动发现权限已给
    LaunchedEffect(permissionGranted, demo) {
        if (!demo && !permissionGranted) {
            while (!hasAudioPermission(context)) delay(1000)
            permissionGranted = true
        }
    }

    var songs by remember { mutableStateOf(if (demo) demoSongs() else emptyList()) }
    var loading by remember { mutableStateOf(!demo) }

    fun reloadLibrary() {
        if (demo) return
        loading = true
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { queryMediaStoreAudio(context) }
            songs = loaded
            loading = false
        }
    }

    LaunchedEffect(demo) {
        if (!demo) {
            runCatching {
                MusicEngine.init(context)
                MusicEngine.restoreQueueIfNeeded(context)
            }
        }
    }
    LaunchedEffect(permissionGranted, demo) {
        if (!demo && permissionGranted) reloadLibrary()
    }

    // 通知权限：第一次播放时顺手要（不给也能播，只是通知栏不显示）
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { onExpectExternalUi(false) }
    fun ensureNotificationPermission() {
        if (demo || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            onExpectExternalUi(true)
            runCatching { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    // 播放出错提示
    LaunchedEffect(MusicEngine.lastError) {
        val error = MusicEngine.lastError
        if (!demo && error != null) {
            Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
            MusicEngine.clearError()
        }
    }

    // ---- demo 假播放状态（不碰真实引擎）----
    var demoQueue by remember { mutableStateOf(demoSongs()) }
    var demoIndex by remember { mutableIntStateOf(0) }
    var demoPlaying by remember { mutableStateOf(true) }
    var demoPositionMs by remember { mutableLongStateOf(65_000L) }
    var demoShuffle by remember { mutableStateOf(false) }
    var demoLoop by remember { mutableStateOf(LoopMode.LIST) }
    var demoSleepDeadlineMs by remember { mutableLongStateOf(0L) }
    var demoSleepAfterCurrent by remember { mutableStateOf(false) }
    var demoPlaylists by remember { mutableStateOf(demoPlaylists()) }
    var demoFavoriteIds by remember {
        mutableStateOf(setOf("demo-song-1", "demo-song-6"))
    }
    var demoRecentIds by remember {
        mutableStateOf(listOf("demo-song-1", "demo-song-3", "demo-song-5"))
    }
    var demoEqEnabled by remember { mutableStateOf(true) }
    var demoEqPreset by remember { mutableIntStateOf(1) }
    var demoEqLevels by remember { mutableStateOf(listOf(400, 200, 0, 200, 400)) }

    LaunchedEffect(demo, demoPlaying, demoIndex) {
        if (!demo || !demoPlaying) return@LaunchedEffect
        while (true) {
            delay(500)
            val song = demoQueue.getOrNull(demoIndex) ?: break
            demoPositionMs += 500L
            if (demoSleepDeadlineMs > 0 && System.currentTimeMillis() >= demoSleepDeadlineMs) {
                demoSleepDeadlineMs = 0L
                demoPlaying = false
                break
            }
            if (song.durationMs > 0 && demoPositionMs >= song.durationMs) {
                if (demoSleepAfterCurrent) {
                    demoSleepAfterCurrent = false
                    demoPlaying = false
                    demoPositionMs = 0L
                    break
                }
                val next = nextQueueIndex(demoIndex, demoQueue.size, demoLoop, demoShuffle)
                if (next < 0) {
                    demoPlaying = false
                    demoPositionMs = song.durationMs
                    break
                }
                demoIndex = next
                demoPositionMs = 0L
            }
        }
    }

    // ---- 统一的「正在播放」视图（demo / 真实引擎二选一）----
    val nowSong = if (demo) demoQueue.getOrNull(demoIndex) else MusicEngine.currentSong
    val nowPlaying = if (demo) demoPlaying else MusicEngine.isPlaying
    val nowPositionMs = if (demo) demoPositionMs else MusicEngine.positionMs
    val nowDurationMs = if (demo) {
        nowSong?.durationMs ?: 0L
    } else {
        MusicEngine.durationMs.takeIf { it > 0 } ?: nowSong?.durationMs ?: 0L
    }
    val queueSongs = if (demo) demoQueue else MusicEngine.queue
    val queueIndex = if (demo) demoIndex else MusicEngine.currentIndex
    val shuffleOn = if (demo) demoShuffle else MusicEngine.shuffle
    val loopMode = if (demo) demoLoop else MusicEngine.loopMode
    val sleepDeadlineMs = if (demo) demoSleepDeadlineMs else MusicEngine.sleepDeadlineMs
    val sleepAfterCurrent = if (demo) demoSleepAfterCurrent else MusicEngine.sleepAfterCurrent

    // 列表 = 系统扫描 + 手动添加/外部打开 + 当前队列（Download 里的歌系统音乐表不收）
    val librarySongs = if (demo) songs else mergeSongLists(
        songs, musicStore!!.manualSongs, queueSongs,
    )
    val playlists = if (demo) demoPlaylists else musicStore!!.playlists
    val favoriteIds = if (demo) demoFavoriteIds else musicStore!!.favoriteIds
    val recentIds = if (demo) demoRecentIds else musicStore!!.recentIds

    fun recordDemoRecent(songId: String) {
        demoRecentIds = pushRecentId(demoRecentIds, songId)
    }

    fun playSongs(list: List<SongItem>, index: Int) {
        if (list.isEmpty()) return
        if (demo) {
            demoQueue = list
            demoIndex = index.coerceIn(0, list.lastIndex)
            demoPositionMs = 0L
            demoPlaying = true
            list.getOrNull(demoIndex)?.let { recordDemoRecent(it.id) }
        } else {
            ensureNotificationPermission()
            MusicEngine.playQueue(context, list, index)
        }
    }

    fun playShuffled(list: List<SongItem>) {
        if (list.isEmpty()) return
        if (demo) demoShuffle = true else MusicEngine.setShuffle(context, true)
        playSongs(list, Random.nextInt(list.size))
    }

    fun togglePlayPause() {
        if (demo) {
            if (!demoPlaying && nowDurationMs > 0 && demoPositionMs >= nowDurationMs) {
                demoPositionMs = 0L
            }
            demoPlaying = !demoPlaying
        } else {
            ensureNotificationPermission()
            MusicEngine.togglePlayPause(context)
        }
    }

    fun playNext() {
        if (demo) {
            val next = nextQueueIndex(demoIndex, demoQueue.size, demoLoop, demoShuffle)
            if (next >= 0) {
                demoIndex = next
                demoPositionMs = 0L
                demoPlaying = true
                demoQueue.getOrNull(next)?.let { recordDemoRecent(it.id) }
            }
        } else {
            MusicEngine.next(context)
        }
    }

    fun playPrevious() {
        if (demo) {
            if (demoPositionMs > 3_000) {
                demoPositionMs = 0L
            } else {
                val prev = previousQueueIndex(demoIndex, demoQueue.size, demoLoop)
                if (prev >= 0) demoIndex = prev
                demoPositionMs = 0L
            }
            demoPlaying = true
        } else {
            MusicEngine.previous(context)
        }
    }

    // ---- 界面状态 ----
    var category by remember { mutableStateOf(MusicCategory.SONGS) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var sortMode by remember {
        mutableStateOf(
            if (demo) MusicSortMode.TIME
            else MusicSortMode.entries.firstOrNull {
                it.name == MusicPrefs.prefs(context).getString(MusicPrefs.KEY_SORT, "")
            } ?: MusicSortMode.TIME
        )
    }
    var sortDialogOpen by remember { mutableStateOf(false) }
    var detailTitle by remember { mutableStateOf<String?>(null) }
    var detailSongs by remember { mutableStateOf<List<SongItem>>(emptyList()) }
    var detailPlaylistId by remember { mutableStateOf<String?>(null) }
    var playerOpen by remember { mutableStateOf(false) }
    var queueSheetOpen by remember { mutableStateOf(false) }
    var eqSheetOpen by remember { mutableStateOf(false) }
    var sleepDialogOpen by remember { mutableStateOf(demo && MusicDemoState.openSleep) }
    var addToPlaylistSong by remember { mutableStateOf<SongItem?>(null) }
    var createPlaylistForSong by remember { mutableStateOf<SongItem?>(null) }
    var createPlaylistOpen by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Playlist?>(null) }
    var deleteTarget by remember { mutableStateOf<Playlist?>(null) }
    var clearRecentOpen by remember { mutableStateOf(false) }
    var vaultSong by remember { mutableStateOf<SongItem?>(null) }

    // 添加音乐：从文件里挑音频，存进手机的「音乐」文件夹后重新扫描；
    // 存不进去（老系统等）就先直接播放挑中的那首。
    val addMusicLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        onExpectExternalUi(false)
        if (demo || uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) { importPickedAudio(context, uris) }
            if (result.importedCount > 0) {
                reloadLibrary()
                Toast.makeText(
                    context,
                    "已添加 ${result.importedCount} 首到音乐文件夹",
                    Toast.LENGTH_SHORT,
                ).show()
            }
            val fallback = result.firstFailed
            if (fallback != null) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        Uri.parse(fallback.uriString),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                Toast.makeText(
                    context,
                    if (result.importedCount > 0) {
                        "有 ${result.failedCount} 首没存进去，先直接播放"
                    } else {
                        "没能存进音乐文件夹，先直接播放"
                    },
                    Toast.LENGTH_SHORT,
                ).show()
                musicStore?.addManualSong(fallback)
                playSongs(listOf(fallback), 0)
            }
        }
    }
    fun launchAddMusic() {
        if (demo) return
        onExpectExternalUi(true)
        runCatching { addMusicLauncher.launch(arrayOf("audio/*")) }
            .onFailure { onExpectExternalUi(false) }
    }

    BackHandler(enabled = playerOpen) { playerOpen = false }
    BackHandler(enabled = !playerOpen && detailTitle != null) {
        detailTitle = null
        detailPlaylistId = null
    }

    fun openDetail(title: String, list: List<SongItem>, playlistId: String? = null) {
        detailTitle = title
        detailSongs = list
        detailPlaylistId = playlistId
    }

    fun toggleFavorite(song: SongItem) {
        if (demo) {
            demoFavoriteIds = toggleFavoriteId(demoFavoriteIds, song.id)
        } else {
            musicStore!!.toggleFavorite(song.id)
        }
    }

    // 歌单详情的歌曲实时算（加歌/移歌后立刻刷新）
    val detailPlaylist = detailPlaylistId?.let { id -> playlists.firstOrNull { it.id == id } }
    val shownDetailSongs = if (detailPlaylist != null) {
        resolvePlaylistSongs(detailPlaylist, librarySongs)
    } else {
        detailSongs
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (!demo && !permissionGranted) {
                MusicPermissionScreen(
                    permanentlyDenied = permissionAsked &&
                        (context as? Activity)?.shouldShowRequestPermissionRationale(
                            audioPermission()
                        ) == false,
                    onRequest = {
                        onExpectExternalUi(true)
                        runCatching { permissionLauncher.launch(audioPermission()) }
                    },
                    onOpenSettings = {
                        onExpectExternalUi(true)
                        context.startActivity(
                            Intent(
                                AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}"),
                            )
                        )
                    },
                )
            } else if (detailTitle != null) {
                MusicDetailHeader(
                    title = detailPlaylist?.name ?: detailTitle ?: "",
                    count = shownDetailSongs.size,
                    onBack = {
                        detailTitle = null
                        detailPlaylistId = null
                    },
                    playlistMenu = if (detailPlaylist != null) {
                        {
                            var menuOpen by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(AppIcons.MoreVert, contentDescription = "歌单操作")
                                }
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("改名") },
                                        onClick = {
                                            menuOpen = false
                                            renameTarget = detailPlaylist
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("删除歌单") },
                                        onClick = {
                                            menuOpen = false
                                            deleteTarget = detailPlaylist
                                        },
                                    )
                                }
                            }
                        }
                    } else null,
                )
                if (shownDetailSongs.isNotEmpty()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { playSongs(shownDetailSongs, 0) },
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Icon(AppIcons.Play, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("全部播放")
                        }
                        OutlinedButton(
                            onClick = { playShuffled(shownDetailSongs) },
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Icon(AppIcons.Shuffle, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("随机播放")
                        }
                    }
                }
                if (shownDetailSongs.isEmpty()) {
                    EmptyState(
                        AppIcons.MusicNote,
                        "这里还没有歌",
                        if (detailPlaylist != null) "在歌曲右边的菜单里「加入歌单」" else "",
                    )
                } else {
                    LazyColumn(Modifier.weight(1f), contentPadding = MusicListBottomPadding) {
                        itemsIndexed(shownDetailSongs, key = { _, s -> s.id }) { index, song ->
                            SongRow(
                                song = song,
                                demo = demo,
                                isCurrent = song.id == nowSong?.id,
                                isFavorite = song.id in favoriteIds,
                                inPlaylistDetail = detailPlaylist != null,
                                onClick = { playSongs(shownDetailSongs, index) },
                                onToggleFavorite = { toggleFavorite(song) },
                                onPlayNext = {
                                    if (demo) {
                                        demoQueue = demoQueue.toMutableList().also {
                                            it.add((demoIndex + 1).coerceAtMost(it.size), song)
                                        }
                                        Toast.makeText(context, "下一首播这首", Toast.LENGTH_SHORT).show()
                                    } else {
                                        MusicEngine.playNext(context, song)
                                        Toast.makeText(context, "下一首播这首", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onAddToQueue = {
                                    if (demo) {
                                        demoQueue = demoQueue + song
                                    } else {
                                        MusicEngine.addToQueueEnd(context, song)
                                    }
                                    Toast.makeText(context, "已加入播放队列", Toast.LENGTH_SHORT).show()
                                },
                                onAddToPlaylist = { addToPlaylistSong = song },
                                onRemoveFromPlaylist = {
                                    detailPlaylist?.let { pl ->
                                        if (demo) {
                                            demoPlaylists = removeSongFromPlaylist(
                                                demoPlaylists, pl.id, song.id
                                            )
                                        } else {
                                            musicStore!!.removeFromPlaylist(pl.id, song.id)
                                        }
                                    }
                                },
                                onMoveToVault = { vaultSong = song },
                            )
                        }
                    }
                }
            } else {
                PageHeader("音乐") {
                    IconButton(onClick = {
                        searchOpen = !searchOpen
                        if (!searchOpen) searchQuery = ""
                    }) {
                        Icon(AppIcons.Search, contentDescription = "搜索")
                    }
                    // 带文字的排序按钮：一眼能看出是排序、现在按什么排
                    TextButton(onClick = { sortDialogOpen = true }) {
                        Icon(
                            AppIcons.Sort,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("排序 · ${sortModeShortLabel(sortMode)}")
                    }
                    if (!demo) {
                        IconButton(onClick = { reloadLibrary() }) {
                            Icon(AppIcons.Refresh, contentDescription = "刷新")
                        }
                    }
                }
                if (searchOpen) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        placeholder = { Text("搜歌名、歌手、专辑") },
                        leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(AppIcons.Close, contentDescription = "清空")
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                    )
                }
                val categoryListState = rememberLazyListState()
                val categoryDensity = LocalDensity.current
                LaunchedEffect(category) {
                    // 选中的分类没完整露出来时才滑过去（比如切到「最近」），
                    // 已经完整可见就不动，免得点一下整行乱跳
                    val index = category.ordinal
                    val info = categoryListState.layoutInfo
                    val item = info.visibleItemsInfo.firstOrNull { it.index == index }
                    val fullyVisible = item != null &&
                        item.offset >= info.viewportStartOffset &&
                        item.offset + item.size <= info.viewportEndOffset
                    if (!fullyVisible) {
                        categoryListState.animateScrollToItem(
                            index,
                            with(categoryDensity) { -16.dp.roundToPx() },
                        )
                    }
                }
                val categoryFadeStart by remember {
                    derivedStateOf { categoryListState.canScrollBackward }
                }
                val categoryFadeEnd by remember {
                    derivedStateOf { categoryListState.canScrollForward }
                }
                LazyRow(
                    state = categoryListState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalFadeEdges(categoryFadeStart, categoryFadeEnd)
                        .padding(vertical = 6.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(MusicCategory.entries, key = { it.name }) { cat ->
                        AppChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = cat.label,
                        )
                    }
                }

                Box(Modifier.weight(1f)) {
                    when {
                        loading -> Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(14.dp))
                            Text(
                                "正在找手机里的音乐…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        category == MusicCategory.SONGS -> {
                            val list = searchSongs(sortSongs(librarySongs, sortMode), searchQuery)
                            when {
                                librarySongs.isEmpty() -> MusicEmptyState(
                                    onRescan = { reloadLibrary() },
                                    onAddMusic = { launchAddMusic() },
                                )
                                list.isEmpty() -> EmptyState(
                                    AppIcons.Search, "没找到", "换个词试试",
                                )
                                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = MusicListBottomPadding) {
                                    itemsIndexed(list, key = { _, s -> s.id }) { index, song ->
                                        SongRow(
                                            song = song,
                                            demo = demo,
                                            isCurrent = song.id == nowSong?.id,
                                            isFavorite = song.id in favoriteIds,
                                            inPlaylistDetail = false,
                                            onClick = { playSongs(list, index) },
                                            onToggleFavorite = { toggleFavorite(song) },
                                            onPlayNext = {
                                                if (demo) {
                                                    demoQueue = demoQueue.toMutableList().also {
                                                        it.add((demoIndex + 1).coerceAtMost(it.size), song)
                                                    }
                                                } else MusicEngine.playNext(context, song)
                                                Toast.makeText(context, "下一首播这首", Toast.LENGTH_SHORT).show()
                                            },
                                            onAddToQueue = {
                                                if (demo) demoQueue = demoQueue + song
                                                else MusicEngine.addToQueueEnd(context, song)
                                                Toast.makeText(context, "已加入播放队列", Toast.LENGTH_SHORT).show()
                                            },
                                            onAddToPlaylist = { addToPlaylistSong = song },
                                            onRemoveFromPlaylist = {},
                                            onMoveToVault = { vaultSong = song },
                                        )
                                    }
                                }
                            }
                        }
                        category == MusicCategory.ALBUMS ||
                            category == MusicCategory.ARTISTS ||
                            category == MusicCategory.FOLDERS -> {
                            val groups = when (category) {
                                MusicCategory.ALBUMS -> groupSongsByAlbum(librarySongs)
                                MusicCategory.ARTISTS -> groupSongsByArtist(librarySongs)
                                else -> groupSongsByFolder(librarySongs)
                            }.filter { group ->
                                searchQuery.isBlank() ||
                                    group.name.contains(searchQuery.trim(), ignoreCase = true) ||
                                    searchSongs(group.songs, searchQuery).isNotEmpty()
                            }
                            if (groups.isEmpty()) {
                                if (librarySongs.isEmpty()) {
                                    MusicEmptyState(
                                        onRescan = { reloadLibrary() },
                                        onAddMusic = { launchAddMusic() },
                                    )
                                } else {
                                    EmptyState(
                                        when (category) {
                                            MusicCategory.ALBUMS -> AppIcons.Disc
                                            MusicCategory.ARTISTS -> AppIcons.Person
                                            else -> AppIcons.Folder
                                        },
                                        "没找到",
                                        "换个词试试",
                                    )
                                }
                            } else {
                                LazyColumn(Modifier.fillMaxSize(), contentPadding = MusicListBottomPadding) {
                                    items(groups, key = { it.key }) { group ->
                                        GroupRow(
                                            group = group,
                                            demo = demo,
                                            subtitle = when (category) {
                                                MusicCategory.ALBUMS ->
                                                    group.songs.firstOrNull()?.artist.orEmpty()
                                                MusicCategory.FOLDERS -> group.key
                                                else -> ""
                                            },
                                            icon = when (category) {
                                                MusicCategory.ALBUMS -> AppIcons.Disc
                                                MusicCategory.ARTISTS -> AppIcons.Person
                                                else -> AppIcons.Folder
                                            },
                                            onClick = {
                                                openDetail(
                                                    group.name,
                                                    sortSongs(group.songs, sortMode),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        category == MusicCategory.PLAYLISTS -> {
                            val shown = playlists.filter {
                                searchQuery.isBlank() ||
                                    it.name.contains(searchQuery.trim(), ignoreCase = true)
                            }
                            Column(Modifier.fillMaxSize()) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                ) {
                                    Button(
                                        onClick = {
                                            createPlaylistForSong = null
                                            createPlaylistOpen = true
                                        },
                                        shape = RoundedCornerShape(20.dp),
                                    ) {
                                        Icon(AppIcons.Add, contentDescription = null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("新建歌单")
                                    }
                                }
                                if (shown.isEmpty()) {
                                    EmptyState(
                                        AppIcons.QueueList,
                                        "还没有歌单",
                                        "建一个，把喜欢的歌放进去",
                                    )
                                } else {
                                    LazyColumn(Modifier.weight(1f), contentPadding = MusicListBottomPadding) {
                                        items(shown, key = { it.id }) { playlist ->
                                            PlaylistRow(
                                                playlist = playlist,
                                                songCount = resolvePlaylistSongs(playlist, librarySongs).size,
                                                onClick = {
                                                    openDetail(
                                                        playlist.name,
                                                        resolvePlaylistSongs(playlist, librarySongs),
                                                        playlist.id,
                                                    )
                                                },
                                                onRename = { renameTarget = playlist },
                                                onDelete = { deleteTarget = playlist },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        category == MusicCategory.FAVORITES -> {
                            val list = searchSongs(
                                sortSongs(librarySongs.filter { it.id in favoriteIds }, sortMode),
                                searchQuery,
                            )
                            if (list.isEmpty()) {
                                EmptyState(
                                    AppIcons.Heart,
                                    "还没有收藏",
                                    "点歌曲右边的菜单就能收藏",
                                )
                            } else {
                                LazyColumn(Modifier.fillMaxSize(), contentPadding = MusicListBottomPadding) {
                                    itemsIndexed(list, key = { _, s -> s.id }) { index, song ->
                                        SongRow(
                                            song = song,
                                            demo = demo,
                                            isCurrent = song.id == nowSong?.id,
                                            isFavorite = true,
                                            inPlaylistDetail = false,
                                            onClick = { playSongs(list, index) },
                                            onToggleFavorite = { toggleFavorite(song) },
                                            onPlayNext = {
                                                if (demo) {
                                                    demoQueue = demoQueue.toMutableList().also {
                                                        it.add((demoIndex + 1).coerceAtMost(it.size), song)
                                                    }
                                                } else MusicEngine.playNext(context, song)
                                                Toast.makeText(context, "下一首播这首", Toast.LENGTH_SHORT).show()
                                            },
                                            onAddToQueue = {
                                                if (demo) demoQueue = demoQueue + song
                                                else MusicEngine.addToQueueEnd(context, song)
                                                Toast.makeText(context, "已加入播放队列", Toast.LENGTH_SHORT).show()
                                            },
                                            onAddToPlaylist = { addToPlaylistSong = song },
                                            onRemoveFromPlaylist = {},
                                            onMoveToVault = { vaultSong = song },
                                        )
                                    }
                                }
                            }
                        }
                        category == MusicCategory.RECENT -> {
                            val list = searchSongs(
                                resolveSongsByIds(recentIds, librarySongs), searchQuery
                            )
                            if (list.isEmpty()) {
                                EmptyState(
                                    AppIcons.History,
                                    "还没有最近播放",
                                    "听过的歌会出现在这里",
                                )
                            } else {
                                Column(Modifier.fillMaxSize()) {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.End,
                                    ) {
                                        TextButton(onClick = { clearRecentOpen = true }) {
                                            Text("清空")
                                        }
                                    }
                                    LazyColumn(Modifier.weight(1f), contentPadding = MusicListBottomPadding) {
                                        itemsIndexed(list, key = { _, s -> s.id }) { index, song ->
                                            SongRow(
                                                song = song,
                                                demo = demo,
                                                isCurrent = song.id == nowSong?.id,
                                                isFavorite = song.id in favoriteIds,
                                                inPlaylistDetail = false,
                                                onClick = { playSongs(list, index) },
                                                onToggleFavorite = { toggleFavorite(song) },
                                                onPlayNext = {
                                                    if (demo) {
                                                        demoQueue = demoQueue.toMutableList().also {
                                                            it.add((demoIndex + 1).coerceAtMost(it.size), song)
                                                        }
                                                    } else MusicEngine.playNext(context, song)
                                                    Toast.makeText(context, "下一首播这首", Toast.LENGTH_SHORT).show()
                                                },
                                                onAddToQueue = {
                                                    if (demo) demoQueue = demoQueue + song
                                                    else MusicEngine.addToQueueEnd(context, song)
                                                    Toast.makeText(context, "已加入播放队列", Toast.LENGTH_SHORT).show()
                                                },
                                                onAddToPlaylist = { addToPlaylistSong = song },
                                                onRemoveFromPlaylist = {},
                                                onMoveToVault = { vaultSong = song },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 迷你播放条
            if (nowSong != null) {
                MiniPlayerBar(
                    song = nowSong,
                    demo = demo,
                    isPlaying = nowPlaying,
                    positionMs = nowPositionMs,
                    durationMs = nowDurationMs,
                    onClick = { playerOpen = true },
                    onToggle = { togglePlayPause() },
                    onNext = { playNext() },
                    onClose = {
                        playerOpen = false
                        if (demo) {
                            demoQueue = emptyList(); demoPlaying = false
                        } else MusicEngine.closePlayer(context)
                    },
                )
            }
        }

        // 全屏播放页
        if (playerOpen && nowSong != null) {
            FullPlayer(
                song = nowSong,
                demo = demo,
                isPlaying = nowPlaying,
                positionMs = nowPositionMs,
                durationMs = nowDurationMs,
                isFavorite = nowSong.id in favoriteIds,
                shuffle = shuffleOn,
                loopMode = loopMode,
                sleepDeadlineMs = sleepDeadlineMs,
                sleepAfterCurrent = sleepAfterCurrent,
                onClose = { playerOpen = false },
                onToggle = { togglePlayPause() },
                onNext = { playNext() },
                onPrevious = { playPrevious() },
                onSeek = { ms ->
                    if (demo) demoPositionMs = ms else MusicEngine.seekTo(context, ms)
                },
                onToggleFavorite = { toggleFavorite(nowSong) },
                onToggleShuffle = {
                    if (demo) demoShuffle = !demoShuffle
                    else MusicEngine.setShuffle(context, !shuffleOn)
                },
                onCycleLoop = {
                    if (demo) {
                        demoLoop = when (demoLoop) {
                            LoopMode.OFF -> LoopMode.LIST
                            LoopMode.LIST -> LoopMode.SINGLE
                            LoopMode.SINGLE -> LoopMode.OFF
                        }
                    } else MusicEngine.cycleLoopMode(context)
                },
                onOpenSleep = { sleepDialogOpen = true },
                onOpenEq = { eqSheetOpen = true },
                onOpenQueue = { queueSheetOpen = true },
            )
        }
    }

    // ---- 弹层与对话框 ----
    if (queueSheetOpen) {
        QueueSheet(
            queue = queueSongs,
            currentIndex = queueIndex,
            demo = demo,
            onPlayIndex = { index ->
                if (demo) {
                    demoIndex = index
                    demoPositionMs = 0L
                    demoPlaying = true
                    demoQueue.getOrNull(index)?.let { recordDemoRecent(it.id) }
                } else {
                    ensureNotificationPermission()
                    MusicEngine.playQueueIndex(context, index)
                }
            },
            onRemove = { index ->
                if (demo) {
                    val wasCurrent = index == demoIndex
                    demoQueue = demoQueue.toMutableList().also { it.removeAt(index) }
                    if (demoQueue.isEmpty()) {
                        demoPlaying = false
                    } else {
                        if (index < demoIndex) demoIndex -= 1
                        demoIndex = demoIndex.coerceIn(0, demoQueue.lastIndex)
                        if (wasCurrent) demoPositionMs = 0L
                    }
                } else {
                    MusicEngine.removeFromQueue(context, index)
                }
            },
            onClear = {
                if (demo) {
                    demoQueue = emptyList()
                    demoPlaying = false
                    demoPositionMs = 0L
                } else {
                    MusicEngine.clearQueue(context)
                }
                queueSheetOpen = false
                playerOpen = false
            },
            onDismiss = { queueSheetOpen = false },
        )
    }

    if (eqSheetOpen) {
        if (demo) {
            EqualizerSheet(
                availability = EqAvailability.READY,
                attached = true,
                enabled = demoEqEnabled,
                onEnabledChange = { demoEqEnabled = it },
                presetNames = DEMO_EQ_PRESETS,
                presetIndex = demoEqPreset,
                onPreset = { index ->
                    demoEqPreset = index
                    demoEqLevels = demoEqPresetLevels(index)
                },
                bandFreqsMilliHz = DEMO_EQ_BANDS,
                levels = demoEqLevels,
                minLevel = -1500,
                maxLevel = 1500,
                onBandLevel = { band, level ->
                    demoEqLevels = demoEqLevels.toMutableList().also { it[band] = level }
                    demoEqPreset = -1
                },
                onReset = {
                    demoEqLevels = List(DEMO_EQ_BANDS.size) { 0 }
                    demoEqPreset = -1
                },
                onDismiss = { eqSheetOpen = false },
            )
        } else {
            LaunchedEffect(Unit) { EqualizerController.init(context) }
            EqualizerSheet(
                availability = EqualizerController.availability,
                attached = EqualizerController.attached,
                enabled = EqualizerController.enabled,
                onEnabledChange = { EqualizerController.setEqEnabled(it) },
                presetNames = EqualizerController.presetNames,
                presetIndex = EqualizerController.presetIndex,
                onPreset = { EqualizerController.applyPreset(it) },
                bandFreqsMilliHz = EqualizerController.bandFreqsMilliHz,
                levels = EqualizerController.levels,
                minLevel = EqualizerController.minLevel,
                maxLevel = EqualizerController.maxLevel,
                onBandLevel = { band, level -> EqualizerController.setBandLevel(band, level) },
                onReset = { EqualizerController.resetLevels() },
                onDismiss = { eqSheetOpen = false },
            )
        }
    }

    if (sleepDialogOpen) {
        SleepDialog(
            deadlineMs = sleepDeadlineMs,
            afterCurrent = sleepAfterCurrent,
            initialCustomMinutes = if (demo) 15 else MusicPrefs.prefs(context)
                .getInt(MusicPrefs.KEY_CUSTOM_SLEEP_MINUTES, 15),
            onSelect = { minutes, afterCurrent ->
                if (!demo && minutes > 0) {
                    MusicPrefs.prefs(context).edit()
                        .putInt(MusicPrefs.KEY_CUSTOM_SLEEP_MINUTES, minutes).apply()
                }
                if (demo) {
                    demoSleepAfterCurrent = afterCurrent
                    demoSleepDeadlineMs = if (minutes > 0 && !afterCurrent) {
                        sleepDeadline(minutes, System.currentTimeMillis())
                    } else 0L
                } else {
                    MusicEngine.setSleepTimer(minutes, afterCurrent)
                }
                sleepDialogOpen = false
                Toast.makeText(
                    context,
                    when {
                        afterCurrent -> "播完这首就停"
                        minutes > 0 -> "$minutes 分钟后停止播放"
                        else -> "已取消定时关闭"
                    },
                    Toast.LENGTH_SHORT,
                ).show()
            },
            onDismiss = { sleepDialogOpen = false },
        )
    }

    if (sortDialogOpen) {
        AlertDialog(
            onDismissRequest = { sortDialogOpen = false },
            title = { Text("排序") },
            text = {
                Column {
                    listOf(
                        MusicSortMode.TIME to "按时间（新的在前）",
                        MusicSortMode.NAME to "按名称",
                        MusicSortMode.DURATION to "按时长（长的在前）",
                    ).forEach { (mode, label) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    sortMode = mode
                                    if (!demo) {
                                        MusicPrefs.prefs(context).edit()
                                            .putString(MusicPrefs.KEY_SORT, mode.name).apply()
                                    }
                                    sortDialogOpen = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            if (mode == sortMode) {
                                Icon(
                                    AppIcons.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { sortDialogOpen = false }) { Text("取消") }
            },
        )
    }

    addToPlaylistSong?.let { song ->
        AddToPlaylistDialog(
            playlists = playlists,
            onPick = { playlist ->
                if (demo) {
                    demoPlaylists = addSongToPlaylist(demoPlaylists, playlist.id, song.id)
                } else {
                    musicStore!!.addToPlaylist(playlist.id, song.id)
                }
                addToPlaylistSong = null
                Toast.makeText(context, "已加入「${playlist.name}」", Toast.LENGTH_SHORT).show()
            },
            onCreateNew = {
                createPlaylistForSong = song
                addToPlaylistSong = null
                createPlaylistOpen = true
            },
            onDismiss = { addToPlaylistSong = null },
        )
    }

    if (createPlaylistOpen) {
        NameDialog(
            title = "新建歌单",
            initial = "",
            confirmText = "建好",
            onConfirm = { name ->
                if (demo) {
                    val id = "demo-pl-${System.currentTimeMillis()}"
                    demoPlaylists = createPlaylist(demoPlaylists, id, name)
                    createPlaylistForSong?.let { song ->
                        demoPlaylists = addSongToPlaylist(demoPlaylists, id, song.id)
                    }
                } else {
                    val created = musicStore!!.createPlaylist(name)
                    if (created != null) {
                        createPlaylistForSong?.let { song ->
                            musicStore.addToPlaylist(created.id, song.id)
                        }
                    }
                }
                createPlaylistForSong = null
                createPlaylistOpen = false
            },
            onDismiss = {
                createPlaylistForSong = null
                createPlaylistOpen = false
            },
        )
    }

    renameTarget?.let { playlist ->
        NameDialog(
            title = "改名",
            initial = playlist.name,
            confirmText = "保存",
            onConfirm = { name ->
                if (demo) {
                    demoPlaylists = renamePlaylist(demoPlaylists, playlist.id, name)
                } else {
                    musicStore!!.renamePlaylist(playlist.id, name)
                }
                renameTarget = null
            },
            onDismiss = { renameTarget = null },
        )
    }

    deleteTarget?.let { playlist ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除歌单「${playlist.name}」？") },
            text = { Text("歌单删掉，里面的歌还在手机里，不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    if (demo) {
                        demoPlaylists = deletePlaylist(demoPlaylists, playlist.id)
                    } else {
                        musicStore!!.deletePlaylist(playlist.id)
                    }
                    if (detailPlaylistId == playlist.id) {
                        detailTitle = null
                        detailPlaylistId = null
                    }
                    deleteTarget = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            },
        )
    }

    if (clearRecentOpen) {
        AlertDialog(
            onDismissRequest = { clearRecentOpen = false },
            title = { Text("清空最近播放？") },
            text = { Text("只是清掉记录，歌还在。") },
            confirmButton = {
                TextButton(onClick = {
                    if (demo) demoRecentIds = emptyList() else musicStore!!.clearRecent()
                    clearRecentOpen = false
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { clearRecentOpen = false }) { Text("取消") }
            },
        )
    }

    // 移入隐私空间（演示数据不走这里，菜单里也不显示这一项）
    vaultSong?.takeIf { !demo }?.let { song ->
        VaultImportDialog(
            items = listOf(
                VaultImportItem(
                    uriString = song.uriString,
                    name = vaultItemName(song),
                    kind = VaultKind.MUSIC,
                    sizeBytes = song.sizeBytes,
                    durationMs = song.durationMs,
                    mimeType = song.mimeType,
                    originalPath = song.filePath,
                )
            ),
            onDismiss = { vaultSong = null },
            onDone = {
                vaultSong = null
                // 正在播的这首被移走了就先停下，免得播到一半报错
                if (MusicEngine.currentSong?.id == song.id) MusicEngine.pause()
                reloadLibrary()
            },
            onExpectExternalUi = onExpectExternalUi,
        )
    }
}

private val DEMO_EQ_PRESETS = listOf("正常", "流行", "摇滚", "爵士", "古典")
private val DEMO_EQ_BANDS = listOf(60_000, 230_000, 910_000, 3_600_000, 14_000_000)

private fun demoEqPresetLevels(index: Int): List<Int> = when (index) {
    1 -> listOf(400, 200, 0, 200, 400)
    2 -> listOf(600, 300, -100, 300, 500)
    3 -> listOf(300, 100, 200, 100, 300)
    4 -> listOf(200, 0, 100, 200, 100)
    else -> List(DEMO_EQ_BANDS.size) { 0 }
}

/** 曲库是空的时候：不光说一句没音乐，还给「重新扫描」和「添加音乐」两个能点的。 */
@Composable
private fun MusicEmptyState(
    onRescan: () -> Unit,
    onAddMusic: () -> Unit,
) {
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
                Icon(
                    AppIcons.MusicNote,
                    contentDescription = null,
                    modifier = Modifier.size(38.dp),
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("手机里还没有音乐", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "可以重新扫描找找，或者从手机里添加音乐进来",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = onRescan,
                modifier = Modifier.height(48.dp),
                shape = RoundedCornerShape(24.dp),
            ) {
                Icon(AppIcons.Refresh, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("重新扫描")
            }
            Button(
                onClick = onAddMusic,
                modifier = Modifier.height(48.dp),
                shape = RoundedCornerShape(24.dp),
            ) {
                Icon(AppIcons.Add, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("添加音乐")
            }
        }
    }
}

@Composable
private fun MusicPermissionScreen(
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
                    AppIcons.MusicNote,
                    contentDescription = null,
                    modifier = Modifier.size(42.dp),
                )
            }
        }
        Spacer(Modifier.height(22.dp))
        Text("需要读取音乐的权限", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "允许后才能列出手机里的音乐。音乐只在本机播放，不会上传。",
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
            ) { Text("允许读取音乐") }
        }
    }
}

@Composable
private fun MusicDetailHeader(
    title: String,
    count: Int,
    onBack: () -> Unit,
    playlistMenu: (@Composable () -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(AppIcons.ArrowBack, contentDescription = "返回")
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "$count 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        playlistMenu?.invoke()
    }
}

// ---- 封面 ----

private object AlbumArtCache {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) = cache.put(key, bitmap)
}

private val DEMO_COVER_COLORS = listOf(
    0xFF1B6EF3.toInt() to 0xFF7EC8E3.toInt(),
    0xFFE56A00.toInt() to 0xFFFFC46B.toInt(),
    0xFF1E8A4C.toInt() to 0xFF9BE3B4.toInt(),
    0xFF243B6B.toInt() to 0xFF6B8AFF.toInt(),
    0xFFD6336C.toInt() to 0xFFFF8AB5.toInt(),
    0xFF546E7A.toInt() to 0xFFB0BEC5.toInt(),
    0xFF00838F.toInt() to 0xFF80DEEA.toInt(),
    0xFF6A4C93.toInt() to 0xFFB39DDB.toInt(),
)

private fun demoCoverBitmap(song: SongItem): Bitmap {
    val (a, b) = DEMO_COVER_COLORS[(song.id.hashCode() and Int.MAX_VALUE) % DEMO_COVER_COLORS.size]
    return demoThumbBitmap(a, b)
}

/** 读专辑封面：下采样 + LruCache。读不到返回 null（界面显示音符占位）。 */
private fun albumArtKey(song: SongItem): String =
    if (song.albumId > 0) "album-${song.albumId}" else "song-${song.id}"

private fun loadAlbumArt(context: Context, song: SongItem): Bitmap? {
    val key = albumArtKey(song)
    AlbumArtCache.get(key)?.let { return it }
    var bitmap: Bitmap? = null
    // 1) 系统缩略图（Android 10+，对音频就是专辑图）
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        bitmap = runCatching {
            context.contentResolver.loadThumbnail(Uri.parse(song.uriString), Size(320, 320), null)
        }.getOrNull()
    }
    // 2) MediaStore 专辑图地址，自己下采样解码
    if (bitmap == null && song.albumId > 0) {
        val artUri = Uri.parse("content://media/external/audio/albumart/${song.albumId}")
        bitmap = runCatching {
            val bytes = context.contentResolver.openInputStream(artUri)?.use { it.readBytes() }
            bytes?.let { decodeSampled(it, 320) }
        }.getOrNull()
    }
    // 3) 文件内嵌图
    if (bitmap == null) {
        val retriever = MediaMetadataRetriever()
        bitmap = try {
            retriever.setDataSource(context, Uri.parse(song.uriString))
            retriever.embeddedPicture?.let { decodeSampled(it, 320) }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
    if (bitmap != null) AlbumArtCache.put(key, bitmap)
    return bitmap
}

@Composable
private fun SongCover(
    song: SongItem,
    demo: Boolean,
    modifier: Modifier = Modifier,
    cornerDp: Int = 12,
) {
    val context = LocalContext.current
    // 首帧先查内存缓存，命中直接显示不闪占位（旧版每行都先占位再异步查）
    var bitmap by remember(song.id, song.albumId, demo) {
        mutableStateOf<Bitmap?>(
            if (demo) demoCoverBitmap(song) else AlbumArtCache.get(albumArtKey(song))
        )
    }
    LaunchedEffect(song.id, song.albumId, demo) {
        if (!demo && bitmap == null) {
            // 和视频封面共用全局调度：有界并发、同专辑多首歌只读一次、
            // 读不到记负缓存，滚动回来不重复开 retriever
            bitmap = try {
                loadBitmapCoalesced(albumArtKey(song)) { loadAlbumArt(context, song) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(cornerDp.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                AppIcons.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

// ---- 列表行 ----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRow(
    song: SongItem,
    demo: Boolean,
    isCurrent: Boolean,
    isFavorite: Boolean,
    inPlaylistDetail: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onRemoveFromPlaylist: () -> Unit,
    onMoveToVault: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            // 长按和点右边菜单一样，都打开操作菜单
            .combinedClickable(
                onClick = { onClick() },
                onLongClick = { menuOpen = true },
            )
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SongCover(song, demo, Modifier.size(52.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isCurrent) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = songMetaLine(song)
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isCurrent) {
            Icon(
                AppIcons.MusicNote,
                contentDescription = "正在播放",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        if (song.durationMs > 0) {
            Text(
                formatDuration(song.durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    AppIcons.MoreVert,
                    contentDescription = "更多操作",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(if (isFavorite) "取消收藏" else "收藏") },
                    onClick = { menuOpen = false; onToggleFavorite() },
                )
                DropdownMenuItem(
                    text = { Text("下一首播放") },
                    onClick = { menuOpen = false; onPlayNext() },
                )
                DropdownMenuItem(
                    text = { Text("加入播放队列") },
                    onClick = { menuOpen = false; onAddToQueue() },
                )
                DropdownMenuItem(
                    text = { Text("加入歌单…") },
                    onClick = { menuOpen = false; onAddToPlaylist() },
                )
                if (inPlaylistDetail) {
                    DropdownMenuItem(
                        text = { Text("从歌单移除") },
                        onClick = { menuOpen = false; onRemoveFromPlaylist() },
                    )
                }
                if (!demo) {
                    DropdownMenuItem(
                        text = { Text("移入隐私空间") },
                        leadingIcon = {
                            Icon(AppIcons.Lock, contentDescription = null)
                        },
                        onClick = { menuOpen = false; onMoveToVault() },
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupRow(
    group: SongGroup,
    demo: Boolean,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val first = group.songs.firstOrNull()
        if (first != null) {
            SongCover(first, demo, Modifier.size(52.dp))
        } else {
            Surface(
                modifier = Modifier.size(52.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                group.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                listOf("${group.songs.size} 首", subtitle)
                    .filter { it.isNotBlank() }.joinToString("  ·  "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PlaylistRow(
    playlist: Playlist,
    songCount: Int,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(52.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(AppIcons.QueueList, contentDescription = null)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                playlist.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "$songCount 首",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    AppIcons.MoreVert,
                    contentDescription = "歌单操作",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("改名") },
                    onClick = { menuOpen = false; onRename() },
                )
                DropdownMenuItem(
                    text = { Text("删除歌单") },
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}

// ---- 迷你播放条 ----

@Composable
private fun MiniPlayerBar(
    song: SongItem,
    demo: Boolean,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
    ) {
        Column {
            LinearProgressIndicator(
                progress = { progressFraction(positionMs, durationMs) },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onClick() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SongCover(song, demo, Modifier.size(48.dp), cornerDp = 10)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        song.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = songMetaLine(song)
                    if (meta.isNotEmpty()) {
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onToggle) {
                    Icon(
                        if (isPlaying) AppIcons.Pause else AppIcons.Play,
                        contentDescription = if (isPlaying) "暂停" else "播放",
                        modifier = Modifier.size(30.dp),
                    )
                }
                IconButton(onClick = onNext) {
                    Icon(
                        AppIcons.Next,
                        contentDescription = "下一首",
                        modifier = Modifier.size(28.dp),
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(
                        AppIcons.Close,
                        contentDescription = "关闭播放",
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// ---- 全屏播放页 ----

@Composable
private fun FullPlayer(
    song: SongItem,
    demo: Boolean,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    isFavorite: Boolean,
    shuffle: Boolean,
    loopMode: LoopMode,
    sleepDeadlineMs: Long,
    sleepAfterCurrent: Boolean,
    onClose: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleLoop: () -> Unit,
    onOpenSleep: () -> Unit,
    onOpenEq: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val context = LocalContext.current
    var showLyrics by remember { mutableStateOf(false) }
    var lyricLines by remember(song.id) { mutableStateOf<List<LyricLine>?>(null) }
    var lyricsLoading by remember(song.id) { mutableStateOf(false) }

    LaunchedEffect(song.id, showLyrics) {
        if (!showLyrics || lyricLines != null) return@LaunchedEffect
        lyricsLoading = true
        lyricLines = if (demo) {
            parseLrc(demoLyricsText())
        } else {
            val preferLrc = MusicPrefs.prefs(context)
                .getBoolean(MusicPrefs.KEY_LYRICS_PREFER_LRC, true)
            withContext(Dispatchers.IO) {
                runCatching { loadLyrics(context, song, preferLrc) }
                    .getOrDefault(emptyList())
            }
        }
        lyricsLoading = false
    }

    // 定时关闭剩余时间每秒刷新
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sleepDeadlineMs) {
        while (sleepDeadlineMs > System.currentTimeMillis()) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
        nowMs = System.currentTimeMillis()
    }
    val sleepLabel = when {
        sleepAfterCurrent -> "播完这首"
        sleepDeadlineMs > nowMs -> formatDuration(sleepDeadlineMs - nowMs)
        else -> "定时关闭"
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 20.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(AppIcons.ArrowBack, contentDescription = "收起")
            }
            Text(
                "正在播放",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            IconButton(onClick = onOpenQueue) {
                Icon(AppIcons.QueueList, contentDescription = "播放队列")
            }
        }

        Box(
            Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            if (showLyrics) {
                LyricsView(
                    lines = lyricLines,
                    loading = lyricsLoading,
                    positionMs = positionMs,
                    onSeekLine = { ms -> onSeek(ms) },
                )
            } else {
                SongCover(
                    song = song,
                    demo = demo,
                    modifier = Modifier
                        .widthIn(max = 340.dp)
                        .fillMaxWidth(0.86f)
                        .aspectRatio(1f)
                        .clickable { showLyrics = true },
                    cornerDp = 24,
                )
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            AppChip(
                selected = !showLyrics,
                onClick = { showLyrics = false },
                label = "封面",
            )
            Spacer(Modifier.width(8.dp))
            AppChip(
                selected = showLyrics,
                onClick = { showLyrics = true },
                label = "歌词",
            )
        }
        Spacer(Modifier.height(14.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = songMetaLine(song)
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    if (isFavorite) AppIcons.HeartFilled else AppIcons.Heart,
                    contentDescription = if (isFavorite) "取消收藏" else "收藏",
                    tint = if (isFavorite) {
                        Color(0xFF2F7DE1)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        var dragFraction by remember(song.id) { mutableStateOf<Float?>(null) }
        Slider(
            value = dragFraction ?: progressFraction(positionMs, durationMs),
            onValueChange = { dragFraction = it },
            onValueChangeFinished = {
                val fraction = dragFraction
                if (fraction != null && durationMs > 0) {
                    onSeek((fraction * durationMs).toLong())
                }
                dragFraction = null
            },
            valueRange = 0f..1f,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(
                formatDuration(
                    if (dragFraction != null && durationMs > 0) {
                        (dragFraction!! * durationMs).toLong()
                    } else positionMs
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                formatDuration(durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(10.dp))

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PlayerToggleButton(
                icon = AppIcons.Shuffle,
                description = if (shuffle) "随机播放已开" else "随机播放",
                active = shuffle,
                onClick = onToggleShuffle,
            )
            IconButton(onClick = onPrevious, modifier = Modifier.size(56.dp)) {
                Icon(
                    AppIcons.Previous,
                    contentDescription = "上一首",
                    modifier = Modifier.size(34.dp),
                )
            }
            Surface(
                modifier = Modifier.size(72.dp).clickable { onToggle() },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        if (isPlaying) AppIcons.Pause else AppIcons.Play,
                        contentDescription = if (isPlaying) "暂停" else "播放",
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
            IconButton(onClick = onNext, modifier = Modifier.size(56.dp)) {
                Icon(
                    AppIcons.Next,
                    contentDescription = "下一首",
                    modifier = Modifier.size(34.dp),
                )
            }
            Box {
                PlayerToggleButton(
                    icon = AppIcons.Repeat,
                    description = when (loopMode) {
                        LoopMode.OFF -> "不循环"
                        LoopMode.LIST -> "列表循环"
                        LoopMode.SINGLE -> "单曲循环"
                    },
                    active = loopMode != LoopMode.OFF,
                    onClick = onCycleLoop,
                )
                if (loopMode == LoopMode.SINGLE) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd).size(16.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("1", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        Row(
            Modifier.fillMaxWidth().padding(bottom = 18.dp),
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            PlayerLabelButton(
                label = sleepLabel,
                description = "定时关闭",
                onClick = onOpenSleep,
            ) {
                Icon(
                    AppIcons.Timer,
                    contentDescription = null,
                    tint = if (sleepAfterCurrent || sleepDeadlineMs > nowMs) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            PlayerLabelButton(
                label = "均衡器",
                description = "均衡器",
                onClick = onOpenEq,
            ) {
                Icon(
                    AppIcons.Settings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PlayerLabelButton(
                label = "队列",
                description = "播放队列",
                onClick = onOpenQueue,
            ) {
                Icon(
                    AppIcons.QueueList,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PlayerToggleButton(
    icon: ImageVector,
    description: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.size(48.dp).clickable { onClick() },
        shape = CircleShape,
        color = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            Color.Transparent
        },
        contentColor = if (active) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = description, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun PlayerLabelButton(
    label: String,
    description: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { icon() }
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun LyricsView(
    lines: List<LyricLine>?,
    loading: Boolean,
    positionMs: Long,
    onSeekLine: (Long) -> Unit,
) {
    when {
        loading || lines == null -> Column(
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator()
            Spacer(Modifier.height(12.dp))
            Text(
                "正在找歌词…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        lines.isEmpty() -> Column(
            Modifier.padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                AppIcons.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text("没有歌词", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "把和歌曲同名的歌词文件（.lrc）放在歌曲旁边，就能在这里看到歌词",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        else -> {
            val synced = isSyncedLyrics(lines)
            val current = if (synced) currentLyricIndex(lines, positionMs) else -1
            val listState = rememberLazyListState()
            LaunchedEffect(current) {
                if (current >= 0) {
                    listState.animateScrollToItem((current - 2).coerceAtLeast(0))
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = MusicListBottomPadding,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                itemsIndexed(lines) { index, line ->
                    val isCurrent = index == current
                    Text(
                        line.text.ifBlank { "···" },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = synced && line.timeMs >= 0) {
                                onSeekLine(line.timeMs)
                            }
                            .padding(horizontal = 20.dp, vertical = 9.dp),
                        style = if (isCurrent) {
                            MaterialTheme.typography.titleMedium
                        } else {
                            MaterialTheme.typography.bodyLarge
                        },
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                        color = if (isCurrent) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

// ---- 队列 / 均衡器弹层 ----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(
    queue: List<SongItem>,
    currentIndex: Int,
    demo: Boolean,
    onPlayIndex: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "播放队列（${queue.size} 首）",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            if (queue.isNotEmpty()) {
                TextButton(onClick = onClear) { Text("清空队列") }
            }
        }
        if (queue.isEmpty()) {
            Text(
                "队列是空的",
                Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                Modifier.heightIn(max = 480.dp),
                contentPadding = MusicListBottomPadding,
            ) {
                itemsIndexed(queue, key = { index, s -> "$index-${s.id}" }) { index, song ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPlayIndex(index) }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SongCover(song, demo, Modifier.size(44.dp), cornerDp = 10)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                song.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (index == currentIndex) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = songMetaLine(song)
                            if (meta.isNotEmpty()) {
                                Text(
                                    meta,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (index == currentIndex) {
                            Icon(
                                AppIcons.MusicNote,
                                contentDescription = "正在播放",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(onClick = { onRemove(index) }) {
                            Icon(
                                AppIcons.Close,
                                contentDescription = "从队列移除",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EqualizerSheet(
    availability: EqAvailability,
    attached: Boolean,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    presetNames: List<String>,
    presetIndex: Int,
    onPreset: (Int) -> Unit,
    bandFreqsMilliHz: List<Int>,
    levels: List<Int>,
    minLevel: Int,
    maxLevel: Int,
    onBandLevel: (Int, Int) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("均衡器", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when (availability) {
                            EqAvailability.READY ->
                                if (attached) "调完立刻生效，关掉软件也记住"
                                else "播放音乐时自动生效，关掉软件也记住"
                            EqAvailability.NOT_CHECKED ->
                                "先打开开关，播放音乐时自动生效"
                            EqAvailability.UNSUPPORTED -> "这台手机不支持均衡器"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange,
                    // 还没播放确认过时也能先打开，播放时自动套用；真不支持才禁用
                    enabled = availability != EqAvailability.UNSUPPORTED,
                )
            }
            if (availability == EqAvailability.NOT_CHECKED && bandFreqsMilliHz.isEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "还没播放音乐，暂时调不了低音高音。先播一首歌，再回来调。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (bandFreqsMilliHz.isNotEmpty() &&
                availability != EqAvailability.UNSUPPORTED
            ) {
                Spacer(Modifier.height(14.dp))
                ScrollableChipRow(Modifier.fillMaxWidth()) {
                    AppChip(
                        selected = presetIndex < 0,
                        onClick = { /* 自定义：拖下面的滑杆 */ },
                        label = "自定义",
                    )
                    presetNames.forEachIndexed { index, name ->
                        AppChip(
                            selected = presetIndex == index,
                            onClick = { onPreset(index) },
                            label = name,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                bandFreqsMilliHz.forEachIndexed { band, freq ->
                    val level = levels.getOrElse(band) { 0 }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            formatBandFrequency(freq),
                            Modifier.width(56.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Slider(
                            value = level.toFloat(),
                            onValueChange = { onBandLevel(band, it.toInt()) },
                            valueRange = minLevel.toFloat()..maxLevel.toFloat(),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            formatEqLevel(level),
                            Modifier.width(58.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onReset) { Text("全部归零") }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

// ---- 小对话框 ----

/**
 * 定时关闭：常用选项等分横排成一排，其他选项放下面。
 * 音乐和视频播放页共用；视频没有「播完这首」，多一个 90 分钟。
 */
@Composable
internal fun SleepDialog(
    deadlineMs: Long,
    afterCurrent: Boolean = false,
    showAfterCurrent: Boolean = true,
    extraMinutes: List<Int> = emptyList(),
    initialCustomMinutes: Int = 15,
    onSelect: (minutes: Int, afterCurrent: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var customOpen by remember { mutableStateOf(false) }
    var customText by remember { mutableStateOf(initialCustomMinutes.toString()) }
    val customMinutes = parseCustomSleepMinutes(customText)

    data class Cell(
        val name: String,
        val value: String,
        val icon: ImageVector,
        val selected: Boolean,
        val onClick: () -> Unit,
    )

    fun minuteCell(minutes: Int) = Cell(
        name = "${minutes}分",
        value = "",
        icon = AppIcons.Timer,
        selected = !afterCurrent && deadlineMs > 0 &&
            kotlin.math.abs(
                (deadlineMs - System.currentTimeMillis()) / 60_000 - minutes
            ) <= 1,
        onClick = { onSelect(minutes, false) },
    )

    val commonCells = buildList {
        add(
            Cell(
                name = "关",
                value = "",
                icon = AppIcons.Close,
                selected = !afterCurrent && deadlineMs <= 0,
                onClick = { onSelect(0, false) },
            )
        )
        listOf(10, 20, 30, 45, 60).forEach { add(minuteCell(it)) }
        extraMinutes.forEach { add(minuteCell(it)) }
    }
    val otherCells = buildList {
        if (showAfterCurrent) {
            add(
                Cell(
                    name = "播完",
                    value = "这首",
                    icon = AppIcons.MusicNote,
                    selected = afterCurrent,
                    onClick = { onSelect(0, true) },
                )
            )
        }
        add(
            Cell(
                name = "自定义",
                value = if (customOpen) "" else "${initialCustomMinutes}分钟",
                icon = AppIcons.Settings,
                selected = customOpen,
                onClick = { customOpen = !customOpen },
            )
        )
    }

    @Composable
    fun SleepCell(cell: Cell, modifier: Modifier = Modifier) {
        Column(
            modifier
                .clip(RoundedCornerShape(14.dp))
                .clickable { cell.onClick() }
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (cell.selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    cell.icon,
                    contentDescription = cell.name,
                    tint = if (cell.selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(21.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                cell.name,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (cell.selected) {
                    FontWeight.SemiBold
                } else {
                    FontWeight.Normal
                },
                color = if (cell.selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
            )
            if (cell.value.isNotEmpty()) {
                Text(
                    cell.value,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("定时关闭") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "常用",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val cellWidth = maxWidth / commonCells.size
                    Column {
                        Row(Modifier.fillMaxWidth()) {
                            commonCells.forEach { cell ->
                                SleepCell(cell, Modifier.weight(1f))
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "其他",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row {
                            otherCells.forEach { cell ->
                                SleepCell(cell, Modifier.width(cellWidth))
                            }
                        }
                    }
                }
                if (customOpen) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = customText,
                            onValueChange = { customText = it },
                            modifier = Modifier.width(120.dp),
                            suffix = { Text("分钟") },
                            singleLine = true,
                            isError = customText.isNotBlank() && customMinutes == null,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number
                            ),
                            shape = RoundedCornerShape(14.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = { customMinutes?.let { onSelect(it, false) } },
                            enabled = customMinutes != null,
                            shape = RoundedCornerShape(20.dp),
                        ) { Text("确定") }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun AddToPlaylistDialog(
    playlists: List<Playlist>,
    onPick: (Playlist) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("加入歌单") },
        text = {
            Column {
                if (playlists.isEmpty()) {
                    Text(
                        "还没有歌单，先建一个",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                playlists.forEach { playlist ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(playlist) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            AppIcons.QueueList,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            playlist.name,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${playlist.songIds.size} 首",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onCreateNew() }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        AppIcons.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "新建歌单并加入",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirmText: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("歌单名字") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text) },
                enabled = text.isNotBlank(),
            ) { Text(confirmText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

// ---- 设置「音乐」组 ----
// 紧凑排版：标签和小 chip 同一行，自定义点开才露输入框，高级项折在「更多」里。

@Composable
fun MusicSettingsGroup() {
    val context = LocalContext.current
    var eqSheetOpen by remember { mutableStateOf(false) }
    var lyricsPreferLrc by remember {
        mutableStateOf(
            MusicPrefs.prefs(context).getBoolean(MusicPrefs.KEY_LYRICS_PREFER_LRC, true)
        )
    }
    var rememberQueue by remember {
        mutableStateOf(
            MusicPrefs.prefs(context).getBoolean(MusicPrefs.KEY_REMEMBER_QUEUE, true)
        )
    }
    var sleepDialogOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }

    remember {
        MusicEngine.init(context)
        EqualizerController.init(context)
        true
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MusicSettingCard {
            MusicSwitchRow(
                title = "随机播放",
                checked = MusicEngine.shuffle,
                onCheckedChange = { MusicEngine.setShuffle(context, it) },
            )
            Spacer(Modifier.height(6.dp))
            MusicLabelRow("循环方式") {
                listOf(
                    LoopMode.OFF to "不循环",
                    LoopMode.LIST to "列表循环",
                    LoopMode.SINGLE to "单曲循环",
                ).forEach { (mode, label) ->
                    AppChip(
                        selected = MusicEngine.loopMode == mode,
                        onClick = { MusicEngine.setLoopMode(context, mode) },
                        label = label,
                    )
                }
            }
        }

        MusicSettingCard {
            Row(
                Modifier.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "均衡器",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (EqualizerController.availability == EqAvailability.UNSUPPORTED) {
                    Text(
                        "这台手机不支持",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Switch(
                    checked = EqualizerController.enabled,
                    onCheckedChange = { EqualizerController.setEqEnabled(it) },
                    enabled = EqualizerController.availability !=
                        EqAvailability.UNSUPPORTED,
                )
            }
            if (EqualizerController.bandFreqsMilliHz.isNotEmpty() &&
                EqualizerController.availability != EqAvailability.UNSUPPORTED
            ) {
                Spacer(Modifier.height(4.dp))
                ScrollableChipRow(Modifier.fillMaxWidth()) {
                    AppChip(
                        selected = EqualizerController.presetIndex < 0,
                        onClick = { eqSheetOpen = true },
                        label = "自定义",
                    )
                    EqualizerController.presetNames.forEachIndexed { index, name ->
                        AppChip(
                            selected = EqualizerController.presetIndex == index,
                            onClick = { EqualizerController.applyPreset(index) },
                            label = name,
                        )
                    }
                }
            }
        }

        MusicSettingCard {
            val sleepText = when {
                MusicEngine.sleepAfterCurrent -> "播完这首就停"
                MusicEngine.sleepDeadlineMs > System.currentTimeMillis() ->
                    "还剩 ${formatDuration(MusicEngine.sleepDeadlineMs - System.currentTimeMillis())}"
                else -> "没开"
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "定时关闭",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.width(82.dp),
                )
                Text(
                    sleepText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { sleepDialogOpen = true },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                ) { Text("设置") }
            }
            MusicMoreRow(moreOpen) { moreOpen = !moreOpen }
            if (moreOpen) {
                MusicSwitchRow(
                    title = "优先用同名的歌词文件",
                    checked = lyricsPreferLrc,
                    onCheckedChange = { value ->
                        lyricsPreferLrc = value
                        MusicPrefs.prefs(context).edit()
                            .putBoolean(MusicPrefs.KEY_LYRICS_PREFER_LRC, value).apply()
                    },
                )
                MusicSwitchRow(
                    title = "记住上次的播放队列",
                    checked = rememberQueue,
                    onCheckedChange = { value ->
                        rememberQueue = value
                        val editor = MusicPrefs.prefs(context).edit()
                            .putBoolean(MusicPrefs.KEY_REMEMBER_QUEUE, value)
                        if (!value) {
                            editor.remove(MusicPrefs.KEY_QUEUE)
                                .remove(MusicPrefs.KEY_QUEUE_INDEX)
                                .remove(MusicPrefs.KEY_QUEUE_POSITION)
                        }
                        editor.apply()
                    },
                )
            }
        }
    }

    if (eqSheetOpen) {
        EqualizerSheet(
            availability = EqualizerController.availability,
            attached = EqualizerController.attached,
            enabled = EqualizerController.enabled,
            onEnabledChange = { EqualizerController.setEqEnabled(it) },
            presetNames = EqualizerController.presetNames,
            presetIndex = EqualizerController.presetIndex,
            onPreset = { EqualizerController.applyPreset(it) },
            bandFreqsMilliHz = EqualizerController.bandFreqsMilliHz,
            levels = EqualizerController.levels,
            minLevel = EqualizerController.minLevel,
            maxLevel = EqualizerController.maxLevel,
            onBandLevel = { band, level -> EqualizerController.setBandLevel(band, level) },
            onReset = { EqualizerController.resetLevels() },
            onDismiss = { eqSheetOpen = false },
        )
    }

    if (sleepDialogOpen) {
        SleepDialog(
            deadlineMs = MusicEngine.sleepDeadlineMs,
            afterCurrent = MusicEngine.sleepAfterCurrent,
            initialCustomMinutes = MusicPrefs.prefs(context)
                .getInt(MusicPrefs.KEY_CUSTOM_SLEEP_MINUTES, 15),
            onSelect = { minutes, afterCurrent ->
                if (minutes > 0) {
                    MusicPrefs.prefs(context).edit()
                        .putInt(MusicPrefs.KEY_CUSTOM_SLEEP_MINUTES, minutes).apply()
                }
                MusicEngine.setSleepTimer(minutes, afterCurrent)
                sleepDialogOpen = false
                Toast.makeText(
                    context,
                    when {
                        afterCurrent -> "播完这首就停"
                        minutes > 0 -> "$minutes 分钟后停止播放"
                        else -> "已取消定时关闭"
                    },
                    Toast.LENGTH_SHORT,
                ).show()
            },
            onDismiss = { sleepDialogOpen = false },
        )
    }
}

@Composable
private fun MusicSettingCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) { content() }
    }
}

/** 一行设置：左边标签，右边小 chip（不够宽自动换行）。 */
@Composable
private fun MusicLabelRow(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(82.dp),
        )
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { content() }
    }
}

@Composable
private fun MusicSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun MusicMoreRow(expanded: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onToggle() }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "更多",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Icon(
            AppIcons.ChevronRight,
            contentDescription = if (expanded) "收起" else "展开",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp).rotate(if (expanded) 90f else 0f),
        )
    }
}

// ---- 数据读取 ----

/** 扫描手机里的音乐（MediaStore Audio，只取音乐，排除铃声/通知声）。 */
private fun queryMediaStoreAudio(context: Context): List<SongItem> {
    val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val projection = mutableListOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.SIZE,
        MediaStore.Audio.Media.DATE_ADDED,
        MediaStore.Audio.Media.MIME_TYPE,
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        projection += MediaStore.Audio.Media.RELATIVE_PATH
    }
    @Suppress("DEPRECATION")
    projection += MediaStore.Audio.Media.DATA

    val result = mutableListOf<SongItem>()
    runCatching {
        context.contentResolver.query(
            collection,
            projection.toTypedArray(),
            "${MediaStore.Audio.Media.IS_RINGTONE} = 0 AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 AND ${MediaStore.Audio.Media.IS_ALARM} = 0",
            null,
            "${MediaStore.Audio.Media.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleIdx = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
            val nameIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
            val artistIdx = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
            val albumIdx = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
            val albumIdIdx = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
            val durIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
            val sizeIdx = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
            val dateIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_ADDED)
            val mimeIdx = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
            val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
            } else -1
            @Suppress("DEPRECATION")
            val dataIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)

            fun clean(value: String?): String =
                value?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: ""

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                val uri = ContentUris.withAppendedId(collection, id)
                val displayName = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "" else ""
                val title = clean(if (titleIdx >= 0) cursor.getString(titleIdx) else null)
                    .ifBlank { baseName(displayName).ifBlank { "未命名歌曲" } }
                val relPath = if (relIdx >= 0) cursor.getString(relIdx) ?: "" else ""
                val dataPath = if (dataIdx >= 0) cursor.getString(dataIdx) ?: "" else ""
                val folderPath = when {
                    relPath.isNotEmpty() -> relPath.trimEnd('/')
                    dataPath.isNotEmpty() -> File(dataPath).parent ?: ""
                    else -> ""
                }
                result += SongItem(
                    id = uri.toString(),
                    uriString = uri.toString(),
                    title = title,
                    artist = clean(if (artistIdx >= 0) cursor.getString(artistIdx) else null),
                    album = clean(if (albumIdx >= 0) cursor.getString(albumIdx) else null),
                    albumId = if (albumIdIdx >= 0) cursor.getLong(albumIdIdx) else 0L,
                    folderName = folderPath.substringAfterLast('/').ifBlank { "根目录" },
                    folderPath = folderPath.ifBlank { "根目录" },
                    durationMs = if (durIdx >= 0) cursor.getLong(durIdx) else 0L,
                    sizeBytes = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L,
                    dateAddedSec = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L,
                    mimeType = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else "",
                    filePath = dataPath,
                )
            }
        }
    }
    // Download 里的音频系统放进下载表、不进音乐表，补查一遍合并
    return mergeSongLists(result, queryDownloadsAudio(context))
}

/** 查下载表里的音频（浏览器下载的 mp3 等）。查不到/没权限就返回空，不挡主扫描。 */
private fun queryDownloadsAudio(context: Context): List<SongItem> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    val result = mutableListOf<SongItem>()
    runCatching {
        context.contentResolver.query(
            collection,
            arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.MIME_TYPE,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.DATE_ADDED,
                MediaStore.Downloads.RELATIVE_PATH,
            ),
            "${MediaStore.Downloads.MIME_TYPE} LIKE 'audio/%'",
            null,
            "${MediaStore.Downloads.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
            val nameIdx = cursor.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(MediaStore.Downloads.MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(MediaStore.Downloads.SIZE)
            val dateIdx = cursor.getColumnIndex(MediaStore.Downloads.DATE_ADDED)
            val relIdx = cursor.getColumnIndex(MediaStore.Downloads.RELATIVE_PATH)
            while (cursor.moveToNext()) {
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "" else ""
                val uri = ContentUris.withAppendedId(collection, cursor.getLong(idIdx))
                val rel = if (relIdx >= 0) cursor.getString(relIdx)?.trimEnd('/') ?: "" else ""
                result += SongItem(
                    id = uri.toString(),
                    uriString = uri.toString(),
                    title = baseName(name).ifBlank { "未命名歌曲" },
                    folderName = rel.substringAfterLast('/').ifBlank { "Download" },
                    folderPath = rel.ifBlank { "Download" },
                    sizeBytes = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L,
                    dateAddedSec = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L,
                    mimeType = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else "",
                )
            }
        }
    }
    return result
}

/**
 * 找歌词：同名 .lrc 文件和歌曲内嵌歌词（ID3 USLT / Vorbis LYRICS）都试，
 * 先后顺序由设置决定。找不到返回空列表。
 */
private fun loadLyrics(context: Context, song: SongItem, preferLrc: Boolean): List<LyricLine> {
    val lrcText = findSameNameLrcText(song)
    val embeddedText = readEmbeddedLyricsText(context, song)
    val text = if (preferLrc) lrcText ?: embeddedText else embeddedText ?: lrcText
    return if (text.isNullOrBlank()) emptyList() else parseLrc(text)
}

private fun findSameNameLrcText(song: SongItem): String? {
    val candidateDirs = mutableListOf<File>()
    if (song.filePath.isNotEmpty()) {
        File(song.filePath).parentFile?.let { candidateDirs += it }
    }
    if (song.folderPath.isNotEmpty() && !song.folderPath.startsWith("/")) {
        candidateDirs += File("/storage/emulated/0/${song.folderPath}")
    }
    val songBaseNames = mutableSetOf<String>()
    if (song.filePath.isNotEmpty()) songBaseNames += baseName(File(song.filePath).name)
    songBaseNames += song.title
    for (dir in candidateDirs) {
        val names = runCatching { dir.list()?.toList() }.getOrNull() ?: continue
        val match = names.firstOrNull { name ->
            name.substringAfterLast('.', "").equals("lrc", ignoreCase = true) &&
                songBaseNames.any { baseName(name).equals(it, ignoreCase = true) }
        } ?: continue
        val file = File(dir, match)
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: continue
        return decodeLyricsBytes(bytes)
    }
    return null
}

private fun readEmbeddedLyricsText(context: Context, song: SongItem): String? {
    val maxBytes = 16 * 1024 * 1024
    val bytes = runCatching {
        context.contentResolver.openInputStream(Uri.parse(song.uriString))?.use { input ->
            val buffer = ByteArray(maxBytes)
            var total = 0
            while (total < maxBytes) {
                val read = input.read(buffer, total, maxBytes - total)
                if (read < 0) break
                total += read
                // ID3 标签在文件头，读够标签大小就停，不用把整首歌读进来
                if (total >= 10 && buffer[0] == 'I'.code.toByte() &&
                    buffer[1] == 'D'.code.toByte() && buffer[2] == '3'.code.toByte()
                ) {
                    val tagSize = ((buffer[6].toInt() and 0x7F) shl 21) or
                        ((buffer[7].toInt() and 0x7F) shl 14) or
                        ((buffer[8].toInt() and 0x7F) shl 7) or
                        (buffer[9].toInt() and 0x7F)
                    if (total >= 10 + tagSize) break
                }
                // OGG 注释头在开头几百 KB 内；FLAC 的歌词块可能排在大封面块后面，多读一点
                val isFlac = total >= 4 && buffer[0] == 'f'.code.toByte() &&
                    buffer[1] == 'L'.code.toByte()
                val isId3 = total >= 2 && buffer[0] == 'I'.code.toByte() &&
                    buffer[1] == 'D'.code.toByte()
                if (!isId3 && total >= if (isFlac) 8 * 1024 * 1024 else 512 * 1024) break
            }
            buffer.copyOf(total)
        }
    }.getOrNull() ?: return null
    return parseEmbeddedLyrics(bytes)
}

// ---- 添加音乐：把挑中的音频存进手机的「音乐」文件夹 ----

private data class PickedAudioImportResult(
    val importedCount: Int,
    val failedCount: Int,
    /** 第一首没存进去的歌（给直接播放兜底用），都存进去了就是 null。 */
    val firstFailed: SongItem?,
)

/**
 * 把文件选择器挑中的音频复制进手机的「音乐」文件夹，之后重新扫描就能在列表里看到。
 * 安卓 10 及以上存进音乐文件夹不用额外权限；更老的系统或复制失败的，
 * 不硬来，交回给调用方直接播放（并记住到最近播放）。
 * 在后台线程调用。
 */
private fun importPickedAudio(context: Context, uris: List<Uri>): PickedAudioImportResult {
    var imported = 0
    var failed = 0
    var firstFailed: SongItem? = null
    for (uri in uris) {
        val picked = queryPickedAudio(context, uri)
        val ok = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            copyAudioIntoMusicFolder(context, uri, picked)
        if (ok) {
            imported++
        } else {
            failed++
            if (firstFailed == null) firstFailed = picked
        }
    }
    return PickedAudioImportResult(imported, failed, firstFailed)
}

/** 读挑中文件的基本信息：名字、大小、类型、时长（读不到就留空，不挡播放）。 */
private fun queryPickedAudio(context: Context, uri: Uri): SongItem {
    var name = ""
    var size = 0L
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: ""
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
    }
    val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: ""
    val retriever = MediaMetadataRetriever()
    val duration = try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
    } catch (e: Exception) {
        0L
    } finally {
        runCatching { retriever.release() }
    }
    return SongItem(
        id = uri.toString(),
        uriString = uri.toString(),
        title = baseName(name).ifBlank { "未命名歌曲" },
        folderName = "音乐",
        folderPath = Environment.DIRECTORY_MUSIC,
        durationMs = duration,
        sizeBytes = size,
        mimeType = mime.ifBlank { audioMimeOfFileName(name) },
        filePath = "",
    )
}

private fun audioMimeOfFileName(name: String): String =
    when (name.substringAfterLast('.', "").lowercase()) {
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "flac" -> "audio/flac"
        "ogg" -> "audio/ogg"
        "opus" -> "audio/opus"
        "wav" -> "audio/wav"
        "amr" -> "audio/amr"
        "wma" -> "audio/x-ms-wma"
        else -> "audio/*"
    }

/** 复制一首到「音乐」文件夹（安卓 10+）。成功返回 true，失败把半成品删掉。 */
private fun copyAudioIntoMusicFolder(context: Context, uri: Uri, picked: SongItem): Boolean {
    val displayName = vaultItemName(picked)
    val mime = picked.mimeType.takeIf { it.isNotBlank() && it != "audio/*" }
        ?: audioMimeOfFileName(displayName)
    val values = ContentValues().apply {
        put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
        put(MediaStore.Audio.Media.MIME_TYPE, mime)
        put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC)
        put(MediaStore.Audio.Media.IS_MUSIC, 1)
        put(MediaStore.Audio.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val target = runCatching {
        resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
    }.getOrNull() ?: return false
    val copied = runCatching {
        val input = resolver.openInputStream(uri) ?: return@runCatching false
        val output = resolver.openOutputStream(target) ?: return@runCatching false
        input.use { ins -> output.use { outs -> ins.copyTo(outs) } }
        true
    }.getOrDefault(false)
    if (!copied) {
        runCatching { resolver.delete(target, null, null) }
        return false
    }
    val published = runCatching {
        resolver.update(
            target,
            ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
            null, null,
        ) > 0
    }.getOrDefault(false)
    if (!published) {
        runCatching { resolver.delete(target, null, null) }
        return false
    }
    return true
}
