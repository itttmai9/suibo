package app.shipinbofangqi.player

import android.content.ContentValues
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class PausedException : Exception("paused")
class CancelledException : Exception("cancelled")
class SpaceException(message: String) : Exception(message)

/**
 * 下载引擎（从旧「视频下载器」Engine.kt 移植并扩展）：
 * - directUrl 直下任意文件（视频/音乐/图片/普通文件，扩展名自动推断）
 * - page 本身是直链媒体（mp4/m3u8/mp3/jpg/pdf/zip 等）直接下
 * - page 是网页走解析（XVideos + 通用 og:video 兜底）
 * 成品保存到 Download/随播/（可按作者分文件夹，或用户自选文件夹），
 * savedUri 存成品 uri，savedName/fileName 存实际文件名。
 */
object Engine {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"

    /** 每任务目标高度：0=最高，720=优先720p没有就1080/最低更高档，360=低清。 */
    fun qualityMaxHeight(task: DownloadTask): Int = task.targetHeight.coerceAtLeast(0)

    fun isWifi(context: Context): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
            ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** 删除任务的临时分片目录（后台线程调用；下载线程可能还在写，稍等再删一次）。 */
    fun deleteWorkDirs(context: Context, ids: List<String>) {
        if (ids.isEmpty()) return
        val filesDir = context.applicationContext.filesDir
        Thread {
            ids.forEach { id -> File(filesDir, "work/$id").deleteRecursively() }
            Thread.sleep(1500)
            ids.forEach { id -> File(filesDir, "work/$id").deleteRecursively() }
        }.start()
    }

    /** 清掉不属于任何现存任务的孤儿临时目录。 */
    fun sweepOrphanWorkDirs(context: Context) {
        val filesDir = context.applicationContext.filesDir
        Thread {
            val alive = TaskStore.tasks.value.map { it.id }.toSet()
            File(filesDir, "work").listFiles()?.forEach { dir ->
                if (dir.name !in alive) dir.deleteRecursively()
            }
        }.start()
    }

    // ---------- 网络 ----------

    private fun open(
        url: String,
        referer: String? = null,
        cookie: String? = null,
        rangeFrom: Long = 0,
    ): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        conn.instanceFollowRedirects = false // 手动跟跳转，http->https 也能跟
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept", "*/*")
        if (!referer.isNullOrBlank()) conn.setRequestProperty("Referer", referer)
        if (!cookie.isNullOrBlank()) conn.setRequestProperty("Cookie", cookie)
        if (rangeFrom > 0) conn.setRequestProperty("Range", "bytes=$rangeFrom-")
        return conn
    }

    // 每个任务正在用的网络连接。点暂停/删除时直接断开，
    // 不用等当前分片/这一段数据慢慢下完，网络立刻停。
    private val activeConns =
        java.util.concurrent.ConcurrentHashMap<String, MutableSet<HttpURLConnection>>()

    private fun registerConn(taskId: String?, conn: HttpURLConnection): HttpURLConnection {
        if (taskId != null) {
            val set = activeConns.getOrPut(taskId) {
                java.util.Collections.synchronizedSet(mutableSetOf())
            }
            set += conn
        }
        return conn
    }

    private fun unregisterConn(taskId: String?, conn: HttpURLConnection) {
        if (taskId != null) activeConns[taskId]?.remove(conn)
    }

    /** 断开这个任务所有正在进行的网络连接（暂停/删除时调用）。 */
    fun cancelConnections(taskId: String) {
        val conns = activeConns[taskId]?.toList() ?: return
        conns.forEach { runCatching { it.disconnect() } }
    }

    /** 打开连接并手动跟随跳转（最多 5 次），返回最终连接（还没读 body）。 */
    private fun connect(
        url: String,
        referer: String? = null,
        cookie: String? = null,
        rangeFrom: Long = 0,
        taskId: String? = null,
    ): HttpURLConnection {
        var current = url
        repeat(6) {
            val conn = registerConn(taskId, open(current, referer, cookie, rangeFrom))
            val code = conn.responseCode
            if (code in intArrayOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                unregisterConn(taskId, conn)
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("服务器跳转地址为空（HTTP $code）")
                current = Parsers.resolveUrl(current, location).ifBlank { location }
            } else {
                return conn
            }
        }
        throw IOException("跳转次数太多，下载不了")
    }

    private fun fetchText(task: DownloadTask, url: String, referer: String?): String {
        val conn = connect(url, referer, task.cookie.ifBlank { null }, taskId = task.id)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("打开页面失败（HTTP $code）")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            unregisterConn(task.id, conn)
            runCatching { conn.disconnect() }
        }
    }

    private fun fetchBytes(task: DownloadTask, url: String, referer: String?): ByteArray {
        val conn = connect(url, referer, task.cookie.ifBlank { null }, taskId = task.id)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("下载失败（HTTP $code）")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            unregisterConn(task.id, conn)
            runCatching { conn.disconnect() }
        }
    }

    /** 下媒体文件时用的来源页：任务自带 referer 优先，其次页面链接。 */
    private fun mediaReferer(task: DownloadTask): String? =
        task.referer.ifBlank { task.page }.ifBlank { null }

    /** 打开网页时用的来源页：XVideos 沿用旧版做法，其他站用自带 referer 或源站。 */
    private fun pageReferer(task: DownloadTask): String? {
        if (task.referer.isNotBlank()) return task.referer
        if (task.page.contains("xvideos.", ignoreCase = true)) return "https://www.xvideos.com/"
        return Parsers.originOf(task.page).ifBlank { null }
    }

    @Volatile private var appContext: Context? = null

    private fun checkState(task: DownloadTask) {
        val current = TaskStore.byId(task.id) ?: throw CancelledException()
        if (current.status == TaskStatus.PAUSED) throw PausedException()
        if (current.status == TaskStatus.CANCELLED) throw CancelledException()
        val ctx = appContext
        if (ctx != null) {
            val wifiOnly = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("wifi_only", false)
            if (wifiOnly && !isWifi(ctx)) throw PausedException()
        }
    }

    private fun report(task: DownloadTask, onProgress: (DownloadTask) -> Unit) {
        // 上报进度前先看用户有没有点暂停/删除，点了就立刻停，
        // 不等下一个分片/下一段数据下完
        checkState(task)
        TaskStore.update(task)
        onProgress(task)
    }

    /**
     * 下载一个任务。onProgress 在进度变化时回调（已节流由调用方处理）。
     * 抛 PausedException / CancelledException 表示用户操作。
     */
    fun download(context: Context, task: DownloadTask, onProgress: (DownloadTask) -> Unit) {
        appContext = context.applicationContext
        val stat = android.os.StatFs(context.filesDir.absolutePath)
        val freeMb = stat.availableBytes / 1024 / 1024
        // 视频要拼分片、转封装，临时占用大；小文件不用卡那么严
        val needMb = if (task.kind == "video") 300 else 50
        if (freeMb < needMb) {
            throw SpaceException("手机剩余空间不足（只剩约 ${freeMb}MB），已暂停，清理空间后点继续")
        }
        task.status = TaskStatus.PARSING
        task.error = ""
        report(task, onProgress)

        val workDir = File(context.filesDir, "work/${task.id}").apply { mkdirs() }
        try {
            downloadInner(context, task, workDir, onProgress)
        } catch (e: CancelledException) {
            // 被删除：临时分片一起清掉，不留垃圾
            workDir.deleteRecursively()
            throw e
        }
    }

    private fun downloadInner(
        context: Context, task: DownloadTask, workDir: File,
        onProgress: (DownloadTask) -> Unit,
    ) {
        val maxHeight = qualityMaxHeight(task)
        val direct = task.directUrl.trim()
        val page = task.page.trim()

        when {
            // 1) 有直链：直接下，不解析网页
            direct.isNotBlank() -> {
                if (task.fileName.isBlank() && task.title.isBlank()) {
                    task.fileName = Parsers.fileNameFromUrl(direct)
                }
                if (Parsers.isHlsUrl(direct)) {
                    downloadHls(
                        context, task, direct, workDir,
                        maxHeight.coerceAtLeast(0), onProgress,
                    )
                } else {
                    downloadDirectFile(context, task, direct, workDir, onProgress)
                }
            }
            // 2) page 本身就是直链文件（mp4/m3u8/mp3/flac/jpg/png/pdf/zip 等）
            Parsers.isDirectMediaUrl(page) -> {
                if (task.fileName.isBlank() && task.title.isBlank()) {
                    task.fileName = Parsers.fileNameFromUrl(page)
                }
                if (Parsers.isHlsUrl(page)) {
                    downloadHls(
                        context, task, page, workDir,
                        maxHeight.coerceAtLeast(0), onProgress,
                    )
                } else {
                    downloadDirectFile(context, task, page, workDir, onProgress)
                }
            }
            // 3) page 是网页：解析出视频地址再下（XVideos + 通用兜底）
            page.isNotBlank() -> {
                val info = Parsers.parseVideoPage(fetchText(task, page, pageReferer(task)))
                if (task.title.isBlank() && info.title.isNotBlank()) task.title = info.title
                if (task.thumb.isBlank() && info.thumb.isNotBlank()) task.thumb = info.thumb
                // 没分片流时按目标高度在高/低直链里选：低清档用低链，其余用高链
                val directFromPage = if (maxHeight in 1..480) {
                    info.low.ifBlank { info.high }
                } else {
                    info.high.ifBlank { info.low }
                }
                when {
                    maxHeight >= 0 && info.hls.isNotBlank() ->
                        downloadHls(context, task, info.hls, workDir, maxHeight, onProgress)
                    directFromPage.isNotBlank() ->
                        downloadDirectFile(context, task, directFromPage, workDir, onProgress)
                    info.hls.isNotBlank() ->
                        // 选了「直链省流量」但页面只有分片流：能下总比失败强
                        downloadHls(context, task, info.hls, workDir, 0, onProgress)
                    else -> throw IllegalStateException(
                        "页面里没找到视频地址（可能已删、要登录或是 RED 视频）",
                    )
                }
            }
            else -> throw IllegalStateException("这个任务没有链接，下不了")
        }

        checkState(task)
        // 成功后清掉分片缓存
        workDir.deleteRecursively()
        task.status = TaskStatus.DONE
        task.finishedAt = System.currentTimeMillis()
        task.progress = 1f
        task.speedBps = 0
        TaskStore.update(task, persistNow = true)
        onProgress(task)
    }

    /**
     * 成品文件名的前半部分（不带扩展名）。
     * 有明确文件名就用它；否则作者 - 编号 - 标题（旧版规则）；再不行用链接里的文件名。
     */
    private fun buildBaseName(task: DownloadTask, url: String): String {
        if (task.fileName.isNotBlank()) {
            return Parsers.sanitizeFileName(Parsers.baseNameOf(task.fileName))
        }
        val parts = listOf(task.author, task.num, task.title)
            .filter { it.isNotBlank() }
        if (parts.isNotEmpty()) {
            return Parsers.sanitizeFileName(parts.joinToString(" - "))
        }
        val fromUrl = Parsers.baseNameOf(Parsers.fileNameFromUrl(url))
        if (fromUrl.isNotBlank()) return Parsers.sanitizeFileName(fromUrl)
        return when (task.kind) {
            "audio" -> "音乐"
            "image" -> "图片"
            "file" -> "文件"
            else -> "video"
        }
    }

    /** 按推断结果修正任务的 kind/mimeType（推断不出就保留任务自带的）。 */
    private fun refineKindAndMime(task: DownloadTask, url: String, ext: String) {
        val inferred = Parsers.kindForExtension(ext)
        if (inferred.isNotEmpty()) {
            // 分片流拼出来可能是纯音频，任务已标 audio 时不改回 video
            if (!(ext == "ts" && task.kind == "audio")) task.kind = inferred
        } else if (task.kind.isBlank()) {
            task.kind = Parsers.inferKind(url, task.mimeType, task.fileName)
        }
        if (task.mimeType.isBlank() || task.mimeType == "application/octet-stream") {
            task.mimeType = Parsers.mimeForExtension(ext)
        }
    }

    // ---------- 分片流（HLS） ----------

    private fun downloadHls(
        context: Context, task: DownloadTask, hlsUrl: String, workDir: File,
        maxHeight: Int, onProgress: (DownloadTask) -> Unit,
    ) {
        val referer = mediaReferer(task)
        val masterText = fetchText(task, hlsUrl, referer)
        val variants = Parsers.parseMaster(masterText, hlsUrl)
        val mediaUrl: String
        val mediaText: String
        if (variants.isNotEmpty()) {
            val chosen = Parsers.pickVariant(variants, maxHeight)
                ?: throw IllegalStateException("没找到可下载的清晰度")
            if (chosen.width > 0 && chosen.height > 0) {
                task.videoWidth = chosen.width
                task.videoHeight = chosen.height
            }
            mediaUrl = chosen.url
            mediaText = fetchText(task, mediaUrl, referer)
        } else {
            mediaUrl = hlsUrl
            mediaText = masterText
        }
        val playlist = Parsers.parseMedia(mediaText, mediaUrl)
        if (playlist.segments.isEmpty()) throw IllegalStateException("播放列表里没有分片")

        val key: ByteArray? = playlist.keyUrl?.let { fetchBytes(task, it, referer) }
        task.status = TaskStatus.DOWNLOADING
        task.totalBytes = 0 // 分片流总大小未知，界面用进度反推剩余时间
        task.segmentsTotal = playlist.segments.size
        report(task, onProgress)

        val threads = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getInt("segment_threads", 4).coerceIn(1, 16)
        val downloaded = java.util.concurrent.atomic.AtomicLong(0)
        val doneCount = java.util.concurrent.atomic.AtomicInteger(0)
        val nextIndex = java.util.concurrent.atomic.AtomicInteger(0)
        val failure = java.util.concurrent.atomic.AtomicReference<Exception?>(null)
        val reportLock = Any()
        var lastReportAt = System.currentTimeMillis()
        var lastBytes = 0L

        // 初始化段（fMP4 需要）
        val initFile = File(workDir, "init.bin")
        if (playlist.initUrl != null && (!initFile.exists() || initFile.length() == 0L)) {
            initFile.writeBytes(fetchBytes(task, playlist.initUrl, referer))
        }
        if (initFile.exists()) downloaded.addAndGet(initFile.length())

        fun reportProgress(force: Boolean = false) {
            synchronized(reportLock) {
                val now = System.currentTimeMillis()
                if (!force && now - lastReportAt < 500) return
                val bytes = downloaded.get()
                task.speedBps = Parsers.smoothSpeed(
                    task.speedBps,
                    (bytes - lastBytes) * 1000 / (now - lastReportAt).coerceAtLeast(1),
                )
                lastReportAt = now
                lastBytes = bytes
                task.segmentsDone = doneCount.get()
                task.downloadedBytes = bytes
                task.progress = doneCount.get().toFloat() / playlist.segments.size
                report(task, onProgress)
            }
        }

        // 多个分片并行下（默认 4 线程），已下的分片跳过，拼接仍按顺序
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        try {
            val workers = (0 until threads).map {
                pool.submit<Unit> {
                    while (failure.get() == null) {
                        val index = nextIndex.getAndIncrement()
                        if (index >= playlist.segments.size) break
                        val segment = playlist.segments[index]
                        try {
                            checkState(task)
                            val segFile = File(workDir, "seg_%05d.ts".format(index))
                            if (!segFile.exists() || segFile.length() == 0L) {
                                var lastError: Exception? = null
                                var ok = false
                                for (attempt in 1..3) {
                                    try {
                                        checkState(task)
                                        var bytes = fetchBytes(task, segment.url, referer)
                                        if (key != null) bytes = decrypt(
                                            bytes, key, playlist.keyIvHex, segment.sequence,
                                        )
                                        val tmp = File(
                                            workDir, "seg_%05d.part".format(index),
                                        )
                                        tmp.writeBytes(bytes)
                                        if (!tmp.renameTo(segFile)) {
                                            tmp.copyTo(segFile, overwrite = true)
                                            tmp.delete()
                                        }
                                        ok = true
                                        break
                                    } catch (e: PausedException) {
                                        throw e
                                    } catch (e: CancelledException) {
                                        throw e
                                    } catch (e: Exception) {
                                        lastError = e
                                        Thread.sleep(1000L * attempt)
                                    }
                                }
                                if (!ok) throw IllegalStateException(
                                    "第 ${index + 1} 个分片下载失败：${lastError?.message}",
                                )
                            }
                            downloaded.addAndGet(segFile.length())
                            doneCount.incrementAndGet()
                            reportProgress()
                        } catch (e: Exception) {
                            failure.compareAndSet(null, e)
                            break
                        }
                    }
                }
            }
            workers.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }
        failure.get()?.let { throw it }
        reportProgress(force = true)

        checkState(task)
        // 拼分片
        val merged = File(workDir, "merged.ts")
        FileOutputStream(merged).use { out ->
            if (initFile.exists()) FileInputStream(initFile).use { it.copyTo(out) }
            playlist.segments.indices.forEach { index ->
                FileInputStream(File(workDir, "seg_%05d.ts".format(index))).use { it.copyTo(out) }
            }
        }
        task.totalBytes = merged.length()
        task.downloadedBytes = merged.length()

        // 尝试转封装 mp4/m4a（不重新编码），失败保留 ts
        val baseName = buildBaseName(task, hlsUrl)
        val mp4 = File(workDir, "out.mp4")
        val remuxed = runCatching { remuxToMp4(merged, mp4) }.getOrDefault(false)
        if (remuxed && mp4.exists() && mp4.length() > 0) {
            val ext = if (task.kind == "audio") "m4a" else "mp4"
            val mime = if (task.kind == "audio") "audio/mp4" else "video/mp4"
            task.fileSize = mp4.length()
            if (task.kind != "audio") probeResolution(task, mp4)
            saveFinished(context, task, mp4, "$baseName.$ext", mime)
        } else {
            task.fileSize = merged.length()
            if (task.kind != "audio") probeResolution(task, merged)
            saveFinished(context, task, merged, "$baseName.ts", "video/mp2t")
            task.error = "拼好的文件没能转成 mp4，已保存为 .ts（多数播放器能播）"
        }
    }

    private fun decrypt(data: ByteArray, key: ByteArray, ivHex: String?, sequence: Long): ByteArray {
        val iv = ByteArray(16)
        if (!ivHex.isNullOrBlank()) {
            val hex = ivHex.padStart(32, '0').takeLast(32)
            for (i in 0 until 16) iv[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        } else {
            var seq = sequence
            for (i in 15 downTo 0) {
                iv[i] = (seq and 0xff).toByte()
                seq = seq shr 8
            }
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    // ---------- 直链文件（任意类型，支持断点续传） ----------

    private fun downloadDirectFile(
        context: Context, task: DownloadTask, url: String, workDir: File,
        onProgress: (DownloadTask) -> Unit,
    ) {
        task.status = TaskStatus.DOWNLOADING
        task.segmentsTotal = 0
        task.segmentsDone = 0
        val part = File(workDir, "direct.part")
        var existing = if (part.exists()) part.length() else 0L
        var serverFileName = ""
        var serverMime = ""
        var lastError: Exception? = null
        for (attempt in 1..3) {
            var conn: HttpURLConnection? = null
            try {
                checkState(task)
                val connection = connect(
                    url, mediaReferer(task), task.cookie.ifBlank { null }, existing,
                    taskId = task.id,
                )
                conn = connection
                val code = connection.responseCode
                if (code == 416 && existing > 0) break // 已下完
                if (code !in 200..299) throw IllegalStateException("下载失败（HTTP $code）")
                if (serverFileName.isBlank()) {
                    serverFileName = Parsers.contentDispositionFileName(
                        connection.getHeaderField("Content-Disposition"),
                    )
                }
                if (serverMime.isBlank()) {
                    serverMime = connection.contentType?.substringBefore(';')?.trim() ?: ""
                }
                val append = code == 206 && existing > 0
                if (!append) existing = 0
                val total = connection.contentLengthLong.let { if (it > 0) it + existing else 0L }
                task.totalBytes = total
                var downloaded = existing
                var lastReportAt = System.currentTimeMillis()
                var lastBytes = downloaded
                connection.inputStream.use { input ->
                    FileOutputStream(part, append).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            checkState(task)
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            task.downloadedBytes = downloaded
                            if (total > 0) task.progress = downloaded.toFloat() / total
                            val now = System.currentTimeMillis()
                            if (now - lastReportAt >= 500) {
                                task.speedBps = Parsers.smoothSpeed(
                                    task.speedBps,
                                    (downloaded - lastBytes) * 1000 /
                                        (now - lastReportAt).coerceAtLeast(1),
                                )
                                lastReportAt = now
                                lastBytes = downloaded
                                report(task, onProgress)
                            }
                        }
                    }
                }
                if (total > 0 && downloaded < total) {
                    throw IOException("连接中断，只下了 $downloaded/$total 字节")
                }
                lastError = null
                break
            } catch (e: PausedException) {
                throw e
            } catch (e: CancelledException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                existing = if (part.exists()) part.length() else 0L
                if (attempt < 3) Thread.sleep(1500L * attempt)
            } finally {
                conn?.let {
                    unregisterConn(task.id, it)
                    runCatching { it.disconnect() }
                }
            }
        }
        if (lastError != null) throw IllegalStateException("下载失败：${lastError.message}")
        if (!part.exists() || part.length() == 0L) throw IllegalStateException("下载到的文件是空的")
        task.downloadedBytes = part.length()
        task.totalBytes = part.length()
        task.fileSize = part.length()

        // 服务器给了文件名、任务自己没有，就用服务器的
        if (task.fileName.isBlank() && serverFileName.isNotBlank()) {
            task.fileName = serverFileName
        }
        val fallbackExt = when (task.kind) {
            "video" -> "mp4"
            "audio" -> "mp3"
            "image" -> "jpg"
            else -> "bin"
        }
        val ext = Parsers.inferExtension(
            task.fileName, url,
            task.mimeType.ifBlank { serverMime }, fallbackExt,
        )
        if (task.mimeType.isBlank() && serverMime.isNotBlank()) task.mimeType = serverMime
        refineKindAndMime(task, url, ext)
        if (task.kind == "video") probeResolution(task, part)
        val name = "${buildBaseName(task, url)}.$ext"
        saveFinished(context, task, part, name, task.mimeType)
    }

    /** 读成品文件的分辨率（已有就不覆盖，读不到保持 0，界面不显示）。 */
    private fun probeResolution(task: DownloadTask, file: File) {
        if (task.videoWidth > 0 && task.videoHeight > 0) return
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/")) continue
                if (format.containsKey(MediaFormat.KEY_WIDTH) &&
                    format.containsKey(MediaFormat.KEY_HEIGHT)
                ) {
                    task.videoWidth = format.getInteger(MediaFormat.KEY_WIDTH)
                    task.videoHeight = format.getInteger(MediaFormat.KEY_HEIGHT)
                }
                break
            }
        } catch (e: Exception) {
            // 读不到就不显示，不瞎编
        } finally {
            extractor.release()
        }
    }

    /** 用系统工具把 ts 转封装成 mp4，不重新编码。 */
    private fun remuxToMp4(input: File, output: File): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(input.absolutePath)
            val trackCount = extractor.trackCount
            if (trackCount == 0) return false
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val indexMap = mutableMapOf<Int, Int>()
            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                extractor.selectTrack(i)
                indexMap[i] = muxer.addTrack(format)
            }
            if (indexMap.isEmpty()) return false
            muxer.start()
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val track = extractor.sampleTrackIndex
                val outTrack = indexMap[track]
                if (outTrack != null) {
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = extractor.sampleTime
                    info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else 0
                    muxer.writeSampleData(outTrack, buffer, info)
                }
                extractor.advance()
            }
            muxer.stop()
            return true
        } catch (e: Exception) {
            return false
        } finally {
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    // ---------- 保存成品 ----------

    private data class SavedFile(val name: String, val uri: String)

    /**
     * 保存成品并把实际文件名/uri 写回任务。
     * saveToVault 的任务加密存进下载/随播（.suiboenc，文件名随机编号，
     * 内容和原标题都看不到）：临时成品本来就在 App 私有目录
     * （filesDir/work/<id>/），开着/锁着都能直接加密存入；没设置/认领
     * 没完成就挪进私有待存入区，下次解锁自动存入。明文全程相册看不到。
     */
    private fun saveFinished(
        context: Context, task: DownloadTask, source: File, name: String, mime: String,
    ) {
        if (task.mimeType.isBlank()) task.mimeType = mime
        if (!task.saveToVault) {
            val saved = saveToDownloads(context, source, name, mime, task.author)
            task.savedName = saved.name
            task.fileName = saved.name
            task.savedUri = saved.uri
            return
        }
        task.fileName = name
        task.savedName = name
        val kind = when (task.kind) {
            "video" -> VaultKind.VIDEO
            "audio" -> VaultKind.MUSIC
            "image" -> VaultKind.IMAGE
            else -> VaultKind.FILE
        }
        // 锁着也能直接加密存入（公钥包裹），不用等解锁
        run {
            val result = kotlinx.coroutines.runBlocking {
                Vault.importItem(
                    context,
                    VaultImportItem(
                        uriString = Uri.fromFile(source).toString(),
                        name = name,
                        kind = kind,
                        sizeBytes = source.length(),
                        width = task.videoWidth,
                        height = task.videoHeight,
                        mimeType = task.mimeType,
                        originalPath = "",
                    ),
                    deleteOriginal = true,
                )
            }
            if (result is VaultImportResult.Success) {
                task.savedUri = Vault.playbackUri(result.entry).toString()
                task.error = ""
                return
            }
            // 存入没成功但临时成品还在：退到待存入区，解锁后自动重试，不丢文件
            if (!source.exists()) {
                throw IllegalStateException("存入隐私空间失败，下载文件也不见了")
            }
        }
        val queued = Vault.enqueuePending(
            context, source, name, kind, task.mimeType, task.videoWidth, task.videoHeight,
        )
        if (!queued) throw IllegalStateException("保存到隐私空间待存入区失败")
        task.savedUri = "vault-pending"
        task.error = "已下载，解锁隐私空间后自动存入"
    }

    /**
     * 保存成品：选了自定义文件夹就存那里，否则 Download/随播/（可按作者分文件夹）。
     * 返回实际文件名（重名时系统/我们会改名）和成品 uri。
     */
    private fun saveToDownloads(
        context: Context, source: File, name: String, mime: String, author: String = "",
    ): SavedFile {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val authorFolder = if (prefs.getBoolean("author_folder", true) && author.isNotBlank()) {
            Parsers.sanitizeFileName(author)
        } else ""
        val treeUri = prefs.getString("save_dir_uri", "") ?: ""
        if (treeUri.isNotBlank()) {
            return saveToCustomDir(context, Uri.parse(treeUri), source, name, mime, authorFolder)
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/随播" +
                        if (authorFolder.isNotBlank()) "/$authorFolder" else "",
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("保存到下载文件夹失败")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(source).use { it.copyTo(out) }
                } ?: throw IllegalStateException("保存到下载文件夹失败")
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            // 重名时系统会自动改名，把实际名字读回来
            val actualName = runCatching {
                resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: name
            return SavedFile(actualName, uri.toString())
        } else {
            @Suppress("DEPRECATION")
            val baseDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "随播",
            )
            val dir = if (authorFolder.isNotBlank()) File(baseDir, authorFolder) else baseDir
            if (!dir.exists() && !dir.mkdirs()) {
                throw IllegalStateException("保存失败：建不了 Download/随播 文件夹（旧安卓需要存储权限）")
            }
            // 重名加序号
            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            var candidate = name
            var seq = 1
            while (File(dir, candidate).exists()) {
                candidate = "$base ($seq)$ext"
                seq++
            }
            val dest = File(dir, candidate)
            FileInputStream(source).use { input ->
                FileOutputStream(dest).use { input.copyTo(it) }
            }
            return SavedFile(candidate, Uri.fromFile(dest).toString())
        }
    }

    /** 保存到用户选的文件夹；重名自动加序号；写失败抛错，不假装成功。 */
    private fun saveToCustomDir(
        context: Context, treeUri: Uri, source: File, name: String, mime: String,
        authorFolder: String = "",
    ): SavedFile {
        var dir = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalStateException("保存失败：所选文件夹打不开，请在设置里重新选")
        if (!dir.exists() || !dir.canWrite()) {
            throw IllegalStateException("保存失败：所选文件夹不可写（可能已被删或授权失效），请在设置里重新选")
        }
        if (authorFolder.isNotBlank()) {
            val sub = dir.findFile(authorFolder)?.takeIf { it.isDirectory }
                ?: dir.createDirectory(authorFolder)
            if (sub != null) dir = sub
        }
        // 重名加序号：名字.mp4 -> 名字 (1).mp4
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var candidate = name
        var seq = 1
        while (dir.findFile(candidate) != null) {
            candidate = "$base ($seq)$ext"
            seq++
        }
        val file = dir.createFile(mime, candidate)
            ?: throw IllegalStateException("保存失败：在所选文件夹里建不了文件")
        try {
            val out = context.contentResolver.openOutputStream(file.uri)
                ?: throw IllegalStateException("保存失败：打不开所选文件夹的写入通道")
            out.use { stream ->
                FileInputStream(source).use { it.copyTo(stream) }
            }
        } catch (e: Exception) {
            runCatching { file.delete() }
            if (e is IllegalStateException) throw e
            throw IllegalStateException("保存到所选文件夹失败：${e.message}")
        }
        val written = file.length()
        if (written in 1 until source.length()) {
            runCatching { file.delete() }
            throw IllegalStateException("保存失败：文件没写完整（$written/${source.length()} 字节）")
        }
        return SavedFile(file.name ?: candidate, file.uri.toString())
    }
}
