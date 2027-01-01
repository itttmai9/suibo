package app.shipinbofangqi.player

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 在线脚本库弹窗：搜脚本猫（ScriptCat）的公开脚本，
 * 点安装先把脚本文件下载下来，再交给上层弹确认（确认后才装）。
 * 没搜时先显示热门列表。网络失败只提示，不崩。
 */
@Composable
internal fun OnlineScriptDialog(
    demo: Boolean,
    onDismiss: () -> Unit,
    onDownloaded: (code: String, author: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var keyword by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<OnlineScript>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    var page by remember { mutableStateOf(1) }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }
    var searchedKeyword by remember { mutableStateOf("") }
    var downloadingId by remember { mutableStateOf<Long?>(null) }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    fun load(forKeyword: String, forPage: Int, append: Boolean) {
        if (demo) {
            errorText = "演示模式，不真的联网"
            return
        }
        if (loading) return
        loading = true
        errorText = ""
        scope.launch {
            val url = if (forKeyword.isBlank()) {
                scriptCatHotUrl(forPage)
            } else {
                scriptCatSearchUrl(forKeyword, forPage)
            }
            val result = withContext(Dispatchers.IO) {
                runCatching { parseScriptCatList(fetchHttpsText(url, maxBytes = 2 * 1024 * 1024)) }
            }
            loading = false
            result.fold(
                onSuccess = { (list, count) ->
                    items = if (append) {
                        (items + list).distinctBy { it.id }
                    } else {
                        list
                    }
                    total = count
                    page = forPage
                    searchedKeyword = forKeyword
                    if (items.isEmpty()) {
                        errorText = if (forKeyword.isBlank()) {
                            "没拿到脚本列表，稍后再试"
                        } else {
                            "没搜到「$forKeyword」相关的脚本，换个词试试"
                        }
                    }
                },
                onFailure = { e ->
                    if (!append) items = emptyList()
                    errorText = e.message ?: "连不上脚本库，检查一下网络再试"
                },
            )
        }
    }

    LaunchedEffect(Unit) { load("", 1, append = false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("在线脚本库") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("搜脚本，比如 视频下载") },
                        singleLine = true,
                    )
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Button(
                        onClick = { load(keyword.trim(), 1, append = false) },
                        enabled = !loading,
                    ) { Text("搜索") }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    when {
                        loading && items.isEmpty() -> "正在加载…"
                        searchedKeyword.isBlank() -> "热门脚本（来自脚本猫）"
                        else -> "搜「$searchedKeyword」的结果"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (errorText.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        errorText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { load(searchedKeyword, 1, append = false) },
                        enabled = !loading,
                    ) { Text("再试一次") }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items, key = { it.id }) { script ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    script.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sub = listOf(
                                    if (script.author.isNotEmpty()) {
                                        "作者 ${script.author}"
                                    } else {
                                        ""
                                    },
                                    formatInstallCount(script.totalInstall),
                                    if (script.score > 0) {
                                        String.format("评分 %.1f", script.score)
                                    } else {
                                        ""
                                    },
                                ).filter { it.isNotEmpty() }.joinToString("  ·  ")
                                Text(
                                    sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (script.description.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        script.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    TextButton(
                                        onClick = {
                                            if (demo) {
                                                toast("演示模式，不真的安装")
                                                return@TextButton
                                            }
                                            downloadingId = script.id
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        fetchHttpsText(script.codeUrl)
                                                    }
                                                }
                                                downloadingId = null
                                                result.fold(
                                                    onSuccess = { code ->
                                                        onDownloaded(code, script.author)
                                                    },
                                                    onFailure = { e ->
                                                        toast(
                                                            e.message
                                                                ?: "下载不到这个脚本，稍后再试"
                                                        )
                                                    },
                                                )
                                            }
                                        },
                                        enabled = downloadingId == null,
                                    ) {
                                        Text(
                                            if (downloadingId == script.id) {
                                                "正在下载…"
                                            } else {
                                                "安装"
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (items.isNotEmpty() && items.size < total) {
                        item {
                            OutlinedButton(
                                onClick = { load(searchedKeyword, page + 1, append = true) },
                                enabled = !loading,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (loading) "正在加载…" else "加载更多") }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}
