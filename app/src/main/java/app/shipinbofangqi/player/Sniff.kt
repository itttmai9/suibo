package app.shipinbofangqi.player

import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64

/**
 * 资源嗅探的纯逻辑：分类、去重、过滤碎片、清晰度线索、地址栏解析。
 * 不依赖 Android，方便单元测试。界面和 WebView 在 Browser.kt。
 */

enum class SniffKind(val label: String, val taskKind: String) {
    VIDEO("视频", "video"),
    AUDIO("音频", "audio"),
    IMAGE("图片", "image"),
    FILE("其他", "file"),
}

/** 一条嗅探到的资源。sizeBytes < 0 表示还不知道大小。 */
data class SniffItem(
    val url: String,
    val kind: SniffKind,
    val mimeType: String = "",
    val sizeBytes: Long = -1L,
    val qualityHint: String = "",
    val fileName: String = "",
    val pageUrl: String = "",
    val referer: String = "",
    val width: Int = 0,
    val height: Int = 0,
)

private val SNIFF_VIDEO_EXTS = setOf(
    "mp4", "mkv", "webm", "mov", "m4v", "flv", "avi", "wmv", "mpg", "mpeg",
    "ogv", "3gp", "3gpp", "m2ts", "rmvb", "rm", "asf", "f4v", "vob", "m3u8", "mpd",
)
private val SNIFF_AUDIO_EXTS = setOf(
    "mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "wma", "amr", "ape", "aiff",
)
private val SNIFF_IMAGE_EXTS = setOf(
    "jpg", "jpeg", "png", "gif", "webp", "bmp", "avif", "heic", "heif",
)
private val SNIFF_FILE_EXTS = setOf(
    "pdf", "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "apk", "epub", "mobi",
    "doc", "docx", "xls", "xlsx", "ppt", "pptx", "srt", "vtt", "ass", "ssa", "dmg", "iso", "exe", "msi",
)

/** 取 URL 路径最后一段的扩展名（小写，没有返回空）。 */
fun sniffUrlExtension(url: String): String {
    val path = url.substringBefore('?').substringBefore('#')
    val last = path.substringAfterLast('/', "")
    if (!last.contains('.')) return ""
    return last.substringAfterLast('.').lowercase()
        .takeWhile { it.isLetterOrDigit() }
}

/** 取 URL 的主机名（小写，取不到返回空）。 */
fun sniffUrlHost(url: String): String {
    val afterScheme = url.substringAfter("://", "")
    if (afterScheme.isEmpty()) return ""
    val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
    val hostPort = authority.substringAfterLast('@')
    return hostPort.substringBefore(':').lowercase()
}

fun sniffKindFromMime(mimeType: String): SniffKind? {
    val mime = mimeType.substringBefore(';').trim().lowercase()
    return when {
        mime.startsWith("video/") -> SniffKind.VIDEO
        mime.startsWith("audio/") -> SniffKind.AUDIO
        mime.startsWith("image/") -> SniffKind.IMAGE
        mime == "application/vnd.apple.mpegurl" || mime == "application/x-mpegurl" ||
            mime == "application/dash+xml" -> SniffKind.VIDEO
        mime == "application/pdf" || mime == "application/zip" ||
            mime == "application/x-rar-compressed" || mime == "application/x-7z-compressed" ||
            mime == "application/vnd.android.package-archive" ||
            mime == "application/epub+zip" || mime == "application/octet-stream" -> SniffKind.FILE
        else -> null
    }
}

/**
 * 判断一个 URL 是不是可下载资源，是哪一类；不是返回 null。
 * mimeHint 是请求/响应里带的 Content-Type 或 Accept 猜测，可空。
 */
fun classifySniffUrl(url: String, mimeHint: String = ""): SniffKind? {
    val u = url.trim()
    if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) return null
    sniffKindFromMime(mimeHint)?.let { return it }
    when (sniffUrlExtension(u)) {
        in SNIFF_VIDEO_EXTS -> return SniffKind.VIDEO
        in SNIFF_AUDIO_EXTS -> return SniffKind.AUDIO
        in SNIFF_IMAGE_EXTS -> return SniffKind.IMAGE
        in SNIFF_FILE_EXTS -> return SniffKind.FILE
    }
    // 没有扩展名的直链：靠主机/路径特征认
    val host = sniffUrlHost(u)
    val path = u.substringBefore('?').lowercase()
    if (host.endsWith("googlevideo.com") || path.contains("/videoplayback")) {
        return SniffKind.VIDEO
    }
    if (path.contains("/hls/") && (path.contains("playlist") || path.contains("master"))) {
        return SniffKind.VIDEO
    }
    return null
}

private val SNIFF_JUNK_NAME = Regex(
    "(^|[-_./])(pixel|beacon|tracker|tracking|favicon|spacer|blank|transparent|1x1|sprite|icon|logo)([-_./]|$)",
    RegexOption.IGNORE_CASE,
)

/**
 * 是不是该过滤掉的碎片：data:/blob:、图标、追踪像素、极小图、
 * HLS/DASH 的分片小文件（.ts/.m4s，本体 m3u8/mpd 会被单独嗅到）。
 * width/height 是页面 JS 扫描时拿到的图片尺寸，0 表示不知道。
 */
fun isJunkSniffUrl(url: String, kind: SniffKind?, width: Int = 0, height: Int = 0): Boolean {
    val u = url.trim().lowercase()
    if (u.startsWith("data:") || u.startsWith("blob:") || u.startsWith("about:") ||
        u.startsWith("javascript:")
    ) return true
    val ext = sniffUrlExtension(u)
    if (ext == "ico" || ext == "svg" || ext == "ts" || ext == "m4s") return true
    val name = u.substringBefore('?').substringAfterLast('/')
    if (kind == SniffKind.IMAGE && SNIFF_JUNK_NAME.containsMatchIn(name)) return true
    if (kind == SniffKind.IMAGE && width in 1..2 && height in 1..2) return true
    if (kind == SniffKind.IMAGE && width in 1..39 && height in 1..39) return true
    // 分片命名：seg-123、chunk_45、fragment12 等（没有 m3u8 本体时也下不了）
    if (Regex("^(seg|segment|chunk|fragment|frag)[-_]\\d+", RegexOption.IGNORE_CASE)
            .containsMatchIn(name)
    ) return true
    return false
}

/** 规范化 URL 用作去重键：主机小写、去掉 # 后面、去掉常见统计参数、参数排序。原 URL 不改。 */
fun normalizeSniffUrl(url: String): String {
    var u = url.trim()
    if (u.startsWith("//")) u = "https:$u"
    u = u.substringBefore('#')
    val scheme = u.substringBefore("://", "").lowercase()
    val rest = u.substringAfter("://", u)
    val authority = rest.substringBefore('/').substringBefore('?')
    val afterAuthority = rest.removePrefix(authority)
    val host = authority.substringAfterLast('@').substringBefore(':').lowercase()
    val port = authority.substringAfterLast('@').substringAfter(':', "")
    val keepPort = port.isNotEmpty() &&
        !((scheme == "http" && port == "80") || (scheme == "https" && port == "443"))
    val path = afterAuthority.substringBefore('?').ifEmpty { "/" }
    val query = afterAuthority.substringAfter('?', "")
    val params = query.split('&').filter { it.isNotEmpty() }.filter { p ->
        val key = p.substringBefore('=').lowercase()
        !key.startsWith("utm_") && key !in setOf("spm", "fbclid", "gclid", "ref_src")
    }.sorted()
    return buildString {
        if (scheme.isNotEmpty()) append(scheme).append("://")
        append(host)
        if (keepPort) append(':').append(port)
        append(path)
        if (params.isNotEmpty()) append('?').append(params.joinToString("&"))
    }
}

/** 从 URL 里看清晰度线索：1080p、4K、1920x1080 这类；m3u8/mpd 标「分片流」。 */
fun sniffQualityHint(url: String): String {
    val ext = sniffUrlExtension(url)
    if (ext == "m3u8" || ext == "mpd") return "分片流"
    val u = url.lowercase()
    Regex("(2160|1440|1080|720|480|360|240)p\\b").find(u)?.let {
        return "${it.groupValues[1]}p"
    }
    if (Regex("\\b4k\\b|uhd").containsMatchIn(u)) return "4K"
    Regex("(\\d{3,4})x(\\d{3,4})").find(u)?.let {
        val h = it.groupValues[2].toIntOrNull() ?: 0
        if (h in 144..4320) return "${h}p"
    }
    return ""
}

/** 把文件名里的非法字符换掉，限长。 */
fun sanitizeSniffFileName(name: String, maxLen: Int = 120): String {
    val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
        .replace(Regex("\\s+"), " ")
        .trim().trim('.')
    if (cleaned.length <= maxLen) return cleaned
    val ext = cleaned.substringAfterLast('.', "")
    val base = cleaned.substringBeforeLast('.', cleaned)
    return if (ext.isNotEmpty() && ext.length <= 8) {
        base.take(maxLen - ext.length - 1) + "." + ext
    } else {
        cleaned.take(maxLen)
    }
}

/** 从 URL 推一个能用的文件名；推不出来按类型给默认名。 */
fun sniffFileName(url: String, kind: SniffKind): String {
    val rawName = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
    val decoded = runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName)
    var name = sanitizeSniffFileName(decoded)
    val ext = sniffUrlExtension(url)
    if (name.isBlank() || name == "." ) {
        name = when (kind) {
            SniffKind.VIDEO -> "视频"
            SniffKind.AUDIO -> "音频"
            SniffKind.IMAGE -> "图片"
            SniffKind.FILE -> "文件"
        }
    }
    if (!name.contains('.')) {
        val defaultExt = when {
            ext.isNotEmpty() -> ext
            kind == SniffKind.VIDEO -> "mp4"
            kind == SniffKind.AUDIO -> "mp3"
            kind == SniffKind.IMAGE -> "jpg"
            else -> ""
        }
        if (defaultExt.isNotEmpty()) name = "$name.$defaultExt"
    }
    return name
}

/** 去重：同一资源（规范化 URL 相同）只留一条，信息更全的那条胜出，顺序按第一次出现。 */
fun dedupeSniffItems(items: List<SniffItem>): List<SniffItem> {
    val byKey = LinkedHashMap<String, SniffItem>()
    for (item in items) {
        val key = normalizeSniffUrl(item.url)
        val old = byKey[key]
        if (old == null) {
            byKey[key] = item
        } else {
            byKey[key] = mergeSniffItem(old, item)
        }
    }
    return byKey.values.toList()
}

private fun mergeSniffItem(a: SniffItem, b: SniffItem): SniffItem {
    // 保留 a 的位置和原始 URL，补上 b 里更全的信息
    return a.copy(
        mimeType = a.mimeType.ifEmpty { b.mimeType },
        sizeBytes = if (a.sizeBytes >= 0) a.sizeBytes else b.sizeBytes,
        qualityHint = a.qualityHint.ifEmpty { b.qualityHint },
        fileName = a.fileName.ifEmpty { b.fileName },
        pageUrl = a.pageUrl.ifEmpty { b.pageUrl },
        referer = a.referer.ifEmpty { b.referer },
        width = if (a.width > 0) a.width else b.width,
        height = if (a.height > 0) a.height else b.height,
    )
}

/** 把新嗅到的合并进已有列表（去重+过滤碎片），返回新列表。 */
fun mergeSniffItems(existing: List<SniffItem>, incoming: List<SniffItem>): List<SniffItem> {
    val clean = incoming.filter { item ->
        classifySniffUrl(item.url, item.mimeType) != null &&
            !isJunkSniffUrl(item.url, item.kind, item.width, item.height)
    }
    if (clean.isEmpty()) return existing
    return dedupeSniffItems(existing + clean)
}

/** 造一条嗅探记录（自动分类、文件名、清晰度）；不是资源或碎片返回 null。 */
fun makeSniffItem(
    url: String,
    mimeHint: String = "",
    pageUrl: String = "",
    referer: String = "",
    width: Int = 0,
    height: Int = 0,
    sizeBytes: Long = -1L,
): SniffItem? {
    val cleanUrl = url.trim().let { if (it.startsWith("//")) "https:$it" else it }
    val kind = classifySniffUrl(cleanUrl, mimeHint) ?: return null
    if (isJunkSniffUrl(cleanUrl, kind, width, height)) return null
    return SniffItem(
        url = cleanUrl,
        kind = kind,
        mimeType = mimeHint.substringBefore(';').trim().lowercase(),
        sizeBytes = sizeBytes,
        qualityHint = sniffQualityHint(cleanUrl),
        fileName = sniffFileName(cleanUrl, kind),
        pageUrl = pageUrl,
        referer = referer,
        width = width,
        height = height,
    )
}

// ---- 常见广告/统计域名（内置小名单，可在设置里关掉拦截）----

private val AD_HOST_SUFFIXES = setOf(
    "doubleclick.net", "googlesyndication.com", "googleadservices.com",
    "adservice.google.com", "amazon-adsystem.com", "adsrvr.org", "adnxs.com",
    "rubiconproject.com", "pubmatic.com", "openx.net", "criteo.com", "criteo.net",
    "taboola.com", "outbrain.com", "scorecardresearch.com", "quantserve.com",
    "moatads.com", "adsafeprotected.com", "serving-sys.com", "2mdn.net",
    "adform.net", "smartadserver.com", "yieldmo.com", "casalemedia.com",
    "indexexchange.com", "sharethrough.com", "triplelift.com", "33across.com",
    "gumgum.com", "teads.tv", "spotxchange.com", "springserve.com",
    "aniview.com", "vidazoo.com", "connatix.com", "beachfront.com",
    "lkqd.net", "innovid.com", "flashtalking.com", "sizmek.com",
    "mediamath.com", "adroll.com", "rlcdn.com", "demdex.net", "bluekai.com",
    "exelator.com", "krxd.net", "tapad.com", "eyeota.net", "lotame.com",
    "ads-twitter.com", "analytics.twitter.com", "connect.facebook.net",
    "google-analytics.com", "googletagmanager.com", "hotjar.com",
    "fullstory.com", "clarity.ms", "mixpanel.com", "segment.io",
    "sentry.io", "bugsnag.com",
    // 更多广告联盟/统计（国内外常见）
    "admob.com", "adsystem.com", "admarvel.com", "inmobi.com",
    "mopub.com", "unityads.unity3d.com", "applovin.com", "vungle.com",
    "chartboost.com", "ironsrc.com", "supersonicads.com", "tapjoy.com",
    "fyber.com", "startapp.com", "adcolony.com", "smaato.net",
    "verizonmedia.com", "oath.com", "gemini.yahoo.com", "adtech.de",
    "eyeblaster.com", "pointroll.com", "undertone.com", "conversantmedia.com",
    "quantcast.com", "addthis.com", "sharethis.com", "disqusads.com",
    "revcontent.com", "mgid.com", "content.ad", "zergnet.com",
    "ntv.io", "ex.co", "playbuzz.com", "vidible.tv", "springboardplatform.com",
    "brightroll.com", "liveintent.com", "bounceexchange.com", "branch.io",
    "appsflyer.com", "adjust.com", "kochava.com", "singular.net",
    "amplitude.com", "heap.io", "loggly.com", "newrelic.com",
    "nr-data.net", "datadoghq.com", "mouseflow.com", "luckyorange.com",
    "crazyegg.com", "inspectlet.com", "smartlook.com", "logrocket.com",
    // 国内广告/统计：只列广告专用子域名，不误伤站点本身
    // （比如只拦 cpro.baidu.com，不拦 baidu.com 搜索）
    "cpro.baidu.com", "pos.baidu.com", "mobads.baidu.com",
    "dup.baidustatic.com", "hm.baidu.com", "eclick.baidu.com",
    "tanx.com", "alimama.com", "mmstat.com", "cnzz.com",
    "umeng.com", "umengcloud.com", "talkingdata.com", "growingio.com",
    "sensorsdata.cn", "51.la", "union.360.cn", "lianmeng.360.cn",
    "adview.cn", "adwo.com", "domob.cn", "youmi.net",
    "waps.cn", "guomob.com", "madserving.com", "sigmob.cn",
    "pangle.io", "byteoversea.com", "gdt.qq.com", "e.qq.com",
    "mi.gdt.qq.com", "adsmind.gdtimg.com", "pgdt.gtimg.cn",
    "ssp.sina.com.cn", "d1.sina.com.cn", "beacon.sina.com.cn",
    "ads.sohu.com", "inte.sogou.com", "theta.sogoucdn.com",
    "ad.12306.cn", "sax.sina.com.cn", "cast.sina.com.cn",
    "vpaid.sina.com.cn", "sinaads.com", "miaozhen.com",
    "admaster.com.cn", "iresearch.com.cn", "doubleclick.cn",
    "adsame.com", "ipinyou.com", "adbug.cn", "vamaker.com",
)

fun isAdHost(host: String): Boolean {
    val h = host.lowercase().trim('.')
    if (h.isEmpty()) return false
    if (AD_HOST_SUFFIXES.any { h == it || h.endsWith(".$it") }) return true
    // ads.xxx.com / ad.xxx.com 这类广告子域名
    val firstLabel = h.substringBefore('.')
    return firstLabel in setOf("ads", "ad", "adv", "adserver", "adservice") && h.count { it == '.' } >= 2
}

fun isAdUrl(url: String): Boolean = isAdHost(sniffUrlHost(url))

// ---- 地址栏：网址还是搜索 ----

enum class BrowserSearchEngine(val label: String, val key: String) {
    BAIDU("百度", "baidu"),
    BING("Bing", "bing"),
    GOOGLE("Google", "google"),
    ;

    fun searchUrl(query: String): String {
        val q = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        return when (this) {
            BAIDU -> "https://www.baidu.com/s?wd=$q"
            BING -> "https://www.bing.com/search?q=$q"
            GOOGLE -> "https://www.google.com/search?q=$q"
        }
    }

    companion object {
        fun fromKey(key: String?): BrowserSearchEngine =
            entries.firstOrNull { it.key == key } ?: BAIDU
    }
}

private val DOMAIN_LIKE = Regex(
    "^([a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(:\\d{1,5})?([/?#].*)?$"
)
private val IP_LIKE = Regex(
    "^\\d{1,3}(\\.\\d{1,3}){3}(:\\d{1,5})?([/?#].*)?$"
)

/** 地址栏输入 -> 真正要打开的网址：像网址就补 https://，不像就用搜索引擎搜。 */
fun resolveBrowserAddress(input: String, engine: BrowserSearchEngine): String {
    val text = input.trim()
    if (text.isEmpty()) return ""
    if (text.startsWith("http://", true) || text.startsWith("https://", true) ||
        text.startsWith("about:", true)
    ) return text
    if (text.contains(' ') || text.contains('\n')) return engine.searchUrl(text)
    if (text.startsWith("localhost", true)) return "http://$text"
    if (IP_LIKE.matches(text)) return "http://$text"
    if (DOMAIN_LIKE.matches(text)) return "https://$text"
    return engine.searchUrl(text)
}

// ---- videodl://add?data=...（油猴脚本转任务协议）----

/** 从 videodl:// 链接里取出 data 参数（已 URL 解码），不是这种链接返回 null。 */
fun extractVideodlData(url: String): String? {
    if (!url.startsWith("videodl://", true)) return null
    val query = url.substringAfter('?', "")
    if (query.isEmpty()) return null
    for (part in query.split('&')) {
        val key = part.substringBefore('=')
        if (key == "data") {
            val value = part.substringAfter('=', "")
            if (value.isEmpty()) return null
            return runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
        }
    }
    return null
}

/** data 是 base64url 编码的 JSON（也接受直接给 JSON 文本），解出 JSON 字符串。 */
fun decodeVideodlJson(data: String): String? {
    val text = data.trim()
    if (text.startsWith("[") || text.startsWith("{")) return text
    return runCatching {
        var b64 = text.replace('-', '+').replace('_', '/')
        while (b64.length % 4 != 0) b64 += "="
        String(Base64.getDecoder().decode(b64), Charsets.UTF_8)
    }.getOrNull()
}
