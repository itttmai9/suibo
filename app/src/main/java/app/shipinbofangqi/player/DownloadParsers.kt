package app.shipinbofangqi.player

import java.net.URI
import java.util.Base64

/**
 * 下载相关的纯逻辑解析，不依赖安卓，方便单元测试。
 * 从旧「视频下载器」Parsers.kt 移植，并扩展了直链文件/类型推断。
 */
object Parsers {

    data class PageInfo(
        val title: String,
        val hls: String,
        val high: String,
        val low: String,
        val thumb: String = "",
    )

    data class Variant(val url: String, val bandwidth: Long, val width: Int, val height: Int)

    /** 脚本传来的清晰度转目标高度：720->720，low->360，highest/空->0（最高）。 */
    fun targetHeightFromQuality(quality: String, explicit: Int): Int = when {
        explicit > 0 -> explicit
        quality == "720" || quality == "720p" -> 720
        quality == "low" -> 360
        else -> 0
    }

    data class Segment(val url: String, val sequence: Long)

    data class MediaPlaylist(
        val segments: List<Segment>,
        val initUrl: String?,
        val keyUrl: String?,
        val keyIvHex: String?,
    )

    // ---------- 网页解析（XVideos + 通用兜底） ----------

    private fun cleanUrl(u: String): String {
        var s = u.trim().replace("\\/", "/").replace("\\u0026", "&").replace("&amp;", "&")
        if (s.startsWith("//")) s = "https:$s"
        return if (s.startsWith("http://") || s.startsWith("https://")) s else ""
    }

    private fun decodeHtmlEntities(s: String): String = s
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .trim()

    fun parseVideoPage(html: String): PageInfo {
        fun grab(name: String): String {
            val single = Regex("""$name\s*\(\s*'((?:[^'\\]|\\.)*)'""").find(html)
            val m = single ?: Regex("""$name\s*\(\s*"((?:[^"\\]|\\.)*)"""").find(html)
            return m?.groupValues?.get(1)
                ?.replace("\\'", "'")?.replace("\\\"", "\"")?.replace("\\\\", "\\") ?: ""
        }
        var title = grab("setVideoTitle")
        if (title.isBlank()) {
            title = Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)
                ?.replace(Regex("""\s*-\s*XVIDEOS.*$""", RegexOption.IGNORE_CASE), "")
                ?.trim() ?: ""
        }
        title = decodeHtmlEntities(title)
        var hls = cleanUrl(grab("setVideoHLS"))
        var high = cleanUrl(grab("setVideoUrlHigh"))
        var low = cleanUrl(grab("setVideoUrlLow"))

        fun metaContent(property: String): String {
            val a = Regex(
                "<meta[^>]+property=[\"']$property[\"'][^>]+content=[\"']([^\"']+)[\"']",
                RegexOption.IGNORE_CASE,
            ).find(html)?.groupValues?.get(1)
            if (!a.isNullOrBlank()) return a
            return Regex(
                "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+property=[\"']$property[\"']",
                RegexOption.IGNORE_CASE,
            ).find(html)?.groupValues?.get(1) ?: ""
        }

        // 通用兜底（其他网站）：og:video / og:audio
        if (hls.isBlank() && high.isBlank() && low.isBlank()) {
            val og = cleanUrl(
                metaContent("og:video:secure_url").ifBlank { metaContent("og:video:url") }
                    .ifBlank { metaContent("og:video") }
                    .ifBlank { metaContent("og:audio") },
            )
            if (isHlsUrl(og)) hls = og else if (og.isNotBlank()) high = og
        }
        // 页面里的 <video src> / <source src>
        if (hls.isBlank() && high.isBlank() && low.isBlank()) {
            val src = Regex(
                "<(?:video|audio|source)[^>]+src=[\"']([^\"']+)[\"']",
                RegexOption.IGNORE_CASE,
            ).findAll(html).map { cleanUrl(it.groupValues[1]) }
                .firstOrNull { it.isNotBlank() } ?: ""
            if (isHlsUrl(src)) hls = src else if (src.isNotBlank()) high = src
        }
        // 最后兜底：页面文本里的 m3u8 / mp4 直链
        if (hls.isBlank() && high.isBlank() && low.isBlank()) {
            val m3u8 = Regex("https?://[^\"'\\s<>]+\\.m3u8[^\"'\\s<>]*")
                .find(html)?.value ?: ""
            val mp4 = Regex("https?://[^\"'\\s<>]+\\.mp4[^\"'\\s<>]*")
                .find(html)?.value ?: ""
            hls = cleanUrl(m3u8)
            if (hls.isBlank()) high = cleanUrl(mp4)
        }
        var thumb = cleanUrl(metaContent("og:image"))
        if (thumb.isBlank()) thumb = cleanUrl(grab("setVideoThumb"))
        if (thumb.isBlank()) thumb = cleanUrl(grab("setVideoThumbUrl"))
        return PageInfo(title = title, hls = hls, high = high, low = low, thumb = thumb)
    }

    fun resolveUrl(base: String, ref: String): String {
        val r = ref.trim()
        if (r.isEmpty()) return ""
        if (r.startsWith("http://") || r.startsWith("https://")) return r
        if (r.startsWith("//")) return "https:$r"
        return try {
            val resolved = URI(base).resolve(r).normalize().toString()
            // URI.normalize 不处理超出根目录的 ../，只对路径部分手动压掉
            val schemeIdx = resolved.indexOf("://")
            if (schemeIdx < 0) return resolved
            val pathStart = resolved.indexOf('/', schemeIdx + 3)
            if (pathStart < 0) return resolved
            var path = resolved.substring(pathStart)
            while (path.contains("/../")) {
                val collapsed = path.replace(Regex("/[^/]+/\\.\\./"), "/")
                path = if (collapsed == path) path.replaceFirst("/../", "/") else collapsed
            }
            resolved.substring(0, pathStart) + path
        } catch (e: Exception) {
            ""
        }
    }

    // ---------- m3u8 ----------

    /** 解析 master m3u8，返回全部清晰度档位。 */
    fun parseMaster(text: String, baseUrl: String): List<Variant> {
        val out = mutableListOf<Variant>()
        var bandwidth = 0L
        var width = 0
        var height = 0
        var pending = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                pending = true
                bandwidth = Regex("""BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val res = Regex("""RESOLUTION=(\d+)x(\d+)""").find(line)
                width = res?.groupValues?.get(1)?.toIntOrNull() ?: 0
                height = res?.groupValues?.get(2)?.toIntOrNull() ?: 0
            } else if (pending && line.isNotEmpty() && !line.startsWith("#")) {
                out.add(Variant(resolveUrl(baseUrl, line), bandwidth, width, height))
                pending = false
            }
        }
        return out
    }

    /**
     * 按清晰度偏好选档位：maxHeight=0 表示最高；
     * 否则选不超过该高度的最高档，都超过则选最低档。
     */
    fun pickVariant(variants: List<Variant>, maxHeight: Int): Variant? {
        if (variants.isEmpty()) return null
        val sorted = variants.sortedWith(compareBy({ it.height }, { it.bandwidth }))
        if (maxHeight <= 0) return sorted.last()
        val within = sorted.filter { it.height in 1..maxHeight }
        return if (within.isNotEmpty()) within.last() else sorted.first()
    }

    /** 解析 media m3u8：分片、初始化段（EXT-X-MAP）、AES-128 密钥。 */
    fun parseMedia(text: String, baseUrl: String): MediaPlaylist {
        val segments = mutableListOf<Segment>()
        var initUrl: String? = null
        var keyUrl: String? = null
        var keyIv: String? = null
        var sequence = 0L
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") ->
                    sequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                line.startsWith("#EXT-X-MAP:") -> {
                    val uri = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                    if (uri != null) initUrl = resolveUrl(baseUrl, uri)
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val method = Regex("""METHOD=([A-Z0-9-]+)""").find(line)?.groupValues?.get(1)
                    if (method != null && method != "NONE") {
                        if (method != "AES-128") {
                            throw IllegalStateException("这个视频用了不支持的加密方式（$method），下不了")
                        }
                        val uri = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                        if (uri != null) keyUrl = resolveUrl(baseUrl, uri)
                        keyIv = Regex("""IV=0x([0-9a-fA-F]+)""").find(line)?.groupValues?.get(1)
                    }
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    segments.add(Segment(resolveUrl(baseUrl, line), sequence))
                    sequence++
                }
            }
        }
        return MediaPlaylist(segments, initUrl, keyUrl, keyIv)
    }

    // ---------- 文件名 / 类型推断 ----------

    /** 文件名清洗：去掉系统不允许的字符，限长。 */
    fun sanitizeFileName(name: String, maxLen: Int = 100): String {
        var s = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim().trim('.', ' ')
        if (s.length > maxLen) s = s.substring(0, maxLen).trim().trim('.', ' ')
        return if (s.isBlank()) "video" else s
    }

    private val VIDEO_EXTS = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "flv", "wmv", "m4v", "3gp", "mpg", "mpeg", "ts",
    )
    private val AUDIO_EXTS = setOf(
        "mp3", "flac", "wav", "ogg", "oga", "m4a", "aac", "opus", "wma", "amr", "mid", "midi",
    )
    private val IMAGE_EXTS = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "avif", "heic", "heif", "ico",
    )
    private val FILE_EXTS = setOf(
        "pdf", "zip", "rar", "7z", "tar", "gz", "xz", "bz2", "apk", "epub", "txt", "md",
        "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv", "json", "xml", "srt", "ass",
        "vtt", "lrc", "bin", "iso", "dmg", "exe", "msi",
    )

    /** 能直接下载的扩展名（含 m3u8 分片流）。网页扩展名（html/php 等）不在内。 */
    val DIRECT_EXTS: Set<String> = VIDEO_EXTS + AUDIO_EXTS + IMAGE_EXTS + FILE_EXTS + "m3u8"

    private val MIME_BY_EXT = mapOf(
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska",
        "webm" to "video/webm", "mov" to "video/quicktime", "avi" to "video/x-msvideo",
        "flv" to "video/x-flv", "wmv" to "video/x-ms-wmv", "3gp" to "video/3gpp",
        "mpg" to "video/mpeg", "mpeg" to "video/mpeg", "ts" to "video/mp2t",
        "m3u8" to "application/vnd.apple.mpegurl",
        "mp3" to "audio/mpeg", "flac" to "audio/flac", "wav" to "audio/wav",
        "ogg" to "audio/ogg", "oga" to "audio/ogg", "m4a" to "audio/mp4",
        "aac" to "audio/aac", "opus" to "audio/opus", "wma" to "audio/x-ms-wma",
        "amr" to "audio/amr", "mid" to "audio/midi", "midi" to "audio/midi",
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png",
        "gif" to "image/gif", "webp" to "image/webp", "bmp" to "image/bmp",
        "svg" to "image/svg+xml", "avif" to "image/avif", "heic" to "image/heic",
        "heif" to "image/heif", "ico" to "image/x-icon",
        "pdf" to "application/pdf", "zip" to "application/zip",
        "rar" to "application/vnd.rar", "7z" to "application/x-7z-compressed",
        "tar" to "application/x-tar", "gz" to "application/gzip",
        "apk" to "application/vnd.android.package-archive",
        "epub" to "application/epub+zip", "txt" to "text/plain", "md" to "text/markdown",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "csv" to "text/csv", "json" to "application/json", "xml" to "text/xml",
        "srt" to "application/x-subrip", "ass" to "text/x-ssa", "vtt" to "text/vtt",
        "lrc" to "text/plain", "bin" to "application/octet-stream",
        "iso" to "application/x-iso9660-image",
    )

    /**
     * 从网址或文件名里取扩展名（小写，不带点），取不到返回 ""。
     * 只有域名没有路径的网址（如 https://example.com）返回 ""，不会把 com 当扩展名。
     */
    fun extensionOf(urlOrName: String): String {
        var s = urlOrName.trim().substringBefore('#').substringBefore('?')
        if (s.isEmpty()) return ""
        val schemeIdx = s.indexOf("://")
        if (schemeIdx >= 0) {
            val afterHost = s.substring(schemeIdx + 3)
            val slash = afterHost.indexOf('/')
            if (slash < 0) return ""
            s = afterHost.substring(slash + 1)
        }
        val segment = s.substringAfterLast('/')
        val dot = segment.lastIndexOf('.')
        if (dot < 0 || dot == segment.length - 1) return ""
        val ext = segment.substring(dot + 1).lowercase()
        return if (ext.matches(Regex("[a-z0-9]{1,8}"))) ext else ""
    }

    fun isHlsUrl(url: String): Boolean = extensionOf(url) == "m3u8"

    /** 这个链接本身是不是一个能直接下的文件（而不是网页）。 */
    fun isDirectMediaUrl(url: String): Boolean = extensionOf(url) in DIRECT_EXTS

    /** 按扩展名判断类型：video / audio / image / file，认不出返回 ""。 */
    fun kindForExtension(ext: String): String = when (ext.lowercase()) {
        in VIDEO_EXTS, "m3u8" -> "video"
        in AUDIO_EXTS -> "audio"
        in IMAGE_EXTS -> "image"
        in FILE_EXTS -> "file"
        else -> ""
    }

    fun kindForMime(mimeType: String): String {
        val mime = mimeType.substringBefore(';').trim().lowercase()
        return when {
            mime.startsWith("video/") || mime == "application/vnd.apple.mpegurl" ||
                mime == "application/x-mpegurl" -> "video"
            mime.startsWith("audio/") -> "audio"
            mime.startsWith("image/") -> "image"
            mime.isNotBlank() && mime != "application/octet-stream" -> "file"
            else -> ""
        }
    }

    /** 综合文件名、链接、mime 推断类型，推断不出按普通文件。 */
    fun inferKind(url: String, mimeType: String = "", fileName: String = ""): String {
        kindForExtension(extensionOf(fileName)).takeIf { it.isNotEmpty() }?.let { return it }
        kindForExtension(extensionOf(url)).takeIf { it.isNotEmpty() }?.let { return it }
        kindForMime(mimeType).takeIf { it.isNotEmpty() }?.let { return it }
        return "file"
    }

    fun mimeForExtension(ext: String): String =
        MIME_BY_EXT[ext.lowercase()] ?: "application/octet-stream"

    fun extensionForMime(mimeType: String): String {
        val mime = mimeType.substringBefore(';').trim().lowercase()
        if (mime.isEmpty() || mime == "application/octet-stream") return ""
        // 优先选最常见的那个扩展名
        val preferred = mapOf(
            "video/mp4" to "mp4", "audio/mp4" to "m4a", "audio/mpeg" to "mp3",
            "image/jpeg" to "jpg", "audio/ogg" to "ogg", "video/mpeg" to "mpg",
            "text/plain" to "txt",
        )
        preferred[mime]?.let { return it }
        return MIME_BY_EXT.entries.firstOrNull { it.value == mime }?.key ?: ""
    }

    /**
     * 推断成品扩展名：优先文件名自带的，其次链接的，其次 mime 的，
     * 都没有就用 fallback。m3u8 是分片流不是成品扩展名，会跳过。
     */
    fun inferExtension(
        fileName: String,
        url: String,
        mimeType: String = "",
        fallback: String = "bin",
    ): String {
        for (candidate in listOf(extensionOf(fileName), extensionOf(url))) {
            if (candidate.isNotEmpty() && candidate != "m3u8") return candidate
        }
        val fromMime = extensionForMime(mimeType)
        if (fromMime.isNotEmpty()) return fromMime
        return fallback
    }

    /** 去掉文件名最后的扩展名（没有就原样返回）。 */
    fun baseNameOf(fileName: String): String {
        val name = fileName.substringAfterLast('/').trim()
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    /** 从网址路径里取文件名（解码 %XX），取不到返回 ""。 */
    fun fileNameFromUrl(url: String): String {
        val path = url.trim().substringBefore('#').substringBefore('?')
        val segment = path.substringAfterLast('/')
        if (segment.isBlank()) return ""
        // 只有域名时 segment 是域名，不算文件名
        val schemeIdx = path.indexOf("://")
        if (schemeIdx >= 0 && !path.substring(schemeIdx + 3).contains('/')) return ""
        return percentDecode(segment)
    }

    fun percentDecode(s: String): String {
        if (!s.contains('%')) return s
        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i < s.length) {
            if (s[i] == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    bytes.add(hex.toByte())
                    i += 3
                    continue
                }
            }
            s[i].toString().toByteArray(Charsets.UTF_8).forEach { bytes.add(it) }
            i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    /** 从服务器的 Content-Disposition 头里取文件名，取不到返回 ""。 */
    fun contentDispositionFileName(header: String?): String {
        if (header.isNullOrBlank()) return ""
        Regex("""filename\*\s*=\s*[^']*'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.get(1)?.trim()?.trim('"')
            ?.let { return percentDecode(it) }
        Regex("""filename\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.get(1)?.trim()
            ?.let { return it }
        Regex("""filename\s*=\s*([^;]+)""", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.get(1)?.trim()?.trim('"')
            ?.let { return it }
        return ""
    }

    /** 网址的源站地址，如 https://example.com/ ，取不到返回 ""。 */
    fun originOf(url: String): String {
        val m = Regex("""^(https?://[^/]+)""", RegexOption.IGNORE_CASE).find(url.trim())
        return if (m != null) m.groupValues[1] + "/" else ""
    }

    // ---------- 链接提取 / 查重 / data 编解码 ----------

    /** 脚本传来的 data：base64url 编码的 UTF-8 JSON。 */
    fun decodeData(data: String): String {
        var s = data.trim().replace('-', '+').replace('_', '/')
        while (s.length % 4 != 0) s += "="
        return String(Base64.getDecoder().decode(s), Charsets.UTF_8)
    }

    fun encodeData(json: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray(Charsets.UTF_8))

    /** 从分享文本里抠出链接（去掉句尾标点）。 */
    fun extractUrls(text: String): List<String> =
        Regex("""https?://[^\s"'<>]+""").findAll(text)
            .map { it.value.trimEnd(')', ']', '}', '。', '，', '；', '、', '！', '？', '"', '\'') }
            .filter { it.length > 8 }
            .toList()

    /** 查重键：优先视频编号，其次规范化地址。 */
    fun dedupeKey(page: String): String {
        val token = Regex("/video\\.?([a-z0-9]+)", RegexOption.IGNORE_CASE)
            .find(page)?.groupValues?.get(1)?.lowercase()
        if (!token.isNullOrBlank()) return "v:$token"
        return page.trim().substringBefore('?').substringBefore('#')
            .trimEnd('/').lowercase()
    }

    // 直链里这些参数是签名/时效性的，每次嗅探都变，查重时忽略；
    // 其他参数（如 ?id=123）保留，不然不同的文件会被误判重复。
    private val SIGNATURE_PARAMS = setOf(
        "token", "sig", "signature", "expires", "expire", "auth", "authkey", "key",
        "hdnea", "hdnts", "st", "e", "t", "sign", "policy", "x-amz-signature",
        "x-amz-expires", "x-amz-credential", "x-amz-date", "x-amz-security-token",
    )

    /** 任务查重键：有直链按直链（忽略签名参数），否则按页面链接。 */
    fun dedupeKeyFor(page: String, directUrl: String): String {
        if (directUrl.isBlank()) return dedupeKey(page)
        val url = directUrl.trim().substringBefore('#')
        val base = url.substringBefore('?').trimEnd('/').lowercase()
        val query = url.substringAfter('?', "")
        if (query.isBlank()) return "d:$base"
        val kept = query.split('&').filter { part ->
            val name = part.substringBefore('=').lowercase()
            name.isNotBlank() && name !in SIGNATURE_PARAMS
        }.sorted()
        return if (kept.isEmpty()) "d:$base" else "d:$base?${kept.joinToString("&")}"
    }

    fun csvCell(value: String): String =
        "\"" + value.replace("\"", "\"\"") + "\""

    /** 解析 CSV 全文（引号转义、字段内逗号/换行、BOM 都认）。 */
    fun parseCsv(text: String): List<List<String>> {
        val src = text.removePrefix("\uFEFF")
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        fun endCell() { row.add(cell.toString()); cell.clear() }
        fun endRow() { endCell(); rows.add(row); row = mutableListOf() }
        while (i < src.length) {
            val c = src[i]
            when {
                inQuotes && c == '"' && i + 1 < src.length && src[i + 1] == '"' -> {
                    cell.append('"'); i++
                }
                c == '"' -> inQuotes = !inQuotes
                !inQuotes && c == ',' -> endCell()
                !inQuotes && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < src.length && src[i + 1] == '\n') i++
                    endRow()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }

    /**
     * 导入导出的下载记录 CSV（标题,作者,类型,文件名,大小,完成时间,链接）。
     * 返回 (任务, 链接为空跳过的行数)。去重由 TaskStore.add 负责。
     */
    fun parseDownloadRecordsCsv(text: String): Pair<List<DownloadTask>, Int> {
        val rows = parseCsv(text)
        if (rows.isEmpty()) return emptyList<DownloadTask>() to 0
        val header = rows.first().map { it.trim() }
        val hasHeader = header.any { it == "链接" || it == "标题" }
        fun col(name: String, fallback: Int): Int {
            val idx = header.indexOf(name)
            return if (hasHeader && idx >= 0) idx else fallback
        }
        val titleCol = col("标题", 0)
        val authorCol = col("作者", 1)
        val kindCol = col("类型", 2)
        val fileCol = col("文件名", 3)
        val linkCol = col("链接", 6)
        val data = if (hasHeader) rows.drop(1) else rows
        var skipped = 0
        val tasks = mutableListOf<DownloadTask>()
        for (r in data) {
            fun cellAt(idx: Int) = r.getOrNull(idx)?.trim().orEmpty()
            val link = cellAt(linkCol)
            if (link.isBlank() ||
                !(link.startsWith("http://") || link.startsWith("https://"))
            ) {
                skipped++
                continue
            }
            val kind = when (cellAt(kindCol)) {
                "音乐", "audio" -> "audio"
                "图片", "image" -> "image"
                "文件", "file" -> "file"
                else -> "video"
            }
            val path = link.substringBefore('?').substringBefore('#').lowercase()
            val direct = listOf(
                ".mp4", ".mkv", ".webm", ".mov", ".m4v", ".avi", ".flv", ".ts",
                ".mp3", ".m4a", ".flac", ".wav", ".ogg", ".jpg", ".jpeg", ".png",
                ".gif", ".webp", ".zip", ".m3u8",
            ).any { path.endsWith(it) }
            tasks.add(
                DownloadTask(
                    title = cellAt(titleCol),
                    author = cellAt(authorCol),
                    kind = kind,
                    fileName = cellAt(fileCol),
                    page = if (direct) "" else link,
                    directUrl = if (direct) link else "",
                ),
            )
        }
        return tasks to skipped
    }

    // ---------- 进度文案 ----------

    /** 速度平滑：新速度占三成，显示不跳来跳去。 */
    fun smoothSpeed(oldBps: Long, instantBps: Long): Long = when {
        instantBps <= 0 -> oldBps
        oldBps <= 0 -> instantBps
        else -> (oldBps * 7 + instantBps * 3) / 10
    }

    /** 粗略预估文案：分钟向上取整，不显示秒级跳动。 */
    fun formatEtaApprox(seconds: Long): String = when {
        seconds < 60 -> "${seconds.coerceAtLeast(1)} 秒"
        seconds < 3600 -> "${(seconds + 59) / 60} 分钟"
        else -> "${seconds / 3600} 小时 ${((seconds % 3600) + 59) / 60} 分钟"
    }

    /** 还剩多少字节，算不出来返回 -1（总大小未知时用进度反推）。 */
    fun remainingBytes(downloadedBytes: Long, totalBytes: Long, progress: Float): Long =
        when {
            totalBytes > downloadedBytes -> totalBytes - downloadedBytes
            progress > 0.01f && progress < 1f && downloadedBytes > 0 ->
                ((downloadedBytes / progress).toLong() - downloadedBytes)
                    .takeIf { it > 0 } ?: -1L
            else -> -1L
        }

    /**
     * 全部下完预估秒数：剩余总大小 / 当前总速度。
     * 排队任务总大小未知时，用已知任务的平均总大小估算它的剩余；
     * 没有任何已知大小作依据或速度为 0 时返回 -1（界面显示估算中，别乱报）。
     * items: (已下字节, 总字节, 进度, 速度) 只传未完成任务。
     */
    fun totalEtaSeconds(items: List<LongArray>, progresses: List<Float>): Long {
        val totalSpeed = items.sumOf { it[3] }
        if (totalSpeed <= 0 || items.isEmpty()) return -1L
        val knownTotals = items.mapIndexedNotNull { i, it ->
            when {
                it[1] > 0 -> it[1]
                progresses[i] > 0.01f && it[0] > 0 -> (it[0] / progresses[i]).toLong()
                else -> null
            }
        }
        var remain = 0L
        items.forEachIndexed { i, it ->
            val r = remainingBytes(it[0], it[1], progresses[i])
            remain += when {
                r > 0 -> r
                it[0] > 0 && progresses[i] >= 1f -> 0L
                knownTotals.isNotEmpty() ->
                    (knownTotals.average().toLong() - it[0]).coerceAtLeast(0L)
                else -> return -1L
            }
        }
        if (remain <= 0) return -1L
        return remain / totalSpeed
    }

    fun formatEta(seconds: Long): String = when {
        seconds < 60 -> "${seconds.coerceAtLeast(1)} 秒"
        seconds < 3600 -> "${seconds / 60} 分 ${seconds % 60} 秒"
        else -> "${seconds / 3600} 小时 ${(seconds % 3600) / 60} 分"
    }

    /**
     * 还剩多少秒下完，算不出来返回 -1。
     * 总大小未知时（分片流）用已下字节和进度反推。
     */
    fun remainingSeconds(
        downloadedBytes: Long,
        totalBytes: Long,
        progress: Float,
        speedBps: Long,
    ): Long {
        if (speedBps <= 0) return -1
        val remainBytes = remainingBytes(downloadedBytes, totalBytes, progress)
        if (remainBytes <= 0) return -1
        return remainBytes / speedBps
    }
}
