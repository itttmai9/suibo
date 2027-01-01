package app.shipinbofangqi.player

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class TaskStatus { QUEUED, PARSING, DOWNLOADING, PAUSED, DONE, FAILED, CANCELLED }

/**
 * 一个下载任务。
 * 旧字段全部保留（兼容旧下载器的数据格式），新增：
 * directUrl 直链（嗅探/脚本给的真实文件地址，有它就不解析网页）、
 * kind 类型（video/audio/image/file）、mimeType、referer、cookie（下直链时带上）、
 * savedUri 成品的 uri（点已完成任务打开用）、fileName 成品文件名。
 */
data class DownloadTask(
    val id: String = UUID.randomUUID().toString(),
    var title: String = "",
    var page: String = "",
    var author: String = "",
    var num: String = "",
    var status: TaskStatus = TaskStatus.QUEUED,
    var progress: Float = 0f,
    var downloadedBytes: Long = 0,
    var totalBytes: Long = 0,
    var segmentsDone: Int = 0,
    var segmentsTotal: Int = 0,
    var speedBps: Long = 0,
    var error: String = "",
    var savedName: String = "",
    var thumb: String = "",
    var retryCount: Int = 0,
    var nextRetryAt: Long = 0,
    var finishedAt: Long = 0,
    var fileSize: Long = 0,
    var videoWidth: Int = 0,
    var videoHeight: Int = 0,
    var createdAt: Long = System.currentTimeMillis(),
    var directUrl: String = "",
    var kind: String = "video",
    var mimeType: String = "",
    var referer: String = "",
    var cookie: String = "",
    var savedUri: String = "",
    var fileName: String = "",
    // 下载完直接存入隐私空间（构造传参/copy/直接赋值都支持）；通知和列表不显示真实标题
    var saveToVault: Boolean = false,
    // 目标清晰度高度：0=最高，720=优先720p没有就1080/最低更高档，360=低清
    var targetHeight: Int = 0,
) {
    /** 列表里显示的标题：优先标题，其次文件名，最后链接里的文件名，不显示一长串网址。 */
    fun displayTitle(): String {
        if (title.isNotBlank()) return title
        if (fileName.isNotBlank()) return fileName
        if (savedName.isNotBlank()) return savedName
        val fromUrl = Parsers.fileNameFromUrl(directUrl.ifBlank { page })
        if (fromUrl.isNotBlank()) return fromUrl
        return directUrl.ifBlank { page }
    }

    fun dedupeKey(): String = Parsers.dedupeKeyFor(page, directUrl)

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("title", title); put("page", page)
        put("author", author); put("num", num); put("status", status.name)
        put("progress", progress.toDouble()); put("downloadedBytes", downloadedBytes)
        put("totalBytes", totalBytes); put("segmentsDone", segmentsDone)
        put("segmentsTotal", segmentsTotal); put("error", error)
        put("savedName", savedName); put("createdAt", createdAt)
        put("thumb", thumb); put("retryCount", retryCount)
        put("nextRetryAt", nextRetryAt); put("finishedAt", finishedAt)
        put("fileSize", fileSize); put("videoWidth", videoWidth)
        put("videoHeight", videoHeight)
        put("directUrl", directUrl); put("kind", kind); put("mimeType", mimeType)
        put("referer", referer); put("cookie", cookie)
        put("savedUri", savedUri); put("fileName", fileName)
        put("saveToVault", saveToVault)
        put("targetHeight", targetHeight)
    }

    companion object {
        fun fromJson(o: JSONObject): DownloadTask = DownloadTask(
            id = o.optString("id", UUID.randomUUID().toString()),
            title = o.optString("title"), page = o.optString("page"),
            author = o.optString("author"), num = o.optString("num"),
            status = runCatching { TaskStatus.valueOf(o.optString("status")) }
                .getOrDefault(TaskStatus.QUEUED),
            progress = o.optDouble("progress", 0.0).toFloat(),
            downloadedBytes = o.optLong("downloadedBytes"),
            totalBytes = o.optLong("totalBytes"),
            segmentsDone = o.optInt("segmentsDone"),
            segmentsTotal = o.optInt("segmentsTotal"),
            error = o.optString("error"), savedName = o.optString("savedName"),
            thumb = o.optString("thumb"), retryCount = o.optInt("retryCount"),
            nextRetryAt = o.optLong("nextRetryAt"), finishedAt = o.optLong("finishedAt"),
            fileSize = o.optLong("fileSize"), videoWidth = o.optInt("videoWidth"),
            videoHeight = o.optInt("videoHeight"),
            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
            directUrl = o.optString("directUrl"),
            kind = o.optString("kind", "video").ifBlank { "video" },
            mimeType = o.optString("mimeType"),
            referer = o.optString("referer"),
            cookie = o.optString("cookie"),
            savedUri = o.optString("savedUri"),
            fileName = o.optString("fileName"),
            saveToVault = o.optBoolean("saveToVault", false),
            targetHeight = o.optInt("targetHeight", 0),
        )
    }
}

/**
 * 重启恢复判定（纯逻辑，单测覆盖）：
 * 等待中（QUEUED）和上次下载中断（PARSING/DOWNLOADING）的任务自动接着下；
 * 用户手动暂停（PAUSED）保持暂停，已完成/失败/取消不碰。
 */
object DownloadResume {
    fun isResumable(status: TaskStatus): Boolean =
        status == TaskStatus.QUEUED ||
            status == TaskStatus.PARSING ||
            status == TaskStatus.DOWNLOADING

    fun resumable(tasks: List<DownloadTask>): List<DownloadTask> =
        tasks.filter { isResumable(it.status) }

    /** 上次进程被杀时正在跑的任务 id，恢复时回队列断点续传。 */
    fun interruptedIds(tasks: List<DownloadTask>): List<String> =
        tasks.filter {
            it.status == TaskStatus.PARSING || it.status == TaskStatus.DOWNLOADING
        }.map { it.id }
}

/** 任务仓库：内存 StateFlow + 文件持久化，重启不丢。 */
object TaskStore {
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks
    private var file: File? = null
    // 已删除任务的墓碑：下载线程迟到的进度更新不能把删掉的任务写回来
    private val deletedIds = mutableSetOf<String>()

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        file = File(context.filesDir, "tasks.json")
        val f = file!!
        if (f.exists()) {
            runCatching {
                val arr = JSONArray(f.readText())
                val list = (0 until arr.length()).map { DownloadTask.fromJson(arr.getJSONObject(it)) }
                // 上次没下完的，重启后回到等待队列（分片还在，可续传）；
                // 手动暂停的保持暂停
                val interrupted = DownloadResume.interruptedIds(list).toSet()
                list.forEach {
                    if (it.id in interrupted) it.status = TaskStatus.QUEUED
                    it.speedBps = 0
                }
                _tasks.value = list
            }
        }
    }

    /**
     * 添加任务并查重，返回 (新增数, 跳过数)。
     * 已完成/已在队列的都算重复；页面和直链都为空的跳过。
     */
    @Synchronized
    fun add(newTasks: List<DownloadTask>): Pair<Int, Int> {
        if (newTasks.isEmpty()) return 0 to 0
        val existingKeys = _tasks.value.map { it.dedupeKey() }.toMutableSet()
        val fresh = mutableListOf<DownloadTask>()
        var skipped = 0
        newTasks.forEach { task ->
            val key = task.dedupeKey()
            if ((task.page.isBlank() && task.directUrl.isBlank()) || key in existingKeys) {
                skipped++
            } else {
                existingKeys += key
                fresh += task
            }
        }
        if (fresh.isNotEmpty()) {
            _tasks.value = _tasks.value + fresh
            persist()
        }
        return fresh.size to skipped
    }

    @Synchronized
    fun update(task: DownloadTask, persistNow: Boolean = false) {
        if (task.id in deletedIds) return
        _tasks.value = _tasks.value.map { existing ->
            if (existing.id != task.id) {
                existing
            } else {
                val copy = task.copy()
                // 下载线程拿的是旧副本，它上报进度（解析中/下载中）时
                // 不能把用户刚点的「已暂停/已取消」覆盖回去——
                // 以前就是这样，点暂停后不到一秒又被进度上报改回下载中，
                // 线程检查状态时永远看不到暂停，等于暂停没反应。
                // 进度数字照常更新，只保住用户定的状态。
                if ((existing.status == TaskStatus.PAUSED ||
                        existing.status == TaskStatus.CANCELLED) &&
                    (copy.status == TaskStatus.PARSING ||
                        copy.status == TaskStatus.DOWNLOADING)
                ) {
                    copy.status = existing.status
                    copy.speedBps = 0
                }
                copy
            }
        }
        if (persistNow) persist()
    }

    /** 删除单个任务，返回是否删掉。 */
    @Synchronized
    fun remove(id: String): Boolean {
        val existed = _tasks.value.any { it.id == id }
        deletedIds += id
        _tasks.value = _tasks.value.filter { it.id != id }
        persist()
        return existed
    }

    /** 批量删除，返回实际删掉的 id 列表（用来清临时文件）。 */
    @Synchronized
    fun removeMany(ids: Collection<String>): List<String> {
        if (ids.isEmpty()) return emptyList()
        val idSet = ids.toSet()
        val removed = _tasks.value.filter { it.id in idSet }.map { it.id }
        deletedIds += removed
        _tasks.value = _tasks.value.filter { it.id !in idSet }
        persist()
        return removed
    }

    /** 清空已完成/已取消，返回被删任务的 id 列表（用来清临时文件）。 */
    @Synchronized
    fun clearFinished(): List<String> {
        val removed = _tasks.value.filter {
            it.status == TaskStatus.DONE || it.status == TaskStatus.CANCELLED
        }.map { it.id }
        deletedIds += removed
        _tasks.value = _tasks.value.filter { it.id !in removed }
        persist()
        return removed
    }

    /** 全部删除（所有状态），返回被删任务的 id 列表。 */
    @Synchronized
    fun removeAll(): List<String> {
        val removed = _tasks.value.map { it.id }
        deletedIds += removed
        _tasks.value = emptyList()
        persist()
        return removed
    }

    fun byId(id: String): DownloadTask? = _tasks.value.firstOrNull { it.id == id }

    /** 有没有需要自动接着下的任务（等待中或上次中断的）。 */
    fun hasResumable(): Boolean =
        _tasks.value.any { DownloadResume.isResumable(it.status) }

    /**
     * 把中断的任务（解析中/下载中但已无线程在跑）打回等待队列，返回个数。
     * 服务在同进程内被销毁重建时 TaskStore 不会重新读文件，靠这个兜底；
     * 手动暂停的不动。
     */
    @Synchronized
    fun requeueInterrupted(): Int {
        val ids = DownloadResume.interruptedIds(_tasks.value).toSet()
        if (ids.isEmpty()) return 0
        _tasks.value = _tasks.value.map {
            if (it.id in ids) it.copy(status = TaskStatus.QUEUED, speedBps = 0) else it
        }
        persist()
        return ids.size
    }

    @Synchronized
    fun persist() {
        val f = file ?: return
        runCatching {
            val arr = JSONArray()
            _tasks.value.forEach { arr.put(it.toJson()) }
            // 先写临时文件再改名，写一半被杀也不会把任务表写坏
            val tmp = File(f.parentFile, "tasks.json.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(f)) {
                f.writeText(arr.toString())
                tmp.delete()
            }
        }
    }
}
