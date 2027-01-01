package app.shipinbofangqi.player

import kotlin.math.abs

/** 纯逻辑：不依赖 Android，方便单元测试。 */

data class VideoItem(
    val id: String,               // 唯一标识，一般就是 uri 字符串
    val uriString: String,
    val title: String,
    val folderName: String,
    val folderPath: String,       // 用于分组的路径键
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateAddedSec: Long,
    val mimeType: String = "",
    val filePath: String = "",    // 能拿到真实路径时填，用于找同名字幕
    // 文件修改时间（秒）：封面缓存键的一部分，文件被替换/改动后旧封面自动失效。
    // 拿不到时为 0（旧记录/下载成品），缓存键退化为 uri+大小。
    val dateModifiedSec: Long = 0L,
)

data class ProgressRecord(
    val item: VideoItem,
    val positionMs: Long,
    val durationMs: Long,
    val lastPlayedAt: Long,
)

enum class SortMode { TIME, SIZE, NAME, DURATION }

/** 解码方式：自动（硬解优先，失败/超时自动软解）/ 只用硬解 / 只用软解。 */
enum class DecoderChoice { AUTO, HARDWARE, SOFTWARE }
enum class LoopMode { OFF, SINGLE, LIST }
enum class AspectMode { FIT, ZOOM, STRETCH }
enum class CoverMode { NORMAL, BLUR, HIDDEN }
enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class ColorChoice { BLUE, WALLPAPER, GREEN, ORANGE, PINK }

fun formatDuration(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var i = 0
    while (value >= 1024 && i < units.lastIndex) {
        value /= 1024
        i++
    }
    return if (i == 0) "${bytes} B" else "%.1f %s".format(value, units[i])
}

fun formatResolution(width: Int, height: Int): String =
    if (width > 0 && height > 0) "${width}×${height}" else ""

/** 列表行第二行：大小 · 分辨率（时长在封面角标上，不重复显示）。 */
fun metaLine(item: VideoItem): String =
    listOf(
        if (item.sizeBytes > 0) formatSize(item.sizeBytes) else "",
        formatResolution(item.width, item.height),
    ).filter { it.isNotEmpty() }.joinToString("  ·  ")

fun sortVideos(list: List<VideoItem>, mode: SortMode): List<VideoItem> = when (mode) {
    SortMode.TIME -> list.sortedByDescending { it.dateAddedSec }
    SortMode.SIZE -> list.sortedByDescending { it.sizeBytes }
    SortMode.NAME -> list.sortedBy { it.title.lowercase() }
    SortMode.DURATION -> list.sortedByDescending { it.durationMs }
}

fun searchVideos(list: List<VideoItem>, query: String): List<VideoItem> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return list
    return list.filter {
        it.title.lowercase().contains(q) || it.folderName.lowercase().contains(q)
    }
}

data class FolderGroup(
    val path: String,
    val name: String,
    val videos: List<VideoItem>,
) {
    val totalSize: Long get() = videos.sumOf { it.sizeBytes }
}

fun groupByFolder(list: List<VideoItem>): List<FolderGroup> =
    list.groupBy { it.folderPath }
        .map { (path, videos) ->
            FolderGroup(
                path = path,
                name = videos.firstOrNull()?.folderName?.ifEmpty { "根目录" } ?: "根目录",
                videos = videos.sortedByDescending { it.dateAddedSec },
            )
        }
        .sortedByDescending { g -> g.videos.maxOfOrNull { it.dateAddedSec } ?: 0L }

/**
 * 是否从上次位置接着播：看了超过 5 秒、且离结尾还有 10 秒以上才续播；
 * 快看完了就从头播。时长未知时只看位置。
 */
fun shouldResume(positionMs: Long, durationMs: Long): Boolean {
    if (positionMs <= 5_000) return false
    if (durationMs > 0 && positionMs >= durationMs - 10_000) return false
    return true
}

fun resumePosition(positionMs: Long, durationMs: Long): Long =
    if (shouldResume(positionMs, durationMs)) positionMs else 0L

/** 看完（离结尾 10 秒内）时进度记录应该清掉，不再出现在最近里占位置时用。 */
fun isFinished(positionMs: Long, durationMs: Long): Boolean =
    durationMs > 0 && positionMs >= durationMs - 10_000

fun progressFraction(positionMs: Long, durationMs: Long): Float {
    if (durationMs <= 0) return 0f
    return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}

val SPEED_STEPS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)

fun clampSpeed(speed: Float): Float = speed.coerceIn(0.5f, 3.0f)

fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}.0x" else "${speed}x"

/**
 * 一个视频播完后怎么办：
 * - 单曲循环：ExoPlayer 自己循环，这里返回 STAY
 * - 列表循环：到最后一个回第一个
 * - 不循环 + 自动下一个：有下一个就播，没有就停
 * - 不循环 + 不自动：停在当前
 */
enum class EndAction { STAY, NEXT, WRAP_TO_FIRST, STOP }

fun endAction(currentIndex: Int, queueSize: Int, loop: LoopMode, autoNext: Boolean): EndAction {
    if (queueSize <= 0) return EndAction.STOP
    return when (loop) {
        LoopMode.SINGLE -> EndAction.STAY
        LoopMode.LIST -> if (currentIndex < queueSize - 1) EndAction.NEXT else EndAction.WRAP_TO_FIRST
        LoopMode.OFF -> when {
            !autoNext -> EndAction.STOP
            currentIndex < queueSize - 1 -> EndAction.NEXT
            else -> EndAction.STOP
        }
    }
}

/** 定时关闭：还剩多少毫秒，<=0 表示该停了。 */
fun sleepRemainingMs(deadlineMs: Long, nowMs: Long): Long = deadlineMs - nowMs

fun sleepDeadline(minutes: Int, nowMs: Long): Long =
    if (minutes <= 0) 0L else nowMs + minutes * 60_000L

val SUBTITLE_EXTENSIONS = listOf("srt", "ass", "ssa", "vtt", "ttml")

fun subtitleMimeType(fileName: String): String? =
    when (fileName.substringAfterLast('.', "").lowercase()) {
        "srt" -> "application/x-subrip"
        "ass", "ssa" -> "text/x-ssa"
        "vtt" -> "text/vtt"
        "ttml" -> "application/ttml+xml"
        else -> null
    }

fun isSubtitleFile(fileName: String): Boolean = subtitleMimeType(fileName) != null

fun baseName(fileName: String): String = fileName.substringBeforeLast('.', fileName)

/** 在候选文件名里找和视频同名的字幕（不分大小写），优先 srt。 */
fun findSameNameSubtitle(videoFileName: String, candidates: List<String>): String? {
    val base = baseName(videoFileName).lowercase()
    val matches = candidates.filter {
        isSubtitleFile(it) && baseName(it).lowercase() == base
    }
    if (matches.isEmpty()) return null
    return matches.sortedBy {
        SUBTITLE_EXTENSIONS.indexOf(it.substringAfterLast('.', "").lowercase())
    }.first()
}

val VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "mov", "webm", "avi", "m4v", "3gp", "3gpp", "ts", "m2ts",
    "flv", "wmv", "mpg", "mpeg", "ogv", "rmvb", "rm", "asf", "f4v", "vob",
)

fun isVideoFile(fileName: String, mimeType: String = ""): Boolean {
    if (mimeType.startsWith("video/")) return true
    return fileName.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS
}

/**
 * 打开视频时是否静音开始：
 * - 设置「默认静音」打开：每个视频都静音开始
 * - 关闭：记住上次的静音状态
 */
fun initialMuted(defaultMute: Boolean, lastMuted: Boolean): Boolean =
    if (defaultMute) true else lastMuted

/** 手势分类：拖动距离和方向决定是调进度还是调亮度/音量。 */
enum class DragKind { NONE, SEEK, BRIGHTNESS, VOLUME }

fun dragKind(dx: Float, dy: Float, startXFraction: Float, thresholdPx: Float): DragKind {
    if (abs(dx) < thresholdPx && abs(dy) < thresholdPx) return DragKind.NONE
    return if (abs(dx) >= abs(dy)) DragKind.SEEK
    else if (startXFraction < 0.5f) DragKind.BRIGHTNESS else DragKind.VOLUME
}

/** 双击落点：左半边快退、右半边快进，返回要跳的毫秒（带符号）。 */
fun doubleTapSeekMs(xFraction: Float, stepSeconds: Int): Long =
    if (xFraction < 0.5f) -stepSeconds * 1000L else stepSeconds * 1000L

// ---- 双指缩放（纯换算，可单测） ----
const val MAX_ZOOM_SCALE = 4f

fun clampZoomScale(scale: Float): Float =
    if (scale.isNaN()) 1f else scale.coerceIn(1f, MAX_ZOOM_SCALE)

/** 捏合：起始倍率 × 两指距离变化比例。 */
fun pinchZoomScale(startScale: Float, distanceRatio: Float): Float =
    clampZoomScale(startScale * if (distanceRatio.isNaN() || distanceRatio <= 0f) 1f else distanceRatio)

/** 放大后平移上限：画面边缘不许拖出屏幕，倍率 1 时不许平移。 */
fun clampZoomOffset(offset: Float, scale: Float, sizePx: Int): Float {
    if (sizePx <= 0) return 0f
    val max = (clampZoomScale(scale) - 1f) * sizePx / 2f
    return offset.coerceIn(-max, max)
}

enum class DoubleTapAction { SEEK, ZOOM_IN, RESET_ZOOM }

/**
 * 双击分工，不和快进快退打架：已放大时双击恢复；
 * 没放大时双击中间放大、双击左右快退快进。
 */
fun doubleTapAction(xFraction: Float, zoomed: Boolean): DoubleTapAction = when {
    zoomed -> DoubleTapAction.RESET_ZOOM
    xFraction in 0.35f..0.65f -> DoubleTapAction.ZOOM_IN
    else -> DoubleTapAction.SEEK
}

/** 横滑调进度：整屏宽度对应多少秒（长视频滑得快一点，但封顶）。 */
fun seekSpanMs(durationMs: Long): Long = when {
    durationMs <= 0 -> 120_000L
    durationMs <= 10 * 60_000L -> durationMs
    durationMs <= 60 * 60_000L -> 10 * 60_000L
    else -> 20 * 60_000L
}

/** 播放页方向：自动（按视频宽高）/ 锁定竖屏 / 锁定横屏。 */
enum class OrientationMode { AUTO, PORTRAIT, LANDSCAPE }

enum class ScreenAxis { PORTRAIT, LANDSCAPE }

/** 自动模式下视频应该用哪个方向：宽>=高横屏，竖视频竖屏，尺寸未知竖屏。 */
fun axisForVideo(width: Int, height: Int): ScreenAxis =
    if (width > 0 && height > 0 && width >= height) ScreenAxis.LANDSCAPE
    else ScreenAxis.PORTRAIT

/** 设置模式 + 视频尺寸 -> 实际方向。 */
fun axisForMode(mode: OrientationMode, width: Int, height: Int): ScreenAxis =
    when (mode) {
        OrientationMode.AUTO -> axisForVideo(width, height)
        OrientationMode.PORTRAIT -> ScreenAxis.PORTRAIT
        OrientationMode.LANDSCAPE -> ScreenAxis.LANDSCAPE
    }

/**
 * 手机物理旋转角度（OrientationEventListener 的 0..359，-1 未知）对应哪个方向。
 * 接近 0/180 是竖着拿，接近 90/270 是横着拿，斜着拿返回 null 不切换，防抖。
 */
fun axisForDeviceDegrees(degrees: Int): ScreenAxis? = when {
    degrees < 0 -> null
    degrees <= 35 || degrees >= 325 || degrees in 145..215 -> ScreenAxis.PORTRAIT
    degrees in 55..125 || degrees in 235..305 -> ScreenAxis.LANDSCAPE
    else -> null
}

/** 缓冲超过这个时长还没开始播，就给用户明确提示和重试，而不是一直转圈。 */
const val BUFFERING_TIMEOUT_MS = 15_000L

fun bufferingTimedOut(bufferingSinceMs: Long, nowMs: Long): Boolean =
    bufferingSinceMs > 0 && nowMs - bufferingSinceMs >= BUFFERING_TIMEOUT_MS

// ---- v1.3.0：手势灵敏度 / 长按倍速（纯换算，可单测） ----

/** 手势灵敏度夹在设置允许的 0.5~2.0；坏值按 1.0。 */
fun clampGestureSensitivity(value: Float): Float =
    if (value.isNaN() || value <= 0f) 1f else value.coerceIn(0.5f, 2.0f)

/** 滑动距离占屏幕尺寸的比例，再乘灵敏度。 */
fun gestureFraction(deltaPx: Float, sizePx: Int, sensitivity: Float): Float =
    if (sizePx <= 0) 0f
    else deltaPx / sizePx * clampGestureSensitivity(sensitivity)

/** 左半边上下滑调亮度：上滑变亮，结果夹在 0.01~1。 */
fun brightnessAfterGesture(
    startBrightness: Float,
    totalDyPx: Float,
    heightPx: Int,
    sensitivity: Float,
): Float = (startBrightness - gestureFraction(totalDyPx, heightPx, sensitivity))
    .coerceIn(0.01f, 1f)

/** 右半边上下滑调音量：上滑变大，结果夹在 0~最大音量。 */
fun volumeAfterGesture(
    startVolume: Int,
    totalDyPx: Float,
    heightPx: Int,
    maxVolume: Int,
    sensitivity: Float,
): Int {
    val max = maxVolume.coerceAtLeast(1)
    val fraction = -gestureFraction(totalDyPx, heightPx, sensitivity)
    return (startVolume + fraction * max).toInt().coerceIn(0, max)
}

/** 横滑调进度：整屏宽度对应 seekSpanMs，再乘灵敏度。 */
fun seekTargetAfterGesture(
    startPositionMs: Long,
    totalDxPx: Float,
    widthPx: Int,
    durationMs: Long,
    sensitivity: Float,
): Long {
    val span = seekSpanMs(durationMs)
    val delta = (span * gestureFraction(totalDxPx, widthPx, sensitivity)).toLong()
    return (startPositionMs + delta)
        .coerceIn(0L, durationMs.coerceAtLeast(0L))
}

/** 长按倍速用设置值（夹在 0.5~3.0），提示文字和实际倍速一致。 */
fun longPressSpeedValue(setting: Float): Float =
    if (setting.isNaN() || setting <= 0f) 2f else clampSpeed(setting)

fun longPressSpeedLabel(setting: Float): String =
    "${formatSpeed(longPressSpeedValue(setting))} 倍速中"

// ---- v1.3.0：方向锁定（本次播放）/ 返回键 / 动效时长 ----

/** 方向按钮上显示的短文字，一眼能看出锁没锁。 */
fun orientationLockShortLabel(mode: OrientationMode): String = when (mode) {
    OrientationMode.AUTO -> "方向自动"
    OrientationMode.PORTRAIT -> "竖屏锁定"
    OrientationMode.LANDSCAPE -> "横屏锁定"
}

/** 左下角方向按钮点一下直接循环：自动 → 竖屏锁定 → 横屏锁定 → 自动，不弹弹窗。 */
fun nextOrientationMode(mode: OrientationMode): OrientationMode = when (mode) {
    OrientationMode.AUTO -> OrientationMode.PORTRAIT
    OrientationMode.PORTRAIT -> OrientationMode.LANDSCAPE
    OrientationMode.LANDSCAPE -> OrientationMode.AUTO
}

fun orientationLockMenuLabel(mode: OrientationMode): String = when (mode) {
    OrientationMode.AUTO -> "自动（跟随视频和手机方向）"
    OrientationMode.PORTRAIT -> "竖屏锁定"
    OrientationMode.LANDSCAPE -> "横屏锁定"
}

enum class PlayerBackAction { CLOSE_MENU, SHOW_UNLOCK_HINT, EXIT }

/**
 * 播放页按返回：先关菜单；锁屏防误触时先把解锁按钮亮出来提示，
 * 再按一次才退出；其余情况直接退出播放（不回桌面）。
 */
fun playerBackAction(
    anyMenuOpen: Boolean,
    screenLocked: Boolean,
    unlockHintShown: Boolean,
): PlayerBackAction = when {
    anyMenuOpen -> PlayerBackAction.CLOSE_MENU
    screenLocked && !unlockHintShown -> PlayerBackAction.SHOW_UNLOCK_HINT
    else -> PlayerBackAction.EXIT
}

/** 动效时长尊重系统动画缩放：系统关了动画（0）就无动画。 */
fun scaledAnimMs(baseMs: Int, animatorScale: Float): Int = when {
    animatorScale.isNaN() || animatorScale <= 0f -> 0
    else -> (baseMs * animatorScale).toInt().coerceAtLeast(1)
}
