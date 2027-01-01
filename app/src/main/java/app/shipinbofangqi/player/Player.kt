package app.shipinbofangqi.player

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.widget.Toast
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.media.AudioManager
import android.media.MediaExtractor
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.net.Uri
import android.util.TypedValue
import android.view.OrientationEventListener
import android.view.TextureView
import android.view.WindowManager
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ScrubbingModeParameters
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.DecoderManager
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.DecoderMode
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegLibrary
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegMediaSourceFactory
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.util.Calendar
import kotlin.math.abs

data class PlayRequest(val queue: List<VideoItem>, val index: Int)


/**
 * 可随机定位的本地数据源。
 *
 * 为什么需要它：下载器转封装出来的 mp4 索引（moov）在文件尾部，
 * 播放器要先跳到文件尾读索引再跳回开头播。系统默认的 content://
 * 数据源是顺序流，跳位置要把中间几百 MB 一路读过去丢掉，
 * 表现就是一直转圈加载。FileInputStream 的 channel 可以直接定位，
 * 跳到文件尾是瞬间的事。
 */
private class SeekableLocalDataSource(private val context: Context) :
    BaseDataSource(false) {
    private var stream: FileInputStream? = null
    private var descriptor: android.os.ParcelFileDescriptor? = null
    private var bytesRemaining: Long = 0
    private var opened = false
    private var uri: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        // 同一个数据源被重复 open 时先关掉旧流，避免文件句柄泄漏
        runCatching { stream?.close() }
        runCatching { descriptor?.close() }
        stream = null
        descriptor = null
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val target = dataSpec.uri
        val fis: FileInputStream = when (target.scheme) {
            "file" -> FileInputStream(File(target.path ?: throw IOException("路径为空")))
            "content" -> {
                val pfd = context.contentResolver.openFileDescriptor(target, "r")
                    ?: throw IOException("打不开这个文件")
                descriptor = pfd
                FileInputStream(pfd.fileDescriptor)
            }
            else -> throw IOException("不支持的地址：${target.scheme}")
        }
        stream = fis
        val channel = fis.channel
        val size = channel.size()
        val start = dataSpec.position
        if (start > size) throw IOException("位置超出文件大小")
        if (start == size) {
            // 探到文件尾：返回长度 0 让解析器自己处理，不要抛错
            bytesRemaining = 0
            opened = true
            transferStarted(dataSpec)
            return 0
        }
        channel.position(start)
        bytesRemaining = if (dataSpec.length >= 0) {
            minOf(dataSpec.length, size - start)
        } else {
            size - start
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining <= 0L) return -1 // C.RESULT_END_OF_INPUT
        val toRead = minOf(length.toLong(), bytesRemaining).toInt()
        var read = stream?.read(buffer, offset, toRead) ?: -1
        // read 返回 0 会让解析器原地打转（表现就是一直转圈），
        // 退化成逐字节读也要拿到真实结果
        while (read == 0) {
            val one = stream?.read() ?: -1
            if (one < 0) {
                read = -1
            } else {
                buffer[offset] = one.toByte()
                read = 1
            }
        }
        if (read > 0) {
            bytesRemaining -= read
            bytesTransferred(read)
        }
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        runCatching { stream?.close() }
        stream = null
        runCatching { descriptor?.close() }
        descriptor = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}

/** 本地文件走可定位数据源，网络走带超时/跳转的 http 数据源。 */
private fun playerDataSourceFactory(context: Context): DataSource.Factory {
    val httpFactory = DefaultHttpDataSource.Factory()
        .setUserAgent("SuiBo/1.2.0 (Android)")
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(20_000)
        .setAllowCrossProtocolRedirects(true)
    val defaultFactory = DefaultDataSource.Factory(context, httpFactory)
    return DataSource.Factory {
        // 每次创建时无法预知 scheme，用分发数据源在 open 时选择
        DispatchingDataSource(context, defaultFactory)
    }
}

private class DispatchingDataSource(
    private val context: Context,
    private val defaultFactory: DataSource.Factory,
) : BaseDataSource(false) {
    private var delegate: DataSource? = null

    override fun open(dataSpec: DataSpec): Long {
        val scheme = dataSpec.uri.scheme
        val d: DataSource = if (scheme == "vault") {
            // 隐私空间：解密流式播放，明文不落盘
            Vault.dataSourceFactory(context).createDataSource()
        } else if (scheme == "content" || scheme == "file") {
            SeekableLocalDataSource(context)
        } else {
            defaultFactory.createDataSource()
        }
        delegate = d
        return try {
            d.open(dataSpec)
        } catch (e: IOException) {
            // 有些 content:// 提供方给的不是真文件（管道等），
            // 随机定位会失败；退回系统默认数据源再试一次，而不是直接播不了
            if (scheme != "content") throw e
            runCatching { d.close() }
            val fallback = defaultFactory.createDataSource()
            delegate = fallback
            fallback.open(dataSpec)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate?.read(buffer, offset, length) ?: -1

    override fun getUri(): Uri? = delegate?.uri

    override fun close() {
        runCatching { delegate?.close() }
        delegate = null
    }
}

/**
 * 选播放地址：有真实文件路径且能读时优先用文件路径（随机定位最稳），
 * 否则用原来的 content:// 地址。useAlternate=true 时反过来（重试时换一条路）。
 */
fun playbackUri(item: VideoItem, useAlternate: Boolean = false): Uri {
    if (item.uriString.startsWith("vault://")) return Uri.parse(item.uriString)
    if (isNetworkUrl(item.uriString)) return Uri.parse(item.uriString)
    val fileUri = item.filePath.takeIf { it.isNotEmpty() }
        ?.let { path -> File(path).takeIf { it.exists() && it.canRead() } }
        ?.let { Uri.fromFile(it) }
    val original = Uri.parse(item.uriString)
    return if (useAlternate) {
        if (original.scheme == "file" && fileUri != null) original else fileUri ?: original
    } else {
        fileUri ?: original
    }
}

/**
 * 拖进度预览取帧：本地文件/系统地址/网络地址（嗅探在线播放的
 * 本地代理地址也能取）用系统取帧；隐私空间走随机解密取帧。
 * 取不到返回 null，界面只显示时间。IO 线程调用。
 */
internal suspend fun extractSeekPreviewFrame(
    context: Context,
    item: VideoItem,
    timeMs: Long,
): Bitmap? {
    if (item.id.startsWith("vault:")) {
        return Vault.frameBitmap(
            context, item.id.removePrefix("vault:"), timeMs,
        )
    }
    return withContext(Dispatchers.IO) {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            when {
                item.filePath.isNotEmpty() && File(item.filePath).canRead() ->
                    retriever.setDataSource(item.filePath)
                isNetworkUrl(item.uriString) ->
                    retriever.setDataSource(item.uriString, emptyMap())
                else -> retriever.setDataSource(
                    context, Uri.parse(item.uriString),
                )
            }
            // 预览要快：取最近关键帧 + 小尺寸解码，拖动才跟得上
            val frame = if (android.os.Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(
                    timeMs.coerceAtLeast(0) * 1000,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    240, 240,
                )
            } else {
                retriever.getFrameAtTime(
                    timeMs.coerceAtLeast(0) * 1000,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                )
            }
            frame?.let { scaleCoverDown(it, 240) }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}

private fun buildMediaItem(
    item: VideoItem,
    subtitleUri: Uri?,
    useAlternateUri: Boolean = false,
): MediaItem {
    val uri = playbackUri(item, useAlternateUri)
    val builder = MediaItem.Builder()
        .setUri(uri)
        .setMediaId(item.id)
    // m3u8 明确标类型，地址带参数/没扩展名时也能走 HLS
    if (isHlsUrl(item.uriString) || item.mimeType == MimeTypes.APPLICATION_M3U8) {
        builder.setMimeType(MimeTypes.APPLICATION_M3U8)
    }
    // 外挂字幕只在真能读、且大小正常时才挂：
    // 字幕源加载失败会拖住整个视频（合并源要等两边都就绪），
    // 这是"一直转圈"的可能原因之一，不能让字幕拖死视频。
    val usableSubtitle = subtitleUri?.takeIf { sub ->
        if (sub.scheme == "file") {
            val f = File(sub.path ?: "")
            f.exists() && f.canRead() && f.length() in 1..8_388_608L
        } else {
            true
        }
    }
    if (usableSubtitle != null) {
        val mime = subtitleMimeType(usableSubtitle.lastPathSegment ?: "")
            ?: MimeTypes.APPLICATION_SUBRIP
        builder.setSubtitleConfigurations(
            listOf(
                MediaItem.SubtitleConfiguration.Builder(usableSubtitle)
                    .setMimeType(mime)
                    .setLanguage("zh")
                    .setLabel("外挂字幕")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            )
        )
    }
    return builder.build()
}

/** 系统解析器不认的容器（avi/flv/rmvb 等），交给 FFmpeg 解析。 */
private val FFMPEG_CONTAINER_EXTENSIONS = setOf(
    "avi", "flv", "rmvb", "rm", "wmv", "asf", "vob", "mpg", "mpeg", "f4v", "ogv",
)

/**
 * 媒体源分发：m3u8 走 HLS，冷门容器走 FFmpeg 解析，其余走默认
 * （mp4/mkv/webm/ts 等，含外挂字幕合并）。
 */
private class PlayerMediaSourceFactory(
    private val dataSourceFactory: DataSource.Factory,
    private val ffmpegAvailable: Boolean,
) : MediaSource.Factory {
    private val defaultFactory = DefaultMediaSourceFactory(dataSourceFactory)
    private val hlsFactory = HlsMediaSource.Factory(dataSourceFactory)
        .setAllowChunklessPreparation(true)

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.localConfiguration?.uri
        val mime = mediaItem.localConfiguration?.mimeType
        val path = uri?.path?.lowercase() ?: ""
        return when {
            mime == MimeTypes.APPLICATION_M3U8 || path.endsWith(".m3u8") ->
                hlsFactory.createMediaSource(mediaItem)
            ffmpegAvailable &&
                path.substringAfterLast('.', "") in FFMPEG_CONTAINER_EXTENSIONS ->
                runCatching {
                    FfmpegMediaSourceFactory(dataSourceFactory)
                        .createMediaSource(mediaItem)
                }.getOrElse { defaultFactory.createMediaSource(mediaItem) }
            else -> defaultFactory.createMediaSource(mediaItem)
        }
    }

    override fun getSupportedTypes(): IntArray = defaultFactory.supportedTypes

    override fun setDrmSessionManagerProvider(
        provider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider,
    ): MediaSource.Factory = this

    override fun setLoadErrorHandlingPolicy(
        policy: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy,
    ): MediaSource.Factory = this
}

/**
 * FFmpeg 软解是否可用。截图测试（Robolectric）加载不了 native 库，
 * 这里返回 false，播放器自动降级成纯系统解码，不会崩。
 */
private fun ffmpegAvailable(): Boolean =
    runCatching { FfmpegLibrary.isAvailable() }.getOrDefault(false)

/**
 * AudioSink（硬解软解共用）。v1.4.0 起不再挂音频延迟/音量增强处理器，
 * 增益固定 1.0、延迟固定 0，旧设置值不生效。
 * 离线/直通输出仍关掉：均衡器要走 PCM 才生效，也保持原有音频通路不变。
 */
private fun playerAudioSink(
    context: Context,
    enableFloatOutput: Boolean,
    enableAudioTrackPlaybackParams: Boolean,
): AudioSink =
    DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        .setAudioOffloadSupportProvider { _, _ ->
            androidx.media3.exoplayer.audio.AudioOffloadSupport.DEFAULT_UNSUPPORTED
        }
        .build()

/** FFmpeg 渲染器工厂。 */
private class PlayerRenderersFactory(
    context: Context,
) : NextRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = playerAudioSink(
        context, enableFloatOutput, enableAudioTrackPlaybackParams
    )
}

/** 降级工厂（FFmpeg 不可用时）：系统解码。 */
private class FallbackRenderersFactory(
    context: Context,
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = playerAudioSink(
        context, enableFloatOutput, enableAudioTrackPlaybackParams
    )
}

/**
 * 找同名字幕（带文件夹列表缓存）：队列里几百个视频在同一文件夹时，
 * 原来每个视频都列一遍目录，开播前白等；现在每个文件夹只列一次。
 */
private class SubtitleFinder {
    private val dirCache = mutableMapOf<String, List<String>>()

    fun find(item: VideoItem): Uri? {
        if (isNetworkUrl(item.uriString) || item.uriString.startsWith("vault://")) {
            return null
        }
        val pathsToTry = mutableListOf<String>()
        if (item.filePath.isNotEmpty()) pathsToTry += item.filePath
        if (item.folderPath.isNotEmpty() && !item.folderPath.startsWith("/")) {
            pathsToTry += "/storage/emulated/0/${item.folderPath}/${item.title}"
        }
        for (path in pathsToTry) {
            val videoFile = File(path)
            val dir = videoFile.parentFile ?: continue
            val names = dirCache.getOrPut(dir.absolutePath) {
                runCatching { dir.list()?.toList() }.getOrNull() ?: emptyList()
            }
            val match = findSameNameSubtitle(videoFile.name, names) ?: continue
            val sub = File(dir, match)
            if (sub.exists()) return Uri.fromFile(sub)
        }
        return null
    }
}

/**
 * 起播前轻量探测本地文件音轨编码（只读文件头，不解码）。
 * 只对有真实路径的本地文件做；失败/拿不到返回 null，按原路径起播。
 * 调用方用超时包住，探测慢也不会拖住起播。
 */
private fun probeAudioMime(item: VideoItem): String? {
    if (isNetworkUrl(item.uriString) || item.uriString.startsWith("vault://")) {
        return null
    }
    val path = item.filePath.takeIf { it.isNotEmpty() }
        ?: Uri.parse(item.uriString).takeIf { it.scheme == "file" }?.path
        ?: return null
    val file = File(path)
    if (!file.exists() || !file.canRead()) return null
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(path)
        val audioMimes = (0 until extractor.trackCount).mapNotNull { i ->
            extractor.getTrackFormat(i)
                .getString(android.media.MediaFormat.KEY_MIME)
                ?.takeIf { it.startsWith("audio/") }
        }
        // 有系统解不了的音轨优先报它（直接音频软解），否则报第一条
        audioMimes.firstOrNull { audioMimeNeedsSoftDecode(it) }
            ?: audioMimes.firstOrNull()
    } catch (e: Exception) {
        null
    } finally {
        runCatching { extractor.release() }
    }
}

/** 系统动画缩放（0 = 系统关了动画，动效直接跳过）。 */
private fun animatorScale(context: Context): Float = runCatching {
    AndroidSettings.Global.getFloat(
        context.contentResolver,
        AndroidSettings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    )
}.getOrDefault(1f)

/** MD3 Expressive 风格曲线：快进慢停，不生硬。 */
private val ExpressiveEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private const val BG_NOTIFICATION_ID = 4201
private const val BG_CHANNEL_ID = "suibo_bg_audio"

/** 后台听声的常驻通知（点一下回 App）。没通知权限就静默跳过。 */
private fun showBgNotification(context: Context, title: String) {
    runCatching {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    BG_CHANNEL_ID, "后台播放",
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        val intent = context.packageManager
            .getLaunchIntentForPackage(context.packageName)
            ?.apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP }
        val pending = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = android.app.Notification.Builder(context, BG_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("随播后台播放中")
            .setContentText(title)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
        manager.notify(BG_NOTIFICATION_ID, notification)
    }
}

private fun cancelBgNotification(context: Context) {
    runCatching {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        manager.cancel(BG_NOTIFICATION_ID)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PlayerScreen(
    activity: Activity,
    store: Store,
    request: PlayRequest,
    onExit: () -> Unit,
    onExpectExternalUi: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val settings = store.settings

    var currentIndex by remember(request) { mutableIntStateOf(request.index) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var controlsVisible by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    val startPerVideo = remember(request) {
        val start = request.queue.getOrNull(request.index)
        if (settings.rememberPerVideo && start != null) {
            PerVideoStore.load(context, start.id)
        } else {
            PerVideoSetting()
        }
    }
    // 打开视频默认 1.0 倍速（默认倍速设置已删，每视频记的旧倍速也不恢复）；
    // 播放中手动调的倍速只在本次播放里有效
    var speed by remember(request) { mutableFloatStateOf(1.0f) }
    var loopMode by remember { mutableStateOf(LoopMode.OFF) }
    var aspectMode by remember(request) {
        mutableStateOf(startPerVideo.aspect ?: AspectMode.FIT)
    }
    var muted by remember {
        mutableStateOf(initialMuted(settings.defaultMute, settings.lastMuted))
    }
    var sleepDeadline by remember { mutableLongStateOf(0L) }
    var sleepLabel by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var bufferingSinceMs by remember { mutableLongStateOf(0L) }
    var loadTimedOut by remember { mutableStateOf(false) }
    var retryAttempt by remember { mutableIntStateOf(0) }
    var indicator by remember { mutableStateOf<Indicator?>(null) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    // 双指缩放：倍率 + 平移，切视频自动恢复
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var zoomOffset by remember { mutableStateOf(Offset.Zero) }

    // 方向：设置里的 orientationMode 是默认值；播放页里改锁定只影响本次，
    // 不写回设置，退出播放恢复原方向。
    var sessionOrientationMode by remember(request) {
        mutableStateOf(settings.orientationMode)
    }
    var axis by remember(request) {
        val start = request.queue.getOrNull(request.index)
        mutableStateOf(
            axisForMode(settings.orientationMode, start?.width ?: 0, start?.height ?: 0)
        )
    }
    var unlockHintShown by remember { mutableStateOf(false) }
    var lastManualRotateMs by remember { mutableLongStateOf(0L) }

    var showSpeedDialog by remember { mutableStateOf(false) }
    var showCustomSpeed by remember { mutableStateOf(false) }
    var showTimerDialog by remember { mutableStateOf(false) }
    var showSubtitleDialog by remember { mutableStateOf(false) }
    // 拖进度预览小图
    var seekPreviewBitmap by remember(request) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    // 预览取帧队列：同一时间只取一帧，拖动中只记最新位置，
    // 取完立刻补取最新位置，旧帧不覆盖新位置
    var seekPreviewBusy by remember { mutableStateOf(false) }
    var seekPreviewPending by remember { mutableLongStateOf(-1L) }
    // 精修帧缓存（按秒桶）：拖回已看过的位置秒显，相邻位置预取。
    // 缩略图条负责秒显，这里只留最近 24 张准确帧，封顶内存
    val seekPreviewCache = remember(request) {
        object : LinkedHashMap<Long, android.graphics.Bitmap>(32, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Long, android.graphics.Bitmap>,
            ) = size > 24
        }
    }
    // 缩略图条：打开视频后后台预生成，拖动先秒显最近一张再精修。
    // 只在内存（隐私空间明文不落盘），切视频清空
    val seekStrip = remember(request) {
        androidx.compose.runtime.mutableStateMapOf<Int, android.graphics.Bitmap>()
    }
    var seekStripIntervalMs by remember(request) { mutableLongStateOf(0L) }
    var seekStripCount by remember(request) { mutableIntStateOf(0) }
    // 第二解码器实时预览：拖到哪解到哪（ExoPlayer scrubbing 模式），
    // 缩略图条只作它没就绪时的兜底
    var scrubLiveReady by remember(request) { mutableStateOf(false) }
    var scrubPreparedItemId by remember(request) { mutableStateOf<String?>(null) }
    // v1.2.0 增强状态
    var showMoreDialog by remember { mutableStateOf(false) }
    var showTracksDialog by remember { mutableStateOf(false) }
    var showAbBookmarkDialog by remember { mutableStateOf(false) }
    var showEqDialog by remember { mutableStateOf(false) }
    var showNetworkDialog by remember { mutableStateOf(false) }
    var showDecoderDialog by remember { mutableStateOf(false) }
    var showCastDialog by remember { mutableStateOf(false) }
    var showExtractDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<VideoBookmark?>(null) }
    var renameText by remember { mutableStateOf("") }
    var overrideItem by remember(request) { mutableStateOf<VideoItem?>(null) }
    // 秒播：自动模式下先用这个视频上次成功播起来的解码阶段，
    // 不再每次从头试错等看门狗；音轨探测在 prepare 前异步补上（见下）。
    val startItemForDecode = request.queue.getOrNull(request.index)
    val initialDecision = remember(request) {
        decideInitialDecoderStage(
            choice = settings.decoderChoice,
            rememberedStageName = startItemForDecode?.let {
                store.rememberedDecodeStage(it.id)
            },
            probedAudioMime = null,
        )
    }
    var decoderStage by remember(request) {
        mutableStateOf(initialDecision.stage)
    }
    var decoderStartSource by remember(request) {
        mutableStateOf(initialDecision.source)
    }
    // 起播耗时：进入播放页 -> 首帧/就绪，每视频只记一行日志
    var startMarkMs by remember(request) {
        mutableLongStateOf(SystemClock.elapsedRealtime())
    }
    val startLoggedIds = remember(request) { mutableSetOf<String>() }
    val subtitleAttachedIds = remember(request) { mutableSetOf<String>() }
    var playerPrepared by remember(request) { mutableStateOf(false) }
    var decoderNote by remember { mutableStateOf<String?>(null) }
    var tracksVersion by remember { mutableIntStateOf(0) }
    var lastTrackSummary by remember { mutableStateOf("") }
    var abLoop by remember(request) { mutableStateOf(AbLoop()) }
    var bookmarks by remember(request) { mutableStateOf<List<VideoBookmark>>(emptyList()) }
    var clockBatteryText by remember { mutableStateOf("") }
    var isPip by remember { mutableStateOf(false) }
    var audioSessionId by remember { mutableIntStateOf(0) }
    var externalSubtitleUri by remember(request) { mutableStateOf<Uri?>(null) }
    var currentBrightness by remember { mutableFloatStateOf(-1f) }
    // 每视频设置的已恢复快照：值没变就不重复保存，
    // 避免把上一个视频的倍速误记到新视频头上
    var perVideoSnapshot by remember {
        mutableStateOf<Triple<Float, AspectMode, Float>?>(null)
    }
    var exiting by remember { mutableStateOf(false) }
    var expectExternalUi by remember { mutableStateOf(false) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    // 缓冲看门狗：上次播放位置有进展的时间
    var lastProgressAtMs by remember(request) {
        mutableLongStateOf(System.currentTimeMillis())
    }
    var lastProgressPositionMs by remember(request) { mutableLongStateOf(-1L) }
    var lastBufferedGrowthAtMs by remember(request) {
        mutableLongStateOf(System.currentTimeMillis())
    }
    var lastBufferedPositionMs by remember(request) { mutableLongStateOf(-1L) }
    val scope = rememberCoroutineScope()

    fun expectExternal(value: Boolean) {
        expectExternalUi = value
        onExpectExternalUi(value)
    }

    /** 普通视频读 Store；隐私空间只读加密清单里的位置/时长。 */
    fun savedProgressFor(item: VideoItem): Pair<Long, Long>? =
        if (item.id.startsWith("vault:")) {
            Vault.progressForEntry(item.id.removePrefix("vault:"))
        } else {
            store.progress[item.id]?.let { it.positionMs to it.durationMs }
        }

    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    val ffmpegOk = remember(request) { ffmpegAvailable() }
    val subtitleFinder = remember(request) { SubtitleFinder() }
    val decoderManager = remember(request) {
        if (!ffmpegOk) {
            null
        } else {
            // 按起播决策建管理器：记忆命中音频/全软解时一开始就是那个阶段
            val (videoMode, audioMode) = when (initialDecision.stage) {
                DecoderStage.AUTO -> DecoderMode.AUTO to DecoderMode.AUTO
                DecoderStage.FFMPEG_AUDIO -> DecoderMode.AUTO to DecoderMode.FFMPEG
                DecoderStage.FFMPEG_ALL,
                DecoderStage.FORCED_SOFT -> DecoderMode.FFMPEG to DecoderMode.FFMPEG
                DecoderStage.FORCED_HARD ->
                    DecoderMode.HARDWARE to DecoderMode.HARDWARE
            }
            runCatching { DecoderManager(videoMode, audioMode) }.getOrNull()
        }
    }

    val player = remember(request) {
        val renderersFactory = if (decoderManager != null) {
            PlayerRenderersFactory(context)
                .setDecoderManager(decoderManager)
        } else {
            // FFmpeg 不可用（截图测试/特殊设备）：纯系统解码 + 解码器回退
            FallbackRenderersFactory(context).apply {
                setEnableDecoderFallback(true)
                setExtensionRendererMode(
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                )
            }
        }
        ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(
                PlayerMediaSourceFactory(
                    playerDataSourceFactory(context),
                    ffmpegAvailable = decoderManager != null,
                )
            )
            .setLoadControl(
                // 本地小缓冲秒播（约 0.4 秒就出画），网络大缓冲防卡
                loadBufferParams(
                    isNetwork = startItemForDecode
                        ?.let { isNetworkUrl(it.uriString) } == true
                ).let { buf ->
                    DefaultLoadControl.Builder()
                        .setBufferDurationsMs(
                            buf.minBufferMs,
                            buf.maxBufferMs,
                            buf.bufferForPlaybackMs,
                            buf.bufferForPlaybackAfterRebufferMs,
                        )
                        .build()
                }
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build().apply {
                if (decoderManager != null) {
                    runCatching { decoderManager.attach(this) }
                        .onFailure {
                            CrashLog.appendNote(context, "解码管理器挂载失败：$it")
                        }
                }
                // 字幕不挡起播：先不挂外挂字幕直接播，起播后异步查找再挂上
                // （以前队列里每个视频都先扫一遍目录找字幕，白等）
                val items = request.queue.map { item ->
                    buildMediaItem(item, subtitleUri = null)
                }
                setMediaItems(items, request.index, 0L)
                repeatMode = Player.REPEAT_MODE_OFF
                pauseAtEndOfMediaItems = false
                setPlaybackSpeed(speed)
                volume = if (initialMuted(settings.defaultMute, settings.lastMuted)) {
                    0f
                } else {
                    1f
                }
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !settings.subtitleEnabled)
                    .build()
                // 字幕延迟已删，固定 0（播放器默认值），旧设置不生效
                // 续播：隐私空间读加密清单里的进度，普通视频读普通记录。
                val startItem = request.queue.getOrNull(request.index)
                if (startItem != null && settings.rememberProgress) {
                    val saved = savedProgressFor(startItem)
                    if (saved != null) {
                        val resume = resumePosition(saved.first, saved.second)
                        if (resume > 0) seekTo(request.index, resume)
                    }
                }
                playWhenReady = true
                // 需要探测音轨时先不 prepare，等下面限时探测完再起播；
                // 其余情况（记忆命中/手动/网络）立刻 prepare 秒播
                val probeNeeded = settings.decoderChoice == DecoderChoice.AUTO &&
                    initialDecision.source == DecoderStartSource.DEFAULT &&
                    startItemForDecode != null &&
                    !isNetworkUrl(startItemForDecode.uriString) &&
                    !startItemForDecode.uriString.startsWith("vault://")
                if (!probeNeeded) {
                    prepare()
                    playerPrepared = true
                }
            }
    }

    val scrubPlayer = remember(request) {
        ExoPlayer.Builder(context, FallbackRenderersFactory(context).apply {
            setEnableDecoderFallback(true)
            setExtensionRendererMode(
                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
            )
        })
            .setMediaSourceFactory(
                PlayerMediaSourceFactory(
                    playerDataSourceFactory(context),
                    ffmpegAvailable = false,
                )
            )
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(2_000, 4_000, 200, 400)
                    .build()
            )
            .build().apply {
                volume = 0f
                playWhenReady = false
                setScrubbingModeParameters(
                    ScrubbingModeParameters.Builder()
                        .setDisabledTrackTypes(
                            setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT)
                        )
                        .setShouldIncreaseCodecOperatingRate(true)
                        .setShouldEnableDynamicScheduling(true)
                        .build()
                )
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setMaxVideoSize(640, 360)
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        scrubLiveReady = true
                    }
                    override fun onPlayerError(
                        error: androidx.media3.common.PlaybackException,
                    ) {
                        scrubLiveReady = false
                    }
                })
            }
    }
    DisposableEffect(request) {
        onDispose { runCatching { scrubPlayer.release() } }
    }

    // 当前视频（切到下一个时跟着变；网络播放时是 overrideItem）
    val currentItem = overrideItem ?: request.queue.getOrNull(currentIndex)
    val isNetwork = currentItem?.let { isNetworkUrl(it.uriString) } == true
    val isVaultItem = currentItem?.id?.startsWith("vault:") == true
    // 拖进度预览：缩略图条秒显 + 准确帧精修，取不到只显示时间
    // 切视频清预览缓存，避免同秒桶串到上一个视频的画面
    LaunchedEffect(currentItem?.id) {
        zoomScale = 1f
        zoomOffset = Offset.Zero
        seekPreviewCache.clear()
        seekStrip.clear()
        seekStripIntervalMs = 0L
        seekStripCount = 0
    }
    // 第二解码器预备：主播放起播后悄悄 prepare 同一视频（暂停态），
    // 拖动时直接 seek 解码，不用等打开文件
    LaunchedEffect(currentItem?.id) {
        val item = currentItem ?: return@LaunchedEffect
        if (scrubPreparedItemId == item.id) return@LaunchedEffect
        scrubLiveReady = false
        delay(500)
        runCatching {
            scrubPlayer.setMediaItem(buildMediaItem(item, subtitleUri = null))
            scrubPlayer.prepare()
            scrubPreparedItemId = item.id
        }
    }
    // 拖动驱动第二解码器：scrubbing 模式下 seek 指哪解哪
    LaunchedEffect(scrubbing) {
        runCatching {
            if (scrubbing) {
                scrubPlayer.setScrubbingModeEnabled(true)
                scrubPlayer.playWhenReady = true
            } else {
                scrubPlayer.playWhenReady = false
                scrubPlayer.setScrubbingModeEnabled(false)
            }
        }
    }
    LaunchedEffect(scrubFraction, scrubbing) {
        if (!scrubbing || durationMs <= 0) return@LaunchedEffect
        val target = (scrubFraction * durationMs).toLong()
        runCatching {
            scrubPlayer.setSeekParameters(SeekParameters.CLOSEST_SYNC)
            scrubPlayer.seekTo(target)
        }
    }
    // 后台预生成缩略图条：等起播稳了再开始，粗到细铺满全片，
    // 已生成部分立刻可用；拖动时暂停生成让路给精修，不卡播放
    val stripDurationMs = (currentItem?.durationMs ?: 0L)
        .takeIf { it > 0 } ?: durationMs
    LaunchedEffect(currentItem?.id, stripDurationMs > 0) {
        val item = currentItem ?: return@LaunchedEffect
        if (stripDurationMs <= 0) return@LaunchedEffect
        val network = isNetworkUrl(item.uriString)
        val interval = seekStripIntervalMs(stripDurationMs, network)
        val times = seekStripTimesMs(stripDurationMs, interval)
        if (times.isEmpty()) return@LaunchedEffect
        seekStripIntervalMs = interval
        seekStripCount = times.size
        // 先让视频起播，生成不抢首帧
        delay(250)
        val failures = java.util.concurrent.atomic.AtomicInteger(0)
        val frameDelayMs = when {
            network -> 100L
            item.id.startsWith("vault:") -> 30L
            else -> 0L
        }
        // 本地视频缩略图条落盘缓存：同视频再打开秒显，只生成缺的
        val cacheDir = if (!network && !item.id.startsWith("vault:")) {
            seekStripCacheDir(context, item, interval)
        } else {
            null
        }
        val cached = if (cacheDir != null) {
            withContext(Dispatchers.IO) {
                loadSeekStripCache(cacheDir, times.size)
            }
        } else {
            emptyMap()
        }
        if (cached.isNotEmpty()) {
            withContext(Dispatchers.Main) { seekStrip.putAll(cached) }
        }
        val stripStartMs = SystemClock.elapsedRealtime()
        val generated = java.util.concurrent.atomic.AtomicInteger(0)
        val onFrame: suspend (Int, android.graphics.Bitmap?) -> Boolean =
            { index, bitmap ->
                // 拖动中暂停生成，精修优先
                while (scrubbing) delay(120)
                if (bitmap != null) {
                    failures.set(0)
                    generated.incrementAndGet()
                    if (cacheDir != null) {
                        withContext(Dispatchers.IO) {
                            saveSeekStripFrame(cacheDir, index, bitmap)
                        }
                    }
                    withContext(Dispatchers.Main) { seekStrip[index] = bitmap }
                } else {
                    failures.incrementAndGet()
                }
                if (frameDelayMs > 0) delay(frameDelayMs)
                // 连续取不到（编码不支持/网络不行）就停，不白耗电流量
                failures.get() < 8
            }
        val order = seekStripGenerationOrder(times.size)
            .filter { it !in cached.keys }
        runCatching {
            if (item.id.startsWith("vault:")) {
                Vault.forEachFrameBitmap(
                    context, item.id.removePrefix("vault:"),
                    times, order, onFrame,
                )
            } else {
                generateSeekStrip(context, item, times, order, onFrame)
            }
        }
        SeekStripStats.record(
            context,
            frames = cached.size + generated.get(),
            elapsedMs = SystemClock.elapsedRealtime() - stripStartMs,
            source = when {
                cached.isNotEmpty() && generated.get() == 0 -> "磁盘缓存"
                network -> "网络"
                item.id.startsWith("vault:") -> "隐私空间"
                else -> "本地并行"
            },
        )
        if (cacheDir != null) {
            withContext(Dispatchers.IO) { pruneSeekStripCache(context) }
        }
    }
    val seekPreviewBucket = if (scrubbing && durationMs > 0) {
        (scrubFraction * durationMs / 1000).toLong()
    } else {
        -1L
    }
    LaunchedEffect(seekPreviewBucket, currentItem?.id) {
        if (seekPreviewBucket < 0) {
            seekPreviewPending = -1L
            seekPreviewBitmap = null
            return@LaunchedEffect
        }
        val item = currentItem ?: return@LaunchedEffect
        // 不用 LaunchedEffect 取消来防抖：取帧是阻塞 IO，取消后旧协程
        // 还会把旧帧/空值写回来盖掉新位置。改成单飞队列+只记最新。
        // 秒显：准确帧缓存命中直接显示；没命中先显示缩略图条
        // 最近一张（已生成部分），下面再精修成准确位置的帧
        val exact = seekPreviewCache[seekPreviewBucket]
        if (exact != null) {
            seekPreviewBitmap = exact
        } else if (seekStripIntervalMs > 0 && seekStripCount > 0) {
            val target = seekStripNearestIndex(
                seekPreviewBucket * 1000, seekStripIntervalMs, seekStripCount,
            )
            val nearest = seekStripNearestAvailable(
                seekStrip.keys, target, seekStripCount,
            )
            if (nearest >= 0) {
                seekStrip[nearest]?.let { seekPreviewBitmap = it }
            }
        }
        seekPreviewPending = seekPreviewBucket
        if (seekPreviewBusy) return@LaunchedEffect
        seekPreviewBusy = true
        scope.launch {
            try {
                do {
                    while (seekPreviewPending >= 0 && scrubbing) {
                        val bucket = seekPreviewPending
                        seekPreviewPending = -1L
                        if (seekPreviewCache[bucket] == null) {
                            val bitmap = runCatching {
                                extractSeekPreviewFrame(
                                    context, item, bucket * 1000,
                                )
                            }.getOrNull()
                            if (bitmap != null) {
                                seekPreviewCache[bucket] = bitmap
                            }
                        }
                        // 期间又拖走了就不显示这帧，下一轮取最新位置
                        if (scrubbing && seekPreviewPending < 0) {
                            seekPreviewCache[bucket]?.let {
                                seekPreviewBitmap = it
                            }
                            // 预取相邻位置，拖过去时已在缓存里；
                            // 预取间隙检查 pending，有新位置立刻让路
                            for (offset in listOf(3L, -3L, 6L, -6L, 12L, -12L)) {
                                if (!scrubbing || seekPreviewPending >= 0) break
                                val neighbor = bucket + offset
                                if (neighbor < 0 ||
                                    seekPreviewCache.containsKey(neighbor)
                                ) {
                                    continue
                                }
                                val bitmap = runCatching {
                                    extractSeekPreviewFrame(
                                        context, item, neighbor * 1000,
                                    )
                                }.getOrNull()
                                if (bitmap != null) {
                                    seekPreviewCache[neighbor] = bitmap
                                }
                            }
                        }
                    }
                    delay(30)
                } while (seekPreviewPending >= 0 && scrubbing)
            } finally {
                seekPreviewBusy = false
            }
        }
    }

    fun saveCurrentProgress(forcePersist: Boolean = false) {
        val item = overrideItem
            ?: request.queue.getOrNull(player.currentMediaItemIndex) ?: return
        val position = player.currentPosition
        val duration = player.duration.coerceAtLeast(0L)
        if (item.id.startsWith("vault:")) {
            if (store.settings.rememberProgress) {
                Vault.updatePlaybackProgress(
                    context = context,
                    entryId = item.id.removePrefix("vault:"),
                    positionMs = position,
                    durationMs = if (duration > 0) duration else item.durationMs,
                    forcePersist = forcePersist,
                )
            }
        } else {
            store.saveProgress(item, position, duration)
        }
    }

    fun savePerVideo(item: VideoItem?) {
        if (item == null || !store.settings.rememberPerVideo) return
        PerVideoStore.save(
            context,
            item.id,
            PerVideoSetting(
                brightness = currentBrightness.takeIf { it in 0.01f..1f },
                speed = speed,
                aspect = aspectMode,
            ),
        )
    }

    fun restorePerVideo(item: VideoItem?) {
        if (item == null || !store.settings.rememberPerVideo) return
        val saved = PerVideoStore.load(context, item.id)
        // 倍速不恢复：打开/切到视频都保持当前倍速，新打开播放页是 1.0
        saved.aspect?.let { aspectMode = it }
        saved.brightness?.let { b ->
            currentBrightness = b
            val attrs = activity.window.attributes
            attrs.screenBrightness = b
            activity.window.attributes = attrs
        }
        perVideoSnapshot = Triple(speed, aspectMode, currentBrightness)
    }

    /**
     * 切换解码阶段，保留进度/倍速/静音/播放状态。
     * AUTO→FFmpeg 不需要重启播放器（nextlib 内部换渲染器）；
     * 跨硬解模式切换时它会 stop+prepare，所以这里统一兜底恢复位置。
     */
    fun applyDecoderStage(stage: DecoderStage, note: String?) {
        val manager = decoderManager
        if (manager == null) {
            decoderNote = "这台设备软解不可用"
            return
        }
        val savedIndex = player.currentMediaItemIndex
        val savedPosition = player.currentPosition.coerceAtLeast(0L)
        val savedSpeed = speed
        val wasPlaying = player.playWhenReady
        val wasMuted = muted
        runCatching {
            when (stage) {
                DecoderStage.AUTO -> {
                    manager.selectAudioDecoder(DecoderMode.AUTO)
                    manager.selectVideoDecoder(DecoderMode.AUTO)
                }
                DecoderStage.FFMPEG_AUDIO -> {
                    manager.selectAudioDecoder(DecoderMode.FFMPEG)
                    manager.selectVideoDecoder(DecoderMode.AUTO)
                }
                DecoderStage.FFMPEG_ALL, DecoderStage.FORCED_SOFT -> {
                    manager.selectAudioDecoder(DecoderMode.FFMPEG)
                    manager.selectVideoDecoder(DecoderMode.FFMPEG)
                }
                DecoderStage.FORCED_HARD -> {
                    manager.selectAudioDecoder(DecoderMode.HARDWARE)
                    manager.selectVideoDecoder(DecoderMode.HARDWARE)
                }
            }
        }.onFailure {
            CrashLog.appendNote(context, "切换解码失败 stage=$stage：$it")
        }
        decoderStage = stage
        errorMessage = null
        loadTimedOut = false
        bufferingSinceMs = System.currentTimeMillis()
        lastProgressAtMs = System.currentTimeMillis()
        lastProgressPositionMs = savedPosition
        lastBufferedGrowthAtMs = System.currentTimeMillis()
        lastBufferedPositionMs = -1L
        // 位置被重置了就跳回去（差 2 秒以上才跳，避免正常播放时抖动）
        if (savedPosition > 0 &&
            abs(player.currentPosition - savedPosition) > 2_000
        ) {
            player.seekTo(savedIndex, savedPosition)
        }
        player.setPlaybackSpeed(savedSpeed)
        player.volume = if (wasMuted) 0f else 1f
        player.playWhenReady = wasPlaying
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        decoderNote = note
        CrashLog.appendNote(
            context,
            "解码阶段切换为 $stage pos=$savedPosition " +
                "uri=${(overrideItem ?: request.queue
                    .getOrNull(player.currentMediaItemIndex))?.uriString}",
        )
    }

    /** 自动模式下往下一阶段切（先音频软解，再全软解）；切不了返回 false。 */
    fun fallbackToNextStage(trigger: DecoderTrigger): Boolean {
        if (store.settings.decoderChoice != DecoderChoice.AUTO) return false
        val next = nextDecoderStage(decoderStage) ?: return false
        val note = when (next) {
            DecoderStage.FFMPEG_AUDIO -> "已切换音频软解"
            DecoderStage.FFMPEG_ALL -> "已切换全软解"
            else -> null
        }
        CrashLog.appendNote(context, "自动切软解 trigger=$trigger from=$decoderStage")
        applyDecoderStage(next, note)
        return true
    }

    fun setMuted(value: Boolean) {
        muted = value
        player.volume = if (value) 0f else 1f
        store.updateSettings { it.copy(lastMuted = value) }
    }

    // 起播成功（首帧/就绪）：记住这个视频能播的解码阶段，下次直接用；
    // 起播耗时每视频只记一行，不刷屏。
    fun onStartSuccess(firstFrame: Boolean) {
        val item = overrideItem
            ?: request.queue.getOrNull(player.currentMediaItemIndex) ?: return
        if (store.settings.decoderChoice == DecoderChoice.AUTO) {
            store.rememberDecodeStage(item.id, decoderStage.name)
        }
        if (startLoggedIds.add(item.id)) {
            val elapsed = SystemClock.elapsedRealtime() - startMarkMs
            val sourceText = when (decoderStartSource) {
                DecoderStartSource.REMEMBERED -> "记忆命中"
                DecoderStartSource.PROBE -> "探测到难解音轨直切音频软解"
                DecoderStartSource.MANUAL -> "手动解码设置"
                DecoderStartSource.DEFAULT -> "自动从头试"
            }
            CrashLog.appendNote(
                context,
                "起播耗时 ${elapsed} 毫秒（${if (firstFrame) "首帧" else "就绪"}）" +
                    "阶段=${decoderStageLabel(decoderStage)} $sourceText " +
                    "标题=${item.title}",
            )
        }
    }

    // 起播前限时探测音轨：最多等 250 毫秒，超时/失败按原路径立刻起播。
    // 只有自动模式、没记忆命中、本地文件才探测，其余已在上面直接 prepare。
    LaunchedEffect(player) {
        if (playerPrepared) return@LaunchedEffect
        val item = startItemForDecode
        if (item != null) {
            val mime = withTimeoutOrNull(250) {
                withContext(Dispatchers.IO) { probeAudioMime(item) }
            }
            if (audioMimeNeedsSoftDecode(mime) &&
                decoderStage == DecoderStage.AUTO &&
                store.settings.decoderChoice == DecoderChoice.AUTO
            ) {
                decoderStartSource = DecoderStartSource.PROBE
                applyDecoderStage(DecoderStage.FFMPEG_AUDIO, null)
            }
        }
        if (!exiting) {
            runCatching { player.prepare() }
            playerPrepared = true
        }
    }

    // 外挂字幕起播后异步挂载：等画面出来再找、再挂，不挡起播。
    LaunchedEffect(currentItem?.id) {
        val item = currentItem ?: return@LaunchedEffect
        if (item.id in subtitleAttachedIds || retryAttempt > 0) {
            return@LaunchedEffect
        }
        var waitedMs = 0
        while (player.playbackState != Player.STATE_READY && waitedMs < 15_000) {
            delay(250)
            waitedMs += 250
        }
        if (player.playbackState != Player.STATE_READY) return@LaunchedEffect
        delay(600)
        val subtitleUri = withContext(Dispatchers.IO) {
            subtitleFinder.find(item)
        }
        subtitleAttachedIds += item.id
        if (subtitleUri == null || externalSubtitleUri != null) {
            return@LaunchedEffect
        }
        val index = player.currentMediaItemIndex
        val stillSame = (overrideItem ?: request.queue.getOrNull(index))
            ?.id == item.id
        if (!stillSame) return@LaunchedEffect
        val pos = player.currentPosition.coerceAtLeast(0L)
        val wasPlaying = player.playWhenReady
        runCatching {
            player.replaceMediaItem(index, buildMediaItem(item, subtitleUri))
            if (abs(player.currentPosition - pos) > 1_500) {
                player.seekTo(index, pos)
            }
            player.playWhenReady = wasPlaying
        }
    }

    // 播放状态监听
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (isBuffering) {
                    if (bufferingSinceMs == 0L) {
                        bufferingSinceMs = System.currentTimeMillis()
                    }
                } else {
                    bufferingSinceMs = 0L
                    loadTimedOut = false
                }
                if (state == Player.STATE_READY) onStartSuccess(firstFrame = false)
                if (state == Player.STATE_ENDED) {
                    saveCurrentProgress(forcePersist = true)
                    isPlaying = false
                    controlsVisible = true
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val settings = store.settings
                val newIndex = player.currentMediaItemIndex
                if (overrideItem == null && newIndex != currentIndex) {
                    savePerVideo(request.queue.getOrNull(currentIndex))
                    currentIndex = newIndex
                    abLoop = AbLoop()
                    externalSubtitleUri = null
                    lastProgressAtMs = System.currentTimeMillis()
                    lastProgressPositionMs = -1L
                    lastBufferedGrowthAtMs = System.currentTimeMillis()
                    lastBufferedPositionMs = -1L
                    startMarkMs = SystemClock.elapsedRealtime()
                    // 秒播：新视频有记忆阶段就直接用；没有才把全软解降回
                    // 音频软解给硬解机会，并异步探测音轨（难解直切音频软解）
                    val nextItem = request.queue.getOrNull(newIndex)
                    val decision = decideInitialDecoderStage(
                        choice = settings.decoderChoice,
                        rememberedStageName = nextItem?.let {
                            store.rememberedDecodeStage(it.id)
                        },
                        probedAudioMime = null,
                    )
                    decoderStartSource = decision.source
                    val targetStage = if (
                        decision.source == DecoderStartSource.REMEMBERED ||
                        decision.source == DecoderStartSource.MANUAL
                    ) {
                        decision.stage
                    } else {
                        stageForNextItem(decoderStage)
                    }
                    if (targetStage != decoderStage) {
                        applyDecoderStage(targetStage, null)
                    }
                    if (nextItem != null &&
                        decision.source == DecoderStartSource.DEFAULT &&
                        decoderStage == DecoderStage.AUTO
                    ) {
                        scope.launch {
                            val mime = withTimeoutOrNull(250) {
                                withContext(Dispatchers.IO) {
                                    probeAudioMime(nextItem)
                                }
                            }
                            val stillSame = request.queue
                                .getOrNull(player.currentMediaItemIndex)
                                ?.id == nextItem.id
                            if (stillSame &&
                                audioMimeNeedsSoftDecode(mime) &&
                                decoderStage == DecoderStage.AUTO &&
                                player.playbackState == Player.STATE_BUFFERING
                            ) {
                                decoderStartSource = DecoderStartSource.PROBE
                                applyDecoderStage(
                                    DecoderStage.FFMPEG_AUDIO, null
                                )
                            }
                        }
                    }
                    restorePerVideo(request.queue.getOrNull(newIndex))
                    if (sessionOrientationMode == OrientationMode.AUTO) {
                        val ni = request.queue.getOrNull(newIndex)
                        if (ni != null) axis = axisForVideo(ni.width, ni.height)
                    }
                    positionMs = 0L
                    errorMessage = null
                    // 切到下一个视频时，按设置决定是否静音开始
                    if (settings.defaultMute && !muted) setMuted(true)
                    // 续播下一个视频的进度（自动连播时也生效）
                    val item = request.queue.getOrNull(newIndex)
                    if (item != null && settings.rememberProgress &&
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                    ) {
                        val saved = savedProgressFor(item)
                        if (saved != null) {
                            val resume = resumePosition(saved.first, saved.second)
                            if (resume > 0) player.seekTo(resume)
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                bufferingSinceMs = 0L
                CrashLog.appendNote(
                    context,
                    "播放出错 code=${error.errorCode} ${error.errorCodeName} " +
                        "uri=${request.queue.getOrNull(player.currentMediaItemIndex)?.uriString} " +
                        "path=${request.queue.getOrNull(player.currentMediaItemIndex)?.filePath}",
                )
                // 自动模式：先切软解再试（不支持的音轨/视频轨编码
                // 是播不了和一直转圈的头号原因），切完还不行才报错给用户
                if (fallbackToNextStage(DecoderTrigger.ERROR)) {
                    player.prepare()
                    player.playWhenReady = true
                    return
                }
                errorMessage = when {
                    isNetworkUrl(
                        overrideItem?.uriString
                            ?: request.queue
                                .getOrNull(player.currentMediaItemIndex)
                                ?.uriString ?: ""
                    ) -> "这个网络地址打不开（${error.errorCodeName}）。" +
                        "检查一下地址和网络，或者换个地址试试。"
                    store.settings.decoderChoice == DecoderChoice.HARDWARE ->
                        "这个视频硬解播不了（${error.errorCodeName}）。" +
                            "到设置里把解码方式改成「自动」再试，或者点重试。"
                    else -> "这个视频播不了（${error.errorCodeName}）。" +
                        "可以点重试换个方式打开，或者播下一个。"
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                tracksVersion++
                // 记录轨道编码，方便排查"播不了"到底是哪条轨的问题
                val summary = tracks.groups.joinToString("; ") { group ->
                    val formats = (0 until group.length).joinToString(",") { i ->
                        val f = group.getTrackFormat(i)
                        "${f.sampleMimeType ?: f.codecs ?: "?"}:" +
                            if (group.isTrackSupported(i)) "ok" else "不支持"
                    }
                    "type=${group.type}[$formats]"
                }
                if (summary != lastTrackSummary) {
                    lastTrackSummary = summary
                    CrashLog.appendNote(context, "轨道：$summary stage=$decoderStage")
                }
                // 有音轨但全部不支持（如 AC3/DTS 系统解不了）：
                // 不等转圈超时，立刻切音频软解
                val audioGroups = tracks.groups.filter {
                    it.type == C.TRACK_TYPE_AUDIO && it.length > 0
                }
                val videoGroups = tracks.groups.filter {
                    it.type == C.TRACK_TYPE_VIDEO && it.length > 0
                }
                val audioUnsupported = audioGroups.isNotEmpty() &&
                    audioGroups.none { g ->
                        (0 until g.length).any { g.isTrackSupported(it) }
                    }
                val videoUnsupported = videoGroups.isNotEmpty() &&
                    videoGroups.none { g ->
                        (0 until g.length).any { g.isTrackSupported(it) }
                    }
                if (store.settings.decoderChoice == DecoderChoice.AUTO &&
                    decoderStage == DecoderStage.AUTO &&
                    (audioUnsupported || videoUnsupported)
                ) {
                    if (videoUnsupported) {
                        applyDecoderStage(
                            DecoderStage.FFMPEG_ALL, "已切换全软解"
                        )
                    } else {
                        fallbackToNextStage(DecoderTrigger.UNSUPPORTED_TRACK)
                    }
                }
            }

            override fun onRenderedFirstFrame() {
                onStartSuccess(firstFrame = true)
            }

            override fun onAudioSessionIdChanged(sessionId: Int) {
                audioSessionId = sessionId
                VideoEq.applySaved(context, sessionId)
            }
        }
        player.addListener(listener)
        // 本地文件可能在监听注册前就加载完了，状态变化会错过：
        // 注册后立刻同步一次真实状态，轮询里也会持续同步，
        // 避免已经在播了还一直显示转圈（v1.0.1 真机问题之一）。
        isPlaying = player.isPlaying
        isBuffering = player.playbackState == Player.STATE_BUFFERING
        if (isBuffering && bufferingSinceMs == 0L) {
            bufferingSinceMs = System.currentTimeMillis()
        }
        onDispose { player.removeListener(listener) }
    }

    // 循环 / 自动下一个
    LaunchedEffect(loopMode, settings.autoNext) {
        player.repeatMode = when (loopMode) {
            LoopMode.OFF -> Player.REPEAT_MODE_OFF
            LoopMode.SINGLE -> Player.REPEAT_MODE_ONE
            LoopMode.LIST -> Player.REPEAT_MODE_ALL
        }
        player.pauseAtEndOfMediaItems =
            loopMode == LoopMode.OFF && !settings.autoNext
    }

    // 画质滤镜已删：明确不挂任何视频滤镜，旧设置值不残留生效
    LaunchedEffect(player) {
        runCatching { player.setVideoEffects(emptyList()) }
    }

    // 解码方式设置变化（在播放页改了立刻生效）。
    // 首次进入不触发：起播阶段可能来自记忆/探测，不能被这里打回自动。
    var seenDecoderChoice by remember(request) {
        mutableStateOf(settings.decoderChoice)
    }
    LaunchedEffect(settings.decoderChoice) {
        if (settings.decoderChoice == seenDecoderChoice) {
            return@LaunchedEffect
        }
        seenDecoderChoice = settings.decoderChoice
        val target = initialDecoderStage(settings.decoderChoice)
        decoderStartSource = DecoderStartSource.MANUAL
        if (target != decoderStage) {
            applyDecoderStage(target, "已切换${decoderStageLabel(target)}")
        }
    }

    // 解码提示小字：显示几秒自动消失，不打扰
    LaunchedEffect(decoderNote) {
        if (decoderNote != null) {
            delay(4_000)
            decoderNote = null
        }
    }

    // 倍速/画面比例/亮度变化时记住（每视频）
    LaunchedEffect(speed, aspectMode, currentBrightness, currentItem?.id) {
        delay(600)
        val now = Triple(speed, aspectMode, currentBrightness)
        if (now != perVideoSnapshot) {
            savePerVideo(currentItem)
            perVideoSnapshot = now
        }
    }

    // 书签随当前视频加载
    LaunchedEffect(currentItem?.id) {
        bookmarks = currentItem?.let { BookmarkStore.load(context, it.id) }
            ?: emptyList()
    }

    // 开播时恢复每视频亮度
    LaunchedEffect(Unit) {
        startPerVideo.brightness?.let { b ->
            currentBrightness = b
            val attrs = activity.window.attributes
            attrs.screenBrightness = b
            activity.window.attributes = attrs
        }
        perVideoSnapshot = Triple(speed, aspectMode, currentBrightness)
    }

    // 时钟/电量/剩余时间角落小字
    LaunchedEffect(settings.showClockBattery, durationMs) {
        if (!settings.showClockBattery) {
            clockBatteryText = ""
            return@LaunchedEffect
        }
        while (true) {
            val cal = Calendar.getInstance()
            val battery = runCatching {
                val intent = context.registerReceiver(
                    null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                )
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (level >= 0 && scale > 0) level * 100 / scale else -1
            }.getOrDefault(-1)
            val remaining = (durationMs - positionMs).coerceAtLeast(0L)
            clockBatteryText = formatClockBattery(
                cal.get(Calendar.HOUR_OF_DAY),
                cal.get(Calendar.MINUTE),
                battery,
                remaining,
            )
            delay(1_000)
        }
    }

    // 小窗参数：播放中 + 开关打开时，API 31+ 按 Home 自动进小窗
    LaunchedEffect(settings.pipEnabled, isPlaying, currentItem?.id) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                activity.setPictureInPictureParams(
                    pipParams(
                        currentItem?.width ?: 16,
                        currentItem?.height ?: 9,
                        autoEnter = settings.pipEnabled && isPlaying && !exiting,
                    )
                )
            }
        }
    }

    // 位置刷新 + 定时存进度
    LaunchedEffect(player) {
        var tick = 0
        while (true) {
            if (!scrubbing) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                val d = player.duration
                durationMs = if (d == C.TIME_UNSET) 0L else d.coerceAtLeast(0L)
            }
            // 状态以播放器真实状态为准，防止错过状态回调后界面假死在转圈
            isPlaying = player.isPlaying
            val buffering = player.playbackState == Player.STATE_BUFFERING
            if (buffering && !isBuffering) {
                bufferingSinceMs = System.currentTimeMillis()
            }
            if (!buffering) {
                bufferingSinceMs = 0L
                loadTimedOut = false
            }
            isBuffering = buffering
            // 缓冲看门狗：本地约 2.8 秒/网络 12 秒，位置和已缓冲位置
            // 都没进展才切下一阶段；已缓冲还在涨就不误切
            val nowMs = System.currentTimeMillis()
            val posNow = player.currentPosition
            if (posNow != lastProgressPositionMs) {
                lastProgressPositionMs = posNow
                lastProgressAtMs = nowMs
            }
            val bufferedNow = player.bufferedPosition
            if (bufferedNow > lastBufferedPositionMs + 250) {
                lastBufferedPositionMs = bufferedNow
                lastBufferedGrowthAtMs = nowMs
            } else if (bufferedNow < lastBufferedPositionMs - 1_000) {
                // 跳进度后缓冲位置回落，重新记
                lastBufferedPositionMs = bufferedNow
                lastBufferedGrowthAtMs = nowMs
            }
            if (!buffering) {
                lastProgressAtMs = nowMs
                lastBufferedGrowthAtMs = nowMs
            }
            if (buffering && player.playWhenReady && errorMessage == null &&
                watchdogShouldFallback(
                    stage = decoderStage,
                    msSincePositionProgress = nowMs - lastProgressAtMs,
                    msSinceBufferedGrowth = nowMs - lastBufferedGrowthAtMs,
                    isNetwork = isNetworkUrl(
                        (overrideItem ?: request.queue
                            .getOrNull(player.currentMediaItemIndex))
                            ?.uriString ?: ""
                    ),
                )
            ) {
                fallbackToNextStage(DecoderTrigger.BUFFERING_TIMEOUT)
            }
            if (buffering && bufferingTimedOut(bufferingSinceMs, nowMs)) {
                loadTimedOut = true
                controlsVisible = true
            }
            // AB 循环：播到 B 点跳回 A 点
            if (player.isPlaying) {
                abLoop.loopBackTarget(posNow)?.let { target ->
                    player.seekTo(target)
                    positionMs = target
                    lastProgressPositionMs = target
                    lastProgressAtMs = nowMs
                }
            }
            // 小窗状态同步（进小窗后隐藏控制层）
            val pipNow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                activity.isInPictureInPictureMode
            if (pipNow != isPip) {
                isPip = pipNow
                if (pipNow) controlsVisible = false
            }
            tick++
            if (tick % 8 == 0 && player.isPlaying) saveCurrentProgress()
            delay(250)
        }
    }

    // 控制栏自动隐藏
    LaunchedEffect(controlsVisible, isPlaying, locked, scrubbing) {
        // 拖进度期间不自动隐藏，松手后 scrubbing 变化重启计时
        if (controlsVisible && isPlaying && !locked && !scrubbing) {
            delay(3500)
            controlsVisible = false
        }
    }

    // 指示器自动消失
    LaunchedEffect(indicator) {
        if (indicator != null) {
            delay(900)
            indicator = null
        }
    }

    // 定时关闭
    LaunchedEffect(sleepDeadline) {
        if (sleepDeadline <= 0L) {
            sleepLabel = ""
            return@LaunchedEffect
        }
        while (true) {
            val remain = sleepRemainingMs(sleepDeadline, System.currentTimeMillis())
            if (remain <= 0) {
                player.pause()
                sleepDeadline = 0L
                sleepLabel = ""
                controlsVisible = true
                indicator = Indicator.Text("定时关闭，已暂停")
                break
            }
            val mins = (remain / 60_000).toInt()
            val secs = ((remain % 60_000) / 1000).toInt()
            sleepLabel = if (mins > 0) "${mins}分${secs}秒后关闭" else "${secs}秒后关闭"
            delay(1000)
        }
    }

    // 横竖屏：自动模式按视频宽高定方向，竖屏/横屏设置锁定方向；
    // 旋转按钮随时切换；自动模式下把手机转到另一个方向并停住也会跟着转。
    // 退出播放页恢复原来的方向。
    LaunchedEffect(axis, sessionOrientationMode) {
        activity.requestedOrientation = when (sessionOrientationMode) {
            // 锁定：固定方向，传感器不抢
            OrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            OrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            OrientationMode.AUTO -> when (axis) {
                ScreenAxis.LANDSCAPE ->
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                ScreenAxis.PORTRAIT ->
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    val axisState = androidx.compose.runtime.rememberUpdatedState(axis)
    val manualRotateState = androidx.compose.runtime.rememberUpdatedState(lastManualRotateMs)
    DisposableEffect(sessionOrientationMode) {
        if (sessionOrientationMode != OrientationMode.AUTO) {
            onDispose { }
        } else {
            val enteredAt = System.currentTimeMillis()
            var candidate: ScreenAxis? = null
            var candidateSince = 0L
            val listener = object : OrientationEventListener(activity) {
                override fun onOrientationChanged(degrees: Int) {
                    val now = System.currentTimeMillis()
                    // 刚进来/刚手动旋转时不抢方向，避免和用户意图打架
                    if (now - enteredAt < 2500) return
                    if (now - manualRotateState.value < 2500) return
                    val target = axisForDeviceDegrees(degrees) ?: run {
                        candidate = null
                        return
                    }
                    if (target == axisState.value) {
                        candidate = null
                        return
                    }
                    if (candidate != target) {
                        candidate = target
                        candidateSince = now
                    } else if (now - candidateSince > 600) {
                        axis = target
                        candidate = null
                    }
                }
            }
            if (listener.canDetectOrientation()) listener.enable()
            onDispose { listener.disable() }
        }
    }

    // 全屏沉浸 + 播放时常亮；退出恢复亮度
    DisposableEffect(Unit) {
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            val attrs = window.attributes
            attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = attrs
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // 离开播放页：存进度、释放播放器
    DisposableEffect(player) {
        onDispose {
            saveCurrentProgress(forcePersist = true)
            savePerVideo(
                overrideItem ?: request.queue
                    .getOrNull(player.currentMediaItemIndex)
            )
            cancelBgNotification(context)
            VideoEq.release()
            runCatching { decoderManager?.detach() }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    activity.setPictureInPictureParams(
                        pipParams(16, 9, autoEnter = false)
                    )
                }
            }
            player.release()
        }
    }

    // 切后台处理：小窗 / 后台听声 / 暂停。
    // 说明：MainActivity 没改 onUserLeaveHint，这里用生命周期回调 +
    // API 31+ 的 setAutoEnterEnabled 实现按 Home 进小窗；
    // 老系统在 onPause 时尝试手动进小窗。
    val lifecycleOwner = activity as? LifecycleOwner
    val stateForLifecycle = rememberUpdatedState(
        Triple(settings.pipEnabled, settings.bgAudioEnabled, expectExternalUi)
    )
    DisposableEffect(lifecycleOwner, player) {
        val owner = lifecycleOwner ?: return@DisposableEffect onDispose { }
        val observer = LifecycleEventObserver { _, event ->
            val (pipOn, bgAudioOn, externalUi) = stateForLifecycle.value
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    if (pipOn && player.isPlaying && !exiting &&
                        !externalUi && !activity.isFinishing &&
                        Build.VERSION.SDK_INT in
                        Build.VERSION_CODES.O until Build.VERSION_CODES.S &&
                        !activity.isInPictureInPictureMode
                    ) {
                        enterPip(
                            activity,
                            currentItem?.width ?: 16,
                            currentItem?.height ?: 9,
                        )
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    val inPip = Build.VERSION.SDK_INT >=
                        Build.VERSION_CODES.O &&
                        activity.isInPictureInPictureMode
                    when {
                        inPip -> Unit // 小窗里继续播
                        bgAudioOn && player.playWhenReady && !exiting -> {
                            // 后台听声：关视频轨省电，声音继续
                            player.trackSelectionParameters =
                                player.trackSelectionParameters.buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                                    .build()
                            showBgNotification(context, currentItem?.title ?: "随播")
                        }
                        !externalUi -> {
                            player.pause()
                            saveCurrentProgress(forcePersist = true)
                        }
                    }
                }
                Lifecycle.Event.ON_START -> {
                    // 回前台：恢复视频轨、撤掉后台通知
                    if (player.trackSelectionParameters
                            .disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)
                    ) {
                        player.trackSelectionParameters =
                            player.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                                .build()
                    }
                    cancelBgNotification(context)
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    // 加载失败/太久时重试：先切下一阶段软解；已经全软解了就换打开路径
    // （文件路径 <-> 系统媒体地址）并去掉外挂字幕，排除字幕拖死视频
    fun retryPlayback() {
        retryAttempt++
        errorMessage = null
        loadTimedOut = false
        bufferingSinceMs = System.currentTimeMillis()
        lastProgressAtMs = System.currentTimeMillis()
        if (fallbackToNextStage(DecoderTrigger.ERROR)) {
            player.prepare()
            player.play()
            controlsVisible = true
            return
        }
        val pos = player.currentPosition.coerceAtLeast(0L)
        val override = overrideItem
        if (override != null) {
            player.setMediaItem(buildMediaItem(override, null), pos)
        } else {
            val items = request.queue.map { item ->
                buildMediaItem(
                    item,
                    subtitleUri = null,
                    useAlternateUri = retryAttempt % 2 == 1,
                )
            }
            player.setMediaItems(items, currentIndex, pos)
        }
        player.prepare()
        player.play()
        controlsVisible = true
    }


    // 截图：藏起控制层后截 PlayerView 区域，存相册
    fun takeScreenshot() {
        val view = playerViewRef ?: return
        val wasVisible = controlsVisible
        controlsVisible = false
        scope.launch {
            delay(180)
            val width = view.width
            val height = view.height
            if (width <= 0 || height <= 0) {
                controlsVisible = wasVisible
                return@launch
            }
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val location = IntArray(2)
            view.getLocationInWindow(location)
            val rect = android.graphics.Rect(
                location[0], location[1],
                location[0] + width, location[1] + height,
            )
            val done = { success: Boolean ->
                controlsVisible = wasVisible
                val saved = success &&
                    saveFrameToGallery(context, bitmap, currentItem?.title ?: "")
                Toast.makeText(
                    context,
                    if (saved) "已保存到相册 Pictures/随播" else "截图失败",
                    Toast.LENGTH_SHORT,
                ).show()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    PixelCopy.request(
                        activity.window, rect, bitmap,
                        { result -> done(result == PixelCopy.SUCCESS) },
                        Handler(Looper.getMainLooper()),
                    )
                }.onFailure { done(false) }
            } else {
                done(false)
            }
        }
    }

    // 网络地址直接播放：替换当前播放内容
    fun playNetworkUrl(url: String) {
        val item = buildNetworkPlayRequest(url).queue.first()
        saveCurrentProgress()
        overrideItem = item
        abLoop = AbLoop()
        externalSubtitleUri = null
        errorMessage = null
        loadTimedOut = false
        lastProgressAtMs = System.currentTimeMillis()
        lastProgressPositionMs = -1L
        lastBufferedGrowthAtMs = System.currentTimeMillis()
        lastBufferedPositionMs = -1L
        startMarkMs = SystemClock.elapsedRealtime()
        decoderStartSource = DecoderStartSource.DEFAULT
        player.setMediaItem(buildMediaItem(item, null))
        player.setPlaybackSpeed(speed)
        player.prepare()
        player.play()
        controlsVisible = true
        indicator = Indicator.Text("正在打开网络视频")
    }

    val subtitlePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        expectExternal(false)
        if (uri != null && currentItem != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val pos = player.currentPosition
            val wasPlaying = player.isPlaying
            externalSubtitleUri = uri
            player.replaceMediaItem(
                player.currentMediaItemIndex, buildMediaItem(currentItem, uri)
            )
            player.seekTo(player.currentMediaItemIndex, pos)
            player.playWhenReady = wasPlaying
            // 手动选了字幕就打开字幕开关
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
            if (!settings.subtitleEnabled) {
                store.updateSettings { it.copy(subtitleEnabled = true) }
            }
            indicator = Indicator.Text("字幕已加载")
        }
    }

    fun exitPlayer() {
        exiting = true
        saveCurrentProgress(forcePersist = true)
        savePerVideo(currentItem)
        onExit()
    }

    val anyMenuOpen = showSpeedDialog || showCustomSpeed || showTimerDialog ||
        showSubtitleDialog || showMoreDialog ||
        showTracksDialog || showAbBookmarkDialog ||
        showEqDialog || showNetworkDialog ||
        showDecoderDialog || showCastDialog ||
        showExtractDialog || renameTarget != null

    fun closeAllMenus() {
        showSpeedDialog = false
        showCustomSpeed = false
        showTimerDialog = false
        showSubtitleDialog = false
        showMoreDialog = false
        showTracksDialog = false
        showAbBookmarkDialog = false
        showEqDialog = false
        showNetworkDialog = false
        showDecoderDialog = false
        showCastDialog = false
        showExtractDialog = false
        renameTarget = null
    }

    // 返回键：先关菜单；锁屏防误触时先亮解锁提示，再按才退出播放
    BackHandler {
        when (playerBackAction(anyMenuOpen, locked, unlockHintShown)) {
            PlayerBackAction.CLOSE_MENU -> closeAllMenus()
            PlayerBackAction.SHOW_UNLOCK_HINT -> {
                unlockHintShown = true
                controlsVisible = true
                indicator = Indicator.Text("已锁定防误触，再按返回退出播放")
            }
            PlayerBackAction.EXIT -> exitPlayer()
        }
    }

    // 动效时长：核心几处（控制栏/提示），尊重系统动画缩放，0 时无动画
    val animScale = remember { animatorScale(context) }
    val controlsAnimMs = scaledAnimMs(260, animScale)
    val indicatorAnimMs = scaledAnimMs(180, animScale)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setBackgroundColor(AndroidColor.BLACK)
                    playerViewRef = this
                }
            },
            update = { view ->
                playerViewRef = view
                view.resizeMode = when (aspectMode) {
                    AspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    AspectMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    AspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                }
                view.subtitleView?.visibility = android.view.View.VISIBLE
                // 字幕样式：颜色/描边/背景/底部位置/字号，设置变了立刻生效
                view.subtitleView?.apply {
                    setStyle(
                        CaptionStyleCompat(
                            settings.subtitleColorArgb.toInt(),
                            if (settings.subtitleBackground) {
                                AndroidColor.argb(153, 0, 0, 0)
                            } else {
                                AndroidColor.TRANSPARENT
                            },
                            AndroidColor.TRANSPARENT,
                            if (settings.subtitleOutline) {
                                CaptionStyleCompat.EDGE_TYPE_OUTLINE
                            } else {
                                CaptionStyleCompat.EDGE_TYPE_NONE
                            },
                            AndroidColor.BLACK,
                            null,
                        )
                    )
                    setApplyEmbeddedStyles(false)
                    setApplyEmbeddedFontSizes(false)
                    setFixedTextSize(
                        TypedValue.COMPLEX_UNIT_SP,
                        settings.subtitleFontSp.toFloat(),
                    )
                    setBottomPaddingFraction(settings.subtitleBottomPct / 100f)
                }
            },
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoomScale
                scaleY = zoomScale
                translationX = zoomOffset.x
                translationY = zoomOffset.y
            },
        )

        // 手势层
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(
                    locked, isPip, settings.gesturesEnabled,
                    settings.doubleTapStepSec, settings.gestureSensitivity,
                    settings.longPressSpeed,
                ) {
                    var lastTapTime = 0L
                    var lastTapX = 0f
                    awaitEachGesture {
                        if (isPip) {
                            // 小窗里不处理手势，交给系统
                            awaitFirstDown(requireUnconsumed = false)
                            return@awaitEachGesture
                        }
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downTime = System.currentTimeMillis()
                        val startPos = down.position
                        var dragKind = DragKind.NONE
                        var totalDx = 0f
                        var totalDy = 0f
                        var longPressBoost = false
                        var seekStartPos = player.currentPosition
                        var seekTarget = seekStartPos
                        var startBrightness = run {
                            val b = activity.window.attributes.screenBrightness
                            if (b < 0f) 0.5f else b
                        }
                        var startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                            .coerceAtLeast(1)
                        var upTime = 0L
                        var cancelled = false
                        var pinching = false
                        var pinchStartDistance = 0f
                        var pinchStartScale = 1f
                        var pinchLastCentroid = Offset.Zero

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            // 双指捏合缩放 + 双指拖动平移（锁定时不用）
                            val pressed = event.changes.filter { it.pressed }
                            if (!locked && pressed.size >= 2) {
                                val a = pressed[0].position
                                val b = pressed[1].position
                                val distance = (a - b).getDistance()
                                val centroid = Offset(
                                    (a.x + b.x) / 2f, (a.y + b.y) / 2f
                                )
                                if (!pinching) {
                                    pinching = true
                                    pinchStartDistance = distance.coerceAtLeast(1f)
                                    pinchStartScale = zoomScale
                                    pinchLastCentroid = centroid
                                    // 捏合接管：取消单指拖动/长按倍速
                                    dragKind = DragKind.NONE
                                    if (longPressBoost) {
                                        longPressBoost = false
                                        player.setPlaybackSpeed(speed)
                                    }
                                    indicator = null
                                } else {
                                    zoomScale = pinchZoomScale(
                                        pinchStartScale,
                                        distance / pinchStartDistance,
                                    )
                                    val moved = centroid - pinchLastCentroid
                                    pinchLastCentroid = centroid
                                    zoomOffset = Offset(
                                        clampZoomOffset(
                                            zoomOffset.x + moved.x,
                                            zoomScale, size.width,
                                        ),
                                        clampZoomOffset(
                                            zoomOffset.y + moved.y,
                                            zoomScale, size.height,
                                        ),
                                    )
                                    if (zoomScale <= 1.01f) zoomOffset = Offset.Zero
                                }
                                continue
                            }
                            if (pinching) {
                                // 双指抬起一根：这轮手势结束，不触发点按/拖动
                                if (pressed.isEmpty()) break
                                continue
                            }
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: break
                            if (!change.pressed) {
                                upTime = System.currentTimeMillis()
                                break
                            }
                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y
                            val heldMs = System.currentTimeMillis() - downTime

                            if (!locked && zoomScale > 1.01f &&
                                (abs(totalDx) > 12f || abs(totalDy) > 12f)
                            ) {
                                // 已放大：单指拖动只平移画面，不调亮度/音量/进度
                                zoomOffset = Offset(
                                    clampZoomOffset(
                                        zoomOffset.x + delta.x,
                                        zoomScale, size.width,
                                    ),
                                    clampZoomOffset(
                                        zoomOffset.y + delta.y,
                                        zoomScale, size.height,
                                    ),
                                )
                                continue
                            }
                            if (settings.gesturesEnabled && !locked) {
                                if (dragKind == DragKind.NONE &&
                                    (abs(totalDx) > 24f || abs(totalDy) > 24f)
                                ) {
                                    dragKind = dragKind(
                                        totalDx, totalDy,
                                        startPos.x / size.width.coerceAtLeast(1),
                                        24f,
                                    )
                                    seekStartPos = player.currentPosition
                                    startBrightness = run {
                                        val b = activity.window.attributes.screenBrightness
                                        if (b < 0f) 0.5f else b
                                    }
                                    startVolume = audioManager
                                        .getStreamVolume(AudioManager.STREAM_MUSIC)
                                }
                                when (dragKind) {
                                    DragKind.SEEK -> {
                                        seekTarget = seekTargetAfterGesture(
                                            startPositionMs = seekStartPos,
                                            totalDxPx = totalDx,
                                            widthPx = size.width,
                                            durationMs = if (
                                                player.duration == C.TIME_UNSET
                                            ) 0 else player.duration,
                                            sensitivity =
                                                settings.gestureSensitivity,
                                        )
                                        indicator = Indicator.Seek(seekTarget, player.duration)
                                    }
                                    DragKind.BRIGHTNESS -> {
                                        val value = brightnessAfterGesture(
                                            startBrightness = startBrightness,
                                            totalDyPx = totalDy,
                                            heightPx = size.height,
                                            sensitivity =
                                                settings.gestureSensitivity,
                                        )
                                        val attrs = activity.window.attributes
                                        attrs.screenBrightness = value
                                        activity.window.attributes = attrs
                                        currentBrightness = value
                                        indicator = Indicator.Brightness((value * 100).toInt())
                                    }
                                    DragKind.VOLUME -> {
                                        val fraction = -gestureFraction(
                                            totalDy, size.height,
                                            settings.gestureSensitivity,
                                        )
                                        val target = volumeAfterGesture(
                                            startVolume = startVolume,
                                            totalDyPx = totalDy,
                                            heightPx = size.height,
                                            maxVolume = maxVolume,
                                            sensitivity =
                                                settings.gestureSensitivity,
                                        )
                                        // 静音时上滑音量：先取消静音，再调音量
                                        if (muted && fraction > 0.02f) {
                                            setMuted(false)
                                        }
                                        audioManager.setStreamVolume(
                                            AudioManager.STREAM_MUSIC, target, 0
                                        )
                                        if (target == 0 && !muted) {
                                            // 滑到 0 视为静音，图标同步
                                            muted = true
                                            player.volume = 0f
                                            store.updateSettings { it.copy(lastMuted = true) }
                                        }
                                        indicator = Indicator.Volume(
                                            if (muted) 0 else target * 100 / maxVolume
                                        )
                                    }
                                    DragKind.NONE -> {
                                        if (!longPressBoost && heldMs > 450 &&
                                            abs(totalDx) < 24f && abs(totalDy) < 24f
                                        ) {
                                            longPressBoost = true
                                            player.setPlaybackSpeed(
                                                longPressSpeedValue(
                                                    settings.longPressSpeed
                                                )
                                            )
                                            indicator = Indicator.Text(
                                                longPressSpeedLabel(
                                                    settings.longPressSpeed
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (longPressBoost) {
                            player.setPlaybackSpeed(speed)
                            indicator = null
                        }
                        if (cancelled || pinching) return@awaitEachGesture

                        if (dragKind == DragKind.SEEK) {
                            player.seekTo(seekTarget)
                            positionMs = seekTarget
                            indicator = null
                            return@awaitEachGesture
                        }
                        if (dragKind != DragKind.NONE) {
                            indicator = null
                            return@awaitEachGesture
                        }

                        // 点按
                        val pressMs = upTime - downTime
                        if (pressMs > 450) return@awaitEachGesture // 长按已处理
                        val now = System.currentTimeMillis()
                        val xFraction = startPos.x / size.width.coerceAtLeast(1)
                        val isDoubleTap = settings.gesturesEnabled && !locked &&
                            now - lastTapTime < 300 &&
                            abs(startPos.x - lastTapX) < size.width * 0.4f
                        if (isDoubleTap) {
                            when (doubleTapAction(xFraction, zoomScale > 1.01f)) {
                                DoubleTapAction.RESET_ZOOM -> {
                                    zoomScale = 1f
                                    zoomOffset = Offset.Zero
                                    lastTapTime = 0L
                                    return@awaitEachGesture
                                }
                                DoubleTapAction.ZOOM_IN -> {
                                    zoomScale = 2f
                                    zoomOffset = Offset(
                                        clampZoomOffset(
                                            (0.5f - xFraction) * size.width,
                                            zoomScale, size.width,
                                        ),
                                        0f,
                                    )
                                    lastTapTime = 0L
                                    return@awaitEachGesture
                                }
                                DoubleTapAction.SEEK -> Unit
                            }
                            val deltaMs = doubleTapSeekMs(xFraction, settings.doubleTapStepSec)
                            val target = (player.currentPosition + deltaMs)
                                .coerceIn(0L, player.duration.coerceAtLeast(0L))
                            player.seekTo(target)
                            positionMs = target
                            indicator = Indicator.Text(
                                if (deltaMs > 0) "快进 ${settings.doubleTapStepSec} 秒"
                                else "快退 ${settings.doubleTapStepSec} 秒"
                            )
                            lastTapTime = 0L
                        } else {
                            lastTapTime = now
                            lastTapX = startPos.x
                            controlsVisible = !controlsVisible
                        }
                    }
                }
        )

        if (isBuffering && errorMessage == null && !loadTimedOut) {
            LoadingIndicator(
                modifier = Modifier.align(Alignment.Center).size(56.dp),
                color = Color.White,
            )
        }

        AnimatedVisibility(
            visible = indicator != null,
            modifier = Modifier.align(Alignment.Center),
            enter = fadeIn(tween(indicatorAnimMs, easing = ExpressiveEasing)) +
                slideInVertically(
                    tween(indicatorAnimMs, easing = ExpressiveEasing)
                ) { it / 3 },
            exit = fadeOut(tween(indicatorAnimMs, easing = ExpressiveEasing)),
        ) {
            indicator?.let { ind -> IndicatorView(ind) }
        }

        // 解码切换小字提示（几秒自动消失）
        decoderNote?.let { note ->
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 72.dp),
                shape = RoundedCornerShape(14.dp),
                color = Color.Black.copy(alpha = 0.55f),
                contentColor = Color.White,
            ) {
                Text(
                    note,
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        // 时钟/电量/剩余时间（角落小字）
        if (settings.showClockBattery && clockBatteryText.isNotEmpty() && !isPip) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 16.dp, top = 72.dp),
                shape = RoundedCornerShape(14.dp),
                color = Color.Black.copy(alpha = 0.45f),
                contentColor = Color.White,
            ) {
                Text(
                    clockBatteryText,
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        // AB 循环状态
        if (abLoop.aMs != null && !isPip) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = 132.dp),
                shape = RoundedCornerShape(14.dp),
                color = Color.Black.copy(alpha = 0.55f),
                contentColor = Color.White,
            ) {
                Text(
                    abLoop.label(),
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        if (loadTimedOut && errorMessage == null) {
            Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "加载太久了，可能是这个文件比较特殊。",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "点重试换个方式打开，还不行把设置 → 关于 → 崩溃日志发给我看看。",
                    color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { retryPlayback() }) {
                        Text("重试", color = Color.White)
                    }
                    TextButton(onClick = onExit) { Text("返回", color = Color.White) }
                }
            }
        }

        if (errorMessage != null) {
            Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    errorMessage!!,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { retryPlayback() }) {
                        Text("重试", color = Color.White)
                    }
                    TextButton(onClick = onExit) { Text("返回", color = Color.White) }
                    if (currentIndex < request.queue.lastIndex) {
                        TextButton(onClick = {
                            errorMessage = null
                            player.seekToNextMediaItem()
                            player.play()
                        }) { Text("播下一个", color = Color.White) }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible && !isPip,
            enter = fadeIn(tween(controlsAnimMs, easing = ExpressiveEasing)) +
                slideInVertically(
                    tween(controlsAnimMs, easing = ExpressiveEasing)
                ) { it / 24 },
            exit = fadeOut(tween(controlsAnimMs, easing = ExpressiveEasing)) +
                slideOutVertically(
                    tween(controlsAnimMs, easing = ExpressiveEasing)
                ) { it / 24 },
        ) {
            PlayerControlsOverlay(
                title = currentItem?.title ?: "",
                isPlaying = isPlaying,
                positionMs = if (scrubbing) {
                    (scrubFraction * durationMs).toLong()
                } else positionMs,
                durationMs = durationMs,
                speed = speed,
                muted = muted,
                locked = locked,
                loopMode = loopMode,
                aspectMode = aspectMode,
                sleepLabel = sleepLabel,
                isFavorite = currentItem != null && store.isFavorite(currentItem.id),
                hasPrevious = overrideItem == null && currentIndex > 0,
                hasNext = overrideItem == null &&
                    currentIndex < request.queue.lastIndex,
                onBack = { exitPlayer() },
                orientationMode = sessionOrientationMode,
                seekPreviewBitmap = if (scrubbing) seekPreviewBitmap else null,
                scrubPlayer = if (scrubbing && scrubLiveReady) scrubPlayer else null,
                seekPreviewTimeMs = if (scrubbing) {
                    (scrubFraction * durationMs).toLong()
                } else {
                    null
                },
                onMoreClick = { showMoreDialog = true },
                onScreenshotClick = if (settings.screenshotEnabled) {
                    { takeScreenshot() }
                } else {
                    null
                },
                onPlayPause = {
                    if (player.isPlaying) {
                        player.pause()
                        saveCurrentProgress(forcePersist = true)
                    } else {
                        if (player.playbackState == Player.STATE_ENDED) {
                            player.seekTo(0L)
                        }
                        player.play()
                    }
                    controlsVisible = true
                },
                onPrevious = {
                    if (player.currentPosition > 3000) player.seekTo(0L)
                    else player.seekToPreviousMediaItem()
                },
                onNext = { player.seekToNextMediaItem() },
                onToggleMute = {
                    val next = !muted
                    setMuted(next)
                    indicator = Indicator.Text(if (next) "已静音" else "已取消静音")
                    controlsVisible = true
                },
                onSpeedClick = { showSpeedDialog = true },
                onLoopClick = {
                    loopMode = when (loopMode) {
                        LoopMode.OFF -> LoopMode.SINGLE
                        LoopMode.SINGLE -> LoopMode.LIST
                        LoopMode.LIST -> LoopMode.OFF
                    }
                    indicator = Indicator.Text(
                        when (loopMode) {
                            LoopMode.OFF -> "不循环"
                            LoopMode.SINGLE -> "单曲循环"
                            LoopMode.LIST -> "列表循环"
                        }
                    )
                },
                onAspectClick = {
                    // 右下角按钮只在完整/铺满之间切换，拉伸在更多菜单里
                    aspectMode = if (aspectMode == AspectMode.ZOOM) {
                        AspectMode.FIT
                    } else {
                        AspectMode.ZOOM
                    }
                    indicator = Indicator.Text(
                        if (aspectMode == AspectMode.ZOOM) "铺满屏幕" else "完整显示"
                    )
                    controlsVisible = true
                },
                onSubtitleClick = { showSubtitleDialog = true },
                onTimerClick = { showTimerDialog = true },
                onToggleLock = {
                    locked = !locked
                    unlockHintShown = false
                    indicator = Indicator.Text(
                        if (locked) "已锁定防误触" else "已解锁"
                    )
                    controlsVisible = true
                },
                onToggleFavorite = {
                    currentItem?.let { store.toggleFavorite(it) }
                },
                // 方向按钮：点一下直接循环自动→竖屏锁定→横屏锁定，不弹弹窗
                onRotate = {
                    val mode = nextOrientationMode(sessionOrientationMode)
                    sessionOrientationMode = mode
                    axis = axisForMode(
                        mode,
                        currentItem?.width ?: 0,
                        currentItem?.height ?: 0,
                    )
                    lastManualRotateMs = System.currentTimeMillis()
                    indicator = Indicator.Text(orientationLockShortLabel(mode))
                    controlsVisible = true
                },
                onScrubStart = { fraction ->
                    scrubbing = true
                    scrubFraction = fraction
                },
                onScrub = { fraction -> scrubFraction = fraction },
                onScrubEnd = { fraction ->
                    scrubbing = false
                    if (durationMs > 0) {
                        val target = (fraction * durationMs).toLong()
                        player.seekTo(target)
                        positionMs = target
                    }
                    controlsVisible = true
                },
            )
        }

        if (showSpeedDialog) {
            SpeedDialog(
                speed = speed,
                onSelect = { v ->
                    speed = v
                    player.setPlaybackSpeed(speed)
                    showSpeedDialog = false
                },
                onDismiss = { showSpeedDialog = false },
            )
        }
        if (showCustomSpeed) {
            CustomNumberDialog(
                title = "自定义倍速",
                initial = speed,
                min = 0.5f,
                max = 3.0f,
                unit = "x",
                onConfirm = { v ->
                    speed = clampSpeed(v)
                    player.setPlaybackSpeed(speed)
                    showCustomSpeed = false
                    indicator = Indicator.Text(formatSpeed(speed))
                },
                onDismiss = { showCustomSpeed = false },
            )
        }

        if (showTimerDialog) {
            SleepDialog(
                deadlineMs = sleepDeadline,
                showAfterCurrent = false,
                extraMinutes = listOf(90),
                initialCustomMinutes = 30,
                onSelect = { minutes, _ ->
                    sleepDeadline = sleepDeadline(minutes, System.currentTimeMillis())
                    showTimerDialog = false
                    indicator = Indicator.Text(
                        if (minutes == 0) "已取消定时" else "$minutes 分钟后关闭"
                    )
                },
                onDismiss = { showTimerDialog = false },
            )
        }
        if (showSubtitleDialog) {
            AlertDialog(
                onDismissRequest = { showSubtitleDialog = false },
                title = { Text("字幕") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("显示字幕", Modifier.weight(1f))
                            Switch(
                                checked = settings.subtitleEnabled,
                                onCheckedChange = { on ->
                                    store.updateSettings { it.copy(subtitleEnabled = on) }
                                    player.trackSelectionParameters =
                                        player.trackSelectionParameters.buildUpon()
                                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on)
                                            .build()
                                },
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "字号 ${settings.subtitleFontSp}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Slider(
                            value = settings.subtitleFontSp.toFloat(),
                            onValueChange = { v ->
                                store.updateSettings {
                                    it.copy(subtitleFontSp = v.toInt().coerceIn(12, 30))
                                }
                            },
                            valueRange = 12f..30f,
                            steps = 17,
                        )
                        SubtitleStyleControls(store)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = {
                            showSubtitleDialog = false
                            showTracksDialog = true
                        }) { Text("选择字幕轨 / 音轨") }
                        Text(
                            "同名的字幕文件会自动加载，也可以手动选一个。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        showSubtitleDialog = false
                        expectExternal(true)
                        runCatching {
                            subtitlePicker.launch(
                                arrayOf(
                                    "application/x-subrip", "text/vtt", "text/x-ssa",
                                    "application/octet-stream", "*/*",
                                )
                            )
                        }
                    }) { Text("选择字幕文件") }
                },
                dismissButton = {
                    TextButton(onClick = { showSubtitleDialog = false }) { Text("关闭") }
                },
            )
        }
        // ---- 更多菜单 ----
        if (showMoreDialog) {
            val moreItems = mutableListOf<Triple<String, String, () -> Unit>>(
                Triple("音轨与字幕", "") {
                    showMoreDialog = false
                    showTracksDialog = true
                },
                Triple(
                    "字幕设置",
                    if (settings.subtitleEnabled) "开" else "关",
                ) {
                    showMoreDialog = false
                    showSubtitleDialog = true
                },
                Triple(
                    "画面大小",
                    when (aspectMode) {
                        AspectMode.FIT -> "完整显示"
                        AspectMode.ZOOM -> "铺满屏幕"
                        AspectMode.STRETCH -> "拉伸画面"
                    },
                ) {
                    aspectMode = when (aspectMode) {
                        AspectMode.FIT -> AspectMode.ZOOM
                        AspectMode.ZOOM -> AspectMode.STRETCH
                        AspectMode.STRETCH -> AspectMode.FIT
                    }
                },
                Triple(
                    "循环播放",
                    when (loopMode) {
                        LoopMode.OFF -> "不循环"
                        LoopMode.SINGLE -> "单曲循环"
                        LoopMode.LIST -> "列表循环"
                    },
                ) {
                    loopMode = when (loopMode) {
                        LoopMode.OFF -> LoopMode.SINGLE
                        LoopMode.SINGLE -> LoopMode.LIST
                        LoopMode.LIST -> LoopMode.OFF
                    }
                },
                Triple("定时关闭", sleepLabel) {
                    showMoreDialog = false
                    showTimerDialog = true
                },
                Triple(
                    if (currentItem != null &&
                        store.isFavorite(currentItem.id)
                    ) "取消收藏" else "收藏",
                    "",
                ) {
                    currentItem?.let { store.toggleFavorite(it) }
                },
                Triple("锁定屏幕防误触", if (locked) "已锁定" else "") {
                    showMoreDialog = false
                    locked = true
                    unlockHintShown = false
                    controlsVisible = true
                    indicator = Indicator.Text("已锁定防误触")
                },
                Triple("投屏到电视", "") {
                    showMoreDialog = false
                    showCastDialog = true
                },
                Triple("提取音频", "") {
                    showMoreDialog = false
                    showExtractDialog = true
                },
                Triple(
                    "AB 循环与书签",
                    if (abLoop.active) abLoop.label()
                    else if (bookmarks.isNotEmpty()) "${bookmarks.size} 个书签" else "",
                ) {
                    showMoreDialog = false
                    showAbBookmarkDialog = true
                },
                Triple("均衡器", "") {
                    showMoreDialog = false
                    showEqDialog = true
                },
                Triple(
                    "解码方式",
                    when (settings.decoderChoice) {
                        DecoderChoice.AUTO -> "自动 · ${decoderStageLabel(decoderStage)}"
                        DecoderChoice.HARDWARE -> "只用硬解"
                        DecoderChoice.SOFTWARE -> "只用软解"
                    },
                ) {
                    showMoreDialog = false
                    showDecoderDialog = true
                },
                Triple("播放网络地址", "") {
                    showMoreDialog = false
                    showNetworkDialog = true
                },
            )
            if (settings.pipEnabled) {
                moreItems += Triple("小窗播放", "") {
                    showMoreDialog = false
                    if (!enterPip(
                            activity,
                            currentItem?.width ?: 16,
                            currentItem?.height ?: 9,
                        )
                    ) {
                        indicator = Indicator.Text("这台设备不支持小窗")
                    }
                }
            }
            if (settings.screenshotEnabled) {
                moreItems += Triple("截图存相册", "") {
                    showMoreDialog = false
                    takeScreenshot()
                }
            }
            MoreMenuDialog(
                items = moreItems,
                onDismiss = { showMoreDialog = false },
            )
        }

        if (showDecoderDialog) {
            ChoiceDialog(
                title = "解码方式",
                options = listOf("自动（推荐）", "只用硬解", "只用软解"),
                selectedIndex = when (settings.decoderChoice) {
                    DecoderChoice.AUTO -> 0
                    DecoderChoice.HARDWARE -> 1
                    DecoderChoice.SOFTWARE -> 2
                },
                onSelect = { idx ->
                    store.updateSettings {
                        it.copy(
                            decoderChoice = when (idx) {
                                1 -> DecoderChoice.HARDWARE
                                2 -> DecoderChoice.SOFTWARE
                                else -> DecoderChoice.AUTO
                            }
                        )
                    }
                    showDecoderDialog = false
                },
                onDismiss = { showDecoderDialog = false },
            )
        }

        // ---- 音轨 / 字幕轨 ----
        if (showTracksDialog) {
            // tracksVersion 变化（轨道变化）时重新读取轨道列表
            val tracksSnapshot = tracksVersion
            @Suppress("UNUSED_VARIABLE") val unusedSnapshot = tracksSnapshot
            val tracks = player.currentTracks
            val audioOptions = tracks.groups
                .filter { it.type == C.TRACK_TYPE_AUDIO }
                .flatMap { group ->
                    (0 until group.length).map { i -> group to i }
                }
            val textOptions = tracks.groups
                .filter { it.type == C.TRACK_TYPE_TEXT }
                .flatMap { group ->
                    (0 until group.length).map { i -> group to i }
                }
            val textDisabled = player.trackSelectionParameters
                .disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
            AlertDialog(
                onDismissRequest = { showTracksDialog = false },
                title = { Text("音轨与字幕") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            "音轨",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (audioOptions.isEmpty()) {
                            Text(
                                "没有音轨",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        audioOptions.forEachIndexed { index, (group, i) ->
                            val format = group.getTrackFormat(i)
                            val label = audioTrackLabel(
                                index, format.language, format.label,
                                format.sampleMimeType, format.channelCount,
                            ) + if (!group.isTrackSupported(i)) {
                                "（当前解码不支持）"
                            } else {
                                ""
                            }
                            TrackOptionRow(
                                label = label,
                                selected = group.isTrackSelected(i),
                            ) {
                                player.trackSelectionParameters =
                                    player.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(
                                            C.TRACK_TYPE_AUDIO, false
                                        )
                                        .setOverrideForType(
                                            TrackSelectionOverride(
                                                group.mediaTrackGroup, listOf(i)
                                            )
                                        )
                                        .build()
                                indicator = Indicator.Text("已切换音轨")
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "字幕轨",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        TrackOptionRow(
                            label = "关闭字幕",
                            selected = textDisabled,
                        ) {
                            player.trackSelectionParameters =
                                player.trackSelectionParameters.buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                    .build()
                            store.updateSettings {
                                it.copy(subtitleEnabled = false)
                            }
                        }
                        if (textOptions.isEmpty()) {
                            Text(
                                "这个视频没有内嵌字幕，可以在字幕菜单里选外挂字幕文件。",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        textOptions.forEachIndexed { index, (group, i) ->
                            val format = group.getTrackFormat(i)
                            val label = subtitleTrackLabel(
                                index, format.language, format.label,
                                format.sampleMimeType,
                            )
                            TrackOptionRow(
                                label = label,
                                selected = !textDisabled &&
                                    group.isTrackSelected(i),
                            ) {
                                player.trackSelectionParameters =
                                    player.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(
                                            C.TRACK_TYPE_TEXT, false
                                        )
                                        .setOverrideForType(
                                            TrackSelectionOverride(
                                                group.mediaTrackGroup, listOf(i)
                                            )
                                        )
                                        .build()
                                store.updateSettings {
                                    it.copy(subtitleEnabled = true)
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showTracksDialog = false }) {
                        Text("关闭")
                    }
                },
            )
        }

        // ---- AB 循环与书签 ----
        if (showAbBookmarkDialog) {
            AlertDialog(
                onDismissRequest = { showAbBookmarkDialog = false },
                title = { Text("AB 循环与书签") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            "当前 ${formatDuration(positionMs)} · ${abLoop.label()}",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                abLoop = abLoop.setA(player.currentPosition)
                                indicator = Indicator.Text(
                                    "A 点 ${formatDuration(abLoop.aMs ?: 0)}"
                                )
                            }) { Text("设 A 点") }
                            TextButton(onClick = {
                                val before = abLoop
                                abLoop = abLoop.setB(player.currentPosition)
                                indicator = Indicator.Text(
                                    if (abLoop.active) {
                                        "AB 循环开始"
                                    } else if (before.aMs == null) {
                                        "先设 A 点"
                                    } else {
                                        "B 点要比 A 点晚一点"
                                    }
                                )
                            }) { Text("设 B 点") }
                            TextButton(
                                onClick = { abLoop = AbLoop() },
                                enabled = abLoop.aMs != null,
                            ) { Text("取消 AB") }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "书签",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            TextButton(onClick = {
                                val item = currentItem ?: return@TextButton
                                val pos = player.currentPosition
                                val bookmark = VideoBookmark(
                                    id = "${System.currentTimeMillis()}_$pos",
                                    positionMs = pos,
                                    name = formatDuration(pos),
                                    createdAt = System.currentTimeMillis(),
                                )
                                bookmarks = addBookmark(bookmarks, bookmark)
                                BookmarkStore.save(context, item.id, bookmarks)
                                indicator = Indicator.Text("已打标记")
                            }) { Text("在当前时间打标记") }
                        }
                        if (bookmarks.isEmpty()) {
                            Text(
                                "还没有书签，看到重要位置打个标记，下次一键跳过去。",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        bookmarks.forEach { bookmark ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        player.seekTo(bookmark.positionMs)
                                        positionMs = bookmark.positionMs
                                        player.play()
                                        showAbBookmarkDialog = false
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    AppIcons.Bookmark,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(bookmark.name)
                                    Text(
                                        formatDuration(bookmark.positionMs),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = {
                                    renameText = bookmark.name
                                    renameTarget = bookmark
                                }) { Text("改名") }
                                TextButton(onClick = {
                                    val item = currentItem
                                    bookmarks = removeBookmark(
                                        bookmarks, bookmark.id
                                    )
                                    if (item != null) {
                                        BookmarkStore.save(
                                            context, item.id, bookmarks
                                        )
                                    }
                                }) { Text("删除") }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showAbBookmarkDialog = false }) {
                        Text("关闭")
                    }
                },
            )
        }

        renameTarget?.let { target ->
            AlertDialog(
                onDismissRequest = { renameTarget = null },
                title = { Text("书签改名") },
                text = {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val item = currentItem
                        bookmarks = renameBookmark(
                            bookmarks, target.id,
                            renameText.ifBlank { target.name },
                        )
                        if (item != null) {
                            BookmarkStore.save(context, item.id, bookmarks)
                        }
                        renameTarget = null
                    }) { Text("确定") }
                },
                dismissButton = {
                    TextButton(onClick = { renameTarget = null }) {
                        Text("取消")
                    }
                },
            )
        }

        if (showEqDialog) {
            VideoEqualizerDialog(
                sessionId = if (audioSessionId != 0) {
                    audioSessionId
                } else {
                    player.audioSessionId
                },
                onDismiss = { showEqDialog = false },
            )
        }

        if (showNetworkDialog) {
            NetworkPlayDialog(
                onDismiss = { showNetworkDialog = false },
                onPlay = { url ->
                    showNetworkDialog = false
                    playNetworkUrl(url)
                },
            )
        }

        if (showCastDialog) {
            val item = currentItem
            if (item != null) {
                CastDialog(
                    queue = listOf(item),
                    startIndex = 0,
                    onDismiss = { showCastDialog = false },
                )
            } else {
                showCastDialog = false
            }
        }

        if (showExtractDialog) {
            val item = currentItem
            if (item != null) {
                ExtractAudioDialog(
                    item = item,
                    onDismiss = { showExtractDialog = false },
                )
            } else {
                showExtractDialog = false
            }
        }
    }
}

sealed interface Indicator {
    data class Text(val text: String) : Indicator
    data class Seek(val targetMs: Long, val durationMs: Long) : Indicator
    data class Brightness(val percent: Int) : Indicator
    data class Volume(val percent: Int) : Indicator
}

@Composable
private fun TrackOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        if (selected) {
            Icon(
                AppIcons.Check,
                contentDescription = "已选",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun IndicatorView(indicator: Indicator, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = Color.Black.copy(alpha = 0.62f),
        contentColor = Color.White,
    ) {
        when (indicator) {
            is Indicator.Text -> Text(
                indicator.text,
                Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            is Indicator.Seek -> Text(
                "${formatDuration(indicator.targetMs)} / ${formatDuration(indicator.durationMs)}",
                Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            is Indicator.Brightness -> LevelIndicator(
                icon = AppIcons.Brightness, label = "亮度", percent = indicator.percent,
            )
            is Indicator.Volume -> LevelIndicator(
                icon = if (indicator.percent == 0) AppIcons.VolumeMute else AppIcons.Volume,
                label = if (indicator.percent == 0) "静音" else "音量",
                percent = indicator.percent,
            )
        }
    }
}

@Composable
private fun LevelIndicator(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    percent: Int,
) {
    Row(
        Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = label, tint = Color.White)
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .width(110.dp)
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.3f))
        ) {
            Box(
                Modifier
                    .fillMaxWidth(percent.coerceIn(0, 100) / 100f)
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White)
            )
        }
        Spacer(Modifier.width(10.dp))
        Text("$percent%", style = MaterialTheme.typography.labelLarge)
    }
}


/** 播放页「更多」：分组网格（图标+短名+当前值），常用在前，不一长列。 */
@Composable
fun MoreMenuDialog(
    items: List<Triple<String, String, () -> Unit>>,
    onDismiss: () -> Unit,
) {
    fun shortName(label: String) = when (label) {
        "音轨与字幕" -> "音轨字幕"
        "画面大小" -> "画面"
        "循环播放" -> "循环"
        "定时关闭" -> "定时"
        "锁定屏幕防误触" -> "锁定"
        "投屏到电视" -> "投屏"
        "AB 循环与书签" -> "AB循环"
        "播放网络地址" -> "网络地址"
        "小窗播放" -> "小窗"
        "截图存相册" -> "截图"
        else -> label
    }
    fun iconOf(label: String) = when (label) {
        "音轨与字幕" -> AppIcons.Volume
        "字幕设置" -> AppIcons.Subtitles
        "画面大小" -> AppIcons.Aspect
        "循环播放" -> AppIcons.Repeat
        "定时关闭" -> AppIcons.Timer
        "收藏", "取消收藏" -> AppIcons.Heart
        "锁定屏幕防误触" -> AppIcons.Lock
        "投屏到电视" -> AppIcons.Radar
        "提取音频" -> AppIcons.MusicNote
        "AB 循环与书签" -> AppIcons.Bookmark
        "均衡器" -> AppIcons.Sort
        "解码方式" -> AppIcons.Code
        "播放网络地址" -> AppIcons.Link
        "小窗播放" -> AppIcons.TabsIcon
        "截图存相册" -> AppIcons.ImageIcon
        else -> AppIcons.Settings
    }
    val groups = listOf(
        "常用" to listOf("画面大小", "循环播放", "定时关闭", "收藏", "取消收藏", "锁定屏幕防误触"),
        "声音与字幕" to listOf("音轨与字幕", "字幕设置", "均衡器"),
        "工具" to listOf("投屏到电视", "提取音频", "AB 循环与书签", "解码方式", "播放网络地址", "小窗播放", "截图存相册"),
    )
    val maxTextHeight = (LocalConfiguration.current.screenHeightDp - 190)
        .coerceIn(180, 560).dp
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("更多") },
        text = {
            Column(
                Modifier
                    .heightIn(max = maxTextHeight)
                    .verticalScroll(rememberScrollState())
            ) {
                groups.forEach { (groupName, labels) ->
                    val groupItems = labels.mapNotNull { label ->
                        items.firstOrNull { it.first == label }
                    }
                    if (groupItems.isEmpty()) return@forEach
                    Text(
                        groupName,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        groupItems.forEach { (label, value, action) ->
                            Column(
                                Modifier
                                    .width(68.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { action() }
                                    .padding(vertical = 8.dp),
                                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = androidx.compose.ui.Alignment.Center,
                                ) {
                                    Icon(
                                        iconOf(label),
                                        contentDescription = label,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    shortName(label),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                )
                                if (value.isNotEmpty()) {
                                    Text(
                                        value,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun ChoiceDialog(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    onCustom: (() -> Unit)? = null,
    customLabel: String = "自定义…",
) {
    val maxTextHeight = (LocalConfiguration.current.screenHeightDp - 190)
        .coerceIn(180, 560).dp
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier
                    .heightIn(max = maxTextHeight)
                    .verticalScroll(rememberScrollState())
            ) {
                options.forEachIndexed { idx, label ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelect(idx) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, Modifier.weight(1f))
                        if (idx == selectedIndex) {
                            Icon(
                                AppIcons.Check,
                                contentDescription = "已选",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                if (onCustom != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onCustom() }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(customLabel, Modifier.weight(1f))
                        if (selectedIndex < 0) {
                            Icon(
                                AppIcons.Check,
                                contentDescription = "已选",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/**
 * 播放速度：常用一排预设 + 自定义折叠，和定时关闭一致，不一长列。
 */
@Composable
fun SpeedDialog(
    speed: Float,
    onSelect: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    var customOpen by remember {
        mutableStateOf(SPEED_STEPS.none { abs(it - speed) < 0.01f })
    }
    var customValue by remember { mutableFloatStateOf(clampSpeed(speed)) }
    val maxTextHeight = (LocalConfiguration.current.screenHeightDp - 190)
        .coerceIn(180, 560).dp
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("播放速度") },
        text = {
            Column(
                Modifier
                    .heightIn(max = maxTextHeight)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "常用",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SPEED_STEPS.forEach { step ->
                        val selected = abs(step - speed) < 0.01f
                        Surface(
                            modifier = Modifier
                                .height(44.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .clickable { onSelect(step) },
                            shape = RoundedCornerShape(22.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            contentColor = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        ) {
                            Box(
                                Modifier.padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    formatSpeed(step),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selected) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { customOpen = !customOpen }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("自定义", Modifier.weight(1f))
                    Text(
                        formatSpeed(customValue),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (customOpen) {
                    Slider(
                        value = customValue,
                        onValueChange = { customValue = clampSpeed(it) },
                        valueRange = 0.5f..3.0f,
                        steps = 49,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { onSelect(customValue) }) {
                            Text("就这么定")
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * 播放控制层（纯界面，截图检查也用它）。
 * 默认只露常用：播放暂停/进度/倍速/方向锁定/静音；
 * 不常用的（音轨/字幕/AB/书签/均衡器/投屏/截图/提取音频等）
 * 全收进右上角「菜单」（底栏不再放第二个菜单按钮）。锁定时只显示解锁按钮。
 */
@Composable
fun PlayerControlsOverlay(
    title: String,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    speed: Float,
    muted: Boolean,
    locked: Boolean,
    loopMode: LoopMode,
    aspectMode: AspectMode,
    sleepLabel: String,
    isFavorite: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleMute: () -> Unit,
    onSpeedClick: () -> Unit,
    onLoopClick: () -> Unit,
    onAspectClick: () -> Unit,
    onSubtitleClick: () -> Unit,
    onTimerClick: () -> Unit,
    onToggleLock: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRotate: () -> Unit,
    onScrubStart: (Float) -> Unit,
    onScrub: (Float) -> Unit,
    onScrubEnd: (Float) -> Unit,
    onMoreClick: (() -> Unit)? = null,
    onScreenshotClick: (() -> Unit)? = null,
    orientationMode: OrientationMode = OrientationMode.AUTO,
    seekPreviewBitmap: Bitmap? = null,
    seekPreviewTimeMs: Long? = null,
    scrubPlayer: ExoPlayer? = null,
) {
    if (locked) {
        Box(Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 20.dp)
                    .size(56.dp)
                    .clickable { onToggleLock() },
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.55f),
                contentColor = Color.White,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(AppIcons.Unlock, contentDescription = "解锁")
                }
            }
        }
        return
    }

    val fraction = progressFraction(positionMs, durationMs)
    var sliderFraction by remember { mutableFloatStateOf(fraction) }
    var scrubbingLocal by remember { mutableStateOf(false) }
    // 手抖平滑：小幅抖动不改时间，明显移动才跟，时间不来回跳
    val scrubSmoother = remember { ScrubSmoother() }
    LaunchedEffect(fraction) {
        if (!scrubbingLocal) sliderFraction = fraction
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏：只留返回、标题、菜单
        Row(
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)
                    )
                )
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(AppIcons.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text(
                title,
                Modifier.weight(1f),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (sleepLabel.isNotEmpty()) {
                Text(
                    sleepLabel,
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.width(4.dp))
            }
            if (onMoreClick != null) {
                IconButton(onClick = onMoreClick) {
                    Icon(
                        AppIcons.MoreVert,
                        contentDescription = "菜单",
                        tint = Color.White,
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))

        // 底栏：进度 + 常用按钮
        Column(
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))
                    )
                )
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // 拖动预览小图：跟手指位置走，取不到帧只显示时间
            if (scrubbingLocal && seekPreviewTimeMs != null) {
                Box(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier
                            .align(
                                BiasAlignment(
                                    (sliderFraction * 2f - 1f)
                                        .coerceIn(-0.82f, 0.82f),
                                    0f,
                                ),
                            )
                            .background(
                                Color.Black.copy(alpha = 0.75f),
                                RoundedCornerShape(12.dp),
                            )
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val preview = seekPreviewBitmap
                        if (scrubPlayer != null) {
                            // 第二解码器实时画面：拖到哪解到哪
                            AndroidView(
                                factory = { ctx ->
                                    TextureView(ctx).also { view ->
                                        scrubPlayer.setVideoTextureView(view)
                                    }
                                },
                                update = { view ->
                                    scrubPlayer.setVideoTextureView(view)
                                },
                                modifier = Modifier
                                    .size(width = 132.dp, height = 74.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                            Spacer(Modifier.height(4.dp))
                        } else if (preview != null) {
                            Image(
                                bitmap = preview.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier
                                    .size(width = 132.dp, height = 74.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop,
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        Text(
                            formatDuration(seekPreviewTimeMs),
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatDuration(positionMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                )
                Slider(
                    value = sliderFraction,
                    onValueChange = { v ->
                        if (!scrubbingLocal) {
                            scrubbingLocal = true
                            // 按下以落点为基准，之后拖动走平滑
                            val start = scrubSmoother.start(v)
                            sliderFraction = start
                            onScrubStart(start)
                            onScrub(start)
                        } else {
                            val smoothed = scrubSmoother.move(v)
                            sliderFraction = smoothed
                            onScrub(smoothed)
                        }
                    },
                    onValueChangeFinished = {
                        scrubbingLocal = false
                        scrubSmoother.reset()
                        // 松手跳平滑后的稳定位置，不吃最后一抖
                        onScrubEnd(sliderFraction)
                    },
                    valueRange = 0f..1f,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        // 已播段只留一小段不刺眼的柔蓝，其余控件都是暗色半透明
                        activeTrackColor = Color(0xFF7FA8D9),
                        inactiveTrackColor = Color.White.copy(alpha = 0.35f),
                    ),
                )
                Text(
                    formatDuration(durationMs),
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            val muteButton: @Composable () -> Unit = {
                PlayerPill(
                    text = if (muted) "已静音" else "静音",
                    icon = if (muted) AppIcons.VolumeMute else AppIcons.Volume,
                    highlighted = muted,
                    onClick = onToggleMute,
                )
            }
            val speedButton: @Composable () -> Unit = {
                PlayerPill(
                    text = formatSpeed(speed),
                    icon = AppIcons.Speed,
                    highlighted = speed != 1.0f,
                    onClick = onSpeedClick,
                )
            }
            val orientationButton: @Composable () -> Unit = {
                PlayerPill(
                    text = orientationLockShortLabel(orientationMode),
                    icon = when (orientationMode) {
                        OrientationMode.AUTO -> AppIcons.Rotate
                        OrientationMode.PORTRAIT -> AppIcons.PortraitLock
                        OrientationMode.LANDSCAPE -> AppIcons.LandscapeLock
                    },
                    highlighted = orientationMode != OrientationMode.AUTO,
                    onClick = onRotate,
                )
            }
            // 铺满/完整：右下角，和静音/倍速/方向同一套胶囊样式
            val aspectButton: @Composable () -> Unit = {
                PlayerPill(
                    text = if (aspectMode == AspectMode.ZOOM) "完整" else "铺满",
                    icon = if (aspectMode == AspectMode.ZOOM) {
                        AppIcons.FullscreenExit
                    } else {
                        AppIcons.Fullscreen
                    },
                    highlighted = aspectMode == AspectMode.ZOOM,
                    onClick = onAspectClick,
                )
            }
            val transportButtons: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onPrevious,
                        enabled = hasPrevious || positionMs > 3000,
                    ) {
                        Icon(
                            AppIcons.Previous,
                            contentDescription = "上一个",
                            tint = Color.White.copy(alpha = if (hasPrevious) 1f else 0.4f),
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    val playInteraction = remember { MutableInteractionSource() }
                    val playPressed by playInteraction.collectIsPressedAsState()
                    val playScale by animateFloatAsState(
                        targetValue = if (playPressed) 0.94f else 1f,
                        animationSpec = tween(120, easing = ExpressiveEasing),
                        label = "playPress",
                    )
                    Surface(
                        modifier = Modifier
                            .size(60.dp)
                            .graphicsLayer {
                                scaleX = playScale
                                scaleY = playScale
                            }
                            .clickable(
                                interactionSource = playInteraction,
                                indication = null,
                            ) { onPlayPause() },
                        shape = CircleShape,
                        // 暗色半透明 + 白图标，和其他控件统一，不再是刺眼的蓝圆块
                        color = Color.Black.copy(alpha = 0.55f),
                        contentColor = Color.White,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (isPlaying) AppIcons.Pause else AppIcons.Play,
                                contentDescription = if (isPlaying) "暂停" else "播放",
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                    IconButton(onClick = onNext, enabled = hasNext) {
                        Icon(
                            AppIcons.Next,
                            contentDescription = "下一个",
                            tint = Color.White.copy(alpha = if (hasNext) 1f else 0.4f),
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 600.dp) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        muteButton()
                        Spacer(Modifier.weight(1f))
                        transportButtons()
                        Spacer(Modifier.weight(1f))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            speedButton()
                            orientationButton()
                            aspectButton()
                        }
                    }
                } else {
                    // 竖屏：两行，不挤、不截断
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            muteButton()
                            Spacer(Modifier.weight(1f))
                            transportButtons()
                            Spacer(Modifier.weight(1f))
                            speedButton()
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            orientationButton()
                            Spacer(Modifier.weight(1f))
                            aspectButton()
                        }
                    }
                }
            }
        }
    }
}

/** 播放页小药丸按钮：图标 + 小字，按下轻微缩小（不放大图标）。 */
@Composable
private fun PlayerPill(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = tween(120, easing = ExpressiveEasing),
        label = "pillPress",
    )
    Surface(
        modifier = Modifier
            .height(44.dp)
            .widthIn(min = 104.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(22.dp))
            .clickable(interactionSource = interaction, indication = null) {
                onClick()
            },
        shape = RoundedCornerShape(22.dp),
        // 四个按钮同一底色透明度，状态只靠图标/文字和一圈白边区分
        color = Color.White.copy(alpha = 0.18f),
        contentColor = Color.White,
        border = if (highlighted) {
            BorderStroke(1.dp, Color.White.copy(alpha = 0.45f))
        } else {
            null
        },
    ) {
        AnimatedContent(
            targetState = text,
            transitionSpec = {
                (slideInHorizontally(tween(220, easing = ExpressiveEasing)) {
                    it / 2
                } + fadeIn(tween(220, easing = ExpressiveEasing))) togetherWith
                    (slideOutHorizontally(tween(180, easing = ExpressiveEasing)) {
                        -it / 2
                    } + fadeOut(tween(180, easing = ExpressiveEasing)))
            },
            label = "pillContent",
        ) { label ->
            Row(
                Modifier
                    .fillMaxHeight()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (icon != null) {
                    Icon(
                        icon,
                        contentDescription = label,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Suppress("unused")
private fun unusedOffset(o: Offset) = o

