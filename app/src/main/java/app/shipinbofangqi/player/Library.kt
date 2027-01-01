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
        MediaStore.Video.Media.DATE_MODIFIED,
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
            val modifiedIdx = cursor.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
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
                    dateModifiedSec = if (modifiedIdx >= 0) cursor.getLong(modifiedIdx) else 0L,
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
                val modifiedSec =
                    runCatching { child.lastModified() / 1000 }.getOrDefault(0L)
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
                    dateAddedSec = modifiedSec,
                    mimeType = child.type ?: "",
                    dateModifiedSec = modifiedSec,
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
        dateModifiedSec = if (uri.scheme == "file") {
            runCatching { File(uri.path ?: "").lastModified() / 1000 }.getOrDefault(0L)
        } else 0L,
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
 * 封面加载（提速版）：
 * - 内存 LruCache：按 uri + 大小档位 + 是否模糊 + 文件大小/修改时间做 key，
 *   命中直接显示、不闪占位；命中路径只查表，不再逐张做黑场检测（黑场在
 *   生产封面时就拦掉了，进缓存的一定不是黑的）；
 * - 磁盘缓存：cacheDir/covers，下采样后存 jpeg，下次打开 App 不用重新抽帧；
 *   写盘改异步单线程，不挡封面显示；旧版（v2 key / 旧档位）的磁盘封面
 *   仍能读到并迁移，不会因为升级把缓存全废掉重抽一遍；
 * - 全局有界并发：最多 6 路同时加载，预取最多占 3 路，可见行永远有
 *   自己的车道；同 key 只加载一次（可见行和预取撞车时合并，并把排队中
 *   的预取任务提成可见优先级）；滚出屏幕且还没开始的任务直接取消，
 *   不越积越多（旧版每批预取新建一个 Semaphore，滚动时并发无上限叠加，
 *   可见封面反而被预取挤得排不上队，这是之前慢的主要原因之一）；
 * - 失败/全黑场记负缓存（60 秒）：滚回来不再重复抽帧试错；
 * - 系统缩略图优先（API 29+ loadThumbnail，旧版 MediaStore Thumbnails），
 *   取不到/是黑场才自己多时间点抽帧兜底，且抽的是目标尺寸的缩放帧，
 *   不再把整帧原图（4K/1080p）解出来再缩小；
 * - 模糊模式只把模糊版落盘，生成模糊版时顺手删掉同视频的清晰版磁盘
 *   缓存，内存里也不留清晰版副本（省一半内存，能多缓存一倍封面）；
 * - 隐私空间（vault://）、演示数据、网络地址一律不落盘，空间封面走
 *   Vault 自己的内存缓存，这里不碰。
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

/**
 * 封面宽度分档：档位故意粗（列表类统一 320、网格 512），
 * 同一视频在列表/文件夹/继续观看/播放列表/下载页共用同一份缓存，
 * 不因为各页面显示宽差几十像素就重复抽帧、存多份。调用方传
 * 显示 dp × 密度换算的像素，这里就近归档。
 */
fun coverWidthBucket(targetWidthPx: Int): Int = when {
    targetWidthPx <= 256 -> 256
    targetWidthPx <= 400 -> 320
    targetWidthPx <= 640 -> 512
    else -> 640
}

private val coverBuckets = listOf(256, 320, 384, 512, 640)

/** 模糊封面实际存的宽度：本来就看不清，存一半宽足够，内存/磁盘都省。 */
internal fun blurredCoverWidth(bucket: Int): Int = (bucket / 2).coerceIn(96, 256)

/**
 * 封面缓存 key：档位 + 是否模糊 + uri + 文件大小 + 修改时间。
 * 时长不进 key：下载成品/旧记录时长常是 0，带上时长会和资料库里同一
 * 视频算出两个 key，白白重复抽帧。文件被替换时大小/修改时间会变，
 * 旧封面自动失效。
 */
internal fun coverCacheKey(
    uriString: String,
    sizeBytes: Long,
    dateModifiedSec: Long,
    bucket: Int,
    blurred: Boolean,
): String =
    // 模糊版升 v5：v4 强模糊成纯色块，作废重新生成中间档
    "${if (blurred) "cover-v5" else "cover-v3"}|$bucket|" +
        "${if (blurred) "blur" else "clear"}|$uriString" +
        "|$sizeBytes|$dateModifiedSec"

private fun coverMemoryKey(item: VideoItem, bucket: Int, blurred: Boolean): String =
    coverCacheKey(item.uriString, item.sizeBytes, item.dateModifiedSec, bucket, blurred)

/** 旧版 v2 key（只用于读旧磁盘缓存迁移，不再写入）。 */
private fun legacyCoverKey(item: VideoItem, bucket: Int, blurred: Boolean): String =
    "cover-v2|$bucket|${if (blurred) "blur" else "clear"}|${item.uriString}" +
        "|${item.sizeBytes}|${item.durationMs}"

/** 取帧候选时间（微秒）：避开片头黑场，多试几个位置。只在兜底抽帧时用。 */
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

/**
 * 兜底抽帧的目标尺寸：按视频宽高比把长边压到档位宽。
 * 宽高未知返回 null（调用方退回整帧抽取再缩小）。
 */
internal fun scaledFrameSize(
    videoWidth: Int,
    videoHeight: Int,
    bucket: Int,
): Pair<Int, Int>? {
    if (videoWidth <= 0 || videoHeight <= 0 || bucket <= 0) return null
    if (videoWidth >= videoHeight) {
        val h = (bucket.toLong() * videoHeight / videoWidth).toInt().coerceAtLeast(1)
        return bucket to h
    }
    // 竖屏：封面按宽裁剪显示，宽度给足档位、高按比例（上限 16:9 的反比），
    // 抽完再居中裁成 16:9 存，不把用不到的上下部分也存进缓存
    return bucket to (bucket.toLong() * videoHeight / videoWidth)
        .toInt().coerceIn(1, bucket * 16 / 9)
}

/**
 * 从已打开的 retriever 多时间点取帧；全是黑场就返回 null，界面显示暗色占位。
 * targetWidthPx>0 且知道视频宽高时抽缩放帧，不解整帧原图。
 */
internal fun extractNonBlackFrame(
    retriever: MediaMetadataRetriever,
    durationMs: Long,
    targetWidthPx: Int = 0,
    videoWidth: Int = 0,
    videoHeight: Int = 0,
): Bitmap? {
    val duration = if (durationMs > 0) {
        durationMs
    } else {
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
    }
    val scaled = scaledFrameSize(videoWidth, videoHeight, targetWidthPx)
    for (timeUs in coverCandidateTimesUs(duration)) {
        val frame = runCatching {
            if (scaled != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    scaled.first,
                    scaled.second,
                )
            } else {
                retriever.getFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                )
            }
        }.getOrNull() ?: continue
        if (!isNearBlackBitmap(frame)) return frame
        frame.recycle()
    }
    return null
}

/** 只有本机文件封面才落盘；隐私空间/演示/网络的不存。 */
private fun coverDiskCacheable(item: VideoItem): Boolean {
    val uri = item.uriString
    if (item.id.startsWith("vault:") || item.folderPath == "vault") return false
    return uri.startsWith("content://") || uri.startsWith("file://")
}

private fun coverDiskFileForKey(context: Context, key: String, blurred: Boolean): File {
    val dir = File(context.applicationContext.cacheDir, "covers")
    val hash = MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    return File(dir, "${if (blurred) "blur" else "clear"}-$hash.jpg")
}

private fun coverDiskFile(context: Context, item: VideoItem, bucket: Int, blurred: Boolean): File =
    coverDiskFileForKey(context, coverMemoryKey(item, bucket, blurred), blurred)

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

/** 磁盘缓存上限约 64MB / 700 张，超了删最旧的；每写 50 张才检查一次。 */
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

/**
 * 写盘走单独的低优先级单线程：封面先显示，jpeg 编码/落盘在后面慢慢做，
 * 不再挡在显示前面。队列里同文件重复写无害（后写覆盖）。
 */
private val coverDiskWriter = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
    Thread(r, "cover-disk-writer").apply {
        isDaemon = true
        priority = Thread.MIN_PRIORITY + 1
    }
}

private fun writeCoverDiskCacheAsync(file: File, bitmap: Bitmap) {
    runCatching { coverDiskWriter.execute { writeCoverDiskCache(file, bitmap) } }
}

/** 按目标宽下采样解码磁盘封面（旧档位的大图不整张解出来）。 */
private fun readCoverDiskCache(file: File, maxWidth: Int): Bitmap? {
    if (!file.isFile || file.length() <= 0) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        runCatching { file.delete() }
        return null
    }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = runCatching {
        BitmapFactory.decodeFile(file.absolutePath, opts)
    }.getOrNull()
    if (decoded == null || isNearBlackBitmap(decoded)) {
        // 坏文件/旧黑场封面直接删掉，重新取帧；取不到就显示暗色占位，不再纯黑。
        decoded?.recycle()
        runCatching { file.delete() }
        return null
    }
    val bmp = if (decoded.width > maxWidth) scaleDown(decoded, maxWidth) else decoded
    // 命中更新时间（一天最多写一次元数据，不给每次命中加磁盘写），
    // 常用的不容易被清掉
    if (System.currentTimeMillis() - file.lastModified() > 24L * 60 * 60 * 1000) {
        runCatching { file.setLastModified(System.currentTimeMillis()) }
    }
    return bmp
}

/**
 * 读磁盘封面：先新 key， miss 了再找旧版 v2 key 的各档位文件，
 * 读到就异步迁移写一份新 key，下次直接命中。升级不废缓存。
 */
private fun readCoverDiskCacheWithLegacy(
    context: Context,
    item: VideoItem,
    bucket: Int,
    blurred: Boolean,
    maxWidth: Int,
): Bitmap? {
    val file = coverDiskFile(context, item, bucket, blurred)
    readCoverDiskCache(file, maxWidth)?.let { return it }
    // 旧版模糊封面强度不对，不迁移复用，重新生成中间档
    if (blurred) return null
    for (legacyBucket in listOf(bucket, 384, 512, 256).distinct()) {
        val legacyFile = coverDiskFileForKey(
            context, legacyCoverKey(item, legacyBucket, blurred), blurred,
        )
        if (legacyFile == file) continue
        val bmp = readCoverDiskCache(legacyFile, maxWidth) ?: continue
        writeCoverDiskCacheAsync(file, bmp)
        return bmp
    }
    return null
}

// ---------- 有界并发 + 可见优先 + 去重/取消 ----------

enum class CoverPriority { VISIBLE, PREFETCH }

/**
 * 封面加载调度器（纯逻辑，不依赖 Android，可单测）：
 * - 最多 maxParallel 路同时跑，预取最多占 prefetchCap 路，
 *   可见任务永远有预留车道，不会被预取挤住；
 * - 同 key 只跑一次，后来者等同一结果；可见请求撞上排队中的预取
 *   任务时把它的优先级提上去；
 * - 等待者全走光（滚出屏幕/预取批次被取消）且任务还没开始时，
 *   任务直接取消不跑；已经在跑的让它跑完填缓存（路数有界，不堆积）。
 */
internal class CoverLoadGate<T>(
    private val maxParallel: Int = 6,
    private val prefetchCap: Int = 3,
) {
    internal inner class Task(
        val key: String,
        var priority: CoverPriority,
        val seq: Long,
        val loader: () -> T?,
    ) {
        val deferred = kotlinx.coroutines.CompletableDeferred<T?>()
        var waiters = 0
        var started = false
        var done = false
    }

    private val lock = Object()
    private val queue = ArrayDeque<Task>()
    private val inFlight = HashMap<String, Task>()
    private var running = 0
    private var runningPrefetch = 0
    private var nextSeq = 0L
    private var workersStarted = false

    /** 提交或加入同 key 的已有任务；调用方必须随后 awaitTask（配对增减等待者）。 */
    fun submit(key: String, priority: CoverPriority, loader: () -> T?): Task {
        synchronized(lock) {
            ensureWorkersLocked()
            val existing = inFlight[key]
            if (existing != null && !existing.done) {
                existing.waiters++
                if (priority == CoverPriority.VISIBLE &&
                    existing.priority == CoverPriority.PREFETCH && !existing.started
                ) {
                    existing.priority = CoverPriority.VISIBLE
                    lock.notifyAll()
                }
                return existing
            }
            val task = Task(key, priority, nextSeq++, loader)
            task.waiters = 1
            inFlight[key] = task
            queue.addLast(task)
            lock.notifyAll()
            return task
        }
    }

    suspend fun awaitTask(task: Task): T? {
        try {
            return task.deferred.await()
        } finally {
            releaseWaiter(task)
        }
    }

    /** 等待者离开：没人等且还没开始跑的任务取消掉，不白干活。 */
    fun releaseWaiter(task: Task) {
        synchronized(lock) {
            task.waiters--
            if (task.waiters <= 0 && !task.started && !task.done) {
                task.done = true
                queue.remove(task)
                if (inFlight[task.key] === task) inFlight.remove(task.key)
                task.deferred.complete(null)
                lock.notifyAll()
            }
        }
    }

    private fun ensureWorkersLocked() {
        if (workersStarted) return
        workersStarted = true
        repeat(maxParallel) { index ->
            Thread({ workerLoop() }, "cover-load-$index").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun workerLoop() {
        while (true) {
            val task: Task
            synchronized(lock) {
                while (true) {
                    val next = pickNextLocked()
                    if (next != null) {
                        task = next
                        break
                    }
                    lock.wait()
                }
                queue.remove(task)
                task.started = true
                running++
                if (task.priority == CoverPriority.PREFETCH) runningPrefetch++
            }
            val result = runCatching { task.loader() }.getOrNull()
            synchronized(lock) {
                running--
                if (task.priority == CoverPriority.PREFETCH) runningPrefetch--
                task.done = true
                if (inFlight[task.key] === task) inFlight.remove(task.key)
                lock.notifyAll()
            }
            task.deferred.complete(result)
        }
    }

    /**
     * 选下一个任务：可见优先（同级先来先跑）；预取在跑的达到上限时
     * 不再启动新预取，空车道留给随时可能来的可见行。
     */
    private fun pickNextLocked(): Task? {
        var bestVisible: Task? = null
        var bestPrefetch: Task? = null
        for (task in queue) {
            if (task.done) continue
            when (task.priority) {
                CoverPriority.VISIBLE ->
                    if (bestVisible == null || task.seq < bestVisible.seq) bestVisible = task
                CoverPriority.PREFETCH ->
                    if (bestPrefetch == null || task.seq < bestPrefetch.seq) bestPrefetch = task
            }
        }
        if (bestVisible != null) return bestVisible
        if (bestPrefetch != null && runningPrefetch < prefetchCap) return bestPrefetch
        return null
    }
}

/**
 * 失败负缓存：抽不到/全黑场的封面记一段时间，滚动回来不重复试错抽帧。
 * 过期后下次再试（文件后来被系统扫到、瞬时读失败等情况能自愈）。
 */
internal class CoverNegativeCache(
    private val ttlMs: Long = 60_000L,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val failedAt = ConcurrentHashMap<String, Long>()

    fun isFailed(key: String): Boolean {
        val at = failedAt[key] ?: return false
        if (clock() - at >= ttlMs) {
            failedAt.remove(key, at)
            return false
        }
        return true
    }

    fun markFailed(key: String) {
        // 顺手清掉过期的，免得表无限长
        if (failedAt.size > 512) {
            val now = clock()
            failedAt.entries.removeIf { now - it.value >= ttlMs }
        }
        failedAt[key] = clock()
    }

    fun clearFailed(key: String) {
        failedAt.remove(key)
    }
}

private val coverGate = CoverLoadGate<Bitmap>(maxParallel = 6, prefetchCap = 3)
private val coverNegativeCache = CoverNegativeCache()

/**
 * 把一次位图加载（音乐封面/下载封面图等共用链路）也纳入同一调度：
 * 有界并发 + 同 key 去重 + 失败负缓存。loader 在调度线程上跑。
 */
internal suspend fun loadBitmapCoalesced(
    key: String,
    priority: CoverPriority = CoverPriority.VISIBLE,
    loader: () -> Bitmap?,
): Bitmap? {
    if (coverNegativeCache.isFailed(key)) return null
    val task = coverGate.submit(key, priority) {
        val result = loader()
        if (result == null) coverNegativeCache.markFailed(key)
        else coverNegativeCache.clearFailed(key)
        result
    }
    return coverGate.awaitTask(task)
}

/** 只查内存（不读盘、不抽帧）：列表首帧能直接显示就显示，不闪占位图。 */
fun peekThumbnail(item: VideoItem, coverMode: CoverMode, targetWidthPx: Int = 384): Bitmap? {
    if (coverMode == CoverMode.HIDDEN) return null
    val bucket = coverWidthBucket(targetWidthPx)
    val blurred = coverMode == CoverMode.BLUR
    ThumbnailCache.get(coverMemoryKey(item, bucket, blurred))?.let { return it }
    if (!blurred) DemoThumbs.map[item.id]?.let { return it }
    return null
}

// 清晰版抽取的 per-key 锁：模糊/正常两种请求撞车时只抽一次
private val clearCoverLocks = ConcurrentHashMap<String, Any>()

/**
 * 加载封面核心（阻塞式，只在调度线程上跑）：
 * 内存 -> 磁盘（含旧缓存迁移）-> 系统缩略图 -> 兜底抽帧，
 * 结果回填内存，落盘异步。blurred 时只落盘模糊版并删清晰版磁盘缓存。
 */
private fun loadCoverBitmap(
    context: Context,
    item: VideoItem,
    targetWidthPx: Int,
    blurred: Boolean,
): Bitmap? {
    val bucket = coverWidthBucket(targetWidthPx)
    val key = coverMemoryKey(item, bucket, blurred)
    ThumbnailCache.get(key)?.let { return it }
    if (!blurred) DemoThumbs.map[item.id]?.let { return it }
    if (coverNegativeCache.isFailed(key)) return null

    val cacheable = coverDiskCacheable(item)
    val maxWidth = if (blurred) blurredCoverWidth(bucket) else bucket
    if (cacheable) {
        readCoverDiskCacheWithLegacy(context, item, bucket, blurred, maxWidth)?.let {
            ThumbnailCache.put(key, it)
            coverNegativeCache.clearFailed(key)
            return it
        }
    }
    val result = if (blurred) {
        // 源图只在内存里用：不写清晰版磁盘缓存，模糊版做好后内存里也不留清晰版
        val src = loadClearCoverInMemory(context, item, bucket)
        if (src == null) {
            null
        } else {
            val made = makeBlurredCover(src, bucket)
            ThumbnailCache.remove(coverMemoryKey(item, bucket, false))
            made
        }
    } else {
        loadClearCoverInMemory(context, item, bucket)
    }
    if (result == null) {
        coverNegativeCache.markFailed(key)
        return null
    }
    coverNegativeCache.clearFailed(key)
    ThumbnailCache.put(key, result)
    if (cacheable) {
        // 先显示再落盘：jpeg 编码不挡封面出现
        writeCoverDiskCacheAsync(coverDiskFile(context, item, bucket, blurred), result)
        if (blurred) {
            // 模糊模式下不留清晰版在磁盘上（各档位 + 旧 key 都删，异步做）
            val appContext = context.applicationContext
            runCatching {
                coverDiskWriter.execute {
                    for (b in coverBuckets) {
                        runCatching { coverDiskFile(appContext, item, b, false).delete() }
                        runCatching {
                            coverDiskFileForKey(
                                appContext, legacyCoverKey(item, b, false), false,
                            ).delete()
                        }
                    }
                }
            }
        }
    }
    return result
}

/** 抽一帧清晰封面（只进内存缓存，不落盘；落盘由 loadCoverBitmap 决定）。 */
private fun loadClearCoverInMemory(context: Context, item: VideoItem, bucket: Int): Bitmap? {
    val clearKey = coverMemoryKey(item, bucket, false)
    ThumbnailCache.get(clearKey)?.let { return it }
    DemoThumbs.map[item.id]?.let { return it }
    val lock = clearCoverLocks.getOrPut(clearKey) { Any() }
    try {
        synchronized(lock) {
            ThumbnailCache.get(clearKey)?.let { return it }
            var bitmap = loadSystemThumbnail(context, item, bucket)
            if (bitmap == null) {
                bitmap = extractCoverFrame(context, item, bucket)
            }
            if (bitmap != null) bitmap = cropCoverTo16x9(bitmap)
            if (bitmap != null && bitmap.width > bucket) bitmap = scaleDown(bitmap, bucket)
            if (bitmap != null) ThumbnailCache.put(clearKey, bitmap)
            return bitmap
        }
    } finally {
        clearCoverLocks.remove(clearKey, lock)
    }
}

/**
 * 系统缩略图优先：系统媒体库通常已经备好，拿来就能用，
 * 比自己开 retriever 抽帧快得多。黑场缩略图不用，交给兜底抽帧。
 */
private fun loadSystemThumbnail(context: Context, item: VideoItem, bucket: Int): Bitmap? {
    val uri = Uri.parse(item.uriString)
    if (uri.scheme != "content" && uri.scheme != "file") return null
    var bitmap: Bitmap? = null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        bitmap = runCatching {
            context.contentResolver.loadThumbnail(
                uri, Size(bucket, bucket * 9 / 16), null,
            )
        }.getOrNull()
    } else {
        // Android 10 以前：MediaStore 缩略图表（只有媒体库视频有）
        val mediaId = mediaStoreVideoId(item.uriString)
        if (mediaId != null) {
            @Suppress("DEPRECATION")
            bitmap = runCatching {
                MediaStore.Video.Thumbnails.getThumbnail(
                    context.contentResolver,
                    mediaId,
                    MediaStore.Video.Thumbnails.MINI_KIND,
                    null,
                )
            }.getOrNull()
        }
    }
    if (bitmap != null && isNearBlackBitmap(bitmap)) {
        bitmap.recycle()
        return null
    }
    return bitmap
}

/** 从 content://media/.../video/media/<id> 里取媒体库 id；不是这种地址返回 null。 */
internal fun mediaStoreVideoId(uriString: String): Long? {
    if (!uriString.startsWith("content://media/")) return null
    if (!uriString.contains("/video/")) return null
    return uriString.substringAfterLast('/').substringBefore('?').toLongOrNull()
}

/**
 * 自己抽帧兜底：优先真实文件路径，其次 content/file 地址，最后网络地址。
 * 继续观看里存的是旧记录时，文件路径/地址任一能打开就能拿到对应封面。
 */
private fun extractCoverFrame(context: Context, item: VideoItem, bucket: Int): Bitmap? {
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
                return extractNonBlackFrame(
                    retriever, item.durationMs,
                    targetWidthPx = bucket,
                    videoWidth = item.width,
                    videoHeight = item.height,
                )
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
 * 模糊封面的极小图宽度：12px。
 * 多档渲染对比：18px 旧版轮廓太清楚，7px 三遍平均只剩纯色块像占位图；
 * 12px 加一遍邻域平均保留画面明暗分布和大概轮廓，细节看不清。
 */
internal const val BLUR_TINY_WIDTH = 12

/** 极小图上的邻域平均遍数：一遍即可，再多会糊成纯色。 */
internal const val BLUR_PASSES = 1

/**
 * 真模糊：先把图缩到极小（宽 12px），在极小图上做一遍邻域平均，
 * 最后放大到存图宽度。能看出是模糊的画面，但看不清内容。
 * 结果同样进内存+磁盘缓存（模糊版只存模糊的）。
 */
internal fun makeBlurredCover(src: Bitmap, bucket: Int): Bitmap {
    val tinyW = BLUR_TINY_WIDTH
    val tinyH = ((src.height.toFloat() * tinyW / src.width.coerceAtLeast(1)) + 0.5f).toInt().coerceIn(3, 16)
    var tiny = Bitmap.createScaledBitmap(src, tinyW, tinyH, true)
    // 极小图上一遍 3x3 平均，抹掉细节但保留明暗分布
    repeat(BLUR_PASSES) {
        val px = IntArray(tinyW * tinyH)
        tiny.getPixels(px, 0, tinyW, 0, 0, tinyW, tinyH)
        val blurredPx = boxBlurPixels(px, tinyW, tinyH)
        val next = Bitmap.createBitmap(tinyW, tinyH, Bitmap.Config.ARGB_8888)
        next.setPixels(blurredPx, 0, tinyW, 0, 0, tinyW, tinyH)
        if (tiny !== src) tiny.recycle()
        tiny = next
    }
    val outW = blurredCoverWidth(bucket)
    val outH = (tinyH * outW / tinyW).coerceAtMost(outW * 9 / 16).coerceAtLeast(1)
    val out = Bitmap.createScaledBitmap(tiny, outW, outH, true)
    if (tiny !== out) tiny.recycle()
    return out
}

/** 3x3 邻域平均（边缘夹取），纯逻辑可单测。 */
internal fun boxBlurPixels(px: IntArray, w: Int, h: Int): IntArray {
    if (w <= 0 || h <= 0 || px.size < w * h) return px.copyOf()
    val out = IntArray(w * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            var r = 0; var g = 0; var b = 0; var n = 0
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val sx = (x + dx).coerceIn(0, w - 1)
                    val sy = (y + dy).coerceIn(0, h - 1)
                    val c = px[sy * w + sx]
                    r += (c shr 16) and 0xff
                    g += (c shr 8) and 0xff
                    b += c and 0xff
                    n++
                }
            }
            out[y * w + x] = (0xff shl 24) or ((r / n) shl 16) or
                ((g / n) shl 8) or (b / n)
        }
    }
    return out
}

/**
 * 异步加载封面（列表行用）：走全局调度，可见优先、同图去重、
 * 滚出屏幕自动取消还没开始的任务。内存命中直接返回不排队。
 */
suspend fun loadCoverAsync(
    context: Context,
    item: VideoItem,
    coverMode: CoverMode,
    targetWidthPx: Int = 384,
    priority: CoverPriority = CoverPriority.VISIBLE,
): Bitmap? {
    if (coverMode == CoverMode.HIDDEN) return null
    peekThumbnail(item, coverMode, targetWidthPx)?.let { return it }
    val blurred = coverMode == CoverMode.BLUR
    val key = coverMemoryKey(item, coverWidthBucket(targetWidthPx), blurred)
    if (coverNegativeCache.isFailed(key)) return null
    val appContext = context.applicationContext
    val task = coverGate.submit(key, priority) {
        loadCoverBitmap(appContext, item, targetWidthPx, blurred)
    }
    return coverGate.awaitTask(task)
}

/**
 * 同步版（下载成品等已有调用方，须在后台线程调用）：
 * 同样走全局调度有界并发，不再自己开一堆线程抽帧。
 */
fun loadThumbnail(context: Context, item: VideoItem, targetWidthPx: Int = 384): Bitmap? {
    peekThumbnail(item, CoverMode.NORMAL, targetWidthPx)?.let { return it }
    return kotlinx.coroutines.runBlocking {
        loadCoverAsync(context, item, CoverMode.NORMAL, targetWidthPx)
    }
}

fun blurredThumbnail(context: Context, item: VideoItem, targetWidthPx: Int = 384): Bitmap? {
    peekThumbnail(item, CoverMode.BLUR, targetWidthPx)?.let { return it }
    return kotlinx.coroutines.runBlocking {
        loadCoverAsync(context, item, CoverMode.BLUR, targetWidthPx)
    }
}

/** 预取一张封面进缓存（低优先级，不抢可见行的车道；已在内存直接跳过）。 */
suspend fun prefetchCover(
    context: Context,
    item: VideoItem,
    coverMode: CoverMode,
    targetWidthPx: Int,
) {
    if (coverMode == CoverMode.HIDDEN) return
    if (peekThumbnail(item, coverMode, targetWidthPx) != null) return
    loadCoverAsync(context, item, coverMode, targetWidthPx, CoverPriority.PREFETCH)
}

internal fun scaleCoverDown(src: Bitmap, maxWidth: Int): Bitmap = scaleDown(src, maxWidth)

/**
 * 封面都显示在 16:9 框里（ContentScale.Crop）：竖屏帧先居中裁成 16:9，
 * 内存/磁盘里不存用不到的上下部分。横屏/接近 16:9 的原样返回。
 */
private fun cropCoverTo16x9(src: Bitmap): Bitmap {
    val targetH = src.width * 9 / 16
    if (targetH <= 0 || src.height <= targetH + 2) return src
    val top = (src.height - targetH) / 2
    val out = runCatching {
        Bitmap.createBitmap(src, 0, top, src.width, targetH)
    }.getOrNull() ?: return src
    if (out !== src) src.recycle()
    return out
}

private fun scaleDown(src: Bitmap, maxWidth: Int): Bitmap {
    if (src.width <= maxWidth) return src
    val ratio = maxWidth.toFloat() / src.width
    val h = (src.height * ratio).toInt().coerceAtLeast(1)
    val out = Bitmap.createScaledBitmap(src, maxWidth, h, true)
    if (out !== src) src.recycle()
    return out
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
