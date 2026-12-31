package app.shipinbofangqi.player

import java.net.URLEncoder
import java.util.Calendar

/**
 * 浏览器纯逻辑：地址判定、联想合并、历史分组、标签持久化、
 * 页内查找计数、错误文案、在线播放的播放列表改写。不依赖 Android，方便单测。
 * 界面和 WebView 在 Browser.kt，嗅探/广告域名在 Sniff.kt。
 */

// ---- 地址栏：输入的是网址还是搜索词 ----

/** 地址栏输入的种类，决定联想怎么排、回车打开什么。 */
enum class BrowserAddressKind { EMPTY, URL, SEARCH }

private val LOGIC_DOMAIN_LIKE = Regex(
    "^([a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(:\\d{1,5})?([/?#].*)?$"
)
private val LOGIC_IP_LIKE = Regex(
    "^\\d{1,3}(\\.\\d{1,3}){3}(:\\d{1,5})?([/?#].*)?$"
)

/**
 * 判断地址栏输入是网址还是搜索词。和 resolveBrowserAddress 用同一套规则：
 * 带 http(s)://、像域名/IP/localhost 的是网址，其余（尤其带空格、中文）是搜索。
 */
fun browserAddressKind(input: String): BrowserAddressKind {
    val text = input.trim()
    if (text.isEmpty()) return BrowserAddressKind.EMPTY
    if (text.startsWith("http://", true) || text.startsWith("https://", true) ||
        text.startsWith("about:", true)
    ) return BrowserAddressKind.URL
    if (text.contains(' ') || text.contains('\n') || text.contains('\t')) {
        return BrowserAddressKind.SEARCH
    }
    if (text.startsWith("localhost", true)) return BrowserAddressKind.URL
    if (LOGIC_IP_LIKE.matches(text)) return BrowserAddressKind.URL
    if (LOGIC_DOMAIN_LIKE.matches(text)) return BrowserAddressKind.URL
    return BrowserAddressKind.SEARCH
}

/** 地址栏里显示的简短网址：去掉 https:// 和 www.，太长截断（完整网址编辑时还在）。 */
fun browserDisplayUrl(url: String, maxLen: Int = 60): String {
    var text = url.trim()
    text = text.removePrefix("https://").removePrefix("http://")
    if (text.startsWith("www.")) text = text.removePrefix("www.")
    if (text.endsWith("/") && text.count { it == '/' } == 1) {
        text = text.dropLast(1)
    }
    return if (text.length <= maxLen) text else text.take(maxLen - 1) + "…"
}

/** 这个网址是不是 https（地址栏显示安全锁）。 */
fun browserIsSecureUrl(url: String): Boolean =
    url.startsWith("https://", true)

// ---- 搜索引擎联想 ----

/** 搜索引擎联想接口地址（公开的建议接口，只发用户正在输入的词）。 */
fun browserSuggestUrl(engine: BrowserSearchEngine, query: String): String {
    val q = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
    return when (engine) {
        BrowserSearchEngine.BAIDU ->
            "https://suggestion.baidu.com/su?wd=$q&cb=suibo"
        BrowserSearchEngine.BING ->
            "https://api.bing.com/osjson.aspx?query=$q"
        BrowserSearchEngine.GOOGLE ->
            "https://suggestqueries.google.com/complete/search?client=firefox&q=$q"
    }
}

/**
 * 解析联想接口返回。百度是 suibo({q:"..",s:["..",".."]})，
 * Bing/Google 是 ["词",["联想1","联想2"]]。解析不了返回空，不崩。
 * 纯手写解析，不依赖 org.json（单测里 org.json 是空壳）。
 */
fun parseBrowserSuggestions(engine: BrowserSearchEngine, body: String): List<String> {
    val text = body.trim()
    if (text.isEmpty()) return emptyList()
    return when (engine) {
        BrowserSearchEngine.BAIDU -> {
            // 取 s:[ ... ] 里面的字符串
            val start = text.indexOf("s:[")
            if (start < 0) return emptyList()
            val end = text.indexOf(']', start)
            if (end < 0) return emptyList()
            extractJsonStrings(text.substring(start + 3, end))
        }
        BrowserSearchEngine.BING, BrowserSearchEngine.GOOGLE -> {
            // ["词",["联想", ...], ...] —— 取紧跟在词后面的那个数组。
            // Google 后面还可能跟别的数组，不能简单取到最后一个 ]。
            val arrayStart = text.indexOf(",[")
            if (arrayStart < 0) return emptyList()
            val innerStart = arrayStart + 2
            var depth = 1
            var i = innerStart
            var inString = false
            while (i < text.length && depth > 0) {
                val c = text[i]
                when {
                    inString && c == '\\' -> i++
                    c == '"' -> inString = !inString
                    !inString && c == '[' -> depth++
                    !inString && c == ']' -> depth--
                }
                i++
            }
            if (depth != 0) return emptyList()
            extractJsonStrings(text.substring(innerStart, i - 1))
        }
    }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

/** 从一段 JSON 文本里按顺序取出所有字符串（处理 \" \\ \/ \n \uXXXX 转义）。 */
internal fun extractJsonStrings(segment: String): List<String> {
    val out = mutableListOf<String>()
    var i = 0
    while (i < segment.length) {
        if (segment[i] != '"') {
            i++
            continue
        }
        val sb = StringBuilder()
        i++
        while (i < segment.length && segment[i] != '"') {
            val c = segment[i]
            if (c == '\\' && i + 1 < segment.length) {
                when (val esc = segment[i + 1]) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    'r' -> sb.append('\r')
                    'u' -> {
                        val hex = segment.substring(
                            i + 2, minOf(i + 6, segment.length),
                        )
                        val code = hex.toIntOrNull(16)
                        if (code != null && hex.length == 4) {
                            sb.append(code.toChar())
                            i += 4
                        } else {
                            sb.append('u')
                        }
                    }
                    else -> sb.append(esc)
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        i++ // 跳过结尾引号
        out += sb.toString()
    }
    return out
}

/** 地址栏联想一行：书签/历史是打开网址，搜索联想是拿这个词去搜。 */
data class BrowserSuggestion(
    val title: String,
    val subtitle: String,
    val url: String,
    val isSearch: Boolean,
    val isBookmark: Boolean = false,
)

/**
 * 合并联想：先书签、再历史（对得上输入的），最后搜索引擎联想词。
 * 同一网址只出现一次；和输入完全一样的搜索词不再重复列；
 * 输入本身像网址时不列搜索联想（用户多半想直接打开）。
 */
fun mergeBrowserSuggestions(
    query: String,
    bookmarks: List<BrowserBookmark>,
    history: List<BrowserHistoryEntry>,
    engineSuggestions: List<String>,
    engine: BrowserSearchEngine,
    maxItems: Int = 8,
): List<BrowserSuggestion> {
    val q = query.trim()
    if (q.isEmpty() || maxItems <= 0) return emptyList()
    val out = mutableListOf<BrowserSuggestion>()
    val seenUrls = mutableSetOf<String>()
    fun matches(title: String, url: String): Boolean =
        title.contains(q, true) || url.contains(q, true) ||
            sniffUrlHost(url).contains(q, true)
    for (bookmark in bookmarks) {
        if (out.size >= maxItems) break
        if (!matches(bookmark.title, bookmark.url)) continue
        if (!seenUrls.add(bookmark.url)) continue
        out += BrowserSuggestion(
            title = bookmark.title.ifBlank { sniffUrlHost(bookmark.url) },
            subtitle = browserDisplayUrl(bookmark.url),
            url = bookmark.url,
            isSearch = false,
            isBookmark = true,
        )
    }
    for (entry in history) {
        if (out.size >= maxItems) break
        if (!matches(entry.title, entry.url)) continue
        if (!seenUrls.add(entry.url)) continue
        out += BrowserSuggestion(
            title = entry.title.ifBlank { sniffUrlHost(entry.url) },
            subtitle = browserDisplayUrl(entry.url),
            url = entry.url,
            isSearch = false,
        )
    }
    if (browserAddressKind(q) == BrowserAddressKind.SEARCH) {
        for (word in engineSuggestions) {
            if (out.size >= maxItems) break
            val w = word.trim()
            if (w.isEmpty() || w.equals(q, true)) continue
            out += BrowserSuggestion(
                title = w,
                subtitle = "用${engine.label}搜索",
                url = engine.searchUrl(w),
                isSearch = true,
            )
        }
    }
    return out
}

// ---- 历史分组与搜索 ----

data class BrowserHistoryGroup(
    val label: String,
    val entries: List<BrowserHistoryEntry>,
)

/** 历史按时间分组：今天 / 昨天 / 本周（7 天内）/ 更早。组内保持原顺序（新在前）。 */
fun groupBrowserHistory(
    entries: List<BrowserHistoryEntry>,
    nowMs: Long,
): List<BrowserHistoryGroup> {
    if (entries.isEmpty()) return emptyList()
    val todayStart = startOfDayMs(nowMs)
    val yesterdayStart = startOfDayMs(nowMs - 24L * 60 * 60 * 1000)
    val weekStart = todayStart - 6L * 24 * 60 * 60 * 1000
    val today = mutableListOf<BrowserHistoryEntry>()
    val yesterday = mutableListOf<BrowserHistoryEntry>()
    val week = mutableListOf<BrowserHistoryEntry>()
    val earlier = mutableListOf<BrowserHistoryEntry>()
    for (entry in entries) {
        when {
            entry.timeMs >= todayStart -> today += entry
            entry.timeMs >= yesterdayStart -> yesterday += entry
            entry.timeMs >= weekStart -> week += entry
            else -> earlier += entry
        }
    }
    return listOf(
        BrowserHistoryGroup("今天", today),
        BrowserHistoryGroup("昨天", yesterday),
        BrowserHistoryGroup("本周", week),
        BrowserHistoryGroup("更早", earlier),
    ).filter { it.entries.isNotEmpty() }
}

private fun startOfDayMs(timeMs: Long): Long {
    val cal = Calendar.getInstance()
    cal.timeInMillis = timeMs
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    return cal.timeInMillis
}

/** 历史/书签搜索：标题、网址、网站名对得上就行，空词返回全部。 */
fun browserEntryMatches(title: String, url: String, query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    return title.contains(q, true) || url.contains(q, true) ||
        sniffUrlHost(url).contains(q, true)
}

// ---- 标签持久化（恢复上次标签）----

/** 一个要恢复的标签（只存网址/标题/电脑版，无痕标签不存）。 */
data class SavedBrowserTab(
    val url: String,
    val title: String,
    val desktop: Boolean = false,
)

/**
 * 标签列表编码成一行一个：电脑版标记 \t 标题 \t 网址。
 * 标题里的换行/制表符先换成空格；网址本身不会有这些字符。
 * 这样不用 JSON 也能存，纯逻辑好测。
 */
fun encodeSavedBrowserTabs(tabs: List<SavedBrowserTab>): String =
    tabs.filter { it.url.isNotBlank() }
        .joinToString("\n") { tab ->
            val title = tab.title.replace('\n', ' ').replace('\t', ' ').trim()
            "${if (tab.desktop) "1" else "0"}\t$title\t${tab.url.trim()}"
        }

fun decodeSavedBrowserTabs(text: String?): List<SavedBrowserTab> {
    if (text.isNullOrBlank()) return emptyList()
    return text.lines().mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size < 3) return@mapNotNull null
        val url = parts[2].trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            return@mapNotNull null
        }
        SavedBrowserTab(
            url = url,
            title = parts[1].trim(),
            desktop = parts[0] == "1",
        )
    }.take(30)
}

// ---- 页内查找 ----

/** 查找计数文案：没输入是空，没找到是「没找到」，找到是「第 3 / 共 12 处」。 */
fun browserFindCountLabel(query: String, activeOrdinal: Int, total: Int): String {
    if (query.isBlank()) return ""
    if (total <= 0) return "没找到"
    val current = (activeOrdinal + 1).coerceIn(1, total)
    return "第 $current / 共 $total 处"
}

// ---- 页面错误文案 ----

/**
 * WebViewClient 错误码（android.webkit.WebViewClient.ERROR_* 的数值）
 * 翻成大白话。写数值而不是引用常量，是为了纯逻辑不依赖 Android。
 * -2 主机名解析失败（多半断网）、-6 连接失败、-7 连接超时、
 * -8 超时、-11 SSL、-3 认证、-9 重定向过多、-12 坏网址。
 */
fun browserErrorMessage(errorCode: Int): String = when (errorCode) {
    -2, -6, -7, -8 -> "打不开这个网页，多半是网络断了或网站没回应。检查一下网络再重试。"
    -11 -> "这个网站的安全证明有问题，已停下没打开。"
    -3 -> "这个网站要登录验证，暂时打不开。"
    -9 -> "这个网页一直在跳转，打不开。"
    -12 -> "这个网址看起来不对，打不开。"
    else -> "打不开这个网页，检查一下网络再重试。"
}

/** 服务器返回的 HTTP 状态（404 等）翻成大白话横幅文案。 */
fun browserHttpErrorMessage(statusCode: Int): String = when (statusCode) {
    404 -> "这个页面不存在（404），可能被删了或网址写错了。"
    403 -> "网站不让打开这个页面（403）。"
    500, 502, 503, 504 -> "网站那边出问题了（$statusCode），等一会儿再重试。"
    else -> "网站返回了错误（$statusCode）。"
}

// ---- 在线播放：m3u8 播放列表改写 ----

/**
 * 把 m3u8 里的分片/子列表/密钥地址改写成走本地代理的地址，
 * 这样每个分片请求都能带上 Cookie/Referer/UA。
 * baseUrl 是播放列表本身的最终地址（跟过跳转后的），相对地址按它补全；
 * wrap 把补全后的真实地址包成代理地址。改不动的行原样保留。
 */
fun rewriteHlsPlaylist(text: String, baseUrl: String, wrap: (String) -> String): String {
    fun resolve(ref: String): String? {
        val r = ref.trim()
        if (r.isEmpty() || r.startsWith("data:", true)) return null
        return runCatching { java.net.URI(baseUrl).resolve(r).toString() }
            .getOrNull()
            ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }
    val uriAttr = Regex("""URI="([^"]+)"""")
    return text.lineSequence().joinToString("\n") { rawLine ->
        val line = rawLine.trimEnd('\r')
        val trimmed = line.trim()
        when {
            trimmed.isEmpty() -> line
            trimmed.startsWith("#") -> uriAttr.replace(line) { m ->
                val resolved = resolve(m.groupValues[1])
                if (resolved == null) m.value else "URI=\"" + wrap(resolved) + "\""
            }
            else -> resolve(trimmed)?.let { wrap(it) } ?: line
        }
    }
}
