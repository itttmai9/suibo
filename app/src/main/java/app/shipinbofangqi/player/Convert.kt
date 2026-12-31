package app.shipinbofangqi.player

import android.content.ContentValues
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 视频提取音频：用 media3 Transformer 只留声音轨，导出 m4a，
 * 可裁剪起止时间，成品存 Download/随播/，音乐页能直接看到。
 */

private sealed interface ConvertState {
    data object Editing : ConvertState
    data class Running(val progress: Int) : ConvertState
    data class Done(val fileName: String) : ConvertState
    data class Failed(val reason: String) : ConvertState
}

/** 这个视频有没有声音轨（没有就别白跑一趟导出）。 */
private fun hasAudioTrack(context: Context, item: VideoItem): Boolean {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(context, Uri.parse(item.uriString), null)
        (0 until extractor.trackCount).any { index ->
            extractor.getTrackFormat(index)
                .getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
    } catch (e: Exception) {
        // 读不出来就让导出自己试，失败再给原因
        true
    } finally {
        runCatching { extractor.release() }
    }
}

/** 把导出的临时文件搬进 Download/随播/ 并登记到媒体库，音乐页才能看到。 */
private fun publishAudio(context: Context, tempFile: File, displayName: String): Boolean {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(
                    MediaStore.Audio.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/随播",
                )
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values,
            ) ?: return false
            val copied = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    tempFile.inputStream().use { it.copyTo(out) }
                } != null
            }.getOrDefault(false)
            if (!copied) {
                runCatching { context.contentResolver.delete(uri, null, null) }
                return false
            }
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            true
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS,
                ),
                "随播",
            )
            if (!dir.exists()) dir.mkdirs()
            var target = File(dir, displayName)
            var suffix = 1
            while (target.exists()) {
                target = File(
                    dir,
                    "${baseName(displayName)}（$suffix）.m4a",
                )
                suffix++
            }
            tempFile.copyTo(target, overwrite = false)
            MediaScannerConnection.scanFile(
                context, arrayOf(target.absolutePath),
                arrayOf("audio/mp4"), null,
            )
            true
        }
    } catch (e: Exception) {
        false
    }
}

private fun friendlyExportError(exception: ExportException): String =
    when (exception.errorCode) {
        ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
        -> "这个视频的声音格式手机处理不了，换个视频试试"
        ExportException.ERROR_CODE_IO_FILE_NOT_FOUND,
        ExportException.ERROR_CODE_IO_NO_PERMISSION,
        -> "视频文件打不开，可能已经被移走或删掉了"
        ExportException.ERROR_CODE_DECODER_INIT_FAILED,
        ExportException.ERROR_CODE_DECODING_FAILED,
        -> "读这个视频失败了，可能文件损坏了"
        ExportException.ERROR_CODE_ENCODER_INIT_FAILED,
        ExportException.ERROR_CODE_ENCODING_FAILED,
        ExportException.ERROR_CODE_AUDIO_PROCESSING_FAILED,
        -> "转音频时出错了，再试一次"
        ExportException.ERROR_CODE_MUXING_FAILED,
        ExportException.ERROR_CODE_MUXING_APPEND,
        ExportException.ERROR_CODE_MUXING_TIMEOUT,
        -> "保存文件时出错了，看看手机存储空间够不够"
        else -> "提取失败了（${exception.errorCodeName}），再试一次"
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtractAudioDialog(item: VideoItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val durationSec = (item.durationMs / 1000).coerceAtLeast(0)
    var startSec by remember(item.id) { mutableIntStateOf(0) }
    var endSec by remember(item.id) {
        mutableIntStateOf(durationSec.toInt().coerceAtLeast(1))
    }
    var startText by remember(item.id) { mutableStateOf("0:00") }
    var endText by remember(item.id) {
        mutableStateOf(formatDuration(item.durationMs))
    }
    var state by remember(item.id) { mutableStateOf<ConvertState>(ConvertState.Editing) }
    var transformer by remember(item.id) { mutableStateOf<Transformer?>(null) }
    var tempFile by remember(item.id) { mutableStateOf<File?>(null) }
    var checkingAudio by remember(item.id) { mutableStateOf(false) }
    var cancelled by remember(item.id) { mutableStateOf(false) }

    val trimError = validateTrim(
        startSec.toLong(), endSec.toLong(), durationSec,
    )
    val outputName = audioOutputName(
        item.title, startSec.toLong(), endSec.toLong(), durationSec,
    )

    fun cleanupTemp() {
        tempFile?.let { runCatching { it.delete() } }
        tempFile = null
    }

    fun startConvert() {
        if (item.uriString.startsWith("demo://")) {
            state = ConvertState.Failed("演示视频不能提取音频")
            return
        }
        if (item.id.startsWith("vault:")) {
            state = ConvertState.Failed("隐私空间里的文件不能提取音频")
            return
        }
        cancelled = false
        checkingAudio = true
        state = ConvertState.Running(0)
    }

    // 先查有没有声音轨，再在主线程启动 Transformer
    LaunchedEffect(checkingAudio) {
        if (!checkingAudio) return@LaunchedEffect
        val hasAudio = withContext(Dispatchers.IO) { hasAudioTrack(context, item) }
        checkingAudio = false
        if (!hasAudio) {
            state = ConvertState.Failed("这个视频没有声音，提取不了")
            return@LaunchedEffect
        }
        val out = File(
            context.cacheDir,
            "extract_${System.currentTimeMillis()}.m4a",
        )
        tempFile = out
        val mediaItemBuilder = MediaItem.Builder()
            .setUri(Uri.parse(item.uriString))
        // 裁剪：整段就不设，免得结尾被切掉一点
        val clipping = MediaItem.ClippingConfiguration.Builder()
        var needClipping = false
        if (startSec > 0) {
            clipping.setStartPositionMs(startSec * 1000L)
            needClipping = true
        }
        if (durationSec > 0 && endSec < durationSec) {
            clipping.setEndPositionMs(endSec * 1000L)
            needClipping = true
        }
        if (needClipping) {
            mediaItemBuilder.setClippingConfiguration(clipping.build())
        }
        val edited = EditedMediaItem.Builder(mediaItemBuilder.build())
            .setRemoveVideo(true)
            .build()
        val newTransformer = Transformer.Builder(context)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(
                    composition: Composition,
                    result: ExportResult,
                ) {
                    val file = tempFile
                    if (file == null || !file.exists() || file.length() == 0L) {
                        state = ConvertState.Failed("提取出来的文件是空的，再试一次")
                        cleanupTemp()
                        return
                    }
                    // 搬进 Download/随播（IO 线程做，界面先显示收尾中）
                    state = ConvertState.Running(100)
                    Thread {
                        val ok = publishAudio(context, file, outputName)
                        cleanupTemp()
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            state = if (ok) {
                                ConvertState.Done(outputName)
                            } else {
                                ConvertState.Failed(
                                    "音频做好了但存不进下载文件夹，看看存储空间够不够",
                                )
                            }
                        }
                    }.start()
                }

                override fun onError(
                    composition: Composition,
                    result: ExportResult,
                    exception: ExportException,
                ) {
                    cleanupTemp()
                    // 用户主动取消的不算失败
                    if (!cancelled) {
                        state = ConvertState.Failed(friendlyExportError(exception))
                    }
                }
            })
            .build()
        transformer = newTransformer
        runCatching { newTransformer.start(edited, out.absolutePath) }
            .onFailure {
                cleanupTemp()
                state = ConvertState.Failed("提取没启动起来，再试一次")
            }
    }

    // 轮询进度
    LaunchedEffect(state is ConvertState.Running) {
        while (state is ConvertState.Running) {
            val current = transformer
            if (current != null) {
                val holder = ProgressHolder()
                val progressState = runCatching {
                    current.getProgress(holder)
                }.getOrDefault(Transformer.PROGRESS_STATE_UNAVAILABLE)
                if (progressState == Transformer.PROGRESS_STATE_AVAILABLE) {
                    val next = holder.progress.coerceIn(0, 100)
                    val now = state
                    if (now is ConvertState.Running && next != now.progress) {
                        state = ConvertState.Running(next)
                    }
                }
            }
            delay(300)
        }
    }

    AlertDialog(
        onDismissRequest = {
            // 提取中点外面不关，免得误触丢了进度
            if (state !is ConvertState.Running) onDismiss()
        },
        title = { Text("提取音频") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    displayVideoTitle(item.title, item.folderName),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                when (val current = state) {
                    is ConvertState.Editing -> {
                        if (durationSec > 1) {
                            Text(
                                "要哪一段？拖动选范围，也可以直接改下面的时间",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            RangeSlider(
                                value = startSec.toFloat()..endSec.toFloat(),
                                onValueChange = { range ->
                                    startSec = range.start.toInt()
                                    endSec = range.endInclusive.toInt()
                                    startText = formatDuration(startSec * 1000L)
                                    endText = formatDuration(endSec * 1000L)
                                },
                                valueRange = 0f..durationSec.toFloat(),
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = startText,
                                    onValueChange = { text ->
                                        startText = text
                                        parseSecondsInput(text)?.let {
                                            startSec = it.toInt()
                                        }
                                    },
                                    label = { Text("开始") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("到")
                                OutlinedTextField(
                                    value = endText,
                                    onValueChange = { text ->
                                        endText = text
                                        parseSecondsInput(text)?.let {
                                            endSec = it.toInt()
                                        }
                                    },
                                    label = { Text("结束") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Text(
                                "整段共 ${formatDuration(item.durationMs)}，" +
                                    "选了 ${formatDuration((endSec - startSec).coerceAtLeast(0) * 1000L)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                "把这个视频的声音存成音频文件",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "存到 下载/随播/$outputName，音乐里能直接听",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (trimError != null && durationSec > 1) {
                            Text(
                                trimError,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    is ConvertState.Running -> {
                        Text(
                            if (current.progress >= 100) {
                                "正在保存到下载文件夹…"
                            } else {
                                "正在提取… ${current.progress}%"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        LinearProgressIndicator(
                            progress = { current.progress / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "长视频要等一会儿，别关随播",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    is ConvertState.Done -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                AppIcons.Check, contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "做好了：${current.fileName}\n在 下载/随播 里，音乐页也能听",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    is ConvertState.Failed -> {
                        Text(
                            current.reason,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (state) {
                is ConvertState.Editing -> Button(
                    onClick = { startConvert() },
                    enabled = trimError == null || durationSec <= 1,
                    shape = RoundedCornerShape(14.dp),
                ) { Text("开始提取") }
                is ConvertState.Running -> TextButton(onClick = {
                    cancelled = true
                    runCatching { transformer?.cancel() }
                    cleanupTemp()
                    state = ConvertState.Editing
                    Toast.makeText(context, "已取消提取", Toast.LENGTH_SHORT).show()
                }) { Text("取消提取") }
                is ConvertState.Done -> TextButton(onClick = onDismiss) {
                    Text("完成")
                }
                is ConvertState.Failed -> TextButton(onClick = {
                    state = ConvertState.Editing
                }) { Text("再试一次") }
            }
        },
        dismissButton = {
            if (state !is ConvertState.Running) {
                TextButton(onClick = onDismiss) {
                    Text(if (state is ConvertState.Done) "关闭" else "取消")
                }
            }
        },
    )
}
