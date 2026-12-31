package app.shipinbofangqi.player

import kotlin.math.max
import kotlin.math.min

/**
 * 文件与工具模块的纯逻辑：不依赖 Android，方便单元测试。
 * 重命名校验 / 隐藏文件夹 / 新视频判定 / 播放列表 / 清理器判定 /
 * 提取音频参数 / 投屏协议拼装（SSDP、SOAP、Range）。
 */

// ---------- 重命名 ----------

sealed interface RenameCheck {
    data class Ok(val fullName: String) : RenameCheck
    data class Error(val message: String) : RenameCheck
}

private val ILLEGAL_NAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

/**
 * 校验用户输入的新名字（只输主名，后缀自动保留原文件的）。
 * siblingTitles 是同一文件夹里其他视频的文件名，用来查同名。
 */
fun validateRename(
    input: String,
    originalTitle: String,
    siblingTitles: List<String>,
): RenameCheck {
    val name = input.trim()
    if (name.isEmpty()) return RenameCheck.Error("名字不能为空")
    if (name == "." || name == "..") return RenameCheck.Error("这个名字不能用")
    val bad = name.firstOrNull { it in ILLEGAL_NAME_CHARS || it.code < 0x20 }
    if (bad != null) return RenameCheck.Error("名字里不能有「$bad」这样的符号")
    if (name.endsWith('.') || name.endsWith(' ')) {
        return RenameCheck.Error("名字最后不能是点或空格")
    }
    val ext = originalTitle.substringAfterLast('.', "")
        .takeIf { it.isNotEmpty() && it.length <= 10 && originalTitle.contains('.') }
    // 用户把后缀也打上了就不重复加
    val fullName = when {
        ext == null -> name
        name.endsWith(".$ext", ignoreCase = true) -> name
        else -> "$name.$ext"
    }
    if (fullName.length > 200) return RenameCheck.Error("名字太长了，短一点")
    if (fullName.equals(originalTitle, ignoreCase = true)) {
        return RenameCheck.Error("和现在的名字一样")
    }
    if (siblingTitles.any { it.equals(fullName, ignoreCase = true) }) {
        return RenameCheck.Error("这个文件夹里已经有同名的视频了")
    }
    return RenameCheck.Ok(fullName)
}

/** 原文件名的后缀（含点），没有后缀返回空。 */
fun fileExtensionWithDot(title: String): String {
    val ext = title.substringAfterLast('.', "")
    return if (ext.isNotEmpty() && ext.length <= 10 && title.contains('.')) ".$ext" else ""
}

// ---------- 隐藏文件夹 ----------

/** 文件夹是否被隐藏（隐藏父文件夹时，里面的子文件夹也算隐藏）。 */
fun isFolderHidden(folderPath: String, hiddenFolders: Set<String>): Boolean {
    if (folderPath.isEmpty() || hiddenFolders.isEmpty()) return false
    return hiddenFolders.any { hidden ->
        folderPath == hidden || folderPath.startsWith("$hidden/")
    }
}

fun filterHiddenFolders(
    videos: List<VideoItem>,
    hiddenFolders: Set<String>,
): List<VideoItem> =
    if (hiddenFolders.isEmpty()) videos
    else videos.filter { !isFolderHidden(it.folderPath, hiddenFolders) }

// ---------- 新视频通知 ----------

/**
 * 算出这次扫描里真正的新视频。
 * seen 为 null 表示第一次记录（只记下来，不通知，免得一开功能就报几百个）。
 */
fun findNewVideoIds(seen: Set<String>?, currentIds: List<String>): List<String> {
    if (seen == null) return emptyList()
    return currentIds.filter { it !in seen }
}

// ---------- 视频播放列表 ----------

data class VideoPlaylist(
    val id: String,
    val name: String,
    val items: List<VideoItem> = emptyList(),
    val createdAt: Long = 0L,
) {
    val totalDurationMs: Long get() = items.sumOf { it.durationMs }
    val totalSizeBytes: Long get() = items.sumOf { it.sizeBytes }
}

fun createPlaylist(
    playlists: List<VideoPlaylist>,
    id: String,
    name: String,
    nowMs: Long,
): List<VideoPlaylist> {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return playlists
    return playlists + VideoPlaylist(id = id, name = trimmed, createdAt = nowMs)
}

fun renamePlaylist(
    playlists: List<VideoPlaylist>,
    playlistId: String,
    newName: String,
): List<VideoPlaylist> {
    val trimmed = newName.trim()
    if (trimmed.isEmpty()) return playlists
    return playlists.map { if (it.id == playlistId) it.copy(name = trimmed) else it }
}

fun deletePlaylist(
    playlists: List<VideoPlaylist>,
    playlistId: String,
): List<VideoPlaylist> = playlists.filter { it.id != playlistId }

/** 往列表里加视频（已有的不重复加）。返回新列表和实际加进去的个数。 */
fun addToPlaylist(
    playlists: List<VideoPlaylist>,
    playlistId: String,
    videos: List<VideoItem>,
): Pair<List<VideoPlaylist>, Int> {
    var added = 0
    val next = playlists.map { playlist ->
        if (playlist.id != playlistId) return@map playlist
        val existing = playlist.items.map { it.id }.toSet()
        val fresh = videos.distinctBy { it.id }.filter { it.id !in existing }
        added = fresh.size
        playlist.copy(items = playlist.items + fresh)
    }
    return next to added
}

fun removeFromPlaylist(
    playlists: List<VideoPlaylist>,
    playlistId: String,
    videoId: String,
): List<VideoPlaylist> = playlists.map { playlist ->
    if (playlist.id != playlistId) playlist
    else playlist.copy(items = playlist.items.filter { it.id != videoId })
}

/** 把列表里的第 from 个挪到 to 的位置（上移/下移用）。 */
fun moveInPlaylist(
    playlists: List<VideoPlaylist>,
    playlistId: String,
    from: Int,
    to: Int,
): List<VideoPlaylist> = playlists.map { playlist ->
    if (playlist.id != playlistId) return@map playlist
    val items = playlist.items
    if (from !in items.indices || to !in items.indices || from == to) return@map playlist
    val mutable = items.toMutableList()
    val moved = mutable.removeAt(from)
    mutable.add(to, moved)
    playlist.copy(items = mutable)
}

/** 视频改名后，播放列表里存的那份标题也跟着改。 */
fun renameInPlaylists(
    playlists: List<VideoPlaylist>,
    videoId: String,
    newTitle: String,
): List<VideoPlaylist> = playlists.map { playlist ->
    if (playlist.items.none { it.id == videoId }) playlist
    else playlist.copy(
        items = playlist.items.map {
            if (it.id == videoId) it.copy(title = newTitle) else it
        }
    )
}

// ---------- 清理器判定 ----------

/** 大文件：大小达到门槛的，按从大到小排。 */
fun largeFiles(videos: List<VideoItem>, thresholdBytes: Long): List<VideoItem> =
    videos.filter { it.sizeBytes >= thresholdBytes && it.sizeBytes > 0 }
        .sortedByDescending { it.sizeBytes }

data class DuplicateGroup(
    val sizeBytes: Long,
    val durationMs: Long,
    /** 组内视频，最新的一份排最前（建议保留的那份）。 */
    val videos: List<VideoItem>,
) {
    /** 删掉多余的能省多少。 */
    val wastedBytes: Long get() = sizeBytes * (videos.size - 1)
    val keepSuggestion: VideoItem get() = videos.first()
}

/**
 * 疑似重复：大小一模一样、时长也一模一样（时长 0 的不算，免得误判）。
 * 组按能省的空间从大到小排。
 */
fun duplicateGroups(videos: List<VideoItem>): List<DuplicateGroup> =
    videos.filter { it.sizeBytes > 0 && it.durationMs > 0 }
        .groupBy { it.sizeBytes to it.durationMs }
        .values
        .filter { it.size >= 2 }
        .map { group ->
            DuplicateGroup(
                sizeBytes = group.first().sizeBytes,
                durationMs = group.first().durationMs,
                videos = group.sortedByDescending { it.dateAddedSec },
            )
        }
        .sortedByDescending { it.wastedBytes }

/** 已看完：进度达到 95% 的。 */
fun watchedVideos(
    videos: List<VideoItem>,
    progress: Map<String, ProgressRecord>,
): List<VideoItem> = videos.filter { item ->
    val record = progress[item.id] ?: return@filter false
    val duration = if (record.durationMs > 0) record.durationMs else item.durationMs
    duration > 0 && record.positionMs >= duration * 95 / 100
}

// ---------- 提取音频 / 裁剪 ----------

/** 把用户输入的时间读成秒：支持「90」「1:30」「1:02:03」，读不懂返回 null。 */
fun parseSecondsInput(input: String): Long? {
    val text = input.trim()
    if (text.isEmpty()) return null
    val parts = text.split(':')
    if (parts.size > 3) return null
    var total = 0L
    for ((index, part) in parts.withIndex()) {
        val value = part.trim().toLongOrNull() ?: return null
        if (value < 0) return null
        // 分:秒 写法里，秒和分不能超过 59
        if (index > 0 && value > 59) return null
        total = total * 60 + value
    }
    return total
}

/** 校验裁剪范围，没问题返回 null，有问题返回大白话原因。 */
fun validateTrim(startSec: Long, endSec: Long, durationSec: Long): String? = when {
    startSec < 0 -> "开始时间不能是负数"
    endSec <= startSec -> "结束时间要比开始时间晚"
    durationSec > 0 && startSec >= durationSec -> "开始时间已经到视频结尾了"
    durationSec > 0 && endSec > durationSec -> "结束时间超过视频总时长了"
    endSec - startSec < 1 -> "裁出来的太短了，至少留 1 秒"
    else -> null
}

private fun sanitizeFileName(name: String): String =
    name.map { if (it in ILLEGAL_NAME_CHARS || it.code < 0x20) '_' else it }
        .joinToString("").trim().ifEmpty { "音频" }

/** 提取出来的音频文件名：原名.m4a，裁剪过的带上时间段。 */
fun audioOutputName(
    videoTitle: String,
    startSec: Long,
    endSec: Long,
    durationSec: Long,
): String {
    val base = sanitizeFileName(baseName(videoTitle))
    val trimmed = startSec > 0 || (durationSec > 0 && endSec < durationSec)
    return if (!trimmed) "$base.m4a"
    else "$base（${formatDuration(startSec * 1000)}-${formatDuration(endSec * 1000)}）.m4a"
}

// ---------- 投屏 DLNA：SSDP / SOAP / Range ----------

data class SsdpResponse(
    val location: String,
    val usn: String,
    val st: String,
)

/** 搜索电视的 SSDP 报文。 */
fun buildMSearch(): String = buildString {
    append("M-SEARCH * HTTP/1.1\r\n")
    append("HOST: 239.255.255.250:1900\r\n")
    append("MAN: \"ssdp:discover\"\r\n")
    append("MX: 3\r\n")
    append("ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n")
    append("\r\n")
}

/** 解析电视回的 SSDP 报文头，拿不到 LOCATION 返回 null。 */
fun parseSsdpResponse(text: String): SsdpResponse? {
    val headers = mutableMapOf<String, String>()
    for (line in text.lineSequence()) {
        val idx = line.indexOf(':')
        if (idx <= 0) continue
        val key = line.substring(0, idx).trim().uppercase()
        val value = line.substring(idx + 1).trim()
        if (key.isNotEmpty() && value.isNotEmpty()) headers[key] = value
    }
    val location = headers["LOCATION"] ?: return null
    if (!location.startsWith("http://", ignoreCase = true) &&
        !location.startsWith("https://", ignoreCase = true)
    ) return null
    return SsdpResponse(
        location = location,
        usn = headers["USN"] ?: "",
        st = headers["ST"] ?: "",
    )
}

data class DlnaDevice(
    val name: String,
    val location: String,
    val avTransportControlUrl: String,
    val renderingControlUrl: String = "",
)

private fun xmlTagValue(xml: String, tag: String): String? {
    val regex = Regex(
        "<(?:[A-Za-z0-9_-]+:)?$tag(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9_-]+:)?$tag>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    return regex.find(xml)?.groupValues?.get(1)?.trim()
        ?.replace("&amp;", "&")?.replace("&lt;", "<")?.replace("&gt;", ">")
        ?.replace("&quot;", "\"")?.replace("&apos;", "'")
}

/** 把相对地址拼成完整网址（设备描述里 controlURL 常常只写路径）。 */
fun resolveUrl(base: String, relative: String): String {
    val rel = relative.trim()
    if (rel.startsWith("http://", ignoreCase = true) ||
        rel.startsWith("https://", ignoreCase = true)
    ) return rel
    val scheme = base.substringBefore("://", "http")
    val authority = base.substringAfter("://", "").substringBefore('/')
    if (authority.isEmpty()) return rel
    return if (rel.startsWith("/")) "$scheme://$authority$rel"
    else {
        val dir = base.substringBeforeLast('/', "")
        "$dir/$rel"
    }
}

/**
 * 解析设备描述 XML：电视名字 + AVTransport（播放控制）和
 * RenderingControl（音量）的控制地址。没有播放控制的不是能投的电视，返回 null。
 */
fun parseDeviceDescription(xml: String, location: String): DlnaDevice? {
    val name = xmlTagValue(xml, "friendlyName")?.ifEmpty { null } ?: "电视"
    // 每个 service 一段，分别找 AVTransport 和 RenderingControl
    val serviceBlocks = Regex(
        "<(?:[A-Za-z0-9_-]+:)?service(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9_-]+:)?service>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    ).findAll(xml).map { it.groupValues[1] }.toList()

    var avTransport = ""
    var rendering = ""
    for (block in serviceBlocks) {
        val type = xmlTagValue(block, "serviceType") ?: continue
        val control = xmlTagValue(block, "controlURL") ?: continue
        when {
            type.contains("AVTransport", ignoreCase = true) ->
                avTransport = resolveUrl(location, control)
            type.contains("RenderingControl", ignoreCase = true) ->
                rendering = resolveUrl(location, control)
        }
    }
    if (avTransport.isEmpty()) return null
    return DlnaDevice(
        name = name,
        location = location,
        avTransportControlUrl = avTransport,
        renderingControlUrl = rendering,
    )
}

fun escapeXml(text: String): String = text
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&apos;")

/** 拼 SOAP 请求体（给电视发播放/暂停等指令用）。 */
fun buildSoapEnvelope(
    action: String,
    serviceType: String,
    args: List<Pair<String, String>>,
): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
    append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"")
    append(" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">")
    append("<s:Body>")
    append("<u:$action xmlns:u=\"$serviceType\">")
    for ((key, value) in args) {
        append("<$key>").append(escapeXml(value)).append("</$key>")
    }
    append("</u:$action>")
    append("</s:Body></s:Envelope>")
}

/** 给电视的视频信息（DIDL-Lite），标题和格式写清楚，电视才认。 */
fun buildDidlMetadata(title: String, url: String, mimeType: String): String {
    val mime = mimeType.ifEmpty { "video/mp4" }
    return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
        "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
        "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
        "<item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
        "<dc:title>${escapeXml(title)}</dc:title>" +
        "<upnp:class>object.item.videoItem</upnp:class>" +
        "<res protocolInfo=\"http-get:*:$mime:DLNA.ORG_OP=01;DLNA.ORG_CI=0;" +
        "DLNA.ORG_FLAGS=01700000000000000000000000000000\">${escapeXml(url)}</res>" +
        "</item></DIDL-Lite>"
}

/** 秒数写成电视认的 H:MM:SS。 */
fun formatDlnaTime(totalSec: Long): String {
    val sec = max(0L, totalSec)
    return "%d:%02d:%02d".format(sec / 3600, (sec % 3600) / 60, sec % 60)
}

/** 电视回的 H:MM:SS 读成秒，读不懂返回 0。 */
fun parseDlnaTime(text: String): Long {
    val parts = text.trim().split(':')
    if (parts.size != 3) return 0L
    val h = parts[0].toLongOrNull() ?: return 0L
    val m = parts[1].toLongOrNull() ?: return 0L
    val s = parts[2].substringBefore('.').toLongOrNull() ?: return 0L
    return h * 3600 + m * 60 + s
}

data class CastPosition(val positionSec: Long, val durationSec: Long)

/** 解析 GetPositionInfo 的回复（RelTime / TrackDuration）。 */
fun parsePositionInfo(xml: String): CastPosition = CastPosition(
    positionSec = parseDlnaTime(xmlTagValue(xml, "RelTime") ?: ""),
    durationSec = parseDlnaTime(xmlTagValue(xml, "TrackDuration") ?: ""),
)

/** 解析 GetTransportInfo 的回复：PLAYING / PAUSED_PLAYBACK / STOPPED 等。 */
fun parseTransportState(xml: String): String =
    xmlTagValue(xml, "CurrentTransportState") ?: ""

/** 解析 RenderingControl GetVolume 的回复，拿不到返回 -1。 */
fun parseVolume(xml: String): Int =
    xmlTagValue(xml, "CurrentVolume")?.toIntOrNull() ?: -1

data class RangeResult(
    val start: Long,
    val endInclusive: Long,
    val satisfiable: Boolean,
)

/**
 * 解析 HTTP Range 头（电视拖进度时发）：
 * "bytes=100-199" / "bytes=100-" / "bytes=-500"（最后 500 字节）。
 * 没有 Range 头返回 null（整文件发）。
 */
fun parseRangeHeader(header: String?, totalSize: Long): RangeResult? {
    if (header.isNullOrBlank() || totalSize <= 0) return null
    val spec = header.trim()
    if (!spec.startsWith("bytes=", ignoreCase = true)) return null
    val range = spec.substringAfter('=').substringBefore(',').trim()
    val dash = range.indexOf('-')
    if (dash < 0) return null
    val startText = range.substring(0, dash).trim()
    val endText = range.substring(dash + 1).trim()
    return when {
        startText.isEmpty() && endText.isEmpty() -> null
        startText.isEmpty() -> {
            // 最后 N 字节
            val suffix = endText.toLongOrNull() ?: return null
            if (suffix <= 0) RangeResult(0, totalSize - 1, false)
            else RangeResult(max(0L, totalSize - suffix), totalSize - 1, true)
        }
        else -> {
            val start = startText.toLongOrNull() ?: return null
            if (start >= totalSize) {
                RangeResult(start, totalSize - 1, false)
            } else {
                val end = endText.toLongOrNull()?.let { min(it, totalSize - 1) }
                    ?: (totalSize - 1)
                if (end < start) RangeResult(start, end, false)
                else RangeResult(start, end, true)
            }
        }
    }
}

fun mimeForExtension(extension: String): String =
    when (extension.lowercase().removePrefix(".")) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "ts", "m2ts" -> "video/mp2t"
        "flv" -> "video/x-flv"
        "wmv" -> "video/x-ms-wmv"
        "mpg", "mpeg" -> "video/mpeg"
        "3gp" -> "video/3gpp"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        else -> "video/mp4"
    }
