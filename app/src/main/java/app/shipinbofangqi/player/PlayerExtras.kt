package app.shipinbofangqi.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Rational
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.tanh

/**
 * 播放器增强模块（v1.2.0）：纯逻辑 + 音频处理 + 设置组 UI + 网络播放入口。
 *
 * 纯逻辑部分（解码兜底决策、AB 循环、书签、每视频设置、延迟/滤镜换算、
 * 轨道命名、网络地址校验）不依赖 Android，PlayerLogicTest 直接覆盖。
 */

// ---------------------------------------------------------------------------
// 解码兜底决策
// ---------------------------------------------------------------------------

/**
 * 解码阶段：
 * - AUTO：硬解优先（DecoderMode.AUTO，系统解不了的编码由 FFmpeg 渲染器接，
 *   例如 AC3/EAC3/DTS 音轨——这是 v1.1.0 一直转圈最可能的根因）
 * - FFMPEG_AUDIO：音频强制 FFmpeg 软解，视频仍自动
 * - FFMPEG_ALL：音视频全 FFmpeg 软解
 * - FORCED_HARD / FORCED_SOFT：用户手动指定，不自动切换
 */
enum class DecoderStage { AUTO, FFMPEG_AUDIO, FFMPEG_ALL, FORCED_HARD, FORCED_SOFT }

enum class DecoderTrigger { ERROR, BUFFERING_TIMEOUT, UNSUPPORTED_TRACK }

fun initialDecoderStage(choice: DecoderChoice): DecoderStage = when (choice) {
    DecoderChoice.AUTO -> DecoderStage.AUTO
    DecoderChoice.HARDWARE -> DecoderStage.FORCED_HARD
    DecoderChoice.SOFTWARE -> DecoderStage.FORCED_SOFT
}

/** 自动模式下下一步切到哪；没有下一步（已全软解/手动模式）返回 null。 */
fun nextDecoderStage(stage: DecoderStage): DecoderStage? = when (stage) {
    DecoderStage.AUTO -> DecoderStage.FFMPEG_AUDIO
    DecoderStage.FFMPEG_AUDIO -> DecoderStage.FFMPEG_ALL
    else -> null
}

fun decoderStageLabel(stage: DecoderStage): String = when (stage) {
    DecoderStage.AUTO -> "自动解码"
    DecoderStage.FFMPEG_AUDIO -> "音频软解"
    DecoderStage.FFMPEG_ALL -> "全软解"
    DecoderStage.FORCED_HARD -> "硬解"
    DecoderStage.FORCED_SOFT -> "软解"
}

/**
 * 本地文件缓冲多久没进展就切软解（v1.3.0 收紧到约 2.8 秒，起播不干等）；
 * 网络流给更久（网络慢不等于解不了）。
 */
const val LOCAL_FALLBACK_BUFFERING_MS = 2_800L
const val NETWORK_FALLBACK_BUFFERING_MS = 12_000L

fun shouldFallbackOnBuffering(
    stage: DecoderStage,
    bufferingForMs: Long,
    isNetwork: Boolean,
): Boolean = watchdogShouldFallback(
    stage = stage,
    msSincePositionProgress = bufferingForMs,
    msSinceBufferedGrowth = Long.MAX_VALUE / 2,
    isNetwork = isNetwork,
)

/**
 * 缓冲看门狗：播放位置和已缓冲位置都长时间没进展才切下一阶段。
 * 已缓冲位置还在涨（说明在认真加载）就不切，避免误切。
 */
fun watchdogShouldFallback(
    stage: DecoderStage,
    msSincePositionProgress: Long,
    msSinceBufferedGrowth: Long,
    isNetwork: Boolean,
): Boolean {
    if (nextDecoderStage(stage) == null) return false
    val threshold =
        if (isNetwork) NETWORK_FALLBACK_BUFFERING_MS else LOCAL_FALLBACK_BUFFERING_MS
    return msSincePositionProgress >= threshold &&
        msSinceBufferedGrowth >= threshold
}

// ---- v1.3.0 秒播：起播解码阶段决策（记忆 > 探测，手动设置最高） ----

/** 系统多半解不了、要直接音频软解的音轨编码。 */
val AUDIO_SOFT_DECODE_MIMES = setOf(
    "audio/ac3", "audio/eac3", "audio/vnd.dts", "audio/vnd.dts.hd",
    "audio/dts", "audio/x-dts", "audio/vnd.dolby.mlp", "audio/true-hd",
)

fun audioMimeNeedsSoftDecode(mimeType: String?): Boolean =
    mimeType?.lowercase()?.trim() in AUDIO_SOFT_DECODE_MIMES

/** 记忆里存的阶段名 -> 阶段；只认自动模式的三个阶段，坏数据忽略。 */
fun parseRememberedStage(stageName: String?): DecoderStage? = when (stageName) {
    DecoderStage.AUTO.name -> DecoderStage.AUTO
    DecoderStage.FFMPEG_AUDIO.name -> DecoderStage.FFMPEG_AUDIO
    DecoderStage.FFMPEG_ALL.name -> DecoderStage.FFMPEG_ALL
    else -> null
}

enum class DecoderStartSource { MANUAL, REMEMBERED, PROBE, DEFAULT }

data class DecoderStartDecision(
    val stage: DecoderStage,
    val source: DecoderStartSource,
) {
    val rememberedHit: Boolean get() = source == DecoderStartSource.REMEMBERED
}

/**
 * 起播用哪个解码阶段：
 * 手动硬解/软解最高优先；自动模式下先用这个视频上次成功播起来的阶段
 * （记忆命中，不再试错等待）；没有记忆时看探测到的音轨编码，
 * AC3/EAC3/DTS 这类直接音频软解；都没有就从自动开始。
 */
fun decideInitialDecoderStage(
    choice: DecoderChoice,
    rememberedStageName: String?,
    probedAudioMime: String?,
): DecoderStartDecision {
    if (choice != DecoderChoice.AUTO) {
        return DecoderStartDecision(
            initialDecoderStage(choice), DecoderStartSource.MANUAL
        )
    }
    parseRememberedStage(rememberedStageName)?.let {
        return DecoderStartDecision(it, DecoderStartSource.REMEMBERED)
    }
    if (audioMimeNeedsSoftDecode(probedAudioMime)) {
        return DecoderStartDecision(
            DecoderStage.FFMPEG_AUDIO, DecoderStartSource.PROBE
        )
    }
    return DecoderStartDecision(DecoderStage.AUTO, DecoderStartSource.DEFAULT)
}

/** 起播缓冲参数：本地小缓冲秒播，网络大缓冲防卡。 */
data class LoadBufferParams(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
)

fun loadBufferParams(isNetwork: Boolean): LoadBufferParams =
    if (isNetwork) {
        LoadBufferParams(
            minBufferMs = 15_000,
            maxBufferMs = 50_000,
            bufferForPlaybackMs = 1_500,
            bufferForPlaybackAfterRebufferMs = 3_000,
        )
    } else {
        LoadBufferParams(
            minBufferMs = 2_500,
            maxBufferMs = 20_000,
            bufferForPlaybackMs = 400,
            bufferForPlaybackAfterRebufferMs = 1_000,
        )
    }

/** 切到下一个视频时，全软解先降回音频软解，给硬解一次机会（全软解费电）。 */
fun stageForNextItem(stage: DecoderStage): DecoderStage =
    if (stage == DecoderStage.FFMPEG_ALL) DecoderStage.FFMPEG_AUDIO else stage

// ---------------------------------------------------------------------------
// AB 循环
// ---------------------------------------------------------------------------

data class AbLoop(val aMs: Long? = null, val bMs: Long? = null) {
    val active: Boolean get() = aMs != null && bMs != null && bMs > aMs

    fun setA(positionMs: Long): AbLoop {
        val a = positionMs.coerceAtLeast(0L)
        // A 点设到 B 点后面时，旧 B 点作废，避免逻辑打架
        return AbLoop(aMs = a, bMs = bMs?.takeIf { it > a + MIN_AB_GAP_MS })
    }

    /** B 点必须比 A 点晚至少 0.5 秒，否则不接受（返回原样）。 */
    fun setB(positionMs: Long): AbLoop {
        val a = aMs ?: return this
        if (positionMs <= a + MIN_AB_GAP_MS) return this
        return copy(bMs = positionMs)
    }

    /** 播到 B 点（或越过）时返回要跳回的 A 点，否则 null。 */
    fun loopBackTarget(positionMs: Long): Long? =
        if (active && positionMs >= bMs!!) aMs else null

    fun label(): String = when {
        active -> "AB 循环 ${formatDuration(aMs!!)} → ${formatDuration(bMs!!)}"
        aMs != null -> "已设 A 点 ${formatDuration(aMs)}，再设 B 点"
        else -> "未设置"
    }

    companion object {
        const val MIN_AB_GAP_MS = 500L
    }
}

// ---------------------------------------------------------------------------
// 视频书签
// ---------------------------------------------------------------------------

data class VideoBookmark(
    val id: String,
    val positionMs: Long,
    val name: String,
    val createdAt: Long,
)

/** 加书签：按时间排序；1 秒内已有书签时替换它（改名/更新），不堆重复。 */
fun addBookmark(list: List<VideoBookmark>, bookmark: VideoBookmark): List<VideoBookmark> {
    val kept = list.filter { abs(it.positionMs - bookmark.positionMs) > 1_000L }
    return (kept + bookmark).sortedBy { it.positionMs }
}

fun removeBookmark(list: List<VideoBookmark>, id: String): List<VideoBookmark> =
    list.filter { it.id != id }

fun renameBookmark(list: List<VideoBookmark>, id: String, name: String): List<VideoBookmark> =
    list.map { if (it.id == id) it.copy(name = name.trim()) else it }

private fun escapeField(s: String): String =
    s.replace("%", "%25").replace("|", "%7C").replace("\n", "%0A").replace("\r", "%0D")

private fun unescapeField(s: String): String =
    s.replace("%0D", "\r").replace("%0A", "\n").replace("%7C", "|").replace("%25", "%")

/** 一行一条：位置|创建时间|id|名字。纯文本编码，不依赖 org.json，方便单测。 */
fun encodeBookmarks(list: List<VideoBookmark>): String =
    list.sortedBy { it.positionMs }.joinToString("\n") {
        "${it.positionMs}|${it.createdAt}|${escapeField(it.id)}|${escapeField(it.name)}"
    }

fun decodeBookmarks(text: String?): List<VideoBookmark> {
    if (text.isNullOrBlank()) return emptyList()
    return text.lines().mapNotNull { line ->
        val parts = line.split("|", limit = 4)
        if (parts.size < 4) return@mapNotNull null
        val pos = parts[0].toLongOrNull() ?: return@mapNotNull null
        VideoBookmark(
            id = unescapeField(parts[2]),
            positionMs = pos,
            name = unescapeField(parts[3]),
            createdAt = parts[1].toLongOrNull() ?: 0L,
        )
    }.sortedBy { it.positionMs }
}

/** 书签持久化：自己的 prefs 文件 "bookmarks"，key 是视频 id。 */
object BookmarkStore {
    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("bookmarks", Context.MODE_PRIVATE)

    fun load(context: Context, videoId: String): List<VideoBookmark> =
        decodeBookmarks(prefs(context).getString(videoId, null))

    fun save(context: Context, videoId: String, list: List<VideoBookmark>) {
        val p = prefs(context)
        if (list.isEmpty()) p.edit().remove(videoId).apply()
        else p.edit().putString(videoId, encodeBookmarks(list)).apply()
    }
}

// ---------------------------------------------------------------------------
// 记住每视频设置（亮度 / 倍速 / 画面比例）
// ---------------------------------------------------------------------------

data class PerVideoSetting(
    val brightness: Float? = null,   // 0.01..1，null=没记过
    val speed: Float? = null,
    val aspect: AspectMode? = null,
)

fun encodePerVideoSetting(s: PerVideoSetting): String = listOfNotNull(
    s.brightness?.let { "b=$it" },
    s.speed?.let { "s=$it" },
    s.aspect?.let { "a=${it.name}" },
).joinToString(";")

fun decodePerVideoSetting(text: String?): PerVideoSetting {
    if (text.isNullOrBlank()) return PerVideoSetting()
    var result = PerVideoSetting()
    for (part in text.split(";")) {
        val kv = part.split("=", limit = 2)
        if (kv.size != 2) continue
        result = when (kv[0]) {
            "b" -> result.copy(
                brightness = kv[1].toFloatOrNull()?.coerceIn(0.01f, 1f)
            )
            "s" -> result.copy(speed = kv[1].toFloatOrNull()?.let { clampSpeed(it) })
            "a" -> result.copy(
                aspect = AspectMode.entries.firstOrNull { it.name == kv[1] }
            )
            else -> result
        }
    }
    return result
}

object PerVideoStore {
    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("per_video", Context.MODE_PRIVATE)

    fun load(context: Context, videoId: String): PerVideoSetting =
        decodePerVideoSetting(prefs(context).getString(videoId, null))

    fun save(context: Context, videoId: String, setting: PerVideoSetting) {
        val encoded = encodePerVideoSetting(setting)
        val p = prefs(context)
        if (encoded.isEmpty()) p.edit().remove(videoId).apply()
        else p.edit().putString(videoId, encoded).apply()
    }
}

// ---------------------------------------------------------------------------
// 延迟 / 音量增强 / 滤镜换算
// ---------------------------------------------------------------------------

val AUDIO_DELAY_PRESETS = listOf(-500, -200, -100, 0, 100, 200, 500)
val SUBTITLE_DELAY_PRESETS = listOf(-2000, -1000, -500, 0, 500, 1000, 2000)
val VOLUME_BOOST_PRESETS = listOf(100, 125, 150, 175, 200)

fun clampAudioDelayMs(ms: Int): Int = ms.coerceIn(-5_000, 5_000)
fun clampSubtitleDelayMs(ms: Int): Int = ms.coerceIn(-10_000, 10_000)

/** 正数 = 声音/字幕晚一点出现；负数 = 早一点。 */
fun formatDelayMs(ms: Int, kind: String): String = when {
    ms == 0 -> "不延迟"
    ms > 0 -> "${kind}晚 $ms 毫秒"
    else -> "${kind}早 ${-ms} 毫秒"
}

fun gainForBoostPct(pct: Int): Float = pct.coerceIn(100, 200) / 100f

/** 超过 150% 容易破音，要提醒用户。 */
fun boostNeedsWarning(pct: Int): Boolean = pct > 150

/** 换算成 LoudnessEnhancer 的毫贝尔（仅供说明/对照，实际走音频处理增益）。 */
fun boostMillibels(pct: Int): Int {
    val gain = gainForBoostPct(pct)
    return if (gain <= 1f) 0 else (2000.0 * log10(gain.toDouble())).toInt()
}

data class FilterValues(val brightness: Int = 0, val contrast: Int = 0, val saturation: Int = 0) {
    val isNeutral: Boolean get() = brightness == 0 && contrast == 0 && saturation == 0
}

val FILTER_PRESETS: List<Pair<String, FilterValues>> = listOf(
    "原画" to FilterValues(0, 0, 0),
    "鲜艳" to FilterValues(0, 10, 35),
    "影院" to FilterValues(-5, 15, -10),
    "护眼" to FilterValues(-10, -5, -25),
    "柔和" to FilterValues(5, -10, -15),
)

fun filterPresetName(values: FilterValues): String? =
    FILTER_PRESETS.firstOrNull { it.second == values }?.first

/** 设置里的 -50..50 → media3-effect Brightness 的 -1..1（0=不变）。 */
fun brightnessEffectValue(v: Int): Float = v.coerceIn(-50, 50) / 100f

/** 设置里的 -50..50 → media3-effect Contrast 的 -1..1（0=不变）。 */
fun contrastEffectValue(v: Int): Float = v.coerceIn(-50, 50) / 100f

/** 设置里的 -100..100 → HslAdjustment 饱和度 -100..100（0=不变）。 */
fun saturationEffectValue(v: Int): Float = v.coerceIn(-100, 100).toFloat()

// ---------------------------------------------------------------------------
// 轨道命名
// ---------------------------------------------------------------------------

fun codecLabel(mimeType: String?): String = when (mimeType?.lowercase()) {
    "audio/ac3" -> "杜比 AC3"
    "audio/eac3", "audio/eac3-joc" -> "杜比 EAC3"
    "audio/vnd.dts", "audio/vnd.dts.hd", "audio/x-dts" -> "DTS"
    "audio/truehd" -> "杜比 TrueHD"
    "audio/mp4a-latm", "audio/aac" -> "AAC"
    "audio/mpeg" -> "MP3"
    "audio/flac" -> "FLAC"
    "audio/opus" -> "Opus"
    "audio/vorbis" -> "Vorbis"
    "audio/raw" -> "PCM"
    "video/avc" -> "H.264"
    "video/hevc" -> "H.265"
    "video/av01" -> "AV1"
    "video/x-vnd.on2.vp9" -> "VP9"
    "application/x-subrip" -> "SRT 字幕"
    "text/x-ssa" -> "ASS 字幕"
    "text/vtt" -> "VTT 字幕"
    "application/ttml+xml" -> "TTML 字幕"
    "application/pgs" -> "PGS 图形字幕"
    "application/dvbsubs" -> "图形字幕"
    else -> mimeType?.substringAfterLast('/')?.uppercase() ?: ""
}

fun languageLabel(code: String?): String = when (code?.lowercase()?.substringBefore('-')) {
    "zh", "chi", "zho", "cmn" -> "中文"
    "en", "eng" -> "英语"
    "ja", "jpn" -> "日语"
    "ko", "kor" -> "韩语"
    "fr", "fra" -> "法语"
    "de", "deu" -> "德语"
    "es", "spa" -> "西班牙语"
    "ru", "rus" -> "俄语"
    null, "", "und" -> ""
    else -> code
}

/** 音轨显示名，如「音轨 2 · 中文 · 杜比 AC3 · 5.1 声道」。 */
fun audioTrackLabel(
    index: Int,
    language: String?,
    label: String?,
    mimeType: String?,
    channelCount: Int,
): String {
    val parts = mutableListOf("音轨 ${index + 1}")
    label?.takeIf { it.isNotBlank() }?.let { parts += it }
    languageLabel(language).takeIf { it.isNotEmpty() }?.let { parts += it }
    codecLabel(mimeType).takeIf { it.isNotEmpty() }?.let { parts += it }
    when (channelCount) {
        1 -> parts += "单声道"
        2 -> parts += "立体声"
        6 -> parts += "5.1 声道"
        8 -> parts += "7.1 声道"
        else -> if (channelCount > 0) parts += "$channelCount 声道"
    }
    return parts.joinToString(" · ")
}

fun subtitleTrackLabel(
    index: Int,
    language: String?,
    label: String?,
    mimeType: String?,
): String {
    val parts = mutableListOf("字幕 ${index + 1}")
    label?.takeIf { it.isNotBlank() }?.let { parts += it }
    languageLabel(language).takeIf { it.isNotEmpty() }?.let { parts += it }
    codecLabel(mimeType).takeIf { it.isNotEmpty() }?.let { parts += it }
    return parts.joinToString(" · ")
}

// ---------------------------------------------------------------------------
// 网络地址
// ---------------------------------------------------------------------------

fun isNetworkUrl(url: String): Boolean =
    url.startsWith("http://", ignoreCase = true) ||
        url.startsWith("https://", ignoreCase = true)

fun isHlsUrl(url: String): Boolean {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    return path.endsWith(".m3u8")
}

/** 整理用户输入：没写协议头就补 https://；明显不是网址返回 null。 */
fun normalizeNetworkUrl(input: String): String? {
    var s = input.trim()
    if (s.isEmpty() || s.contains(' ') || s.contains('\n')) return null
    if (!s.contains("://")) s = "https://$s"
    if (!isNetworkUrl(s)) return null
    val host = s.substringAfter("://").substringBefore('/').substringBefore('?')
        .substringAfter('@').substringBefore(':')
    if (host.isEmpty()) return null
    val looksLikeHost = host == "localhost" ||
        host.contains('.') ||
        host.all { it.isDigit() || it == '.' }
    return if (looksLikeHost) s else null
}

fun networkTitle(url: String): String {
    val path = url.substringBefore('?').substringBefore('#')
    val name = path.substringAfterLast('/').takeIf { it.isNotBlank() }
    val decoded = name?.let {
        runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
    }
    return decoded ?: url.substringAfter("://").substringBefore('/')
}

/** 外壳接线用：把网络地址变成一个可直接交给 PlayerScreen 的请求。 */
fun buildNetworkPlayRequest(url: String): PlayRequest {
    val normalized = normalizeNetworkUrl(url) ?: url.trim()
    val item = VideoItem(
        id = "network:$normalized",
        uriString = normalized,
        title = networkTitle(normalized),
        folderName = "网络",
        folderPath = "network",
        durationMs = 0L,
        sizeBytes = 0L,
        width = 0,
        height = 0,
        dateAddedSec = System.currentTimeMillis() / 1000,
        mimeType = if (isHlsUrl(normalized)) "application/x-mpegURL" else "",
    )
    return PlayRequest(listOf(item), 0)
}

/** 角落小字：如「21:30 · 电量 80% · 还剩 12:34」。 */
fun formatClockBattery(hour: Int, minute: Int, batteryPct: Int, remainingMs: Long): String {
    val parts = mutableListOf("%d:%02d".format(hour, minute))
    if (batteryPct in 0..100) parts += "电量 $batteryPct%"
    if (remainingMs > 0) parts += "还剩 ${formatDuration(remainingMs)}"
    return parts.joinToString(" · ")
}

/** 字幕颜色预设（名字 → ARGB）。 */
val SUBTITLE_COLOR_PRESETS: List<Pair<String, Long>> = listOf(
    "白色" to 0xFFFFFFFFL,
    "黄色" to 0xFFFFFF00L,
    "青色" to 0xFF00E5FFL,
    "绿色" to 0xFF69F0AEL,
    "橙色" to 0xFFFFB74DL,
)

// ---------------------------------------------------------------------------
// 音频延迟 + 音量增强（真生效的音频处理）
// ---------------------------------------------------------------------------

/**
 * 插在解码器和扬声器之间的音频处理器，同时做两件事：
 *
 * 1. 音频延迟：内部维护一个环形缓冲。延迟为正时先塞入等长静音，
 *    声音整体晚出来；为负时丢掉开头等长音频，声音整体早出来。
 *    播放中改延迟会即时插入/丢弃差值，不用重新加载。
 * 2. 音量增强：PCM 采样乘增益（最高 2 倍），超过 0.85 的部分软削波，
 *    尽量少破音。player.volume 最高只能到 1，所以必须在这里做。
 *
 * 硬解（MediaCodec）和 FFmpeg 软解的音频都经过同一个 AudioSink，
 * 所以两种解码下都生效。编码直通（passthrough/离线输出）时 PCM
 * 不经过这里——播放器已关掉离线输出，手机扬声器/耳机走 PCM，没问题。
 */
class DelayGainAudioProcessor : AudioProcessor {

    @Volatile
    var delayMs: Int = 0
        set(value) {
            val v = clampAudioDelayMs(value)
            if (field != v) {
                pendingAdjustMs += v - field
                field = v
            }
        }

    @Volatile
    var gain: Float = 1f
        set(value) {
            field = value.coerceIn(0.1f, 2.0f)
        }

    @Volatile
    private var pendingAdjustMs: Int = 0

    private var inputFormat: AudioProcessor.AudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var passthrough = false
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var inputEnded = false

    // 环形缓冲（字节）
    private var ring = ByteArray(0)
    private var ringRead = 0
    private var ringWrite = 0
    private var ringSize = 0
    private var skipBytes: Long = 0L

    private val frameSize: Int
        get() = if (inputFormat == AudioProcessor.AudioFormat.NOT_SET) 0
        else inputFormat.bytesPerFrame

    private fun delayBytes(): Int {
        val f = inputFormat
        if (f == AudioProcessor.AudioFormat.NOT_SET) return 0
        val frames = (delayMs.toLong() * f.sampleRate / 1000L).toInt()
        return frames * f.bytesPerFrame
    }

    private fun msToBytes(ms: Int): Int {
        val f = inputFormat
        if (f == AudioProcessor.AudioFormat.NOT_SET) return 0
        val frames = (ms.toLong() * f.sampleRate / 1000L).toInt()
        return frames * f.bytesPerFrame
    }

    override fun configure(
        inputAudioFormat: AudioProcessor.AudioFormat,
    ): AudioProcessor.AudioFormat {
        passthrough = inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_32BIT
        if (inputAudioFormat != inputFormat) {
            inputFormat = inputAudioFormat
            resetRing()
            primeDelay()
        }
        return inputAudioFormat
    }

    // 始终激活：延迟/增益可以在播放中从 0 调到非 0，立刻生效；
    // 中性值时只是原样拷贝，开销可以忽略。
    override fun isActive(): Boolean = true

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) {
            outputBuffer = AudioProcessor.EMPTY_BUFFER
            return
        }
        if (passthrough) {
            val copy = ByteBuffer.allocateDirect(inputBuffer.remaining())
                .order(ByteOrder.nativeOrder())
            copy.put(inputBuffer)
            copy.flip()
            outputBuffer = copy
            return
        }
        applyPendingAdjust()
        // 负延迟：丢掉开头等长音频
        if (skipBytes > 0) {
            val skip = minOf(skipBytes, inputBuffer.remaining().toLong()).toInt()
            inputBuffer.position(inputBuffer.position() + skip)
            skipBytes -= skip
            if (!inputBuffer.hasRemaining()) {
                outputBuffer = AudioProcessor.EMPTY_BUFFER
                return
            }
        }
        val chunk = ByteArray(inputBuffer.remaining())
        inputBuffer.get(chunk)
        ringWriteBytes(chunk, 0, chunk.size)
        produceOutput(drainAll = false)
    }

    override fun queueEndOfStream() {
        inputEnded = true
        if (!passthrough) produceOutput(drainAll = true)
    }

    override fun getOutput(): ByteBuffer {
        val out = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return out
    }

    override fun isEnded(): Boolean =
        inputEnded && ringSize == 0 && !outputBuffer.hasRemaining()

    override fun flush() {
        inputEnded = false
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        resetRing()
        primeDelay()
    }

    override fun reset() {
        flush()
        inputFormat = AudioProcessor.AudioFormat.NOT_SET
        ring = ByteArray(0)
    }

    override fun getDurationAfterProcessorApplied(durationUs: Long): Long =
        (durationUs + delayMs * 1000L).coerceAtLeast(0L)

    // ---- 内部 ----

    private fun resetRing() {
        ringRead = 0
        ringWrite = 0
        ringSize = 0
        skipBytes = 0L
        pendingAdjustMs = 0
    }

    /** 开播/seek 后按当前延迟预置：正延迟塞静音，负延迟准备丢弃。 */
    private fun primeDelay() {
        val d = delayBytes()
        when {
            d > 0 -> ringWriteSilence(d)
            d < 0 -> skipBytes = (-d).toLong()
        }
    }

    private fun applyPendingAdjust() {
        val adjustMs = pendingAdjustMs
        if (adjustMs == 0) return
        pendingAdjustMs = 0
        val delta = msToBytes(adjustMs)
        when {
            delta > 0 -> ringWriteSilence(delta) // 声音再晚一点
            delta < 0 -> {
                var toDrop = -delta
                val fromRing = minOf(toDrop, ringSize)
                ringDrop(fromRing)
                toDrop -= fromRing
                if (toDrop > 0) skipBytes += toDrop // 声音再早一点
            }
        }
    }

    private fun produceOutput(drainAll: Boolean) {
        val keep = if (drainAll) 0 else maxOf(0, delayBytes())
        var outSize = (ringSize - keep).coerceAtLeast(0)
        val fs = frameSize
        if (fs > 0) outSize -= outSize % fs
        if (outSize == 0) {
            outputBuffer = AudioProcessor.EMPTY_BUFFER
            return
        }
        val bytes = ByteArray(outSize)
        ringReadBytes(bytes, 0, outSize)
        if (gain != 1f) applyGain(bytes)
        outputBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
    }

    private fun applyGain(bytes: ByteArray) {
        val g = gain
        when (inputFormat.encoding) {
            C.ENCODING_PCM_16BIT -> {
                var i = 0
                while (i + 1 < bytes.size) {
                    val sample = (bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)
                    val v = softClip(sample / 32768f * g)
                    val out = (v * 32767f).toInt().coerceIn(-32768, 32767)
                    bytes[i] = (out and 0xFF).toByte()
                    bytes[i + 1] = ((out shr 8) and 0xFF).toByte()
                    i += 2
                }
            }
            C.ENCODING_PCM_FLOAT -> {
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
                var i = 0
                while (i + 3 < bytes.size) {
                    buffer.putFloat(i, softClip(buffer.getFloat(i) * g))
                    i += 4
                }
            }
            C.ENCODING_PCM_32BIT -> {
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
                var i = 0
                while (i + 3 < bytes.size) {
                    val v = softClip(buffer.getInt(i) / 2147483648f * g)
                    buffer.putInt(i, (v * 2147483647f).toLong()
                        .coerceIn(-2147483648L, 2147483647L).toInt())
                    i += 4
                }
            }
        }
    }

    /** 0.85 以下原样，以上用 tanh 平滑压住，减少破音。 */
    private fun softClip(v: Float): Float {
        val a = abs(v)
        if (a <= 0.85f) return v
        val compressed = 0.85f + 0.15f * tanh((a - 0.85f) / 0.15f)
        return if (v < 0) -compressed else compressed
    }

    private fun ensureRingCapacity(extra: Int) {
        val needed = ringSize + extra
        if (needed <= ring.size) return
        var newSize = maxOf(ring.size * 2, 64 * 1024)
        while (newSize < needed) newSize *= 2
        val next = ByteArray(newSize)
        if (ringSize > 0) {
            val first = minOf(ringSize, ring.size - ringRead)
            System.arraycopy(ring, ringRead, next, 0, first)
            if (first < ringSize) {
                System.arraycopy(ring, 0, next, first, ringSize - first)
            }
        }
        ring = next
        ringRead = 0
        ringWrite = ringSize
    }

    private fun ringWriteBytes(src: ByteArray, offset: Int, length: Int) {
        ensureRingCapacity(length)
        val first = minOf(length, ring.size - ringWrite)
        System.arraycopy(src, offset, ring, ringWrite, first)
        if (first < length) {
            System.arraycopy(src, offset + first, ring, 0, length - first)
        }
        ringWrite = (ringWrite + length) % ring.size
        ringSize += length
    }

    private fun ringWriteSilence(length: Int) {
        if (length <= 0) return
        ensureRingCapacity(length)
        val first = minOf(length, ring.size - ringWrite)
        java.util.Arrays.fill(ring, ringWrite, ringWrite + first, 0)
        if (first < length) {
            java.util.Arrays.fill(ring, 0, length - first, 0)
        }
        ringWrite = (ringWrite + length) % ring.size
        ringSize += length
    }

    private fun ringReadBytes(dst: ByteArray, offset: Int, length: Int) {
        val first = minOf(length, ring.size - ringRead)
        System.arraycopy(ring, ringRead, dst, offset, first)
        if (first < length) {
            System.arraycopy(ring, 0, dst, offset + first, length - first)
        }
        ringRead = (ringRead + length) % ring.size
        ringSize -= length
    }

    private fun ringDrop(length: Int) {
        if (length <= 0 || ring.size == 0) return
        ringRead = (ringRead + length) % ring.size
        ringSize -= length
    }
}

// ---------------------------------------------------------------------------
// 视频均衡器（系统 Equalizer，挂当前播放 session）
// ---------------------------------------------------------------------------

/**
 * 和音乐模块的均衡器分开存（prefs "player_eq"），互不干扰。
 * session 变化时重新挂载并套用保存的设置。
 */
object VideoEq {
    private var equalizer: Equalizer? = null
    private var attachedSessionId: Int = 0

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("player_eq", Context.MODE_PRIVATE)

    /** 拿到（或新建）挂在 sessionId 上的均衡器；设备不支持返回 null。 */
    fun obtain(context: Context, sessionId: Int): Equalizer? {
        if (sessionId == 0 || sessionId == C.AUDIO_SESSION_ID_UNSET) return null
        if (equalizer != null && attachedSessionId == sessionId) return equalizer
        release()
        val eq = runCatching { Equalizer(0, sessionId) }.getOrNull() ?: return null
        equalizer = eq
        attachedSessionId = sessionId
        applySaved(context, eq)
        return eq
    }

    fun applySaved(context: Context, sessionId: Int) {
        obtain(context, sessionId)
    }

    private fun applySaved(context: Context, eq: Equalizer) {
        val p = prefs(context)
        runCatching {
            val preset = p.getInt("preset", -1)
            val levels = p.getString("levels", null)
                ?.split(",")?.mapNotNull { it.toShortOrNull() }
            when {
                preset >= 0 && preset < eq.numberOfPresets ->
                    eq.usePreset(preset.toShort())
                levels != null -> {
                    for (band in 0 until eq.numberOfBands) {
                        levels.getOrNull(band)?.let { eq.setBandLevel(band.toShort(), it) }
                    }
                }
            }
            eq.enabled = p.getBoolean("enabled", false)
        }
    }

    fun save(context: Context, eq: Equalizer) {
        runCatching {
            val levels = (0 until eq.numberOfBands)
                .joinToString(",") { eq.getBandLevel(it.toShort()).toString() }
            prefs(context).edit()
                .putBoolean("enabled", eq.enabled)
                .putInt("preset", runCatching { eq.currentPreset.toInt() }.getOrDefault(-1))
                .putString("levels", levels)
                .apply()
        }
    }

    fun release() {
        runCatching { equalizer?.release() }
        equalizer = null
        attachedSessionId = 0
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoEqualizerDialog(
    sessionId: Int,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val eq = remember(sessionId) { VideoEq.obtain(context, sessionId) }
    var refresh by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("均衡器") },
        text = {
            if (eq == null) {
                Text("这个设备不支持均衡器，或者声音还没开始播放。")
            } else {
                // refresh 变化时重读各波段
                val refreshSnapshot = refresh
                @Suppress("UNUSED_VARIABLE") val unusedRefresh = refreshSnapshot
                Column {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("开启均衡器", Modifier.weight(1f))
                        Switch(
                            checked = eq.enabled,
                            onCheckedChange = {
                                eq.enabled = it
                                VideoEq.save(context, eq)
                                refresh++
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    val presets = runCatching {
                        (0 until eq.numberOfPresets).map { eq.getPresetName(it.toShort()) }
                    }.getOrDefault(emptyList())
                    if (presets.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            presets.forEachIndexed { index, name ->
                                AppChip(
                                    selected = eq.currentPreset.toInt() == index,
                                    onClick = {
                                        runCatching { eq.usePreset(index.toShort()) }
                                        eq.enabled = true
                                        VideoEq.save(context, eq)
                                        refresh++
                                    },
                                    label = name,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    val range = runCatching { eq.bandLevelRange }.getOrNull()
                    val minLevel = range?.getOrNull(0)?.toInt() ?: -1500
                    val maxLevel = range?.getOrNull(1)?.toInt() ?: 1500
                    for (band in 0 until eq.numberOfBands) {
                        val freqHz = runCatching {
                            eq.getCenterFreq(band.toShort()) / 1000
                        }.getOrDefault(0)
                        val level = runCatching {
                            eq.getBandLevel(band.toShort()).toInt()
                        }.getOrDefault(0)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (freqHz >= 1000) "${freqHz / 1000}kHz" else "${freqHz}Hz",
                                Modifier.width(56.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Slider(
                                value = level.toFloat(),
                                onValueChange = { v ->
                                    runCatching {
                                        eq.setBandLevel(band.toShort(), v.toInt().toShort())
                                    }
                                    refresh++
                                },
                                onValueChangeFinished = { VideoEq.save(context, eq) },
                                valueRange = minLevel.toFloat()..maxLevel.toFloat(),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${level / 100} dB",
                                Modifier.width(52.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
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

// ---------------------------------------------------------------------------
// 截图存相册 / 小窗
// ---------------------------------------------------------------------------

/** 把一帧画面存到相册 Pictures/随播；老系统存到应用外部目录。成功返回 true。 */
fun saveFrameToGallery(context: Context, bitmap: Bitmap, title: String): Boolean {
    val name = "随播_${System.currentTimeMillis()}.jpg"
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/随播")
                put(MediaStore.Images.Media.TITLE, title)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
            ) ?: return false
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            } ?: return false
            true
        } else {
            val dir = File(
                context.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES),
                "随播",
            )
            dir.mkdirs()
            FileOutputStream(File(dir, name)).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            true
        }
    }.getOrDefault(false)
}

/** 小窗参数：宽高比夹在系统允许范围；API 31+ 开自动小窗（按 Home 自动进）。 */
fun pipParams(width: Int, height: Int, autoEnter: Boolean): PictureInPictureParams {
    val builder = PictureInPictureParams.Builder()
    if (width > 0 && height > 0) {
        val ratio = (width.toFloat() / height).coerceIn(0.42f, 2.39f)
        builder.setAspectRatio(Rational((ratio * 100).toInt(), 100))
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        builder.setAutoEnterEnabled(autoEnter)
    }
    return builder.build()
}

fun enterPip(activity: Activity, width: Int, height: Int): Boolean = runCatching {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
    activity.enterPictureInPictureMode(pipParams(width, height, autoEnter = true))
}.getOrDefault(false)

// ---------------------------------------------------------------------------
// 设置组 UI（外壳接进设置「视频」组）
// ---------------------------------------------------------------------------

@Composable
private fun ExtrasCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun ExtrasSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(8.dp))
}

/** 延迟选择：预设 chips + 自定义（可填负数）。 */
@Composable
fun DelayPicker(
    title: String,
    kind: String,
    valueMs: Int,
    presets: List<Int>,
    onChange: (Int) -> Unit,
) {
    var showCustom by remember { mutableStateOf(false) }
    Text(
        "$title：${formatDelayMs(valueMs, kind)}",
        style = MaterialTheme.typography.bodyLarge,
    )
    Spacer(Modifier.height(6.dp))
    ChipRow {
        presets.forEach { preset ->
            AppChip(
                selected = valueMs == preset,
                onClick = { onChange(preset) },
                label = if (preset == 0) "不延迟" else "$preset",
            )
        }
        AppChip(
            selected = valueMs !in presets,
            onClick = { showCustom = true },
            label = "自定义…",
        )
    }
    if (showCustom) {
        SignedNumberDialog(
            title = "自定义$title（毫秒）",
            initial = valueMs,
            hint = "正数是${kind}晚一点，负数是${kind}早一点",
            onConfirm = {
                onChange(it)
                showCustom = false
            },
            onDismiss = { showCustom = false },
        )
    }
}

/** 可填负数的数值输入（Theme 里的 CustomNumberDialog 只支持正数）。 */
@Composable
fun SignedNumberDialog(
    title: String,
    initial: Int,
    hint: String,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial.toString()) }
    val value = text.trim().toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { input ->
                        text = input.filterIndexed { index, c ->
                            c.isDigit() || (c == '-' && index == 0)
                        }
                    },
                    singleLine = true,
                    suffix = { Text("毫秒") },
                    keyboardOptions = KeyboardOptions(
                        // 用普通键盘，保证能输入负号
                        keyboardType = KeyboardType.Text
                    ),
                    isError = text.isNotEmpty() && value == null,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = value != null,
                onClick = { value?.let(onConfirm) },
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 字幕样式预览：所见即所得（颜色/描边/背景/位置/字号）。 */
@Composable
fun SubtitlePreview(store: Store) {
    val settings = store.settings
    Box(
        Modifier
            .fillMaxWidth()
            .height(110.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF22314A)),
    ) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = (settings.subtitleBottomPct * 1.1f).dp),
        ) {
            Text(
                "字幕预览效果",
                color = Color(settings.subtitleColorArgb),
                fontSize = settings.subtitleFontSp.sp,
                style = TextStyle(
                    shadow = if (settings.subtitleOutline) {
                        Shadow(Color.Black, Offset(1.5f, 1.5f), blurRadius = 3f)
                    } else {
                        null
                    },
                ),
                modifier = if (settings.subtitleBackground) {
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                } else {
                    Modifier
                },
            )
        }
    }
}

/** 字幕样式控件（设置页和播放页共用）。 */
@Composable
fun SubtitleStyleControls(store: Store) {
    val settings = store.settings
    SubtitlePreview(store)
    Spacer(Modifier.height(10.dp))
    Text("字幕颜色", style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SUBTITLE_COLOR_PRESETS.forEach { (name, argb) ->
            val selected = settings.subtitleColorArgb == argb
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(
                        width = if (selected) 3.dp else 1.dp,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                        shape = CircleShape,
                    )
                    .clickable {
                        store.updateSettings { it.copy(subtitleColorArgb = argb) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                // 颜色名只给读屏，界面上是色块
                Text(
                    name.take(1),
                    color = Color(0xFF22314A),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    ExtrasSwitchRow(
        title = "描边",
        subtitle = "字幕边缘加黑边，亮画面也看得清",
        checked = settings.subtitleOutline,
        onCheckedChange = { on ->
            store.updateSettings { it.copy(subtitleOutline = on) }
        },
    )
    ExtrasSwitchRow(
        title = "背景",
        subtitle = "字幕后面加半透明黑底",
        checked = settings.subtitleBackground,
        onCheckedChange = { on ->
            store.updateSettings { it.copy(subtitleBackground = on) }
        },
    )
    Spacer(Modifier.height(4.dp))
    Text(
        "离底部距离 ${settings.subtitleBottomPct}%",
        style = MaterialTheme.typography.bodyLarge,
    )
    Slider(
        value = settings.subtitleBottomPct.toFloat(),
        onValueChange = { v ->
            store.updateSettings {
                it.copy(subtitleBottomPct = v.toInt().coerceIn(0, 40))
            }
        },
        valueRange = 0f..40f,
        steps = 39,
    )
}

/** 画质滤镜控件（设置页和播放页共用）。 */
@Composable
fun FilterControls(store: Store) {
    val settings = store.settings
    val values = FilterValues(
        settings.filterBrightness,
        settings.filterContrast,
        settings.filterSaturation,
    )
    ChipRow {
        FILTER_PRESETS.forEach { (name, preset) ->
            AppChip(
                selected = values == preset,
                onClick = {
                    store.updateSettings {
                        it.copy(
                            filterBrightness = preset.brightness,
                            filterContrast = preset.contrast,
                            filterSaturation = preset.saturation,
                        )
                    }
                },
                label = name,
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    FilterSliderRow("亮度", settings.filterBrightness, -50f..50f) { v ->
        store.updateSettings { it.copy(filterBrightness = v) }
    }
    FilterSliderRow("对比度", settings.filterContrast, -50f..50f) { v ->
        store.updateSettings { it.copy(filterContrast = v) }
    }
    FilterSliderRow("饱和度", settings.filterSaturation, -100f..100f) { v ->
        store.updateSettings { it.copy(filterSaturation = v) }
    }
}

@Composable
private fun FilterSliderRow(
    label: String,
    value: Int,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(56.dp), style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
        Text(
            if (value > 0) "+$value" else "$value",
            Modifier.width(44.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** 音量增强控件（设置页和播放页共用）。 */
@Composable
fun VolumeBoostControls(store: Store) {
    val settings = store.settings
    Text(
        "音量增强 ${settings.volumeBoostPct}%",
        style = MaterialTheme.typography.bodyLarge,
    )
    Spacer(Modifier.height(6.dp))
    ChipRow {
        VOLUME_BOOST_PRESETS.forEach { preset ->
            AppChip(
                selected = settings.volumeBoostPct == preset,
                onClick = {
                    store.updateSettings { it.copy(volumeBoostPct = preset) }
                },
                label = "$preset%",
            )
        }
    }
    Slider(
        value = settings.volumeBoostPct.toFloat(),
        onValueChange = { v ->
            store.updateSettings {
                it.copy(volumeBoostPct = v.toInt().coerceIn(100, 200))
            }
        },
        valueRange = 100f..200f,
        steps = 99,
    )
    if (boostNeedsWarning(settings.volumeBoostPct)) {
        Text(
            "超过 150% 容易破音，声音发刺就调低一点。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 设置「视频」组的增强部分：解码方式、音量增强、音频/字幕延迟、
 * 字幕样式、画质滤镜、电量时钟、小窗/后台/截图、记住每视频设置。
 * 外壳把它接进 Settings 的 video 组即可。
 */
@Composable
fun PlayerSettingsExtras(store: Store) {
    val settings = store.settings
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ExtrasCard {
            SectionTitle("解码与声音")
            Text("解码方式", style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(6.dp))
            ChipRow {
                AppChip(
                    selected = settings.decoderChoice == DecoderChoice.AUTO,
                    onClick = {
                        store.updateSettings { it.copy(decoderChoice = DecoderChoice.AUTO) }
                    },
                    label = "自动（推荐）",
                )
                AppChip(
                    selected = settings.decoderChoice == DecoderChoice.HARDWARE,
                    onClick = {
                        store.updateSettings {
                            it.copy(decoderChoice = DecoderChoice.HARDWARE)
                        }
                    },
                    label = "只用硬解",
                )
                AppChip(
                    selected = settings.decoderChoice == DecoderChoice.SOFTWARE,
                    onClick = {
                        store.updateSettings {
                            it.copy(decoderChoice = DecoderChoice.SOFTWARE)
                        }
                    },
                    label = "只用软解",
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "自动：先用手机硬件解码，播不了或一直转圈时自动换软解。" +
                    "软解更费电，但几乎什么格式都能播。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            VolumeBoostControls(store)
            Spacer(Modifier.height(8.dp))
            DelayPicker(
                title = "音频延迟",
                kind = "声音",
                valueMs = settings.audioDelayMs,
                presets = AUDIO_DELAY_PRESETS,
                onChange = { ms ->
                    store.updateSettings { it.copy(audioDelayMs = clampAudioDelayMs(ms)) }
                },
            )
        }

        ExtrasCard {
            SectionTitle("字幕样式")
            SubtitleStyleControls(store)
            DelayPicker(
                title = "字幕延迟",
                kind = "字幕",
                valueMs = settings.subtitleDelayMs,
                presets = SUBTITLE_DELAY_PRESETS,
                onChange = { ms ->
                    store.updateSettings {
                        it.copy(subtitleDelayMs = clampSubtitleDelayMs(ms))
                    }
                },
            )
        }

        ExtrasCard {
            SectionTitle("画质滤镜")
            FilterControls(store)
        }

        ExtrasCard {
            SectionTitle("播放习惯")
            ExtrasSwitchRow(
                title = "显示时间和电量",
                subtitle = "播放时角落小字显示时钟、电量和剩余时间",
                checked = settings.showClockBattery,
                onCheckedChange = { on ->
                    store.updateSettings { it.copy(showClockBattery = on) }
                },
            )
            ExtrasSwitchRow(
                title = "小窗播放",
                subtitle = "按 Home 回桌面时视频缩成小窗继续播",
                checked = settings.pipEnabled,
                onCheckedChange = { on ->
                    store.updateSettings { it.copy(pipEnabled = on) }
                },
            )
            ExtrasSwitchRow(
                title = "后台听声",
                subtitle = "切到别的 App 时继续播声音",
                checked = settings.bgAudioEnabled,
                onCheckedChange = { on ->
                    store.updateSettings { it.copy(bgAudioEnabled = on) }
                },
            )
            ExtrasSwitchRow(
                title = "截图按钮",
                subtitle = "播放页可以截当前画面存到相册",
                checked = settings.screenshotEnabled,
                onCheckedChange = { on ->
                    store.updateSettings { it.copy(screenshotEnabled = on) }
                },
            )
            ExtrasSwitchRow(
                title = "记住每个视频的设置",
                subtitle = "每个视频单独记住亮度、倍速和画面大小",
                checked = settings.rememberPerVideo,
                onCheckedChange = { on ->
                    store.updateSettings { it.copy(rememberPerVideo = on) }
                },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 网络地址直接播放
// ---------------------------------------------------------------------------

/**
 * 输入网络地址直接播放。onPlay 收到整理好的地址，
 * 外壳可以用 buildNetworkPlayRequest(url) 转成 PlayRequest 交给 PlayerScreen。
 */
@Composable
fun NetworkPlayDialog(
    onDismiss: () -> Unit,
    onPlay: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("播放网络地址") },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        error = null
                    },
                    label = { Text("视频地址") },
                    placeholder = { Text("https://…/video.mp4 或 .m3u8") },
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "支持 mp4 等直链和 m3u8 分片流。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val normalized = normalizeNetworkUrl(text)
                if (normalized == null) {
                    error = "这个地址看着不对，检查一下再试。"
                } else {
                    onPlay(normalized)
                }
            }) { Text("播放") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    clipboard.getText()?.text?.let {
                        text = it.trim()
                        error = null
                    }
                }) { Text("粘贴") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}
