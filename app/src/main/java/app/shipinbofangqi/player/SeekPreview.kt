package app.shipinbofangqi.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 拖进度预览（v1.4.9）：视频打开后后台预生成一条缩略图，
 * 拖动时先秒显最近的一张，再精修成准确位置的帧。
 * 隐私空间的缩略图只在内存里（见 Vault.forEachFrameBitmap），不落盘。
 */

/** 缩略图条最多张数，封顶内存。 */
internal const val SEEK_STRIP_MAX_FRAMES = 170

/** 缩略图边长上限（px），存 RGB_565。 */
internal const val SEEK_STRIP_THUMB_PX = 160

/**
 * 缩略图间隔：按时长自适应，目标约 160 张。
 * 10 分钟约 4 秒一张，20 分钟约 7.5 秒，30 分钟约 11 秒，
 * 1 小时约 22.5 秒；短视频最密 1 秒一张。
 * 网络视频取帧要走网络，间隔至少 10 秒、最多 120 张，省流量不抢播放带宽。
 */
internal fun seekStripIntervalMs(durationMs: Long, network: Boolean = false): Long {
    if (durationMs <= 0) return 0L
    val targetFrames = if (network) 120 else 160
    val minInterval = if (network) 10_000L else 1_000L
    val raw = durationMs / targetFrames
    // 向上取整到 0.5 秒，桶位置整齐
    val rounded = ceil(raw / 500.0).toLong() * 500L
    return maxOf(minInterval, rounded)
}

/** 缩略图条每个位置的时间点（毫秒），从 0 开始每间隔一张。 */
internal fun seekStripTimesMs(durationMs: Long, intervalMs: Long): List<Long> {
    if (durationMs <= 0 || intervalMs <= 0) return emptyList()
    val count = minOf(
        SEEK_STRIP_MAX_FRAMES,
        (durationMs / intervalMs).toInt() + 1,
    )
    return (0 until count).map { it * intervalMs }
}

/**
 * 生成顺序：粗到细。先每 8 张取一张铺满全片，
 * 再补 4 的倍数、偶数、剩下的。生成一半时拖到任何位置
 * 附近都已有图可秒显，不用等整条生成完。
 */
internal fun seekStripGenerationOrder(count: Int): List<Int> {
    if (count <= 0) return emptyList()
    val order = ArrayList<Int>(count)
    val seen = BooleanArray(count)
    for (step in listOf(8, 4, 2, 1)) {
        var i = 0
        while (i < count) {
            if (!seen[i]) {
                seen[i] = true
                order.add(i)
            }
            i += step
        }
    }
    return order
}

/** 时间点最接近的缩略图下标。 */
internal fun seekStripNearestIndex(
    timeMs: Long,
    intervalMs: Long,
    count: Int,
): Int {
    if (count <= 0 || intervalMs <= 0) return -1
    return (timeMs.toFloat() / intervalMs).roundToInt()
        .coerceIn(0, count - 1)
}

/**
 * 已生成集合里离目标最近的下标（生成未完成时用附近的图秒显）。
 * 一张都没有返回 -1。
 */
internal fun seekStripNearestAvailable(
    available: Set<Int>,
    targetIndex: Int,
    count: Int,
): Int {
    if (available.isEmpty() || count <= 0) return -1
    if (targetIndex in available) return targetIndex
    for (radius in 1 until count) {
        val before = targetIndex - radius
        if (before >= 0 && before in available) return before
        val after = targetIndex + radius
        if (after < count && after in available) return after
    }
    return -1
}

/**
 * 拖动平滑：死区 + 跟随。手抖的小幅来回不改变时间，
 * 明显移动才跟（落后一个死区），反向要先走出死区才回头，
 * 时间显示不来回跳。大跳（点进度条远处）直接跟上。
 */
internal class ScrubSmoother(
    private val deadZoneFraction: Float = 0.0035f,
) {
    private var output: Float? = null

    /** 按下时以落点为基准（点哪跳哪，不平滑第一下）。 */
    fun start(raw: Float): Float {
        val v = raw.coerceIn(0f, 1f)
        output = v
        return v
    }

    fun move(raw: Float): Float {
        val v = raw.coerceIn(0f, 1f)
        val current = output ?: return start(v)
        val delta = v - current
        val next = when {
            abs(delta) <= deadZoneFraction -> current
            // 大幅移动是真拖动/点跳，直接跟上不拖泥带水
            abs(delta) > 0.03f -> v
            // 超出死区：跟到死区边缘，小抖动被死区吃掉
            else -> v - if (delta > 0) deadZoneFraction else -deadZoneFraction
        }
        output = next
        return next
    }

    fun reset() {
        output = null
    }
}

/** 缩略图压缩：边长 ≤160px、RGB_565，一张约 29KB（16:9）。 */
internal fun toSeekStripBitmap(src: Bitmap): Bitmap {
    val maxDim = maxOf(src.width, src.height)
    val scaled = if (maxDim > SEEK_STRIP_THUMB_PX) {
        val ratio = SEEK_STRIP_THUMB_PX.toFloat() / maxDim
        Bitmap.createScaledBitmap(
            src,
            (src.width * ratio).toInt().coerceAtLeast(1),
            (src.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    } else {
        src
    }
    if (scaled.config == Bitmap.Config.RGB_565) return scaled
    val converted = scaled.copy(Bitmap.Config.RGB_565, false) ?: return scaled
    if (scaled !== src) scaled.recycle()
    return converted
}

/** 从已打开的取帧器取一张小图（最近关键帧，快）。IO 线程调用。 */
internal fun retrieverFrameAt(
    retriever: MediaMetadataRetriever,
    timeMs: Long,
    maxPx: Int,
): Bitmap? = runCatching {
    val frame = if (android.os.Build.VERSION.SDK_INT >= 27) {
        retriever.getScaledFrameAtTime(
            timeMs.coerceAtLeast(0) * 1000,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            maxPx, maxPx,
        )
    } else {
        retriever.getFrameAtTime(
            timeMs.coerceAtLeast(0) * 1000,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
        )
    }
    frame
}.getOrNull()

/**
 * 本地/网络视频的缩略图条生成：取帧器只打开一次，
 * 按 [indices] 顺序逐张取，[onFrame] 返回 false 时停
 * （连续失败太多/已切走）。协程取消时在下一张前停下。
 */
internal suspend fun generateSeekStrip(
    context: Context,
    item: VideoItem,
    timesMs: List<Long>,
    indices: List<Int>,
    onFrame: suspend (index: Int, bitmap: Bitmap?) -> Boolean,
) {
    withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            val opened = runCatching {
                when {
                    item.filePath.isNotEmpty() && File(item.filePath).canRead() ->
                        retriever.setDataSource(item.filePath)
                    isNetworkUrl(item.uriString) ->
                        retriever.setDataSource(item.uriString, emptyMap())
                    else -> retriever.setDataSource(
                        context, Uri.parse(item.uriString),
                    )
                }
            }.isSuccess
            if (!opened) return@withContext
            for (index in indices) {
                currentCoroutineContext().ensureActive()
                val bitmap = retrieverFrameAt(
                    retriever, timesMs[index], SEEK_STRIP_THUMB_PX,
                )?.let { toSeekStripBitmap(it) }
                if (!onFrame(index, bitmap)) break
            }
        } finally {
            runCatching { retriever.release() }
        }
    }
}
