package app.shipinbofangqi.player

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import android.util.Size
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** 读取手机里的视频：MediaStore 全量扫描 / 指定文件夹（SAF）扫描 / 单个文件。 */

fun queryMediaStoreVideos(context: Context): List<VideoItem> {
    val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val projection = mutableListOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.WIDTH,
        MediaStore.Video.Media.HEIGHT,
        MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.MIME_TYPE,
        MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        projection += MediaStore.Video.Media.RELATIVE_PATH
    }
    @Suppress("DEPRECATION")
    projection += MediaStore.Video.Media.DATA

    val result = mutableListOf<VideoItem>()
    runCatching {
        context.contentResolver.query(
            collection,
            projection.toTypedArray(),
            null,
            null,
            "${MediaStore.Video.Media.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val durIdx = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
            val sizeIdx = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
            val wIdx = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
            val hIdx = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
            val dateIdx = cursor.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
            val mimeIdx = cursor.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
            val bucketIdx = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
            } else -1
            @Suppress("DEPRECATION")
            val dataIdx = cursor.getColumnIndex(MediaStore.Video.Media.DATA)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                val uri = ContentUris.withAppendedId(collection, id)
                val name = cursor.getString(nameIdx) ?: "未命名视频"
                val relPath = if (relIdx >= 0) cursor.getString(relIdx) ?: "" else ""
                val dataPath = if (dataIdx >= 0) cursor.getString(dataIdx) ?: "" else ""
                val bucket = if (bucketIdx >= 0) cursor.getString(bucketIdx) ?: "" else ""
                val folderPath = when {
                    relPath.isNotEmpty() -> relPath.trimEnd('/')
                    dataPath.isNotEmpty() -> File(dataPath).parent ?: ""
                    else -> bucket
                }
                val folderName = when {
                    bucket.isNotEmpty() -> bucket
                    folderPath.isNotEmpty() -> folderPath.substringAfterLast('/')
                    else -> "根目录"
                }
                result += VideoItem(
                    id = uri.toString(),
                    uriString = uri.toString(),
                    title = name,
                    folderName = folderName,
                    folderPath = folderPath.ifEmpty { folderName },
                    durationMs = if (durIdx >= 0) cursor.getLong(durIdx) else 0L,
                    sizeBytes = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L,
                    width = if (wIdx >= 0) cursor.getInt(wIdx) else 0,
                    height = if (hIdx >= 0) cursor.getInt(hIdx) else 0,
                    dateAddedSec = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L,
                    mimeType = if (mimeIdx >= 0) cursor.getString(mimeIdx) ?: "" else "",
                    filePath = dataPath,
                )
            }
        }
    }
    return result
}

/** 扫描用户指定的文件夹（SAF 树），递归找视频。 */
fun scanTreeVideos(context: Context, treeUri: Uri): List<VideoItem> {
    val root = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
    val result = mutableListOf<VideoItem>()
    val stack = ArrayDeque<Pair<DocumentFile, String>>()
    stack.add(root to (root.name ?: "指定文件夹"))
    var visited = 0
    while (stack.isNotEmpty() && result.size < 3000 && visited < 20000) {
        val (dir, path) = stack.removeLast()
        val children = runCatching { dir.listFiles() }.getOrDefault(emptyArray())
        for (child in children) {
            visited++
            val name = child.name ?: continue
            if (child.isDirectory) {
                stack.add(child to "$path/$name")
            } else if (child.isFile && isVideoFile(name, child.type ?: "")) {
                result += VideoItem(
                    id = child.uri.toString(),
                    uriString = child.uri.toString(),
                    title = name,
                    folderName = path.substringAfterLast('/'),
                    folderPath = path,
                    durationMs = 0L,
                    sizeBytes = runCatching { child.length() }.getOrDefault(0L),
                    width = 0,
                    height = 0,
                    dateAddedSec = runCatching { child.lastModified() / 1000 }.getOrDefault(0L),
                    mimeType = child.type ?: "",
                )
            }
        }
    }
    // 补时长和分辨率（本地文件逐个读，失败就留空，不影响列表）
    return result.map { item ->
        val meta = readMetadata(context, Uri.parse(item.uriString))
        if (meta == null) item else item.copy(
            durationMs = meta.first,
            width = meta.second,
            height = meta.third,
        )
    }
}

/** 手动打开的单个文件 / 外部 App 传进来的视频。 */
fun querySingleVideo(context: Context, uri: Uri): VideoItem {
    var name = "视频"
    var size = 0L
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = c.getString(nameIdx) ?: name
                if (sizeIdx >= 0) size = c.getLong(sizeIdx)
            }
        }
    }
    if (uri.scheme == "file") {
        val f = File(uri.path ?: "")
        if (f.exists()) {
            name = f.name
            size = f.length()
        }
    }
    val meta = readMetadata(context, uri)
    return VideoItem(
        id = uri.toString(),
        uriString = uri.toString(),
        title = name,
        folderName = "",
        folderPath = "",
        durationMs = meta?.first ?: 0L,
        sizeBytes = size,
        width = meta?.second ?: 0,
        height = meta?.third ?: 0,
        dateAddedSec = System.currentTimeMillis() / 1000,
        mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "",
        filePath = if (uri.scheme == "file") uri.path ?: "" else "",
    )
}

private fun readMetadata(context: Context, uri: Uri): Triple<Long, Int, Int>? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
        var w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            ?.toIntOrNull() ?: 0
        var h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            ?.toIntOrNull() ?: 0
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            ?.toIntOrNull() ?: 0
        if (rotation == 90 || rotation == 270) {
            val t = w; w = h; h = t
        }
        Triple(dur, w, h)
    } catch (e: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

/** 找和视频同名的外挂字幕文件（同文件夹）。找不到返回 null。 */
fun findSameNameSubtitleUri(item: VideoItem): Uri? {
    val pathsToTry = mutableListOf<String>()
    if (item.filePath.isNotEmpty()) pathsToTry += item.filePath
    if (item.folderPath.isNotEmpty() && !item.folderPath.startsWith("/")) {
        // MediaStore 的相对路径拼上常见存储根目录试一试
        pathsToTry += "/storage/emulated/0/${item.folderPath}/${item.title}"
    }
    for (path in pathsToTry) {
        val videoFile = File(path)
        val dir = videoFile.parentFile ?: continue
        val names = runCatching { dir.list()?.toList() }.getOrNull() ?: continue
        val match = findSameNameSubtitle(videoFile.name, names) ?: continue
        val sub = File(dir, match)
        if (sub.exists()) return Uri.fromFile(sub)
    }
    return null
}

/**
 * 封面缓存（v1.3.0 提速）：
 * - 内存 LruCache：按 uri + 大小档位 + 是否模糊 做 key，命中直接显示、不闪占位；
 * - 磁盘缓存：cacheDir/covers，下采样后存 jpeg，下次打开 App 不用重新抽帧；
 * - 模糊模式只把模糊版落盘，生成模糊版时顺手删掉同视频的清晰版磁盘缓存；
 * - 隐私空间（vault://）、演示数据、网络地址一律不落盘。
 */
object ThumbnailCache {
    private val cache = object : LruCache<String, Bitmap>(
        // 内存的 1/8，夹在 16~48MB 之间
        ((Runtime.getRuntime().maxMemory() / 8).toInt())
            .coerceIn(16 * 1024 * 1024, 48 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
    fun remove(key: String) {
        cache.remove(key)
    }

    fun clear() = cache.evictAll()
}

/** 截图检查用的假封面（只在截图模式填充）。 */
object DemoThumbs {
    val map = mutableMapOf<String, Bitmap>()
}

/** 封面宽度分档：列表行/文件夹用小档，网格/继续观看用大档，避免同图存很多份。 */
fun coverWidthBucket(targetWidthPx: Int): Int = when {
    targetWidthPx <= 256 -> 256
    targetWidthPx <= 384 -> 384
    else -> 512
}

private fun coverMemoryKey(item: VideoItem, bucket: Int, blurred: Boolean): String =
    // v2：旧版本会把黑场帧缓存下来，换 key 后旧黑封面不再命中，会重新多时间点取帧。
    "cover-v2|$bucket|${if (blurred) "blur" else "clear"}|${item.uriString}" +
        "|${item.sizeBytes}|${item.durationMs}"

/** 取帧候选时间（微秒）：避开片头黑场，多试几个位置。 */
internal fun coverCandidateTimesUs(durationMs: Long): List<Long> {
    if (durationMs <= 0) {
        return listOf(1_000L, 3_000L, 5_000L, 8_000L).map { it * 1_000L }
    }
    val maxMs = (durationMs - 500L).coerceAtLeast(0L)
    val candidatesMs = listOf(
        (durationMs * 0.06).toLong(),
        (durationMs * 0.14).toLong(),
        (durationMs * 0.28).toLong(),
        (durationMs * 0.45).toLong(),
        (durationMs * 0.65).toLong(),
        (durationMs * 0.82).toLong(),
        1_000L,
        3_000L,
        5_000L,
    )
    return candidatesMs
        .map { it.coerceIn(0L, maxMs) * 1_000L }
        .distinct()
}

/** 近乎纯黑的帧不算封面：绝大多数采样点都很暗才判定，避免误杀正常暗场景。 */
internal fun isNearBlackPixels(pixels: IntArray): Boolean {
    if (pixels.isEmpty()) return false
    var dark = 0
    var luminanceSum = 0L
    for (pixel in pixels) {
        val alpha = (pixel ushr 24) and 0xff
        val r = (pixel ushr 16) and 0xff
        val g = (pixel ushr 8) and 0xff
        val b = pixel and 0xff
        val luminance = if (alpha < 16) 0 else (r * 299 + g * 587 + b * 114) / 1000
        if (luminance <= 20) dark++
        luminanceSum += luminance
    }
    val average = luminanceSum.toDouble() / pixels.size
    return dark >= pixels.size * 0.985 && average <= 26.0
}

internal fun isNearBlackBitmap(bitmap: Bitmap): Boolean = runCatching {
    val source = if (bitmap.config == Bitmap.Config.HARDWARE) {
        bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching false
    } else {
        bitmap
    }
    val sample = Bitmap.createScaledBitmap(source, 24, 18, true)
    val pixels = IntArray(24 * 18)
    sample.getPixels(pixels, 0, 24, 0, 0, 24, 18)
    val result = isNearBlackPixels(pixels)
    if (sample !== source) sample.recycle()
    if (source !== bitmap) source.recycle()
    result
}.getOrDefault(false)

/** 从已打开的 retriever 多时间点取帧；全是黑场就返回 null，界面显示暗色占位。 */
internal fun extractNonBlackFrame(
    retriever: MediaMetadataRetriever,
    durationMs: Long,
): Bitmap? {
    val duration = if (durationMs > 0) {
        durationMs
    } else {
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
    }
    for (timeUs in coverCandidateTimesUs(duration)) {
        val frame = runCatching {
            retriever.getFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            )
        }.getOrNull() ?: continue
        if (!isNearBlackBitmap(frame)) return frame
        frame.recycle()
    }
    return null
}

private fun cachedCover(key: String): Bitmap? {
    val bitmap = ThumbnailCache.get(key) ?: return null
    if (isNearBlackBitmap(bitmap)) {
        ThumbnailCache.remove(key)
        return null
    }
    return bitmap
}

/** 只有本机文件封面才落盘；隐私空间/演示/网络的不存。 */
private fun coverDiskCacheable(item: VideoItem): Boolean {
    val uri = item.uriString
    if (item.id.startsWith("vault:") || item.folderPath == "vault") return false
    return uri.startsWith("content://") || uri.startsWith("file://")
}

private fun coverDiskFile(context: Context, item: VideoItem, bucket: Int, blurred: Boolean): File {
    val dir = File(context.applicationContext.cacheDir, "covers")
    val raw = coverMemoryKey(item, bucket, blurred)
    val hash = MessageDigest.getInstance("SHA-256")
        .digest(raw.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    return File(dir, "${if (blurred) "blur" else "clear"}-$hash.jpg")
}

/** 切到模糊/隐藏封面时清掉磁盘上的清晰版封面（模糊版保留）。 */
fun clearClearCoverDiskCache(context: Context) {
    runCatching {
        File(context.applicationContext.cacheDir, "covers")
            .listFiles()
            ?.filter { it.name.startsWith("clear-") }
            ?.forEach { it.delete() }
    }
}

private val coverWriteCounter = AtomicInteger(0)

/** 磁盘缓存上限约 64MB / 700 张，超了删最旧的；每写 50 张才检查一次，不拖慢滑动。 */
private fun pruneCoverDiskCache(dir: File) {
    if (coverWriteCounter.incrementAndGet() % 50 != 0) return
    runCatching {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        var count = files.size
        if (count <= 700 && total <= 64L * 1024 * 1024) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (count <= 600 && total <= 48L * 1024 * 1024) break
            total -= f.length()
            count--
            f.delete()
        }
    }
}

private fun writeCoverDiskCache(file: File, bitmap: Bitmap) {
    runCatching {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp" + Thread.currentThread().id)
        FileOutputStream(tmp).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
        }
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
        file.setLastModified(System.currentTimeMillis())
        file.parentFile?.let { pruneCoverDiskCache(it) }
    }
}

private fun readCoverDiskCache(file: File): Bitmap? {
    if (!file.isFile || file.length() <= 0) return null
    val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    if (bmp == null || isNearBlackBitmap(bmp)) {
        // 旧黑场封面直接删掉，重新多时间点取帧；取不到就显示暗色占位，不再纯黑。
        runCatching { file.delete() }
        return null
    }
    // 命中也更新时间，常用的不容易被清掉
    runCatching { file.setLastModified(System.currentTimeMillis()) }
    return bmp
}

/** 只查内存（不读盘、不抽帧）：列表首帧能直接显示就显示，不闪占位图。 */
fun peekThumbnail(item: VideoItem, coverMode: CoverMode, targetWidthPx: Int = 384): Bitmap? {
    if (coverMode == CoverMode.HIDDEN) return null
    val bucket = coverWidthBucket(targetWidthPx)
    val blurred = coverMode == CoverMode.BLUR
    cachedCover(coverMemoryKey(item, bucket, blurred))?.let { return it }
    if (!blurred) DemoThumbs.map[item.id]?.let { return it }
    return null
}

// 同一张封面只让一个线程去抽帧/读盘，其他的等它放进缓存（预取和可见项撞车时不重复干活）
private val coverLoadLocks = ConcurrentHashMap<String, Any>()

/**
 * 加载封面：内存 -> 磁盘 -> 抽帧，结果回填两级缓存。
 * blurred=true 时只落盘模糊版，并删掉同视频清晰版的磁盘缓存。
 * 调用方保证在 IO 线程。
 */
private fun loadCoverBitmap(
    context: Context,
    item: VideoItem,
    targetWidthPx: Int,
    blurred: Boolean,
): Bitmap? {
    val bucket = coverWidthBucket(targetWidthPx)
    val key = coverMemoryKey(item, bucket, blurred)
    cachedCover(key)?.let { return it }
    if (!blurred) DemoThumbs.map[item.id]?.let { return it }

    val lock = coverLoadLocks.getOrPut(key) { Any() }
    try {
        synchronized(lock) {
            cachedCover(key)?.let { return it }
            val cacheable = coverDiskCacheable(item)
            if (cacheable) {
                readCoverDiskCache(coverDiskFile(context, item, bucket, blurred))?.let {
                    ThumbnailCache.put(key, it)
                    return it
                }
            }
            val result = if (blurred) {
                // 源图只在内存里用：不写清晰版磁盘缓存
                val src = loadClearCoverInMemory(context, item, bucket) ?: return null
                makeBlurredCover(src, bucket)
            } else {
                loadClearCoverInMemory(context, item, bucket) ?: return null
            }
            ThumbnailCache.put(key, result)
            if (cacheable) {
                writeCoverDiskCache(coverDiskFile(context, item, bucket, blurred), result)
                if (blurred) {
                    // 模糊模式下不留清晰版在磁盘上（各档位都删）
                    for (b in listOf(256, 384, 512)) {
                        runCatching { coverDiskFile(context, item, b, false).delete() }
                    }
                }
            }
            return result
        }
    } finally {
        coverLoadLocks.remove(key, lock)
    }
}

/** 抽一帧清晰封面（只进内存缓存，不落盘；落盘由 loadCoverBitmap 决定）。 */
private fun loadClearCoverInMemory(context: Context, item: VideoItem, bucket: Int): Bitmap? {
    val clearKey = coverMemoryKey(item, bucket, false)
    cachedCover(clearKey)?.let { return it }
    DemoThumbs.map[item.id]?.let { return it }
    val uri = Uri.parse(item.uriString)
    var bitmap: Bitmap? = null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        (uri.scheme == "content" || uri.scheme == "file")
    ) {
        val systemThumb = runCatching {
            context.contentResolver.loadThumbnail(uri, Size(bucket, bucket * 9 / 16), null)
        }.getOrNull()
        if (systemThumb != null && !isNearBlackBitmap(systemThumb)) {
            bitmap = systemThumb
        } else {
            // 系统缩略图是黑场时不能直接用，继续自己多时间点抽帧。
            systemThumb?.recycle()
        }
    }
    if (bitmap == null) {
        bitmap = extractCoverFrame(context, item)
    }
    if (bitmap != null && bitmap.width > bucket) bitmap = scaleDown(bitmap, bucket)
    if (bitmap != null) ThumbnailCache.put(clearKey, bitmap)
    return bitmap
}

/**
 * 自己抽帧：优先真实文件路径，其次 content/file 地址，最后网络地址。
 * 继续观看里存的是旧记录时，文件路径/地址任一能打开就能拿到对应封面。
 */
private fun extractCoverFrame(context: Context, item: VideoItem): Bitmap? {
    val uri = Uri.parse(item.uriString)
    val path = item.filePath.ifBlank {
        when {
            uri.scheme == "file" -> uri.path ?: ""
            item.uriString.startsWith("/") -> item.uriString
            else -> ""
        }
    }
    val retriever = MediaMetadataRetriever()
    try {
        val openers = mutableListOf<() -> Unit>()
        if (path.isNotBlank() && File(path).isFile) {
            openers += { retriever.setDataSource(path) }
        }
        openers += { retriever.setDataSource(context, uri) }
        if (uri.scheme == "http" || uri.scheme == "https") {
            openers += { retriever.setDataSource(item.uriString, emptyMap()) }
        }
        for (open in openers) {
            try {
                open()
                return extractNonBlackFrame(retriever, item.durationMs)
            } catch (e: Exception) {
                // 这个来源打不开，再试下一个；已打开但全黑场则直接返回 null 显示占位。
                continue
            }
        }
        return null
    } finally {
        runCatching { retriever.release() }
    }
}

/**
 * 真模糊：先把图缩到极小（宽 18px，细节全丢），再放大，
 * 内容看不清，不是只盖一层半透明。结果同样进内存+磁盘缓存。
 */
private fun makeBlurredCover(src: Bitmap, bucket: Int): Bitmap {
    val tinyW = 18
    val tinyH = (src.height * tinyW / src.width.coerceAtLeast(1)).coerceIn(6, 32)
    val tiny = Bitmap.createScaledBitmap(src, tinyW, tinyH, true)
    val outW = bucket.coerceAtMost(384)
    val outH = (tinyH * outW / tinyW).coerceAtMost(outW * 9 / 16).coerceAtLeast(1)
    return Bitmap.createScaledBitmap(tiny, outW, outH, true)
}

fun loadThumbnail(context: Context, item: VideoItem, targetWidthPx: Int = 384): Bitmap? =
    loadCoverBitmap(context, item, targetWidthPx, blurred = false)

fun blurredThumbnail(context: Context, item: VideoItem, targetWidthPx: Int = 384): Bitmap? =
    loadCoverBitmap(context, item, targetWidthPx, blurred = true)

/** 预取一批封面进缓存（调用方控制并发和线程；已在内存的直接跳过）。 */
fun prefetchCover(context: Context, item: VideoItem, coverMode: CoverMode, targetWidthPx: Int) {
    if (coverMode == CoverMode.HIDDEN) return
    if (peekThumbnail(item, coverMode, targetWidthPx) != null) return
    runCatching {
        if (coverMode == CoverMode.BLUR) blurredThumbnail(context, item, targetWidthPx)
        else loadThumbnail(context, item, targetWidthPx)
    }
}

internal fun scaleCoverDown(src: Bitmap, maxWidth: Int): Bitmap = scaleDown(src, maxWidth)

private fun scaleDown(src: Bitmap, maxWidth: Int): Bitmap {
    if (src.width <= maxWidth) return src
    val ratio = maxWidth.toFloat() / src.width
    val h = (src.height * ratio).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(src, maxWidth, h, true)
}

/** 生成一张纯色渐变占位图（截图检查用）。 */
fun demoThumbBitmap(colorA: Int, colorB: Int): Bitmap {
    val w = 384
    val h = 216
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    val paint = android.graphics.Paint()
    paint.shader = android.graphics.LinearGradient(
        0f, 0f, w.toFloat(), h.toFloat(), colorA, colorB,
        android.graphics.Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    // 画几个色块模拟画面内容，方便看模糊效果
    paint.shader = null
    paint.color = 0x66FFFFFF
    canvas.drawCircle(w * 0.72f, h * 0.32f, 42f, paint)
    paint.color = 0x55000000
    canvas.drawRect(0f, h * 0.68f, w.toFloat(), h.toFloat(), paint)
    return bmp
}

fun decodeSampled(bytes: ByteArray, maxWidth: Int): Bitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    var sample = 1
    while (opts.outWidth / (sample * 2) >= maxWidth) sample *= 2
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
}

// ---------- 文件管理增强：隐藏文件夹 / 重命名 / 新视频通知 ----------

/**
 * 隐藏文件夹的存取：和 Store 用同一份 prefs（video_player / hidden_folders），
 * 这样文件夹页（拿不到同一个 Store 时）也能读写，视频页回来时重新读一遍就对齐。
 */
fun loadHiddenFoldersPref(context: Context): Set<String> =
    context.applicationContext
        .getSharedPreferences("video_player", Context.MODE_PRIVATE)
        .getStringSet("hidden_folders", emptySet())?.toSet() ?: emptySet()

fun setFolderHiddenPref(context: Context, path: String, hidden: Boolean) {
    val prefs = context.applicationContext
        .getSharedPreferences("video_player", Context.MODE_PRIVATE)
    val next = if (hidden) {
        loadHiddenFoldersPref(context) + path
    } else {
        loadHiddenFoldersPref(context) - path
    }
    prefs.edit().putStringSet("hidden_folders", next).apply()
}

sealed interface RenameOutcome {
    data object Success : RenameOutcome
    /** 系统要求用户先确认（Android 10+ 改别人的文件），确认后重试。 */
    data class NeedConsent(val intentSender: android.content.IntentSender) : RenameOutcome
    data class Failed(val reason: String) : RenameOutcome
}

/**
 * 给视频改名：MediaStore 的走 DISPLAY_NAME 更新，
 * 指定文件夹（SAF 文档）的走 renameDocument。失败把原因说清楚。
 */
fun renameVideoFile(context: Context, item: VideoItem, newFullName: String): RenameOutcome {
    val uri = Uri.parse(item.uriString)
    return try {
        val isDocument = runCatching {
            android.provider.DocumentsContract.isDocumentUri(context, uri)
        }.getOrDefault(false)
        if (isDocument) {
            val renamed = android.provider.DocumentsContract.renameDocument(
                context.contentResolver, uri, newFullName,
            )
            if (renamed != null) RenameOutcome.Success
            else RenameOutcome.Failed("这个文件夹不让改名，试试在文件管理里改")
        } else {
            val values = android.content.ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, newFullName)
            }
            val rows = context.contentResolver.update(uri, values, null, null)
            if (rows > 0) RenameOutcome.Success
            else RenameOutcome.Failed("没改成，文件可能已经被移走了")
        }
    } catch (e: SecurityException) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            e is android.app.RecoverableSecurityException
        ) {
            RenameOutcome.NeedConsent(e.userAction.actionIntent.intentSender)
        } else {
            RenameOutcome.Failed("系统不让改这个文件，试试在文件管理里改")
        }
    } catch (e: Exception) {
        RenameOutcome.Failed("没改成：${e.message ?: "不知道什么原因"}")
    }
}

/**
 * 扫描后检查有没有新视频：记录已见过的 id 集合，
 * 第一次只记不报；开关打开且有新视频时发一条通知。
 * 调用方要保证传的是全量列表（没在搜索、没限定文件夹），
 * 免得把子集当全量、之后误报。
 */
fun checkNewVideosAndNotify(
    context: Context,
    videos: List<VideoItem>,
    notifyEnabled: Boolean,
) {
    if (videos.isEmpty()) return
    // 演示/截图假数据不参与，免得污染记录
    if (videos.any { it.uriString.startsWith("demo://") }) return
    val prefs = context.applicationContext
        .getSharedPreferences("tools_seen_videos", Context.MODE_PRIVATE)
    val seen = if (prefs.contains("seen_ids")) {
        prefs.getStringSet("seen_ids", emptySet())?.toSet() ?: emptySet()
    } else {
        null
    }
    val currentIds = videos.map { it.id }
    val newIds = findNewVideoIds(seen, currentIds)
    // 已见集合只留当前还存在的，删掉的视频不占地方
    prefs.edit().putStringSet("seen_ids", currentIds.toSet()).apply()
    if (!notifyEnabled || newIds.isEmpty()) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.POST_NOTIFICATIONS,
        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
    ) return

    val newVideos = videos.filter { it.id in newIds.toSet() }
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
        as android.app.NotificationManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        manager.createNotificationChannel(
            android.app.NotificationChannel(
                "new_videos", "新视频提醒",
                android.app.NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
    }
    val openIntent = android.content.Intent(context, MainActivity::class.java).apply {
        flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or
            android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val pending = android.app.PendingIntent.getActivity(
        context, 7101, openIntent,
        android.app.PendingIntent.FLAG_UPDATE_CURRENT or
            android.app.PendingIntent.FLAG_IMMUTABLE,
    )
    val title = if (newVideos.size == 1) "发现 1 个新视频"
    else "发现 ${newVideos.size} 个新视频"
    val text = newVideos.firstOrNull()?.title ?: ""
    val notification = androidx.core.app.NotificationCompat
        .Builder(context, "new_videos")
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(
            androidx.core.app.NotificationCompat.BigTextStyle()
                .bigText(newVideos.take(5).joinToString("\n") { it.title })
        )
        .setContentIntent(pending)
        .setAutoCancel(true)
        .build()
    runCatching { manager.notify(7101, notification) }
}

/**
 * 隐藏文件夹的共享状态：视频页和文件夹页共用一份，改完立刻两边都生效，
 * 同时落盘到和 Store 相同的 prefs。外壳若把 Store 传给文件夹页，
 * 调用方还会顺手同步 Store.hiddenFolders。
 */
object HiddenFoldersState {
    private val state =
        androidx.compose.runtime.mutableStateOf<Set<String>>(emptySet())
    var folders: Set<String>
        get() = state.value
        private set(value) {
            state.value = value
        }
    private var initialized = false

    fun ensureLoaded(context: Context) {
        if (initialized) return
        initialized = true
        folders = loadHiddenFoldersPref(context)
    }

    fun setHidden(context: Context, path: String, hidden: Boolean) {
        ensureLoaded(context)
        folders = if (hidden) folders + path else folders - path
        setFolderHiddenPref(context, path, hidden)
    }
}
