package app.shipinbofangqi.player

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 给外壳/浏览器/脚本用的下载入口。 */
object DownloadActions {

    /** 查重添加并起下载服务，返回 (新增数, 跳过数)。提示文案由调用方弹。 */
    fun add(context: Context, tasks: List<DownloadTask>): Pair<Int, Int> {
        TaskStore.init(context.applicationContext)
        val result = TaskStore.add(tasks)
        if (result.first > 0) DownloadService.start(context)
        return result
    }

    /**
     * videodl://add?data= 兼容：data 是 base64url 的 JSON 数组
     * （旧脚本格式 title/page/author/num/thumb，也认 directUrl/kind 等新字段）。
     * 解析失败返回 (0, 0)。
     */
    fun addFromVideodlData(context: Context, data: String): Pair<Int, Int> {
        val tasks = runCatching {
            val json = Parsers.decodeData(data).trim()
            val arr = if (json.startsWith("{")) JSONArray().put(JSONObject(json))
            else JSONArray(json)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DownloadTask(
                    title = o.optString("title"),
                    page = o.optString("page"),
                    author = o.optString("author"),
                    num = o.optString("num"),
                    thumb = o.optString("thumb"),
                    directUrl = o.optString("directUrl").ifBlank { o.optString("url") },
                    kind = o.optString("kind", "video").ifBlank { "video" },
                    mimeType = o.optString("mimeType"),
                    referer = o.optString("referer"),
                    cookie = o.optString("cookie"),
                    fileName = o.optString("fileName"),
                    targetHeight = Parsers.targetHeightFromQuality(
                        o.optString("quality"), o.optInt("targetHeight", 0),
                    ),
                )
            }
        }.getOrNull() ?: return 0 to 0
        return add(context, tasks)
    }

    /** 导出已下载清单 CSV 到保存文件夹（默认 Download/随播/），结果用 Toast 告诉用户。 */
    fun exportRecords(context: Context) {
        TaskStore.init(context.applicationContext)
        val appContext = context.applicationContext
        val done = TaskStore.tasks.value.filter { it.status == TaskStatus.DONE }
        if (done.isEmpty()) {
            Toast.makeText(context, "还没有已完成的下载记录", Toast.LENGTH_SHORT).show()
            return
        }
        Thread {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
            val csv = buildString {
                append("\uFEFF标题,作者,类型,文件名,大小,完成时间,链接\n")
                done.forEach { t ->
                    append(
                        listOf(
                            Parsers.csvCell(t.displayTitle()),
                            Parsers.csvCell(t.author),
                            Parsers.csvCell(kindLabel(t.kind)),
                            Parsers.csvCell(t.savedName.ifBlank { t.fileName }),
                            Parsers.csvCell(
                                if (t.fileSize > 0) formatSize(t.fileSize) else "",
                            ),
                            Parsers.csvCell(
                                if (t.finishedAt > 0) fmt.format(Date(t.finishedAt)) else "",
                            ),
                            Parsers.csvCell(t.page.ifBlank { t.directUrl }),
                        ).joinToString(",") + "\n",
                    )
                }
            }
            val name = "下载记录-" +
                SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA).format(Date()) + ".csv"
            val result = runCatching {
                val prefs = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
                val treeUri = prefs.getString("save_dir_uri", "") ?: ""
                if (treeUri.isNotBlank()) {
                    val dir = DocumentFile.fromTreeUri(appContext, Uri.parse(treeUri))
                        ?: error("所选文件夹打不开")
                    val file = dir.createFile("text/csv", name) ?: error("建不了文件")
                    appContext.contentResolver.openOutputStream(file.uri)?.use {
                        it.write(csv.toByteArray(Charsets.UTF_8))
                    } ?: error("写不了文件")
                    file.name ?: name
                } else if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val values = android.content.ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                        put(
                            MediaStore.Downloads.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/随播",
                        )
                    }
                    val uri = appContext.contentResolver.insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, values,
                    ) ?: error("保存失败")
                    appContext.contentResolver.openOutputStream(uri)?.use {
                        it.write(csv.toByteArray(Charsets.UTF_8))
                    } ?: error("写不了文件")
                    name
                } else {
                    @Suppress("DEPRECATION")
                    val dir = java.io.File(
                        Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS,
                        ),
                        "随播",
                    )
                    dir.mkdirs()
                    java.io.File(dir, name).writeText(csv, Charsets.UTF_8)
                    name
                }
            }
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    appContext,
                    result.fold(
                        { "已导出 $it（${done.size} 条）" },
                        { "导出失败：${it.message}" },
                    ),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }.start()
    }
}

/** 导入下载记录 CSV：解析链接列重新添加，查重跳过，结果 Toast 告诉用户。 */
fun importDownloadRecords(context: Context, uri: Uri) {
    val appContext = context.applicationContext
    Thread {
        val result = runCatching {
            val text = appContext.contentResolver.openInputStream(uri)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("文件打不开")
            val (tasks, invalid) = Parsers.parseDownloadRecordsCsv(text)
            if (tasks.isEmpty()) error("没找到可导入的链接")
            val (added, dup) = DownloadActions.add(appContext, tasks)
            added to (dup + invalid)
        }
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(
                appContext,
                result.fold(
                    { (added, skipped) ->
                        if (skipped > 0) "已添加 $added 个，跳过 $skipped 个"
                        else "已添加 $added 个"
                    },
                    { "导入失败：${it.message}" },
                ),
                Toast.LENGTH_LONG,
            ).show()
        }
    }.start()
}

private fun kindLabel(kind: String): String = when (kind) {
    "audio" -> "音乐"
    "image" -> "图片"
    "file" -> "文件"
    else -> "视频"
}

private fun kindIcon(kind: String): ImageVector = when (kind) {
    "audio" -> AppIcons.MusicNote
    "image" -> AppIcons.ImageIcon
    "file" -> AppIcons.FileIcon
    else -> AppIcons.Play
}

private fun vaultKindFor(kind: String): VaultKind = when (kind) {
    "audio" -> VaultKind.MUSIC
    "image" -> VaultKind.IMAGE
    "file" -> VaultKind.FILE
    else -> VaultKind.VIDEO
}

private fun DownloadTask.toVaultImportItem(): VaultImportItem = VaultImportItem(
    uriString = savedUri,
    name = fileName.ifBlank { savedName }.ifBlank { displayTitle() },
    kind = vaultKindFor(kind),
    sizeBytes = fileSize.takeIf { it > 0 } ?: totalBytes,
    durationMs = 0,
    width = videoWidth,
    height = videoHeight,
    mimeType = mimeType,
    originalPath = "",
)

private fun statusText(task: DownloadTask): String = when (task.status) {
    TaskStatus.QUEUED ->
        if (task.retryCount > 0 && task.nextRetryAt > System.currentTimeMillis()) {
            "等待自动重试"
        } else "等待下载"
    TaskStatus.PARSING -> "正在取下载地址…"
    TaskStatus.DOWNLOADING -> "下载中"
    TaskStatus.PAUSED -> "已暂停"
    TaskStatus.DONE -> if (task.saveToVault) "已存入隐私空间" else "已完成"
    TaskStatus.FAILED -> "失败"
    TaskStatus.CANCELLED -> "已取消"
}

// ---------- 任务操作（真实模式） ----------

private fun pauseTask(task: DownloadTask) {
    val current = TaskStore.byId(task.id) ?: return
    if (current.status != TaskStatus.QUEUED &&
        current.status != TaskStatus.PARSING &&
        current.status != TaskStatus.DOWNLOADING
    ) {
        return
    }
    current.status = TaskStatus.PAUSED
    current.speedBps = 0
    TaskStore.update(current, persistNow = true)
    // 立刻断开正在下的网络连接，不等当前分片下完；已下的分片保留，继续时续传
    Engine.cancelConnections(task.id)
}

private fun resumeTask(context: Context, task: DownloadTask) {
    val current = TaskStore.byId(task.id) ?: return
    if (current.status == TaskStatus.DONE) return
    current.status = TaskStatus.QUEUED
    current.error = ""
    current.retryCount = 0
    current.nextRetryAt = 0
    TaskStore.update(current, persistNow = true)
    DownloadService.start(context)
}

private fun deleteTasks(context: Context, tasks: List<DownloadTask>) {
    if (tasks.isEmpty()) return
    // 先标记取消让下载线程停下，再删记录和临时分片；成品文件不删
    tasks.forEach { task ->
        TaskStore.byId(task.id)?.let { current ->
            current.status = TaskStatus.CANCELLED
            TaskStore.update(current, persistNow = true)
        }
        Engine.cancelConnections(task.id)
    }
    val removed = TaskStore.removeMany(tasks.map { it.id })
    Engine.deleteWorkDirs(context, removed)
}

/** 下载页：任务列表 + 添加链接 + 剪贴板识别 + 浏览器入口。demo 时假数据渲染真实界面。 */
@Composable
fun DownloadTab(
    store: Store,
    demo: Boolean,
    onOpenBrowser: () -> Unit,
    onPlayDownloaded: (DownloadTask) -> Unit,
    onExpectExternalUi: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    remember(context, demo) {
        if (!demo) {
            TaskStore.init(context.applicationContext)
            // 清晰度设置已删，固定最高清：旧值改回最高，下载引擎读到的就是最高
            context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putString("quality", "highest").apply()
        }
        true
    }
    val realTasks by TaskStore.tasks.collectAsState()
    var demoTasks by remember { mutableStateOf(demoDownloadTasks()) }
    val tasks = if (demo) demoTasks else realTasks

    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDeleteAll by remember { mutableStateOf(false) }
    var showClearFinished by remember { mutableStateOf(false) }
    // 待确认删除的任务（单个/多选都走这里，确认了才真删）
    var pendingDelete by remember { mutableStateOf<List<DownloadTask>?>(null) }
    var vaultTasks by remember { mutableStateOf<List<DownloadTask>?>(null) }
    val showAddState = remember { mutableStateOf(false) }
    val clipUrlState = remember { mutableStateOf<String?>(null) }
    var showAdd by showAddState
    var clipUrl by clipUrlState

    fun addLinks(links: List<String>, saveToVault: Boolean = false) {
        if (links.isEmpty()) return
        if (demo) {
            demoTasks = demoTasks + links.map {
                DownloadTask(page = it, saveToVault = saveToVault)
            }
            Toast.makeText(context, "已添加 ${links.size} 个下载任务", Toast.LENGTH_SHORT).show()
            return
        }
        val (added, skipped) = DownloadActions.add(
            context,
            links.map { DownloadTask(page = it, saveToVault = saveToVault) },
        )
        Toast.makeText(
            context,
            when {
                added > 0 && skipped > 0 -> "已添加 $added 个，跳过重复的 $skipped 个"
                added > 0 -> "已添加 $added 个下载任务"
                else -> "这 $skipped 个已经下过或在列表里，跳过了"
            },
            Toast.LENGTH_SHORT,
        ).show()
    }

    fun act(task: DownloadTask, action: String) {
        if (action == "delete") {
            pendingDelete = listOf(task)
            return
        }
        if (demo) {
            demoTasks = when (action) {
                "pause" -> demoTasks.map {
                    if (it.id == task.id) it.copy(status = TaskStatus.PAUSED, speedBps = 0) else it
                }
                else -> demoTasks.map {
                    if (it.id == task.id) {
                        it.copy(status = TaskStatus.QUEUED, error = "", retryCount = 0)
                    } else it
                }
            }
            return
        }
        when (action) {
            "pause" -> pauseTask(task)
            "resume", "retry" -> resumeTask(context, task)
        }
    }

    // 剪贴板里有链接就问一句，同一链接不重复弹（回到这一页时检查）
    run {
        val lifecycleOwner = context as? LifecycleOwner
        DisposableEffect(lifecycleOwner, demo) {
            val observer = LifecycleEventObserver { _, event ->
                if (!demo && event == Lifecycle.Event.ON_RESUME &&
                    clipUrlState.value == null && !showAddState.value
                ) {
                    runCatching {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)?.coerceToText(context)?.toString() ?: ""
                        val url = Parsers.extractUrls(text).firstOrNull()
                        val last = context.getSharedPreferences(
                            "settings", Context.MODE_PRIVATE,
                        ).getString("last_clip_url", "")
                        if (url != null && url != last &&
                            TaskStore.tasks.value.none {
                                it.dedupeKey() == Parsers.dedupeKey(url) ||
                                    it.dedupeKey() == Parsers.dedupeKeyFor("", url)
                            }
                        ) {
                            clipUrlState.value = url
                        }
                    }
                }
            }
            lifecycleOwner?.lifecycle?.addObserver(observer)
            onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
        }
    }

    val visibleTasks = tasks.filter { task ->
        val matchFilter = when (filter) {
            "downloading" -> task.status == TaskStatus.DOWNLOADING ||
                task.status == TaskStatus.PARSING || task.status == TaskStatus.QUEUED ||
                task.status == TaskStatus.PAUSED
            "done" -> task.status == TaskStatus.DONE
            "failed" -> task.status == TaskStatus.FAILED
            else -> true
        }
        val q = search.trim()
        val matchSearch = q.isBlank() ||
            task.displayTitle().contains(q, ignoreCase = true) ||
            task.author.contains(q, ignoreCase = true) ||
            task.fileName.contains(q, ignoreCase = true)
        matchFilter && matchSearch
    }
    val downloadingCount = tasks.count {
        it.status == TaskStatus.DOWNLOADING || it.status == TaskStatus.PARSING
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader("下载") {
            // 图标带上文字，不用猜地球和加号是干什么的
            TextButton(
                onClick = onOpenBrowser,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Icon(AppIcons.Globe, contentDescription = null, Modifier.size(19.dp))
                Spacer(Modifier.width(5.dp))
                Text("浏览器")
            }
            TextButton(
                onClick = { showAdd = true },
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Icon(AppIcons.Add, contentDescription = null, Modifier.size(19.dp))
                Spacer(Modifier.width(5.dp))
                Text("添加链接")
            }
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
        ) {
            // 没任务时不显示这一行，免得和下面空状态的「还没有任务」说两遍
            if (tasks.isNotEmpty()) Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    buildString {
                        append("${tasks.size}个任务")
                        if (downloadingCount > 0) {
                            // 全部下完预估：下载中+等待的剩余字节 / 当前总速度
                            val active = tasks.filter {
                                it.status == TaskStatus.DOWNLOADING ||
                                    it.status == TaskStatus.PARSING ||
                                    it.status == TaskStatus.QUEUED
                            }
                            val eta = Parsers.totalEtaSeconds(
                                active.map {
                                    longArrayOf(
                                        it.downloadedBytes, it.totalBytes, 0L, it.speedBps,
                                    )
                                },
                                active.map { it.progress },
                            )
                            if (eta > 0) {
                                append(" · 全部下完约" + Parsers.formatEtaApprox(eta))
                            } else {
                                append(" · 全部下完估算中")
                            }
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (tasks.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            val finishedCount = tasks.count {
                                it.status == TaskStatus.DONE ||
                                    it.status == TaskStatus.CANCELLED
                            }
                            if (finishedCount == 0) {
                                Toast.makeText(
                                    context, "没有已完成的任务",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                showClearFinished = true
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text("清空已完成", maxLines = 1) }
                    TextButton(
                        onClick = { showDeleteAll = true },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) {
                        Text(
                            "全部删除",
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                        )
                    }
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("搜索标题或作者") },
                leadingIcon = {
                    Icon(AppIcons.Search, contentDescription = null, Modifier.size(20.dp))
                },
                trailingIcon = if (search.isNotEmpty()) {
                    {
                        IconButton(onClick = { search = "" }) {
                            Icon(
                                AppIcons.Close, contentDescription = "清除搜索",
                                Modifier.size(20.dp),
                            )
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(26.dp),
                // 和视频页搜索框同高，别太高占地方
                modifier = Modifier.fillMaxWidth().height(52.dp),
            )
            Spacer(Modifier.height(10.dp))
            // 状态筛选：等宽平分，不挤压不换行；选中样式和视频/音乐页统一走 AppChip
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 筛选带数量，任务状态变化实时更新（暂停/等待算在下载中，和筛选口径一致）
                val filterCounts = mapOf(
                    "all" to tasks.size,
                    "downloading" to tasks.count {
                        it.status == TaskStatus.DOWNLOADING ||
                            it.status == TaskStatus.PARSING ||
                            it.status == TaskStatus.QUEUED ||
                            it.status == TaskStatus.PAUSED
                    },
                    "done" to tasks.count { it.status == TaskStatus.DONE },
                    "failed" to tasks.count { it.status == TaskStatus.FAILED },
                )
                listOf(
                    "all" to "全部", "downloading" to "下载中",
                    "done" to "已完成", "failed" to "失败",
                ).forEach { (value, label) ->
                    AppChip(
                        selected = filter == value,
                        onClick = { filter = value },
                        label = "$label ${filterCounts[value] ?: 0}",
                        modifier = Modifier.weight(1f).height(36.dp),
                        compact = true,
                    )
                }
            }
            if (selected.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                val selectedTasks = tasks.filter { it.id in selected }
                // 只有下完、文件还在的任务能移入隐私空间
                val vaultEligible = selectedTasks.filter {
                    it.status == TaskStatus.DONE && it.savedUri.isNotBlank() &&
                        !it.saveToVault
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "已选 ${selected.size} 个",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { selected = emptySet() },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                            ) { Text("取消") }
                        }
                        Row(Modifier.fillMaxWidth()) {
                            TextButton(
                                onClick = {
                                    selectedTasks.forEach { act(it, "pause") }
                                    selected = emptySet()
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 0.dp),
                            ) { Text("暂停", maxLines = 1) }
                            TextButton(
                                onClick = {
                                    selectedTasks.forEach { act(it, "resume") }
                                    selected = emptySet()
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 0.dp),
                            ) { Text("继续", maxLines = 1) }
                            TextButton(
                                onClick = { vaultTasks = vaultEligible },
                                enabled = vaultEligible.isNotEmpty(),
                                // 不能点时文字也要看得清
                                colors = ButtonDefaults.textButtonColors(
                                    disabledContentColor =
                                        MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                modifier = Modifier.weight(1.6f),
                                contentPadding = PaddingValues(horizontal = 0.dp),
                            ) { Text("移入隐私空间", maxLines = 1) }
                            TextButton(
                                onClick = { pendingDelete = selectedTasks },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 0.dp),
                            ) { Text("删除", maxLines = 1) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.weight(1f)) {
                when {
                    tasks.isEmpty() -> {
                        EmptyState(
                            AppIcons.Download,
                            "还没有任务",
                            "点右上角「添加链接」粘贴链接，或打开浏览器找视频",
                        )
                        Button(
                            onClick = onOpenBrowser,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 28.dp),
                        ) {
                            Icon(AppIcons.Globe, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("打开浏览器")
                        }
                    }
                    visibleTasks.isEmpty() -> EmptyState(
                        AppIcons.Search,
                        "没有符合的任务",
                        "换个关键词或筛选试试",
                    )
                    else -> LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        // 底部留够地方，最后一个任务不被底部栏挡住
                        contentPadding = PaddingValues(bottom = 96.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(visibleTasks, key = { it.id }) { task ->
                            DownloadTaskCard(
                                task = task,
                                demo = demo,
                                isSelected = task.id in selected,
                                onAction = { action -> act(task, action) },
                                onLongPress = {
                                    selected = if (task.id in selected) {
                                        selected - task.id
                                    } else selected + task.id
                                },
                                onClick = {
                                    when {
                                        selected.isNotEmpty() -> selected =
                                            if (task.id in selected) selected - task.id
                                            else selected + task.id
                                        task.status == TaskStatus.DONE &&
                                            task.saveToVault &&
                                            task.savedUri.isBlank() -> Toast.makeText(
                                            context,
                                            "已存入隐私空间，在视频页的隐私空间里打开",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        task.status == TaskStatus.DONE -> {
                                            if (demo) {
                                                Toast.makeText(
                                                    context, "这是演示任务",
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            } else {
                                                onPlayDownloaded(task)
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    clipUrl?.let { url ->
        fun handled() {
            context.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putString("last_clip_url", url).apply()
            clipUrl = null
        }
        AlertDialog(
            onDismissRequest = { handled() },
            title = { Text("发现链接") },
            text = { Text("剪贴板里有一个链接，要添加下载吗？\n$url") },
            confirmButton = {
                Button(onClick = {
                    handled()
                    addLinks(listOf(url))
                }) { Text("添加下载") }
            },
            dismissButton = {
                TextButton(onClick = { handled() }) { Text("不用") }
            },
        )
    }

    pendingDelete?.let { list ->
        val anyDone = list.any { it.status == TaskStatus.DONE }
        val anyUnfinished = list.any { it.status != TaskStatus.DONE }
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = {
                Text(
                    if (list.size == 1) "删除这个任务？" else "删除这 ${list.size} 个任务？",
                )
            },
            text = {
                Text(
                    buildString {
                        if (list.size == 1) {
                            append("「${list[0].displayTitle()}」\n")
                        }
                        if (anyUnfinished) {
                            append("还没下完的任务会停下来，已下载的临时文件一起清掉。")
                        }
                        if (anyDone) {
                            append("已经下载完成的文件不会删，还在保存位置里，只删列表里的任务记录。")
                        }
                    },
                )
            },
            confirmButton = {
                Button(onClick = {
                    pendingDelete = null
                    if (demo) {
                        val ids = list.map { it.id }.toSet()
                        demoTasks = demoTasks.filter { it.id !in ids }
                    } else {
                        deleteTasks(context, list)
                    }
                    selected = selected - list.map { it.id }.toSet()
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }

    if (showClearFinished) {
        val finishedCount = tasks.count {
            it.status == TaskStatus.DONE || it.status == TaskStatus.CANCELLED
        }
        AlertDialog(
            onDismissRequest = { showClearFinished = false },
            title = { Text("清空已完成？") },
            text = {
                Text(
                    "将清空 $finishedCount 个已完成/已取消的任务记录。" +
                        "\n已经下载完成的文件不会删，还在保存位置里。",
                )
            },
            confirmButton = {
                Button(onClick = {
                    showClearFinished = false
                    if (demo) {
                        val before = demoTasks.size
                        demoTasks = demoTasks.filter {
                            it.status != TaskStatus.DONE &&
                                it.status != TaskStatus.CANCELLED
                        }
                        if (demoTasks.size < before) {
                            Toast.makeText(
                                context,
                                "已清空 ${before - demoTasks.size} 个已完成任务",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    } else {
                        val removed = TaskStore.clearFinished()
                        Engine.deleteWorkDirs(context, removed)
                        if (removed.isNotEmpty()) {
                            Toast.makeText(
                                context,
                                "已清空 ${removed.size} 个已完成任务",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    selected = emptySet()
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearFinished = false }) { Text("取消") }
            },
        )
    }

    if (showDeleteAll) {
        AlertDialog(
            onDismissRequest = { showDeleteAll = false },
            title = { Text("全部删除？") },
            text = {
                Text(
                    "将删除全部 ${tasks.size} 个任务（包括正在下载、暂停、失败的），" +
                        "临时文件一起清掉。\n已经下载完成的文件不会删，还在保存位置里。",
                )
            },
            confirmButton = {
                Button(onClick = {
                    showDeleteAll = false
                    selected = emptySet()
                    if (demo) {
                        demoTasks = emptyList()
                    } else {
                        TaskStore.tasks.value.forEach {
                            it.status = TaskStatus.CANCELLED
                            Engine.cancelConnections(it.id)
                        }
                        val removed = TaskStore.removeAll()
                        Engine.deleteWorkDirs(context, removed)
                        Engine.sweepOrphanWorkDirs(context)
                        Toast.makeText(
                            context, "已删除全部 ${removed.size} 个任务",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }) { Text("全部删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAll = false }) { Text("取消") }
            },
        )
    }

    vaultTasks?.let { list ->
        VaultImportDialog(
            items = list.map { it.toVaultImportItem() },
            onDismiss = { vaultTasks = null },
            onDone = { message ->
                vaultTasks = null
                selected = emptySet()
                // 文件已经移进隐私空间：任务标好，旧位置不再指了
                if (demo) {
                    val ids = list.map { it.id }.toSet()
                    demoTasks = demoTasks.map {
                        if (it.id in ids) {
                            it.copy(saveToVault = true, savedUri = "")
                        } else it
                    }
                } else {
                    list.forEach { task ->
                        TaskStore.byId(task.id)?.let { current ->
                            current.saveToVault = true
                            current.savedUri = ""
                            TaskStore.update(current, persistNow = true)
                        }
                    }
                }
                Toast.makeText(
                    context,
                    message.ifBlank { "已移入隐私空间" },
                    Toast.LENGTH_SHORT,
                ).show()
            },
            onExpectExternalUi = onExpectExternalUi,
        )
    }

    if (showAdd) {
        var text by remember { mutableStateOf("") }
        var saveToVault by remember { mutableStateOf(false) }
        var vaultNotSetup by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("添加链接") },
            text = {
                Column {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = { Text("粘贴链接，一行一个") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "视频页、mp4/m3u8、音乐、图片等链接都可以",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "保存到隐私空间",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                "下载完直接存进去，不出现在相册和文件里",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = saveToVault,
                            onCheckedChange = { want ->
                                if (want && !demo && !Vault.isSetup(context)) {
                                    // 还没设过隐私空间密码：先说清楚，不悄悄按普通下载加
                                    vaultNotSetup = true
                                    saveToVault = false
                                } else {
                                    vaultNotSetup = false
                                    saveToVault = want
                                }
                            },
                        )
                    }
                    if (vaultNotSetup) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "还没设置隐私空间。先去视频页的「隐私空间」设置密码，" +
                                "再回来打开这个开关。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val urls = Parsers.extractUrls(text)
                        when {
                            urls.isEmpty() -> Toast.makeText(
                                context, "没找到链接，检查一下粘贴的内容",
                                Toast.LENGTH_SHORT,
                            ).show()
                            saveToVault && !demo && !Vault.isSetup(context) -> {
                                vaultNotSetup = true
                                saveToVault = false
                            }
                            else -> {
                                addLinks(urls, saveToVault = saveToVault)
                                showAdd = false
                            }
                        }
                    },
                ) { Text("添加并下载") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text("取消") }
            },
        )
    }
}

// ---------- 任务卡片 ----------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    demo: Boolean,
    isSelected: Boolean,
    onAction: (String) -> Unit,
    onLongPress: () -> Unit,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongPress),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(Modifier.padding(14.dp)) {
            Box {
                DownloadThumb(task, demo)
                if (isSelected) {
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
                    task.displayTitle(),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (task.author.isNotBlank() &&
                    !task.displayTitle().contains(task.author)
                ) {
                    Text(
                        task.author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                val active = task.status == TaskStatus.DOWNLOADING ||
                    task.status == TaskStatus.PARSING || task.status == TaskStatus.PAUSED
                if (active) {
                    if (task.status == TaskStatus.PARSING && task.progress <= 0f) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { task.progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
                // 第一行：状态 · 百分比 · 分片 / 完成后的大小 · 分辨率（不重复标题）
                val line1 = buildString {
                    append(statusText(task))
                    if (task.kind != "video") append(" · ${kindLabel(task.kind)}")
                    if (task.status == TaskStatus.DOWNLOADING ||
                        task.status == TaskStatus.PAUSED
                    ) {
                        append(" · ${(task.progress * 100).toInt()}%")
                        if (task.segmentsTotal > 0) {
                            append(" · ${task.segmentsDone}/${task.segmentsTotal}块")
                        }
                    }
                    if (task.saveToVault && task.status != TaskStatus.DONE) {
                        append(" · 将存入隐私空间")
                    }
                    if (task.status == TaskStatus.DONE) {
                        val size = task.fileSize.takeIf { it > 0 }
                            ?: task.totalBytes.takeIf { it > 0 }
                            ?: task.downloadedBytes
                        if (size > 0) append(" · ${formatSize(size)}")
                        val resolution = formatResolution(task.videoWidth, task.videoHeight)
                        if (resolution.isNotEmpty()) append(" · $resolution")
                    }
                }
                Text(
                    line1,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
                // 第二行：已下/总大小 · 速度；第三行：还剩多久。
                // 分行显示、不截断，预估时间一定看得全
                if (task.status == TaskStatus.DOWNLOADING ||
                    task.status == TaskStatus.PAUSED
                ) {
                    val line2 = buildString {
                        append("已下 ${formatSize(task.downloadedBytes)}")
                        if (task.totalBytes > 0) append(" / ${formatSize(task.totalBytes)}")
                        if (task.speedBps > 0) {
                            append(" · ${formatSize(task.speedBps)}/s")
                        }
                    }
                    Text(
                        line2,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (task.status == TaskStatus.DOWNLOADING) {
                        val remain = Parsers.remainingSeconds(
                            task.downloadedBytes, task.totalBytes,
                            task.progress, task.speedBps,
                        )
                        Text(
                            if (remain >= 0) {
                                "还剩约 ${Parsers.formatEtaApprox(remain)}"
                            } else {
                                "还剩多久计算中"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // 「已存入隐私空间」状态行已说过，error 里重复的那份不显示
                if (task.error.isNotBlank() &&
                    !(task.status == TaskStatus.DONE && task.error == "已存入隐私空间")
                ) {
                    Text(
                        task.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (task.status == TaskStatus.DONE) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (task.status) {
                        TaskStatus.DOWNLOADING, TaskStatus.PARSING, TaskStatus.QUEUED ->
                            OutlinedButton(
                                onClick = { onAction("pause") },
                                modifier = Modifier.height(38.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp),
                            ) {
                                Icon(
                                    AppIcons.Pause, contentDescription = null,
                                    Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("暂停")
                            }
                        TaskStatus.PAUSED -> Button(
                            onClick = { onAction("resume") },
                            modifier = Modifier.height(38.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                        ) {
                            Icon(
                                AppIcons.Play, contentDescription = null,
                                Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("继续")
                        }
                        TaskStatus.FAILED, TaskStatus.CANCELLED -> Button(
                            onClick = { onAction("retry") },
                            modifier = Modifier.height(38.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                        ) {
                            Icon(
                                AppIcons.Refresh, contentDescription = null,
                                Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("重试")
                        }
                        TaskStatus.DONE -> Button(
                            onClick = onClick,
                            modifier = Modifier.height(38.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                        ) {
                            Icon(
                                when {
                                    task.saveToVault && task.savedUri.isBlank() ->
                                        AppIcons.Lock
                                    task.kind == "video" || task.kind == "audio" ->
                                        AppIcons.Play
                                    else -> AppIcons.FileIcon
                                },
                                contentDescription = null,
                                Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                when {
                                    task.saveToVault && task.savedUri.isBlank() -> "打开"
                                    task.kind == "video" || task.kind == "audio" ->
                                        "播放"
                                    else -> "打开"
                                },
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { onAction("delete") },
                        modifier = Modifier.height(38.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    ) {
                        Icon(
                            AppIcons.Trash, contentDescription = null,
                            Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("删除", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** 下载成品对应的视频条目（封面缓存键和资料库一致时能直接命中已有封面）。 */
private fun downloadVideoItem(task: DownloadTask): VideoItem = VideoItem(
    id = "dl:" + task.id,
    uriString = task.savedUri,
    title = task.displayTitle(),
    folderName = "", folderPath = "",
    durationMs = 0, sizeBytes = task.fileSize,
    width = task.videoWidth, height = task.videoHeight,
    dateAddedSec = 0,
)

/** 封面：网络封面图下采样缓存；没封面时用已下载成品的画面/图片；再不行显示类型图标。 */
@Composable
private fun DownloadThumb(task: DownloadTask, demo: Boolean) {
    val context = LocalContext.current
    // 显示宽 104dp，目标宽 320px 足够，不用默认 384 档
    val targetWidthPx = 320
    var bitmap by remember(task.id, task.thumb, task.savedUri, task.status, demo) {
        mutableStateOf<Bitmap?>(
            when {
                demo -> demoThumbFor(task.id)
                task.thumb.isNotBlank() -> ThumbnailCache.get("dl-thumb:" + task.thumb)
                task.status == TaskStatus.DONE && task.savedUri.isNotBlank() &&
                    task.kind == "video" ->
                    peekThumbnail(downloadVideoItem(task), CoverMode.NORMAL, targetWidthPx)
                task.status == TaskStatus.DONE && task.savedUri.isNotBlank() &&
                    task.kind == "image" -> ThumbnailCache.get("dl-image:" + task.savedUri)
                else -> null
            },
        )
    }
    LaunchedEffect(task.id, task.thumb, task.savedUri, task.status, demo) {
        if (demo || bitmap != null) return@LaunchedEffect
        // 全部走全局封面调度：有界并发、同图去重、失败负缓存
        // （旧版网络封面失败后每滚回来都重新下载一遍）
        bitmap = try {
            when {
                task.thumb.isNotBlank() -> loadBitmapCoalesced("dl-thumb:" + task.thumb) {
                    val conn = URL(task.thumb).openConnection() as HttpURLConnection
                    conn.connectTimeout = 10000
                    conn.readTimeout = 10000
                    val referer = task.referer.ifBlank { task.page }
                        .ifBlank { Parsers.originOf(task.thumb) }
                    if (referer.isNotBlank()) {
                        conn.setRequestProperty("Referer", referer)
                    }
                    if (task.cookie.isNotBlank()) {
                        conn.setRequestProperty("Cookie", task.cookie)
                    }
                    val bytes = conn.inputStream.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(32 * 1024)
                        while (out.size() < 2 * 1024 * 1024) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                        }
                        out.toByteArray()
                    }
                    decodeSampled(bytes, targetWidthPx)?.also {
                        ThumbnailCache.put("dl-thumb:" + task.thumb, it)
                    }
                }
                task.status == TaskStatus.DONE && task.savedUri.isNotBlank() &&
                    task.kind == "video" -> loadCoverAsync(
                    context, downloadVideoItem(task), CoverMode.NORMAL, targetWidthPx,
                )
                task.status == TaskStatus.DONE && task.savedUri.isNotBlank() &&
                    task.kind == "image" ->
                    loadBitmapCoalesced("dl-image:" + task.savedUri) {
                        val bytes = context.contentResolver
                            .openInputStream(Uri.parse(task.savedUri))
                            ?.use { it.readBytes() }
                        bytes?.let { decodeSampled(it, targetWidthPx) }?.also {
                            ThumbnailCache.put("dl-image:" + task.savedUri, it)
                        }
                    }
                else -> null
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
    Box(
        Modifier
            .size(width = 104.dp, height = 62.dp)
            .clip(RoundedCornerShape(14.dp))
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
                kindIcon(task.kind),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

private fun demoThumbFor(id: String): Bitmap {
    val pairs = listOf(
        0xFF1B6EF3.toInt() to 0xFF0B3D91.toInt(),
        0xFF2E9E6B.toInt() to 0xFF14532D.toInt(),
        0xFFE56A00.toInt() to 0xFF7C2D12.toInt(),
        0xFF0EA5B7.toInt() to 0xFF155E75.toInt(),
        0xFF64748B.toInt() to 0xFF1E293B.toInt(),
        0xFFD6336C.toInt() to 0xFF831843.toInt(),
    )
    val (a, b) = pairs[(id.hashCode() and Int.MAX_VALUE) % pairs.size]
    return demoThumbBitmap(a, b)
}

/** 截图检查用的假任务：各种状态都有，渲染的是真实界面。 */
private fun demoDownloadTasks(): List<DownloadTask> = listOf(
    DownloadTask(
        id = "demo-dl-1", title = "海边日落延时摄影", author = "风光摄影师",
        page = "https://example.com/video/1", kind = "video",
        status = TaskStatus.DOWNLOADING, progress = 0.62f,
        downloadedBytes = 486L * 1024 * 1024, totalBytes = 0,
        segmentsDone = 148, segmentsTotal = 239, speedBps = 8L * 1024 * 1024,
    ),
    DownloadTask(
        id = "demo-dl-2", title = "城市夜景航拍合集", author = "航拍小队",
        page = "https://example.com/video/2", kind = "video",
        status = TaskStatus.QUEUED,
    ),
    DownloadTask(
        id = "demo-dl-3", title = "钢琴独奏 - 夜曲", kind = "audio",
        fileName = "钢琴独奏 - 夜曲.flac", directUrl = "https://example.com/music/nocturne.flac",
        status = TaskStatus.PAUSED, progress = 0.35f,
        downloadedBytes = 12L * 1024 * 1024, totalBytes = 34L * 1024 * 1024,
    ),
    DownloadTask(
        id = "demo-dl-4", title = "山间小屋的清晨", author = "旅行日记",
        page = "https://example.com/video/4", kind = "video",
        status = TaskStatus.DONE, progress = 1f,
        fileSize = 1_288_490_188L, videoWidth = 1920, videoHeight = 1080,
        savedName = "旅行日记 - 山间小屋的清晨.mp4",
        fileName = "旅行日记 - 山间小屋的清晨.mp4",
        savedUri = "content://demo/video/4",
    ),
    DownloadTask(
        id = "demo-dl-5", title = "产品说明书.pdf", kind = "file",
        fileName = "产品说明书.pdf", directUrl = "https://example.com/files/manual.pdf",
        status = TaskStatus.DONE, progress = 1f, fileSize = 5_242_880L,
        savedName = "产品说明书.pdf", saveToVault = true,
    ),
    DownloadTask(
        id = "demo-dl-6", title = "老街巷子里的故事", author = "纪录片频道",
        page = "https://example.com/video/6", kind = "video",
        status = TaskStatus.FAILED, progress = 0.12f,
        error = "下载失败：连接超时，点重试再试一次",
    ),
)

// ---------- 设置「下载」组 ----------
// 紧凑排版：标签和小 chip 同一行，自定义点开才露输入框，高级项折在「更多」里。

@Composable
private fun DownloadSettingCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) { content() }
    }
}

/** 一行设置：左边标签，右边小 chip（不够宽自动换行）。 */
@Composable
private fun DownloadLabelRow(label: String, content: @Composable () -> Unit) {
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
private fun DownloadSwitchRow(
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
private fun DownloadMoreRow(expanded: Boolean, onToggle: () -> Unit) {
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

/** 自定义数字输入：点「自定义」才展开，填好点确定（超范围按上下限算）。 */
@Composable
private fun DownloadCustomNumberRow(
    value: Int,
    min: Int,
    max: Int,
    unit: String,
    onApply: (Int) -> Unit,
) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    val keyboard = LocalSoftwareKeyboardController.current
    val parsed = text.toIntOrNull()
    fun apply() {
        parsed?.let {
            keyboard?.hide()
            onApply(it.coerceIn(min, max))
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 82.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.filter { c -> c.isDigit() }.take(2) },
            singleLine = true,
            placeholder = { Text("$min–$max") },
            suffix = { Text(unit) },
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { apply() }),
            modifier = Modifier.width(104.dp),
        )
        Spacer(Modifier.width(8.dp))
        Button(
            onClick = { apply() },
            enabled = parsed != null,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
        ) { Text("确定") }
    }
}

/** 设置「下载」组：沿用旧 prefs "settings" 和旧键名。 */
@Composable
fun DownloadSettingsGroup(onExpectExternalUi: (Boolean) -> Unit) {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).also {
            // 清晰度设置已删，固定最高清，旧值直接覆盖
            it.edit().putString("quality", "highest").apply()
        }
    }
    var concurrency by remember {
        mutableStateOf(prefs.getInt("concurrency", 2).coerceIn(1, 10))
    }
    var segmentThreads by remember {
        mutableStateOf(prefs.getInt("segment_threads", 4).coerceIn(1, 16))
    }
    var authorFolder by remember { mutableStateOf(prefs.getBoolean("author_folder", true)) }
    var autoRetry by remember { mutableStateOf(prefs.getBoolean("auto_retry", true)) }
    var wifiOnly by remember { mutableStateOf(prefs.getBoolean("wifi_only", false)) }
    var saveDirName by remember { mutableStateOf(prefs.getString("save_dir_name", "") ?: "") }
    var customConcurrencyOpen by remember { mutableStateOf(false) }
    var customSegmentOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        onExpectExternalUi(false)
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            val name = DocumentFile.fromTreeUri(context, uri)?.name
                ?: uri.lastPathSegment ?: "所选文件夹"
            prefs.edit()
                .putString("save_dir_uri", uri.toString())
                .putString("save_dir_name", name)
                .apply()
            saveDirName = name
            Toast.makeText(context, "下载将保存到：$name", Toast.LENGTH_SHORT).show()
        }
    }

    val recordPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        onExpectExternalUi(false)
        if (uri != null) importDownloadRecords(context, uri)
    }

    DownloadSettingCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "保存位置",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.width(82.dp),
            )
            Text(
                if (saveDirName.isBlank()) "Download/随播" else saveDirName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = {
                    onExpectExternalUi(true)
                    runCatching { folderPicker.launch(null) }
                },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
            ) { Text("选择") }
            if (saveDirName.isNotBlank()) {
                TextButton(
                    onClick = {
                        prefs.edit().remove("save_dir_uri").remove("save_dir_name").apply()
                        saveDirName = ""
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                ) { Text("恢复默认") }
            }
        }
    }

    DownloadSettingCard {
        DownloadLabelRow("同时下载数") {
            listOf(1, 2, 3).forEach { value ->
                AppChip(
                    selected = concurrency == value && !customConcurrencyOpen,
                    onClick = {
                        concurrency = value
                        customConcurrencyOpen = false
                        prefs.edit().putInt("concurrency", value).apply()
                    },
                    label = "$value 个",
                )
            }
            AppChip(
                selected = customConcurrencyOpen || concurrency !in 1..3,
                onClick = { customConcurrencyOpen = !customConcurrencyOpen },
                label = if (concurrency in 1..3) "自定义" else "自定义 $concurrency 个",
            )
        }
        if (customConcurrencyOpen) {
            DownloadCustomNumberRow(
                value = concurrency, min = 1, max = 10, unit = "个",
                onApply = {
                    concurrency = it
                    customConcurrencyOpen = false
                    prefs.edit().putInt("concurrency", it).apply()
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        DownloadLabelRow("同时下几块") {
            listOf(2, 4, 8).forEach { value ->
                AppChip(
                    selected = segmentThreads == value && !customSegmentOpen,
                    onClick = {
                        segmentThreads = value
                        customSegmentOpen = false
                        prefs.edit().putInt("segment_threads", value).apply()
                    },
                    label = "$value 块",
                )
            }
            AppChip(
                selected = customSegmentOpen ||
                    segmentThreads !in listOf(2, 4, 8),
                onClick = { customSegmentOpen = !customSegmentOpen },
                label = if (segmentThreads in listOf(2, 4, 8)) {
                    "自定义"
                } else {
                    "自定义 $segmentThreads 块"
                },
            )
        }
        if (customSegmentOpen) {
            DownloadCustomNumberRow(
                value = segmentThreads, min = 1, max = 16, unit = "块",
                onApply = {
                    segmentThreads = it
                    customSegmentOpen = false
                    prefs.edit().putInt("segment_threads", it).apply()
                },
            )
        }
        Spacer(Modifier.height(6.dp))
        DownloadSwitchRow(
            title = "按作者分文件夹",
            checked = authorFolder,
            onCheckedChange = {
                authorFolder = it
                prefs.edit().putBoolean("author_folder", it).apply()
            },
        )
        DownloadSwitchRow(
            title = "只用 WiFi 下载",
            checked = wifiOnly,
            onCheckedChange = {
                wifiOnly = it
                prefs.edit().putBoolean("wifi_only", it).apply()
            },
        )
        DownloadMoreRow(moreOpen) { moreOpen = !moreOpen }
        if (moreOpen) {
            DownloadSwitchRow(
                title = "失败自动重试",
                checked = autoRetry,
                onCheckedChange = {
                    autoRetry = it
                    prefs.edit().putBoolean("auto_retry", it).apply()
                },
            )
            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        onExpectExternalUi(true)
                        val ok = runCatching {
                            context.startActivity(
                                Intent(
                                    AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:" + context.packageName),
                                ),
                            )
                        }.isSuccess
                        if (!ok) onExpectExternalUi(false)
                    },
                    modifier = Modifier.weight(1f).height(40.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) { Text("电池白名单", maxLines = 1) }
                OutlinedButton(
                    onClick = { DownloadActions.exportRecords(context) },
                    modifier = Modifier.weight(1f).height(40.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) { Text("导出记录", maxLines = 1) }
                OutlinedButton(
                    onClick = {
                        onExpectExternalUi(true)
                        val ok = runCatching {
                            recordPicker.launch(
                                arrayOf(
                                    "text/csv", "text/comma-separated-values",
                                    "text/plain", "*/*",
                                ),
                            )
                        }.isSuccess
                        if (!ok) onExpectExternalUi(false)
                    },
                    modifier = Modifier.weight(1f).height(40.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) { Text("导入记录", maxLines = 1) }
            }
        }
    }
}
