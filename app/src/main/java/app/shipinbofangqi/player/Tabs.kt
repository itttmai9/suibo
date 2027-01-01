package app.shipinbofangqi.player

import android.app.Activity
import android.app.RecoverableSecurityException
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 封面图：按隐私设置正常 / 真模糊 / 不显示。 */
@Composable
fun CoverImage(
    item: VideoItem,
    coverMode: CoverMode,
    modifier: Modifier = Modifier,
    // 封面底部要叠进度条时，时长角标抬高一点，别被进度条压住
    reserveBottomSpace: Boolean = false,
    // 需要的封面宽度（像素，调用方按显示 dp × 密度传），决定缓存档位
    targetWidthPx: Int = 384,
) {
    val context = LocalContext.current
    // 首帧先查内存缓存：命中直接显示，不闪一下占位图
    var bitmap by remember(
        item.id, item.uriString, item.sizeBytes, item.dateModifiedSec,
        coverMode, targetWidthPx,
    ) {
        mutableStateOf(peekThumbnail(item, coverMode, targetWidthPx))
    }

    // 走全局封面调度：可见行优先、并发有界、同图只加载一次；
    // 滑动中也照常加载（滚出屏幕的排队任务会自动取消），不再等停稳才出图。
    // 加载失败有负缓存兜底，不在这里重试（旧版失败重试会把抽帧再跑一遍）。
    LaunchedEffect(
        item.id, item.uriString, item.sizeBytes, item.dateModifiedSec,
        coverMode, targetWidthPx,
    ) {
        if (coverMode == CoverMode.HIDDEN) {
            bitmap = null
            return@LaunchedEffect
        }
        if (bitmap != null) return@LaunchedEffect
        bitmap = try {
            loadCoverAsync(context, item, coverMode, targetWidthPx)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
    // 封面到了轻轻淡入；一开始就在缓存里的不动画（首帧不空白）
    val coverAlpha by animateFloatAsState(
        targetValue = if (bitmap != null) 1f else 0f,
        animationSpec = tween(100),
        label = "coverFade",
    )

    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null && coverMode != CoverMode.HIDDEN) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // 模糊封面本身已模糊处理（缩到 12px 再放大），不再叠系统
                // 实时模糊——每行一个 blur 在滑动时很吃 GPU
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(coverAlpha),
            )
        } else {
            Icon(
                if (coverMode == CoverMode.HIDDEN) AppIcons.EyeOff else AppIcons.Play,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            )
        }
        // 时长角标
        if (item.durationMs > 0) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        start = 5.dp, end = 5.dp, top = 5.dp,
                        bottom = if (reserveBottomSpace) 14.dp else 5.dp,
                    ),
                shape = RoundedCornerShape(7.dp),
                color = Color.Black.copy(alpha = 0.65f),
                contentColor = Color.White,
            ) {
                Text(
                    formatDuration(item.durationMs),
                    Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

/**
 * 列表里显示的标题：文件名常以所在文件夹（作者）名开头，如
 * "cumatozz_official - 001 - xxx"，而下一行已经单独显示文件夹名，
 * 这里把开头重复的那段去掉，只留真正标题。原始数据不动。
 * 只在文件夹名后面紧跟分隔符（空格、-、_ 等）时才去，
 * 避免把 "abcdef" 误砍成 "def"；去完为空则保留原标题。
 */
internal fun displayVideoTitle(title: String, folderName: String): String {
    val folder = folderName.trim()
    if (folder.isEmpty()) return title
    // 文件夹名里的空格在文件名里常写成下划线，反之亦然，两种都认
    val candidates = listOf(
        folder,
        folder.replace(' ', '_'),
        folder.replace('_', ' '),
    ).distinct()
    var result = title.trim()
    var stripped = true
    while (stripped) {
        stripped = false
        for (candidate in candidates) {
            if (candidate.isEmpty() || result.length <= candidate.length) continue
            if (!result.startsWith(candidate, ignoreCase = true)) continue
            val rest = result.substring(candidate.length)
            if (rest.first().isLetterOrDigit()) continue
            val cleaned = rest.trimStart {
                it.isWhitespace() || it in "-_·|/—–:：."
            }.trim()
            if (cleaned.isEmpty()) continue
            result = cleaned
            stripped = true
            break
        }
    }
    return result.ifEmpty { title }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoRow(
    item: VideoItem,
    store: Store,
    progressFractionValue: Float = 0f,
    onClick: () -> Unit,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onLongClick: () -> Unit = {},
    onMoveToVault: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onExtractAudio: (() -> Unit)? = null,
    onCast: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
) {
    val density = LocalDensity.current.density
    val isFav = store.isFavorite(item.id)
    var menuOpen by remember(item.id) { mutableStateOf(false) }
    var showDetail by remember(item.id) { mutableStateOf(false) }
    val rowShape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .clip(rowShape)
            .then(
                if (selected) {
                    Modifier.border(
                        1.5.dp,
                        MaterialTheme.colorScheme.primary,
                        rowShape,
                    )
                } else {
                    Modifier
                }
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 刚开始（≤1%）和快看完（≥99%）就不显示进度条，免得只剩小圆点像坏了
        val showProgress = progressFractionValue > 0.01f && progressFractionValue < 0.99f
        // Box 必须定宽：里面进度条 fillMaxWidth 会把 Box 撑满整行，把标题挤没
        Box(Modifier.width(112.dp)) {
            CoverImage(
                item = item,
                coverMode = store.settings.coverMode,
                modifier = Modifier.width(112.dp).aspectRatio(16f / 9f),
                reserveBottomSpace = showProgress,
                targetWidthPx = (112 * density).toInt(),
            )
            // 续播进度条：缩进封面内侧画，轨道看得见
            if (showProgress) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF9E9E9E).copy(alpha = 0.55f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progressFractionValue.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
            if (selected) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .size(22.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            AppIcons.Check, contentDescription = "已选",
                            Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                displayVideoTitle(item.title, item.folderName),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 只留一行小字：文件夹 · 大小 · 分辨率（时长在封面角标，不重复）
            val meta = listOf(item.folderName, metaLine(item))
                .filter { it.isNotEmpty() }.joinToString("  ·  ")
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!selectionMode) {
            IconButton(
                onClick = { store.toggleFavorite(item) },
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    if (isFav) AppIcons.HeartFilled else AppIcons.Heart,
                    contentDescription = if (isFav) "取消收藏" else "收藏",
                    tint = if (isFav) {
                        Color(0xFF2F7DE1)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            // 看得见的「更多」按钮：移入隐私空间 / 详情 / 删除，不用靠长按猜
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(AppIcons.MoreVert, contentDescription = "更多操作")
                }
                VideoMoreMenu(
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    onAddToPlaylist = onAddToPlaylist,
                    onCast = onCast,
                    onExtractAudio = onExtractAudio,
                    onRename = onRename,
                    onMoveToVault = onMoveToVault,
                    onDetail = { showDetail = true },
                    onDelete = onDelete,
                )
            }
        }
    }
    if (showDetail) {
        VideoDetailDialog(item = item, onDismiss = { showDetail = false })
    }
}


/** 视频的「更多」菜单：列表行和网格格子共用。 */
@Composable
private fun VideoMoreMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onAddToPlaylist: (() -> Unit)?,
    onCast: (() -> Unit)?,
    onExtractAudio: (() -> Unit)?,
    onRename: (() -> Unit)?,
    onMoveToVault: (() -> Unit)?,
    onDetail: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (onAddToPlaylist != null) {
            DropdownMenuItem(
                text = { Text("加入播放列表") },
                leadingIcon = { Icon(AppIcons.QueueList, contentDescription = null) },
                onClick = { onDismiss(); onAddToPlaylist() },
            )
        }
        if (onCast != null) {
            DropdownMenuItem(
                text = { Text("投屏") },
                leadingIcon = { Icon(AppIcons.Globe, contentDescription = null) },
                onClick = { onDismiss(); onCast() },
            )
        }
        if (onExtractAudio != null) {
            DropdownMenuItem(
                text = { Text("提取音频") },
                leadingIcon = { Icon(AppIcons.MusicNote, contentDescription = null) },
                onClick = { onDismiss(); onExtractAudio() },
            )
        }
        if (onRename != null) {
            DropdownMenuItem(
                text = { Text("重命名") },
                leadingIcon = { Icon(AppIcons.Info, contentDescription = null) },
                onClick = { onDismiss(); onRename() },
            )
        }
        if (onMoveToVault != null) {
            DropdownMenuItem(
                text = { Text("移入隐私空间") },
                leadingIcon = { Icon(AppIcons.Lock, contentDescription = null) },
                onClick = { onDismiss(); onMoveToVault() },
            )
        }
        DropdownMenuItem(
            text = { Text("详情") },
            leadingIcon = { Icon(AppIcons.Info, contentDescription = null) },
            onClick = { onDismiss(); onDetail() },
        )
        if (onDelete != null) {
            DropdownMenuItem(
                text = {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                },
                leadingIcon = {
                    Icon(
                        AppIcons.Trash, contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                onClick = { onDismiss(); onDelete() },
            )
        }
    }
}

/** 网格视图的格子：封面 + 标题 + 时长（封面角标），长按多选。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoGridCell(
    modifier: Modifier = Modifier,
    item: VideoItem,
    store: Store,
    progressFractionValue: Float,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMoveToVault: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onExtractAudio: () -> Unit,
    onCast: () -> Unit,
    onAddToPlaylist: () -> Unit,
    coverTargetWidthPx: Int = 512,
) {
    var menuOpen by remember(item.id) { mutableStateOf(false) }
    var showDetail by remember(item.id) { mutableStateOf(false) }
    val showProgress = progressFractionValue > 0.01f && progressFractionValue < 0.99f
    val cellShape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(cellShape)
            .then(
                if (selected) {
                    Modifier.border(
                        1.5.dp,
                        MaterialTheme.colorScheme.primary,
                        cellShape,
                    )
                } else {
                    Modifier
                }
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(6.dp),
    ) {
        Box(Modifier.fillMaxWidth()) {
            CoverImage(
                item = item,
                coverMode = store.settings.coverMode,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                reserveBottomSpace = showProgress,
                targetWidthPx = coverTargetWidthPx,
            )
            if (showProgress) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF9E9E9E).copy(alpha = 0.55f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progressFractionValue.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
            if (selected) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .size(22.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(AppIcons.Check, contentDescription = "已选", Modifier.size(14.dp))
                    }
                }
            }
            if (!selectionMode) {
                Box(Modifier.align(Alignment.TopEnd)) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.45f),
                        contentColor = Color.White,
                        modifier = Modifier.padding(3.dp).size(24.dp),
                    ) {
                        IconButton(
                            onClick = { menuOpen = true },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(
                                AppIcons.MoreVert, contentDescription = "更多操作",
                                Modifier.size(15.dp),
                            )
                        }
                    }
                    VideoMoreMenu(
                        expanded = menuOpen,
                        onDismiss = { menuOpen = false },
                        onAddToPlaylist = onAddToPlaylist,
                        onCast = onCast,
                        onExtractAudio = onExtractAudio,
                        onRename = onRename,
                        onMoveToVault = onMoveToVault,
                        onDetail = { showDetail = true },
                        onDelete = onDelete,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            displayVideoTitle(item.title, item.folderName),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // 时长只在封面角标显示，下面只留大小
        val meta = if (item.sizeBytes > 0) formatSize(item.sizeBytes) else ""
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
    if (showDetail) {
        VideoDetailDialog(item = item, onDismiss = { showDetail = false })
    }
}

/** 重命名对话框：只改主名、后缀保留；系统要确认时走确认弹窗再重试。 */
@Composable
private fun RenameVideoDialog(
    item: VideoItem,
    siblingTitles: List<String>,
    onExpectExternalUi: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onRenamed: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = fileExtensionWithDot(item.title)
    var text by remember(item.id) {
        mutableStateOf(baseName(item.title))
    }
    var errorText by remember(item.id) { mutableStateOf("") }
    var working by remember(item.id) { mutableStateOf(false) }
    var pendingName by remember(item.id) { mutableStateOf("") }

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        onExpectExternalUi(false)
        if (result.resultCode == Activity.RESULT_OK && pendingName.isNotEmpty()) {
            val name = pendingName
            pendingName = ""
            scope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    renameVideoFile(context, item, name)
                }
                working = false
                when (outcome) {
                    is RenameOutcome.Success -> onRenamed(name)
                    is RenameOutcome.Failed -> errorText = outcome.reason
                    is RenameOutcome.NeedConsent ->
                        errorText = "系统还是不让改，试试在文件管理里改"
                }
            }
        } else {
            working = false
            pendingName = ""
            errorText = "没改，名字还是原来的"
        }
    }

    fun confirm() {
        when (val check = validateRename(text, item.title, siblingTitles)) {
            is RenameCheck.Error -> errorText = check.message
            is RenameCheck.Ok -> {
                errorText = ""
                if (item.uriString.startsWith("demo://")) {
                    onRenamed(check.fullName)
                    return
                }
                working = true
                scope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        renameVideoFile(context, item, check.fullName)
                    }
                    when (outcome) {
                        is RenameOutcome.Success -> {
                            working = false
                            onRenamed(check.fullName)
                        }
                        is RenameOutcome.Failed -> {
                            working = false
                            errorText = outcome.reason
                        }
                        is RenameOutcome.NeedConsent -> {
                            pendingName = check.fullName
                            onExpectExternalUi(true)
                            val launched = runCatching {
                                consentLauncher.launch(
                                    IntentSenderRequest.Builder(
                                        outcome.intentSender,
                                    ).build(),
                                )
                            }.isSuccess
                            if (!launched) {
                                onExpectExternalUi(false)
                                working = false
                                pendingName = ""
                                errorText = "系统不让改这个文件，试试在文件管理里改"
                            }
                        }
                    }
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("重命名") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; errorText = "" },
                    label = { Text("新名字") },
                    suffix = { if (ext.isNotEmpty()) Text(ext) },
                    singleLine = true,
                    enabled = !working,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorText.isNotEmpty()) {
                    Text(
                        errorText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { confirm() }, enabled = !working) {
                Text(if (working) "正在改…" else "确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !working) { Text("取消") }
        },
    )
}

@Composable
private fun VideoDetailDialog(item: VideoItem, onDismiss: () -> Unit) {
    val path = item.filePath.ifBlank { item.folderPath }.ifBlank { item.uriString }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                displayVideoTitle(item.title, item.folderName),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailLine("大小", if (item.sizeBytes > 0) formatSize(item.sizeBytes) else "不知道")
                DetailLine(
                    "画面大小",
                    formatResolution(item.width, item.height).ifEmpty { "不知道" },
                )
                DetailLine(
                    "时长",
                    if (item.durationMs > 0) formatDuration(item.durationMs) else "不知道",
                )
                if (item.folderName.isNotEmpty()) {
                    DetailLine("所在文件夹", item.folderName)
                }
                DetailLine("位置", path)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun VideoItem.toVaultImportItem(): VaultImportItem = VaultImportItem(
    uriString = uriString,
    name = title,
    kind = VaultKind.VIDEO,
    sizeBytes = sizeBytes,
    durationMs = durationMs,
    width = width,
    height = height,
    mimeType = mimeType,
    originalPath = filePath.ifBlank { folderPath },
)

/** 预取范围：可见区前后各多备 extra 个，夹在列表范围内。纯逻辑，可单测。 */
fun prefetchIndices(firstVisible: Int, lastVisible: Int, count: Int, extra: Int = 6): IntRange {
    if (count <= 0 || firstVisible < 0 || lastVisible < firstVisible) return IntRange.EMPTY
    val start = (firstVisible - extra).coerceAtLeast(0)
    val end = (lastVisible + extra).coerceAtMost(count - 1)
    return if (start > end) IntRange.EMPTY else start..end
}

/**
 * 预取提交顺序：可见区先（和行本身的请求合并去重），然后下方、再上方，
 * 离可见区越近越先。纯逻辑，可单测。
 */
fun prefetchOrderIndices(
    firstVisible: Int,
    lastVisible: Int,
    count: Int,
    extra: Int = 6,
): List<Int> {
    val range = prefetchIndices(firstVisible, lastVisible, count, extra)
    if (range.isEmpty()) return emptyList()
    val visible = (firstVisible..lastVisible).filter { it in range }
    val below = (lastVisible + 1..range.last).toList()
    val above = (firstVisible - 1 downTo range.first).toList()
    // 下方/上方交替提交，两个方向滑动都照顾到
    val rest = mutableListOf<Int>()
    for (i in 0 until maxOf(below.size, above.size)) {
        if (i < below.size) rest += below[i]
        if (i < above.size) rest += above[i]
    }
    return visible + rest
}

/**
 * 网格封面目标宽（像素）：按 Adaptive(minSize=160.dp) 的列数估算格子宽，
 * 扣掉页面边距/间距/格子内边距，再乘密度。纯逻辑，可单测。
 */
fun gridCoverTargetWidthPx(screenWidthDp: Int, density: Float): Int {
    if (screenWidthDp <= 0 || density <= 0f) return 512
    val contentDp = screenWidthDp - 20 // 左右 contentPadding 各 10
    val columns = ((contentDp + 6) / 166).coerceAtLeast(1)
    val cellDp = (contentDp - (columns - 1) * 6) / columns
    val coverDp = (cellDp - 12).coerceAtLeast(80) // 格子内边距左右各 6
    return (coverDp * density).toInt()
}

/**
 * 带多选 / 移入隐私空间 / 删除的视频列表，全部、文件夹、最近、收藏共用。
 * 长按进入多选，顶部出现操作条；移入和删除成功后先在本页去掉，
 * 再用 onRemoved 通知外层刷新资料库（外层不接也能正常用）。
 */
@Composable
private fun VideoActionList(
    items: List<VideoItem>,
    store: Store,
    onExpectExternalUi: (Boolean) -> Unit,
    onPlay: (List<VideoItem>, Int) -> Unit,
    onRemoved: (Set<String>) -> Unit = {},
    progressFor: (VideoItem) -> Float = { 0f },
    footer: @Composable (VideoItem) -> Unit = {},
    onRenamed: () -> Unit = {},
) {
    val context = LocalContext.current
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var removedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var vaultItems by remember { mutableStateOf<List<VideoItem>?>(null) }
    var deleteConfirm by remember { mutableStateOf<List<VideoItem>?>(null) }
    var pendingConsent by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var renamedTitles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var renameItem by remember { mutableStateOf<VideoItem?>(null) }
    var extractItem by remember { mutableStateOf<VideoItem?>(null) }
    var castItem by remember { mutableStateOf<VideoItem?>(null) }
    var addToPlaylistItems by remember { mutableStateOf<List<VideoItem>?>(null) }

    // 改过名的先在本地显示新名字，等外层刷新资料库后自然对齐
    val visible = remember(items, removedIds, renamedTitles) {
        items.filter { it.id !in removedIds }.map { item ->
            renamedTitles[item.id]?.let { item.copy(title = it) } ?: item
        }
    }
    val selectionMode = selectedIds.isNotEmpty()

    // 多选时按返回先退出多选，不直接退到上一层/桌面
    BackHandler(enabled = selectionMode) { selectedIds = emptySet() }

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val gridView = store.settings.gridView
    val coverMode = store.settings.coverMode
    val density = LocalDensity.current.density
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val gridCoverWidthPx = remember(screenWidthDp, density) {
        gridCoverTargetWidthPx(screenWidthDp, density)
    }
    // 预取可见区前后几个封面，滑过去时多半已经备好。并发/优先级/取消
    // 都由全局封面调度管：预取不抢可见行的车道，滑走后旧一批排队任务
    // 随 collectLatest 取消自动撤掉，不越积越多。
    LaunchedEffect(visible, gridView, coverMode, gridCoverWidthPx, density) {
        if (coverMode == CoverMode.HIDDEN || visible.isEmpty()) return@LaunchedEffect
        val targetWidth = if (gridView) gridCoverWidthPx else (112 * density).toInt()
        snapshotFlow {
            val info = if (gridView) {
                gridState.layoutInfo.visibleItemsInfo.map { it.index }
            } else {
                listState.layoutInfo.visibleItemsInfo.map { it.index }
            }
            if (info.isEmpty()) null else info.first() to info.last()
        }.distinctUntilChanged().collectLatest { range ->
            if (range == null) return@collectLatest
            val indices = prefetchOrderIndices(range.first, range.second, visible.size)
            coroutineScope {
                indices.map { index ->
                    async {
                        prefetchCover(context, visible[index], coverMode, targetWidth)
                    }
                }.awaitAll()
            }
        }
    }

    fun markRemoved(list: List<VideoItem>) {
        if (list.isEmpty()) return
        val ids = list.map { it.id }.toSet()
        removedIds = removedIds + ids
        selectedIds = selectedIds - ids
        onRemoved(ids)
    }

    // 系统弹窗确认删除的结果：用户点了拒绝就什么都不删
    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        onExpectExternalUi(false)
        val pending = pendingConsent
        pendingConsent = emptyList()
        if (pending.isNotEmpty()) {
            if (result.resultCode == Activity.RESULT_OK) {
                markRemoved(pending)
                Toast.makeText(context, "已删除", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "没删，文件还在", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun launchConsent(intentSender: android.content.IntentSender, list: List<VideoItem>) {
        pendingConsent = list
        onExpectExternalUi(true)
        val launched = runCatching {
            consentLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
        }.isSuccess
        if (!launched) {
            pendingConsent = emptyList()
            onExpectExternalUi(false)
            Toast.makeText(context, "删不掉，试试在文件管理里删", Toast.LENGTH_LONG).show()
        }
    }

    // Android 10 以前 / 自己创建的文件：直接删；系统拦下要确认时走确认弹窗
    fun directDelete(list: List<VideoItem>, alreadyRemoved: MutableList<VideoItem>) {
        val stillThere = mutableListOf<VideoItem>()
        for ((index, item) in list.withIndex()) {
            try {
                if (context.contentResolver.delete(Uri.parse(item.uriString), null, null) > 0) {
                    alreadyRemoved += item
                } else {
                    stillThere += item
                }
            } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    e is RecoverableSecurityException
                ) {
                    // 剩下的交给系统弹窗，用户确认后一起删
                    launchConsent(
                        e.userAction.actionIntent.intentSender,
                        list.drop(index),
                    )
                    return
                }
                stillThere += item
            } catch (e: Exception) {
                stillThere += item
            }
        }
        if (stillThere.isNotEmpty()) {
            Toast.makeText(
                context, "有 ${stillThere.size} 个没删掉", Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun startDelete(list: List<VideoItem>) {
        if (list.isEmpty()) return
        val removedNow = mutableListOf<VideoItem>()
        // 指定文件夹（自己选的文件夹）里的文件走文件夹的删除方式
        val (docItems, mediaItems) = list.partition { item ->
            runCatching {
                DocumentsContract.isDocumentUri(context, Uri.parse(item.uriString))
            }.getOrDefault(false)
        }
        docItems.forEach { item ->
            val ok = runCatching {
                DocumentsContract.deleteDocument(
                    context.contentResolver, Uri.parse(item.uriString),
                )
            }.getOrDefault(false)
            if (ok) removedNow += item
        }
        if (docItems.isNotEmpty() && removedNow.size < docItems.size) {
            Toast.makeText(
                context,
                "有 ${docItems.size - removedNow.size} 个没删掉",
                Toast.LENGTH_LONG,
            ).show()
        }
        if (mediaItems.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Android 11+：弹系统确认框，用户同意才真删
                val request = runCatching {
                    MediaStore.createDeleteRequest(
                        context.contentResolver,
                        mediaItems.map { Uri.parse(it.uriString) },
                    )
                }.getOrNull()
                if (request != null) {
                    launchConsent(request.intentSender, mediaItems)
                } else {
                    directDelete(mediaItems, removedNow)
                }
            } else {
                directDelete(mediaItems, removedNow)
            }
        }
        if (removedNow.isNotEmpty()) {
            markRemoved(removedNow)
            Toast.makeText(context, "已删除", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (selectionMode) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF23262B),
                contentColor = Color.White,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "已选 ${selectedIds.size} 个",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            addToPlaylistItems =
                                visible.filter { it.id in selectedIds }
                        },
                        contentPadding = PaddingValues(horizontal = 5.dp),
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color(0xFF9CCBFF),
                        ),
                    ) { Text("加入列表", maxLines = 1, softWrap = false) }
                    TextButton(
                        onClick = {
                            vaultItems = visible.filter { it.id in selectedIds }
                        },
                        contentPadding = PaddingValues(horizontal = 5.dp),
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color(0xFF9CCBFF),
                        ),
                    ) { Text("隐私空间", maxLines = 1, softWrap = false) }
                    TextButton(
                        onClick = {
                            deleteConfirm = visible.filter { it.id in selectedIds }
                        },
                        contentPadding = PaddingValues(horizontal = 5.dp),
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color(0xFFFFB4AB),
                        ),
                    ) { Text("删除", maxLines = 1, softWrap = false) }
                    TextButton(
                        onClick = { selectedIds = emptySet() },
                        contentPadding = PaddingValues(horizontal = 5.dp),
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color(0xFFD0D4DA),
                        ),
                    ) { Text("取消", maxLines = 1, softWrap = false) }
                }
            }
        }
        if (visible.isEmpty()) {
            EmptyState(
                icon = AppIcons.VideoLibrary,
                title = "这里没有视频了",
            )
        } else if (gridView) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 160.dp),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 10.dp, end = 10.dp, top = 6.dp, bottom = 96.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                gridItemsIndexed(
                    visible,
                    key = { _, item -> item.id },
                    contentType = { _, _ -> "video" },
                ) { index, item ->
                    VideoGridCell(
                        modifier = Modifier.animateItem(),
                        item = item,
                        store = store,
                        progressFractionValue = progressFor(item),
                        selected = item.id in selectedIds,
                        selectionMode = selectionMode,
                        onClick = {
                            if (selectionMode) {
                                selectedIds = if (item.id in selectedIds) {
                                    selectedIds - item.id
                                } else {
                                    selectedIds + item.id
                                }
                            } else {
                                onPlay(visible, index)
                            }
                        },
                        onLongClick = {
                            selectedIds = if (item.id in selectedIds) {
                                selectedIds - item.id
                            } else {
                                selectedIds + item.id
                            }
                        },
                        onMoveToVault = { vaultItems = listOf(item) },
                        onDelete = { deleteConfirm = listOf(item) },
                        onRename = { renameItem = item },
                        onExtractAudio = { extractItem = item },
                        onCast = { castItem = item },
                        onAddToPlaylist = { addToPlaylistItems = listOf(item) },
                        coverTargetWidthPx = gridCoverWidthPx,
                    )
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                // 底部留够地方，最后一个视频不被底部栏挡住
                contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp),
            ) {
                itemsIndexed(
                    visible,
                    key = { _, item -> item.id },
                    contentType = { _, _ -> "video" },
                ) { index, item ->
                    Column(Modifier.animateItem()) {
                        VideoRow(
                            item = item,
                            store = store,
                            progressFractionValue = progressFor(item),
                            selected = item.id in selectedIds,
                            selectionMode = selectionMode,
                            onClick = {
                                if (selectionMode) {
                                    selectedIds = if (item.id in selectedIds) {
                                        selectedIds - item.id
                                    } else {
                                        selectedIds + item.id
                                    }
                                } else {
                                    onPlay(visible, index)
                                }
                            },
                            onLongClick = {
                                selectedIds = if (item.id in selectedIds) {
                                    selectedIds - item.id
                                } else {
                                    selectedIds + item.id
                                }
                            },
                            onMoveToVault = { vaultItems = listOf(item) },
                            onDelete = { deleteConfirm = listOf(item) },
                            onRename = { renameItem = item },
                            onExtractAudio = { extractItem = item },
                            onCast = { castItem = item },
                            onAddToPlaylist = { addToPlaylistItems = listOf(item) },
                        )
                        footer(item)
                    }
                }
            }
        }
    }

    vaultItems?.let { list ->
        VaultImportDialog(
            items = list.map { it.toVaultImportItem() },
            onDismiss = { vaultItems = null },
            onDone = { message ->
                vaultItems = null
                markRemoved(list)
                Toast.makeText(
                    context,
                    message.ifBlank { "已移入隐私空间" },
                    Toast.LENGTH_SHORT,
                ).show()
            },
            onExpectExternalUi = onExpectExternalUi,
        )
    }

    deleteConfirm?.let { list ->
        AlertDialog(
            onDismissRequest = { deleteConfirm = null },
            title = {
                Text(if (list.size == 1) "删除这个视频？" else "删除这 ${list.size} 个视频？")
            },
            text = { Text("文件会从手机里删掉，删了就找不回来了。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteConfirm = null
                    startDelete(list)
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirm = null }) { Text("取消") }
            },
        )
    }

    renameItem?.let { item ->
        RenameVideoDialog(
            item = item,
            siblingTitles = visible
                .filter { it.folderPath == item.folderPath && it.id != item.id }
                .map { it.title },
            onExpectExternalUi = onExpectExternalUi,
            onDismiss = { renameItem = null },
            onRenamed = { newTitle ->
                renameItem = null
                renamedTitles = renamedTitles + (item.id to newTitle)
                PlaylistStore.onVideoRenamed(context, item.id, newTitle)
                Toast.makeText(context, "已改名", Toast.LENGTH_SHORT).show()
                onRenamed()
            },
        )
    }

    extractItem?.let { item ->
        ExtractAudioDialog(item = item, onDismiss = { extractItem = null })
    }

    castItem?.let { item ->
        CastSingleDialog(item = item, onDismiss = { castItem = null })
    }

    addToPlaylistItems?.let { list ->
        AddToPlaylistDialog(
            videos = list,
            onDismiss = { addToPlaylistItems = null },
        )
    }
}

/**
 * 继续观看筛选（纯逻辑，可单测）：
 * 看过一点（position>0）、还没看完、没被手动移除（移除时记的 lastPlayedAt
 * 和现在相同才算移除；重新看过 lastPlayedAt 变了会再出现），
 * 按最近看的排前面，最多 10 个。隐私空间的视频不进首页。
 */
fun continueWatchingList(
    records: Collection<ProgressRecord>,
    dismissed: Map<String, String>,
    limit: Int = 10,
): List<ProgressRecord> {
    val sorted = records
        .filter { record ->
            record.positionMs > 0 &&
                !isFinished(record.positionMs, record.durationMs) &&
                !record.item.id.startsWith("vault:") &&
                record.item.folderPath != "vault" &&
                dismissed[record.item.id] != record.lastPlayedAt.toString()
        }
        .sortedByDescending { it.lastPlayedAt }
    // 同一视频可能有几条记录：本地文件、下载成品、在线代理地址各一条，
    // id 不一样但其实是同一个。按身份键去重，只留最近看的那条。
    val kept = mutableListOf<ProgressRecord>()
    for (record in sorted) {
        if (kept.none { sameVideo(it, record) }) kept.add(record)
        if (kept.size >= limit.coerceAtLeast(0)) break
    }
    return kept
}

/** 归一化地址：在线代理地址还原成真实地址，去掉查询串。 */
private fun canonicalUri(uri: String): String {
    var value = uri.trim()
    if (value.contains("127.0.0.1")) {
        val encoded = value.substringAfter("?u=", "")
            .substringBefore('&')
        if (encoded.isNotBlank()) {
            value = runCatching {
                java.net.URLDecoder.decode(encoded, "UTF-8")
            }.getOrDefault(value)
        }
    }
    return value.substringBefore('?').substringBefore('#')
        .trimEnd('/').lowercase()
}

private fun normalizedTitle(title: String): String =
    title.lowercase()
        .removeSuffix(".mp4").removeSuffix(".mkv")
        .removeSuffix(".webm").removeSuffix(".mov")
        .replace(Regex("[\\s_\\-.]+"), " ")
        .trim()

/** 两条进度记录是不是同一个视频（本地/隐私/在线代理任一身份对上）。 */
internal fun sameVideo(a: ProgressRecord, b: ProgressRecord): Boolean {
    val x = a.item
    val y = b.item
    if (x.id == y.id) return true
    val xUri = canonicalUri(x.uriString)
    val yUri = canonicalUri(y.uriString)
    if (xUri.isNotBlank() && xUri == yUri) return true
    // 在线播放的 id 是 sniff:<真实地址>
    val xSniff = canonicalUri(x.id.removePrefix("sniff:"))
    val ySniff = canonicalUri(y.id.removePrefix("sniff:"))
    if (x.id.startsWith("sniff:") && xSniff == yUri) return true
    if (y.id.startsWith("sniff:") && ySniff == xUri) return true
    if (x.filePath.isNotBlank() && x.filePath == y.filePath) return true
    // 标题对上且大小或时长对上，才算同一视频，避免同名不同视频误合并
    val title = normalizedTitle(x.title)
    if (title.isBlank() || title != normalizedTitle(y.title)) return false
    if (x.sizeBytes > 0 && x.sizeBytes == y.sizeBytes) return true
    val dx = if (a.durationMs > 0) a.durationMs else x.durationMs
    val dy = if (b.durationMs > 0) b.durationMs else y.durationMs
    return dx > 0 && dy > 0 && kotlin.math.abs(dx - dy) <= 2_000
}

/**
 * 继续观看记录可能是旧扫描留下的：优先换成当前资料库里的同一视频，
 * 封面和播放都用新地址/新元数据；id 保留旧记录的，续播进度还能对上。
 */
internal fun resolveContinueItem(
    record: ProgressRecord,
    videos: List<VideoItem>,
): VideoItem {
    val item = record.item
    val match = videos.firstOrNull { it.id == item.id }
        ?: videos.firstOrNull {
            item.uriString.isNotBlank() && it.uriString == item.uriString
        }
        ?: videos.firstOrNull {
            item.filePath.isNotBlank() && it.filePath == item.filePath
        }
        ?: videos.firstOrNull {
            item.sizeBytes > 0 && it.title == item.title &&
                it.sizeBytes == item.sizeBytes
        }
        // 在线代理/旧记录：标题对上且时长接近，借本地那份的封面和地址
        ?: videos.firstOrNull {
            normalizedTitle(it.title) == normalizedTitle(item.title) &&
                normalizedTitle(item.title).isNotBlank() &&
                it.durationMs > 0 && record.durationMs > 0 &&
                kotlin.math.abs(it.durationMs - record.durationMs) <= 2_000
        }
    return match?.copy(id = item.id) ?: item
}

/** 还剩多少没看完（时长未知返回 0，界面改显示看到哪）。 */
fun continueRemainingMs(record: ProgressRecord): Long =
    if (record.durationMs > 0) {
        (record.durationMs - record.positionMs).coerceAtLeast(0L)
    } else {
        0L
    }

/** 首页「继续观看」横排：点开接着看，长按或点 × 移除这一条。没记录就不占地方。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueWatchingRow(
    store: Store,
    videos: List<VideoItem> = emptyList(),
    onPlay: (List<VideoItem>, Int) -> Unit,
) {
    val records = remember(store.progress, store.continueDismissed) {
        continueWatchingList(store.progress.values, store.continueDismissed)
    }
    if (records.isEmpty()) return
    val density = LocalDensity.current.density
    Column(Modifier.fillMaxWidth()) {
        Text(
            "继续观看",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(
                records,
                key = { it.item.id },
                contentType = { "continue" },
            ) { record ->
                val item = resolveContinueItem(record, videos)
                val fraction = progressFraction(record.positionMs, record.durationMs)
                Column(
                    Modifier
                        .animateItem()
                        .width(128.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .combinedClickable(
                            onClick = { onPlay(listOf(item), 0) },
                            onLongClick = {
                                store.dismissContinue(item.id, record.lastPlayedAt)
                            },
                        )
                        .padding(bottom = 4.dp),
                ) {
                    Box(Modifier.fillMaxWidth()) {
                        CoverImage(
                            item = item,
                            coverMode = store.settings.coverMode,
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                            reserveBottomSpace = fraction > 0.01f,
                            targetWidthPx = (128 * density).toInt(),
                        )
                        if (fraction > 0.01f) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color(0xFF9E9E9E).copy(alpha = 0.55f)),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                        }
                        // 移除按钮：点 × 这条就从继续观看里消失（进度本身不清）
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.5f),
                            contentColor = Color.White,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(20.dp)
                                .clickable {
                                    store.dismissContinue(item.id, record.lastPlayedAt)
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    AppIcons.Close,
                                    contentDescription = "从继续观看移除",
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        displayVideoTitle(item.title, item.folderName),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (continueRemainingMs(record) > 0) {
                            "还剩 ${formatDuration(continueRemainingMs(record))}"
                        } else {
                            "看到 ${formatDuration(record.positionMs)}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun VideosTab(
    videos: List<VideoItem>,
    totalCount: Int,
    loading: Boolean,
    searchOpen: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
    sortMode: SortMode,
    onSortChange: (SortMode) -> Unit,
    specifiedFolderName: String,
    onClearSpecifiedFolder: () -> Unit,
    onOpenFile: () -> Unit,
    onRefresh: () -> Unit,
    store: Store,
    onPlay: (List<VideoItem>, Int) -> Unit,
    onExpectExternalUi: (Boolean) -> Unit = {},
    onVideosRemoved: (Set<String>) -> Unit = {},
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    // 和列表行共用 320 档缓存，进文件夹不用重新抽一遍
    val folderCoverWidthPx = (92 * density).toInt().coerceAtLeast(320)
    HiddenFoldersState.ensureLoaded(context)
    val hiddenFolders = HiddenFoldersState.folders
    // 隐藏文件夹里的视频不在全部列表里出现
    val visibleVideos = remember(videos, hiddenFolders) {
        filterHiddenFolders(videos, hiddenFolders)
    }
    var showPlaylists by remember { mutableStateOf(false) }
    var showCleaner by remember { mutableStateOf(false) }
    var showNetwork by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var toolsMenuOpen by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    // 打开的工具页/对话框先关掉，再轮到外层返回
    BackHandler(
        enabled = showPlaylists || showCleaner || showNetwork || showHidden,
    ) {
        when {
            showNetwork -> showNetwork = false
            showHidden -> showHidden = false
            showCleaner -> showCleaner = false
            else -> showPlaylists = false
        }
    }

    // 新视频通知：只在全量扫描时判定（搜索中/限定文件夹时列表是子集，不能当全量）
    LaunchedEffect(videos, loading, store.settings.newVideoNotify) {
        if (!loading && videos.isNotEmpty() && searchQuery.isEmpty() &&
            specifiedFolderName.isEmpty()
        ) {
            withContext(Dispatchers.IO) {
                checkNewVideosAndNotify(
                    context, videos, store.settings.newVideoNotify,
                )
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (searchOpen) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text("搜索视频或文件夹") },
                leadingIcon = {
                    Icon(AppIcons.Search, contentDescription = null, Modifier.size(20.dp))
                },
                singleLine = true,
                shape = RoundedCornerShape(26.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .height(52.dp),
            )
        }

        if (specifiedFolderName.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Row(
                    Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(AppIcons.Folder, contentDescription = null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "只显示「$specifiedFolderName」",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = onClearSpecifiedFolder) { Text("显示全部") }
                }
            }
        }

        if (searchQuery.isEmpty()) {
            ContinueWatchingRow(store = store, videos = videos, onPlay = onPlay)
        }

        // 排序收成一个按钮：显示当前排序，点开选；网格/列表也在里面
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                TextButton(onClick = { sortMenuOpen = true }) {
                    Icon(
                        AppIcons.Sort, contentDescription = null,
                        Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        when (sortMode) {
                            SortMode.TIME -> "按时间"
                            SortMode.SIZE -> "按大小"
                            SortMode.NAME -> "按名称"
                            SortMode.DURATION -> "按时长"
                        },
                        maxLines = 1,
                    )
                }
                DropdownMenu(
                    expanded = sortMenuOpen,
                    onDismissRequest = { sortMenuOpen = false },
                ) {
                    listOf(
                        SortMode.TIME to "按时间",
                        SortMode.SIZE to "按大小",
                        SortMode.NAME to "按名称",
                        SortMode.DURATION to "按时长",
                    ).forEach { (mode, label) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            leadingIcon = {
                                if (sortMode == mode) {
                                    Icon(AppIcons.Check, contentDescription = "当前排序")
                                } else {
                                    Spacer(Modifier.size(24.dp))
                                }
                            },
                            onClick = { sortMenuOpen = false; onSortChange(mode) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("网格视图") },
                        leadingIcon = {
                            if (store.settings.gridView) {
                                Icon(AppIcons.Check, contentDescription = "当前视图")
                            } else {
                                Spacer(Modifier.size(24.dp))
                            }
                        },
                        onClick = {
                            sortMenuOpen = false
                            store.updateSettings { it.copy(gridView = !it.gridView) }
                        },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onToggleSearch, modifier = Modifier.size(38.dp)) {
                Icon(
                    if (searchOpen) AppIcons.Close else AppIcons.Search,
                    contentDescription = "搜索",
                )
            }
            // 用文件图标，不用原来的向上箭头（看着像分享/上传）
            IconButton(onClick = onOpenFile, modifier = Modifier.size(38.dp)) {
                Icon(AppIcons.FileIcon, contentDescription = "打开文件")
            }
            Box {
                IconButton(
                    onClick = { toolsMenuOpen = true },
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(AppIcons.MoreVert, contentDescription = "更多工具")
                }
                DropdownMenu(
                    expanded = toolsMenuOpen,
                    onDismissRequest = { toolsMenuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("刷新列表") },
                        leadingIcon = {
                            Icon(AppIcons.Refresh, contentDescription = null)
                        },
                        onClick = { toolsMenuOpen = false; onRefresh() },
                    )
                    DropdownMenuItem(
                        text = { Text("播放列表") },
                        leadingIcon = {
                            Icon(AppIcons.QueueList, contentDescription = null)
                        },
                        onClick = { toolsMenuOpen = false; showPlaylists = true },
                    )
                    DropdownMenuItem(
                        text = { Text("清理空间") },
                        leadingIcon = {
                            Icon(AppIcons.Trash, contentDescription = null)
                        },
                        onClick = { toolsMenuOpen = false; showCleaner = true },
                    )
                    DropdownMenuItem(
                        text = { Text("打开网络地址") },
                        leadingIcon = {
                            Icon(AppIcons.Link, contentDescription = null)
                        },
                        onClick = { toolsMenuOpen = false; showNetwork = true },
                    )
                    DropdownMenuItem(
                        text = { Text("新视频通知") },
                        leadingIcon = {
                            Icon(AppIcons.Info, contentDescription = null)
                        },
                        trailingIcon = {
                            Checkbox(
                                checked = store.settings.newVideoNotify,
                                onCheckedChange = { checked ->
                                    store.updateSettings {
                                        it.copy(newVideoNotify = checked)
                                    }
                                },
                            )
                        },
                        onClick = {
                            store.updateSettings {
                                it.copy(newVideoNotify = !it.newVideoNotify)
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (hiddenFolders.isEmpty()) {
                                    "已隐藏文件夹"
                                } else {
                                    "已隐藏文件夹（${hiddenFolders.size}）"
                                },
                            )
                        },
                        leadingIcon = {
                            Icon(AppIcons.EyeOff, contentDescription = null)
                        },
                        onClick = { toolsMenuOpen = false; showHidden = true },
                    )
                }
            }
        }
        // 平时不报个数（杂），搜索时才说找到几个
        if (!loading && searchQuery.isNotEmpty()) {
            Text(
                "找到 ${visibleVideos.size} 个视频",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 2.dp, bottom = 2.dp),
            )
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator(Modifier.size(52.dp))
            }
            visibleVideos.isEmpty() && videos.isNotEmpty() -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f)) {
                    EmptyState(
                        icon = AppIcons.EyeOff,
                        title = "视频都在隐藏的文件夹里",
                    )
                }
                OutlinedButton(
                    onClick = { showHidden = true },
                    modifier = Modifier.padding(bottom = 110.dp),
                ) { Text("查看已隐藏文件夹") }
            }
            visibleVideos.isEmpty() -> EmptyState(
                icon = AppIcons.VideoLibrary,
                title = if (searchQuery.isNotEmpty()) "没找到相关视频" else "还没有视频",
            )
            else -> VideoActionList(
                items = visibleVideos,
                store = store,
                onExpectExternalUi = onExpectExternalUi,
                onPlay = onPlay,
                onRemoved = { ids ->
                    onVideosRemoved(ids)
                    // 移走/删掉后重新扫一遍，列表和个数都是最新的
                    onRefresh()
                },
                progressFor = { item ->
                    store.progress[item.id]?.let {
                        progressFraction(it.positionMs, it.durationMs)
                    } ?: 0f
                },
                onRenamed = { onRefresh() },
            )
        }
    }

    if (showPlaylists) {
        PlaylistsScreen(
            store = store,
            allVideos = visibleVideos,
            onPlay = onPlay,
            onDismiss = { showPlaylists = false },
        )
    }
    if (showCleaner) {
        CleanerScreen(
            store = store,
            videos = visibleVideos,
            onExpectExternalUi = onExpectExternalUi,
            onDeleted = { ids ->
                onVideosRemoved(ids)
                onRefresh()
            },
            onDismiss = { showCleaner = false },
        )
    }
    if (showNetwork) {
        // 播放器模块的网络地址对话框 + 请求构造
        NetworkPlayDialog(
            onDismiss = { showNetwork = false },
            onPlay = { url ->
                showNetwork = false
                val request = buildNetworkPlayRequest(url)
                onPlay(request.queue, request.index)
            },
        )
    }
    if (showHidden) {
        HiddenFoldersDialog(
            hiddenFolders = hiddenFolders,
            onRestore = { path ->
                store.setFolderHidden(path, false)
                HiddenFoldersState.setHidden(context, path, false)
            },
            onDismiss = { showHidden = false },
        )
    }
}

/** 已隐藏文件夹：逐个恢复显示。 */
@Composable
private fun HiddenFoldersDialog(
    hiddenFolders: Set<String>,
    onRestore: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("已隐藏文件夹") },
        text = {
            if (hiddenFolders.isEmpty()) {
                Text("还没有隐藏的文件夹")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    hiddenFolders.sorted().forEach { path ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                AppIcons.EyeOff, contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                path,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { onRestore(path) }) {
                                Text("恢复显示")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FoldersTab(
    folders: List<FolderGroup>,
    loading: Boolean,
    coverMode: CoverMode,
    onOpenFolder: (FolderGroup) -> Unit,
    // 外壳传了 Store 就顺手同步 Store.hiddenFolders；不传也能用（走共享状态+落盘）
    store: Store? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val folderCoverWidthPx = (92 * density).toInt().coerceAtLeast(320)
    HiddenFoldersState.ensureLoaded(context)
    val hiddenFolders = HiddenFoldersState.folders
    val visibleFolders = remember(folders, hiddenFolders) {
        folders.filter { !isFolderHidden(it.path, hiddenFolders) }
    }
    // 先备好前几个文件夹的封面，进页面不一个个蹦出来（走全局调度，
    // 文件夹行本身的可见请求会把排队中的预取提优先级）
    LaunchedEffect(visibleFolders, coverMode, folderCoverWidthPx) {
        if (coverMode == CoverMode.HIDDEN) return@LaunchedEffect
        visibleFolders.take(12).mapNotNull { it.videos.firstOrNull() }.map { item ->
            async { prefetchCover(context, item, coverMode, folderCoverWidthPx) }
        }.awaitAll()
    }
    Column(Modifier.fillMaxSize()) {
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator(Modifier.size(52.dp))
            }
            visibleFolders.isEmpty() && hiddenFolders.isEmpty() -> EmptyState(
                icon = AppIcons.Folder,
                title = "还没有文件夹",
            )
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    visibleFolders,
                    key = { _, g -> g.path },
                    contentType = { _, _ -> "folder" },
                ) { _, group ->
                    var menuOpen by remember(group.path) { mutableStateOf(false) }
                    Card(
                        modifier = Modifier
                            .animateItem()
                            .fillMaxWidth()
                            .clickable { onOpenFolder(group) },
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    ) {
                        Row(
                            Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val first = group.videos.firstOrNull()
                            if (first != null) {
                                CoverImage(
                                    item = first,
                                    coverMode = coverMode,
                                    modifier = Modifier.width(92.dp).aspectRatio(16f / 9f),
                                    targetWidthPx = folderCoverWidthPx,
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    group.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    "${group.videos.size} 个视频 · ${formatSize(group.totalSize)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { menuOpen = true },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        AppIcons.MoreVert,
                                        contentDescription = "文件夹操作",
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("隐藏此文件夹") },
                                        leadingIcon = {
                                            Icon(
                                                AppIcons.EyeOff,
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            menuOpen = false
                                            store?.setFolderHidden(group.path, true)
                                            HiddenFoldersState.setHidden(
                                                context, group.path, true,
                                            )
                                            Toast.makeText(
                                                context,
                                                "已隐藏「${group.name}」，里面的视频不会再出现在列表里",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        },
                                    )
                                }
                            }
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (hiddenFolders.isNotEmpty()) {
                    item(key = "hidden-header", contentType = "header") {
                        Text(
                            "已隐藏的文件夹",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 14.dp, bottom = 2.dp),
                        )
                    }
                    itemsIndexed(
                        hiddenFolders.sorted(),
                        key = { _, path -> "hidden-$path" },
                        contentType = { _, _ -> "hidden-folder" },
                    ) { _, path ->
                        Card(
                            modifier = Modifier.animateItem().fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            ),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                        ) {
                            Row(
                                Modifier.padding(
                                    start = 16.dp, end = 8.dp,
                                    top = 10.dp, bottom = 10.dp,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    AppIcons.EyeOff, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    path,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    store?.setFolderHidden(path, false)
                                    HiddenFoldersState.setHidden(context, path, false)
                                }) { Text("恢复显示") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FolderDetailTab(
    folder: FolderGroup,
    store: Store,
    onBack: () -> Unit,
    onPlay: (List<VideoItem>, Int) -> Unit,
    onExpectExternalUi: (Boolean) -> Unit = {},
    onVideosRemoved: (Set<String>) -> Unit = {},
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    var addAllToPlaylist by remember { mutableStateOf(false) }
    var castFolder by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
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
                    folder.name,
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${folder.videos.size} 个视频",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(AppIcons.MoreVert, contentDescription = "文件夹操作")
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("整个文件夹加入播放列表") },
                        leadingIcon = {
                            Icon(AppIcons.QueueList, contentDescription = null)
                        },
                        onClick = { menuOpen = false; addAllToPlaylist = true },
                    )
                    DropdownMenuItem(
                        text = { Text("投屏") },
                        leadingIcon = {
                            Icon(AppIcons.Globe, contentDescription = null)
                        },
                        onClick = { menuOpen = false; castFolder = true },
                    )
                    DropdownMenuItem(
                        text = { Text("隐藏此文件夹") },
                        leadingIcon = {
                            Icon(AppIcons.EyeOff, contentDescription = null)
                        },
                        onClick = {
                            menuOpen = false
                            store.setFolderHidden(folder.path, true)
                            HiddenFoldersState.setHidden(context, folder.path, true)
                            Toast.makeText(
                                context,
                                "已隐藏「${folder.name}」，在文件夹页下面可以恢复",
                                Toast.LENGTH_SHORT,
                            ).show()
                            onBack()
                        },
                    )
                }
            }
        }
        if (addAllToPlaylist) {
            AddToPlaylistDialog(
                videos = folder.videos,
                onDismiss = { addAllToPlaylist = false },
            )
        }
        if (castFolder) {
            CastDialog(
                queue = folder.videos,
                startIndex = 0,
                onDismiss = { castFolder = false },
            )
        }
        Box(Modifier.weight(1f)) {
            VideoActionList(
                items = folder.videos,
                store = store,
                onExpectExternalUi = onExpectExternalUi,
                onPlay = onPlay,
                onRemoved = onVideosRemoved,
                progressFor = { item ->
                    store.progress[item.id]?.let {
                        progressFraction(it.positionMs, it.durationMs)
                    } ?: 0f
                },
            )
        }
    }
}

@Composable
fun RecentTab(
    store: Store,
    onPlay: (List<VideoItem>, Int) -> Unit,
    onExpectExternalUi: (Boolean) -> Unit = {},
    onVideosRemoved: (Set<String>) -> Unit = {},
) {
    var showClearConfirm by remember { mutableStateOf(false) }
    val recent = store.recentList()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (recent.isNotEmpty()) {
                TextButton(onClick = { showClearConfirm = true }) {
                    Icon(
                        AppIcons.Trash,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("清空最近")
                }
            }
        }
        if (recent.isEmpty()) {
            EmptyState(
                icon = AppIcons.History,
                title = "还没有看过的视频",
            )
        } else {
            Box(Modifier.weight(1f)) {
                VideoActionList(
                    items = recent.map { it.item },
                    store = store,
                    onExpectExternalUi = onExpectExternalUi,
                    onPlay = onPlay,
                    onRemoved = onVideosRemoved,
                    progressFor = { item ->
                        store.progress[item.id]?.let {
                            progressFraction(it.positionMs, it.durationMs)
                        } ?: 0f
                    },
                )
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清空最近？") },
            text = { Text("最近播放记录和续播进度都会清掉，视频文件不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    store.clearRecent()
                    showClearConfirm = false
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            },
        )
    }
}

@Composable
fun FavoritesTab(
    store: Store,
    onPlay: (List<VideoItem>, Int) -> Unit,
    onExpectExternalUi: (Boolean) -> Unit = {},
    onVideosRemoved: (Set<String>) -> Unit = {},
) {
    val favorites = store.favorites.values
        .sortedByDescending { it.dateAddedSec }
    Column(Modifier.fillMaxSize()) {
        if (favorites.isEmpty()) {
            EmptyState(
                icon = AppIcons.Heart,
                title = "还没有收藏",
            )
        } else {
            Box(Modifier.weight(1f)) {
                VideoActionList(
                    items = favorites,
                    store = store,
                    onExpectExternalUi = onExpectExternalUi,
                    onPlay = onPlay,
                    onRemoved = onVideosRemoved,
                    progressFor = { item ->
                        store.progress[item.id]?.let {
                            progressFraction(it.positionMs, it.durationMs)
                        } ?: 0f
                    },
                )
            }
        }
    }
}

/** 截图检查用的播放页预览（真实控制层 + 假画面）。 */
@Composable
fun PlayerPreview() {
    Box(Modifier.fillMaxSize().background(Color(0xFF1A2536))) {
        Box(
            Modifier
                .align(Alignment.Center)
                .width(220.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF2E4A73)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                AppIcons.Play,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(52.dp),
            )
        }
        PlayerControlsOverlay(
            title = "海边旅行记录_2026.mp4",
            isPlaying = true,
            positionMs = 754_000,
            durationMs = 2_430_000,
            speed = 1.25f,
            muted = true,
            locked = false,
            loopMode = LoopMode.SINGLE,
            aspectMode = AspectMode.FIT,
            sleepLabel = "",
            isFavorite = true,
            hasPrevious = true,
            hasNext = true,
            onBack = {}, onPlayPause = {}, onPrevious = {}, onNext = {},
            onToggleMute = {}, onSpeedClick = {}, onLoopClick = {},
            onAspectClick = {}, onSubtitleClick = {}, onTimerClick = {},
            onToggleLock = {}, onToggleFavorite = {}, onRotate = {},
            onScrubStart = {}, onScrub = {}, onScrubEnd = {},
        )
    }
}
