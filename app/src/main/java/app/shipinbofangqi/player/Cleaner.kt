package app.shipinbofangqi.player

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 清理器：大文件 / 疑似重复 / 已看完，三类分开看。
 * 默认一个都不勾，删之前再确认一遍数量和总大小，
 * 走系统删除授权，防误删。
 */

private enum class CleanerTab(val label: String) {
    LARGE("大文件"),
    DUPLICATE("疑似重复"),
    WATCHED("已看完"),
}

@Composable
fun CleanerScreen(
    store: Store,
    videos: List<VideoItem>,
    onExpectExternalUi: (Boolean) -> Unit,
    onDeleted: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf(CleanerTab.LARGE) }
    var removedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleteConfirm by remember { mutableStateOf<List<VideoItem>?>(null) }
    var pendingConsent by remember { mutableStateOf<List<VideoItem>>(emptyList()) }

    // 大文件门槛（MB），可自定义，记住上次的选择
    val prefs = remember {
        context.applicationContext
            .getSharedPreferences("tools", Context.MODE_PRIVATE)
    }
    var thresholdMb by remember {
        mutableIntStateOf(prefs.getInt("cleaner_threshold_mb", 300))
    }
    var customMbText by remember { mutableStateOf("") }

    val alive = videos.filter { it.id !in removedIds }
    val large = remember(alive, thresholdMb) {
        largeFiles(alive, thresholdMb.toLong() * 1024 * 1024)
    }
    val duplicates = remember(alive) { duplicateGroups(alive) }
    val watched = remember(alive, store.progress) {
        watchedVideos(alive, store.progress)
    }

    val currentItems: List<VideoItem> = when (tab) {
        CleanerTab.LARGE -> large
        CleanerTab.DUPLICATE -> duplicates.flatMap { it.videos }
        CleanerTab.WATCHED -> watched
    }
    val selectedItems = alive.filter { it.id in selectedIds }
    val selectedSize = selectedItems.sumOf { it.sizeBytes }

    fun markRemoved(list: List<VideoItem>) {
        if (list.isEmpty()) return
        val ids = list.map { it.id }.toSet()
        removedIds = removedIds + ids
        selectedIds = selectedIds - ids
        onDeleted(ids)
    }

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        onExpectExternalUi(false)
        val pending = pendingConsent
        pendingConsent = emptyList()
        if (pending.isNotEmpty()) {
            if (result.resultCode == Activity.RESULT_OK) {
                markRemoved(pending)
                Toast.makeText(
                    context,
                    "已删除 ${pending.size} 个，省了 ${formatSize(pending.sumOf { it.sizeBytes })}",
                    Toast.LENGTH_SHORT,
                ).show()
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

    fun startDelete(list: List<VideoItem>) {
        if (list.isEmpty()) return
        // 演示假数据：只从界面去掉
        val (demoItems, realItems) = list.partition {
            it.uriString.startsWith("demo://")
        }
        if (demoItems.isNotEmpty()) markRemoved(demoItems)
        if (realItems.isEmpty()) return

        val removedNow = mutableListOf<VideoItem>()
        val (docItems, mediaItems) = realItems.partition { item ->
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
        if (mediaItems.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val request = runCatching {
                    MediaStore.createDeleteRequest(
                        context.contentResolver,
                        mediaItems.map { Uri.parse(it.uriString) },
                    )
                }.getOrNull()
                if (request != null) {
                    launchConsent(request.intentSender, mediaItems)
                } else {
                    directDelete(context, mediaItems, removedNow) { sender, rest ->
                        launchConsent(sender, rest)
                    }
                }
            } else {
                directDelete(context, mediaItems, removedNow) { sender, rest ->
                    launchConsent(sender, rest)
                }
            }
        }
        if (removedNow.isNotEmpty()) {
            markRemoved(removedNow)
            Toast.makeText(
                context,
                "已删除 ${removedNow.size} 个，省了 ${formatSize(removedNow.sumOf { it.sizeBytes })}",
                Toast.LENGTH_SHORT,
            ).show()
        }
        val failed = realItems.size - removedNow.size -
            if (pendingConsent.isNotEmpty()) pendingConsent.size else 0
        if (failed > 0) {
            Toast.makeText(context, "有 $failed 个没删掉", Toast.LENGTH_LONG).show()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(AppIcons.ArrowBack, contentDescription = "返回")
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "清理空间",
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(
                            "勾上想删的，删之前会再确认一遍",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // 三类切换，每类报个数和总大小
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CleanerTab.entries.forEach { entry ->
                        val (count, size) = when (entry) {
                            CleanerTab.LARGE ->
                                large.size to large.sumOf { it.sizeBytes }
                            CleanerTab.DUPLICATE ->
                                duplicates.sumOf { it.videos.size } to
                                    duplicates.sumOf { it.wastedBytes }
                            CleanerTab.WATCHED ->
                                watched.size to watched.sumOf { it.sizeBytes }
                        }
                        FilterChip(
                            selected = tab == entry,
                            onClick = { tab = entry },
                            label = {
                                Text(
                                    if (entry == CleanerTab.DUPLICATE) {
                                        "${entry.label} $count 个 · 可省 ${formatSize(size)}"
                                    } else {
                                        "${entry.label} $count 个 · ${formatSize(size)}"
                                    },
                                )
                            },
                        )
                    }
                }

                when (tab) {
                    CleanerTab.LARGE -> {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "超过多少算大：",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            listOf(100, 300, 500, 1024).forEach { mb ->
                                FilterChip(
                                    selected = thresholdMb == mb,
                                    onClick = {
                                        thresholdMb = mb
                                        prefs.edit()
                                            .putInt("cleaner_threshold_mb", mb)
                                            .apply()
                                    },
                                    label = {
                                        Text(if (mb >= 1024) "1 GB" else "$mb MB")
                                    },
                                )
                            }
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedTextField(
                                value = customMbText,
                                onValueChange = { customMbText = it },
                                label = { Text("自己填（MB）") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                val mb = customMbText.trim().toIntOrNull()
                                if (mb == null || mb <= 0) {
                                    Toast.makeText(
                                        context, "填一个大于 0 的数字",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    thresholdMb = mb
                                    prefs.edit()
                                        .putInt("cleaner_threshold_mb", mb)
                                        .apply()
                                }
                            }) { Text("按这个找") }
                        }
                    }
                    CleanerTab.DUPLICATE -> {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "大小和时长都一样的多半是同一份，每组最新的一份建议保留",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            if (duplicates.isNotEmpty()) {
                                TextButton(onClick = {
                                    // 一键勾选每组多余的（最新一份不勾）
                                    selectedIds = selectedIds + duplicates
                                        .flatMap { group ->
                                            group.videos.drop(1).map { it.id }
                                        }.toSet()
                                }) { Text("勾选多余的") }
                            }
                        }
                    }
                    CleanerTab.WATCHED -> {
                        Text(
                            "已经看到 95% 以上的视频",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }

                Box(Modifier.weight(1f)) {
                    when {
                        currentItems.isEmpty() -> EmptyState(
                            icon = AppIcons.Check,
                            title = when (tab) {
                                CleanerTab.LARGE ->
                                    "没有超过 ${formatSize(thresholdMb.toLong() * 1024 * 1024)} 的视频"
                                CleanerTab.DUPLICATE -> "没找到疑似重复的视频"
                                CleanerTab.WATCHED -> "没有已看完的视频"
                            },
                            subtitle = "这一类很干净，不用清理",
                        )
                        tab == CleanerTab.DUPLICATE -> LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
                        ) {
                            duplicates.forEachIndexed { groupIndex, group ->
                                item(key = "group-$groupIndex") {
                                    Text(
                                        "第 ${groupIndex + 1} 组 · 每份 ${formatSize(group.sizeBytes)}" +
                                            " · 删多余的省 ${formatSize(group.wastedBytes)}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(
                                            start = 16.dp, top = 14.dp, bottom = 4.dp,
                                        ),
                                    )
                                }
                                items(group.videos, key = { it.id }) { item ->
                                    CleanerRow(
                                        item = item,
                                        coverMode = store.settings.coverMode,
                                        checked = item.id in selectedIds,
                                        badge = if (item.id == group.keepSuggestion.id) {
                                            "建议保留（最新）"
                                        } else {
                                            ""
                                        },
                                        onToggle = {
                                            selectedIds = if (item.id in selectedIds) {
                                                selectedIds - item.id
                                            } else {
                                                selectedIds + item.id
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        else -> LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
                        ) {
                            items(currentItems, key = { it.id }) { item ->
                                CleanerRow(
                                    item = item,
                                    coverMode = store.settings.coverMode,
                                    checked = item.id in selectedIds,
                                    badge = if (tab == CleanerTab.WATCHED) {
                                        store.progress[item.id]?.let { record ->
                                            val duration = if (record.durationMs > 0) {
                                                record.durationMs
                                            } else {
                                                item.durationMs
                                            }
                                            "看到 ${(progressFraction(record.positionMs, duration) * 100).toInt()}%"
                                        } ?: ""
                                    } else {
                                        ""
                                    },
                                    onToggle = {
                                        selectedIds = if (item.id in selectedIds) {
                                            selectedIds - item.id
                                        } else {
                                            selectedIds + item.id
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                // 底部：已选汇总 + 删除
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (selectedItems.isEmpty()) {
                                    "还没勾选"
                                } else {
                                    "已选 ${selectedItems.size} 个"
                                },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            if (selectedItems.isNotEmpty()) {
                                Text(
                                    "共 ${formatSize(selectedSize)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (selectedItems.isNotEmpty()) {
                            TextButton(onClick = { selectedIds = emptySet() }) {
                                Text("全不选")
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        Button(
                            onClick = { deleteConfirm = selectedItems },
                            enabled = selectedItems.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(
                                AppIcons.Trash, contentDescription = null,
                                Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("删除所选")
                        }
                    }
                }
            }
        }
    }

    deleteConfirm?.let { list ->
        AlertDialog(
            onDismissRequest = { deleteConfirm = null },
            title = { Text("确定删除这 ${list.size} 个视频？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("一共 ${formatSize(list.sumOf { it.sizeBytes })}，删了就找不回来了。")
                    list.take(5).forEach { item ->
                        Text(
                            "· ${displayVideoTitle(item.title, item.folderName)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (list.size > 5) {
                        Text(
                            "· 还有 ${list.size - 5} 个…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteConfirm = null
                    startDelete(list)
                }) {
                    Text("确定删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirm = null }) { Text("先不删") }
            },
        )
    }
}

@Composable
private fun CleanerRow(
    item: VideoItem,
    coverMode: CoverMode,
    checked: Boolean,
    badge: String,
    onToggle: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        CoverImage(
            item = item,
            coverMode = coverMode,
            modifier = Modifier.width(88.dp).aspectRatio(16f / 9f),
            targetWidthPx = 320,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                displayVideoTitle(item.title, item.folderName),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                listOf(
                    if (item.sizeBytes > 0) formatSize(item.sizeBytes) else "",
                    if (item.durationMs > 0) formatDuration(item.durationMs) else "",
                    item.folderName,
                ).filter { it.isNotEmpty() }.joinToString("  ·  "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (badge.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    badge,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** 直接删除（旧系统/自己创建的文件），系统要确认时把剩下的交给确认弹窗。 */
private fun directDelete(
    context: Context,
    list: List<VideoItem>,
    removedNow: MutableList<VideoItem>,
    onNeedConsent: (android.content.IntentSender, List<VideoItem>) -> Unit,
) {
    for ((index, item) in list.withIndex()) {
        try {
            if (context.contentResolver.delete(
                    Uri.parse(item.uriString), null, null,
                ) > 0
            ) {
                removedNow += item
            }
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                e is RecoverableSecurityException
            ) {
                onNeedConsent(
                    e.userAction.actionIntent.intentSender,
                    list.drop(index),
                )
                return
            }
        } catch (e: Exception) {
            // 删不掉的计入失败数，由调用方提示
        }
    }
}
