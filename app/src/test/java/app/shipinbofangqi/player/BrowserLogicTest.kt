package app.shipinbofangqi.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserLogicTest {

    // ---- 地址判定 ----

    @Test
    fun addressKind_urlVsSearch() {
        assertEquals(BrowserAddressKind.EMPTY, browserAddressKind("  "))
        assertEquals(BrowserAddressKind.URL, browserAddressKind("https://example.com/a"))
        assertEquals(BrowserAddressKind.URL, browserAddressKind("example.com"))
        assertEquals(BrowserAddressKind.URL, browserAddressKind("www.example.com/path?x=1"))
        assertEquals(BrowserAddressKind.URL, browserAddressKind("192.168.1.1:8080/admin"))
        assertEquals(BrowserAddressKind.URL, browserAddressKind("localhost:3000"))
        assertEquals(BrowserAddressKind.SEARCH, browserAddressKind("今天天气"))
        assertEquals(BrowserAddressKind.SEARCH, browserAddressKind("hello world"))
        assertEquals(BrowserAddressKind.SEARCH, browserAddressKind("怎么下载视频"))
        // 和 resolveBrowserAddress 保持一致：判定为网址的不会被拿去搜索
        assertEquals(
            "https://example.com",
            resolveBrowserAddress("example.com", BrowserSearchEngine.BAIDU),
        )
    }

    @Test
    fun displayUrl_andSecure() {
        assertEquals("example.com/video", browserDisplayUrl("https://www.example.com/video"))
        assertEquals("example.com", browserDisplayUrl("https://example.com/"))
        assertEquals("example.com/a/b", browserDisplayUrl("http://example.com/a/b"))
        assertTrue(browserDisplayUrl("https://example.com/" + "a".repeat(100)).length <= 60)
        assertTrue(browserIsSecureUrl("https://example.com"))
        assertFalse(browserIsSecureUrl("http://example.com"))
    }

    // ---- 搜索引擎联想解析 ----

    @Test
    fun parseSuggestions_baidu() {
        val body = """suibo({q:"天气",p:false,s:["天气预报","天气查询","天气网"]});"""
        assertEquals(
            listOf("天气预报", "天气查询", "天气网"),
            parseBrowserSuggestions(BrowserSearchEngine.BAIDU, body),
        )
        assertEquals(
            emptyList<String>(),
            parseBrowserSuggestions(BrowserSearchEngine.BAIDU, "不是联想"),
        )
    }

    @Test
    fun parseSuggestions_bingAndGoogle() {
        val bing = """["weather",["weather today","weather forecast"]]"""
        assertEquals(
            listOf("weather today", "weather forecast"),
            parseBrowserSuggestions(BrowserSearchEngine.BING, bing),
        )
        val google = """["猫",["猫咪","猫粮"],["","",""],[]]"""
        assertEquals(
            listOf("猫咪", "猫粮"),
            parseBrowserSuggestions(BrowserSearchEngine.GOOGLE, google),
        )
        // 转义和 unicode
        val escaped = """["a",["a\"b","c\/d","e"]]"""
        assertEquals(
            listOf("a\"b", "c/d", "e"),
            parseBrowserSuggestions(BrowserSearchEngine.GOOGLE, escaped),
        )
        assertEquals(
            emptyList<String>(),
            parseBrowserSuggestions(BrowserSearchEngine.GOOGLE, ""),
        )
    }

    @Test
    fun suggestUrl_perEngine() {
        assertTrue(
            browserSuggestUrl(BrowserSearchEngine.BAIDU, "天气")
                .startsWith("https://suggestion.baidu.com/"),
        )
        assertTrue(
            browserSuggestUrl(BrowserSearchEngine.BING, "a b").contains("a%20b"),
        )
        assertTrue(
            browserSuggestUrl(BrowserSearchEngine.GOOGLE, "cat")
                .startsWith("https://suggestqueries.google.com/"),
        )
    }

    @Test
    fun mergeSuggestions_orderAndDedupe() {
        val bookmarks = listOf(
            BrowserBookmark("视频站", "https://video.example.com/"),
            BrowserBookmark("新闻", "https://news.example.com/"),
        )
        val history = listOf(
            BrowserHistoryEntry("视频站首页", "https://video.example.com/", 100),
            BrowserHistoryEntry("视频教程", "https://learn.example.com/video", 90),
        )
        val merged = mergeBrowserSuggestions(
            query = "视频",
            bookmarks = bookmarks,
            history = history,
            engineSuggestions = listOf("视频", "视频剪辑", "视频下载"),
            engine = BrowserSearchEngine.BAIDU,
        )
        // 书签在前，历史里同网址去重，搜索引擎联想在后且不重复输入本身
        assertEquals(
            listOf("视频站", "视频教程", "视频剪辑", "视频下载"),
            merged.map { it.title },
        )
        assertTrue(merged[0].isBookmark)
        assertFalse(merged[1].isSearch)
        assertTrue(merged[2].isSearch)
        assertTrue(merged[2].url.contains("baidu.com"))
    }

    @Test
    fun mergeSuggestions_urlInputNoSearchWords() {
        val merged = mergeBrowserSuggestions(
            query = "example.com",
            bookmarks = listOf(BrowserBookmark("示例", "https://example.com/")),
            history = emptyList(),
            engineSuggestions = listOf("example.com下载"),
            engine = BrowserSearchEngine.BING,
        )
        assertEquals(1, merged.size)
        assertFalse(merged[0].isSearch)
        assertEquals(
            emptyList<BrowserSuggestion>(),
            mergeBrowserSuggestions(
                "", emptyList(), emptyList(), listOf("x"),
                BrowserSearchEngine.BAIDU,
            ),
        )
    }

    // ---- 历史分组与搜索 ----

    @Test
    fun historyGrouping() {
        val day = 24L * 60 * 60 * 1000
        // 用中午的时间，避免时区边界让"今天"漂移
        val now = java.util.Calendar.getInstance().apply {
            set(2026, 11, 31, 12, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val entries = listOf(
            BrowserHistoryEntry("今天的", "https://a.com/", now - 60_000),
            BrowserHistoryEntry("昨天的", "https://b.com/", now - day),
            BrowserHistoryEntry("三天前", "https://c.com/", now - 3 * day),
            BrowserHistoryEntry("上个月", "https://d.com/", now - 30 * day),
        )
        val groups = groupBrowserHistory(entries, now)
        assertEquals(listOf("今天", "昨天", "本周", "更早"), groups.map { it.label })
        assertEquals("今天的", groups[0].entries[0].title)
        assertEquals("上个月", groups[3].entries[0].title)
        assertEquals(emptyList<BrowserHistoryGroup>(), groupBrowserHistory(emptyList(), now))
    }

    @Test
    fun entryMatches_search() {
        assertTrue(browserEntryMatches("视频站", "https://video.example.com/", "视频"))
        assertTrue(browserEntryMatches("标题", "https://video.example.com/", "EXAMPLE"))
        assertTrue(browserEntryMatches("标题", "https://a.com/", ""))
        assertFalse(browserEntryMatches("标题", "https://a.com/", "不存在"))
    }

    // ---- 标签持久化 ----

    @Test
    fun savedTabs_roundTrip() {
        val tabs = listOf(
            SavedBrowserTab("https://example.com/a?x=1", "示例页", desktop = false),
            SavedBrowserTab("https://news.example.com/", "新闻\t带制表符\n换行", desktop = true),
            SavedBrowserTab("", "空网址不该存", desktop = false),
        )
        val decoded = decodeSavedBrowserTabs(encodeSavedBrowserTabs(tabs))
        assertEquals(2, decoded.size)
        assertEquals("https://example.com/a?x=1", decoded[0].url)
        assertEquals("示例页", decoded[0].title)
        assertFalse(decoded[0].desktop)
        assertTrue(decoded[1].desktop)
        assertFalse(decoded[1].title.contains('\t'))
        assertFalse(decoded[1].title.contains('\n'))
    }

    @Test
    fun savedTabs_badInput() {
        assertEquals(emptyList<SavedBrowserTab>(), decodeSavedBrowserTabs(null))
        assertEquals(emptyList<SavedBrowserTab>(), decodeSavedBrowserTabs(""))
        assertEquals(emptyList<SavedBrowserTab>(), decodeSavedBrowserTabs("乱七八糟"))
        // 非 http(s) 的不恢复（about:blank、file: 等）
        assertEquals(
            emptyList<SavedBrowserTab>(),
            decodeSavedBrowserTabs("0\t空白\tabout:blank"),
        )
    }

    // ---- 页内查找计数 ----

    @Test
    fun findCountLabel() {
        assertEquals("", browserFindCountLabel("", 0, 0))
        assertEquals("没找到", browserFindCountLabel("词", -1, 0))
        assertEquals("第 1 / 共 12 处", browserFindCountLabel("词", 0, 12))
        assertEquals("第 12 / 共 12 处", browserFindCountLabel("词", 11, 12))
        // WebView 回调偶尔给 -1（还没定位到），不显示第 0 处
        assertEquals("第 1 / 共 3 处", browserFindCountLabel("词", -1, 3))
    }

    // ---- 错误文案 ----

    @Test
    fun errorMessages() {
        assertTrue(browserErrorMessage(-2).contains("网络"))
        assertTrue(browserErrorMessage(-8).contains("网络"))
        assertTrue(browserErrorMessage(-11).contains("安全证明"))
        assertTrue(browserErrorMessage(-999).isNotEmpty())
        assertTrue(browserHttpErrorMessage(404).contains("不存在"))
        assertTrue(browserHttpErrorMessage(503).contains("网站那边"))
        assertTrue(browserHttpErrorMessage(418).contains("418"))
    }

    // ---- 页面缩放 ----

    @Test
    fun textZoom_clampAndStep() {
        assertEquals(50, clampBrowserTextZoom(10))
        assertEquals(200, clampBrowserTextZoom(500))
        assertEquals(100, clampBrowserTextZoom(100))
        assertEquals(110, stepBrowserTextZoom(100, 1))
        assertEquals(90, stepBrowserTextZoom(100, -1))
        assertEquals(200, stepBrowserTextZoom(200, 1))
        assertEquals(50, stepBrowserTextZoom(50, -1))
        // 非整十的值先对齐
        assertEquals(110, stepBrowserTextZoom(105, 1))
        assertEquals(100, stepBrowserTextZoom(105, -1))
        assertEquals(125, stepBrowserTextZoom(125, 0))
    }

    // ---- 广告域名（扩充后）----

    @Test
    fun adHosts_expanded() {
        assertTrue(isAdHost("cpro.baidu.com"))
        assertTrue(isAdHost("hm.baidu.com"))
        assertTrue(isAdHost("s1.cnzz.com"))
        assertTrue(isAdHost("gdt.qq.com"))
        assertTrue(isAdHost("pagead2.googlesyndication.com"))
        assertTrue(isAdHost("ads.example.com"))
        // 站点本身不能误伤
        assertFalse(isAdHost("www.baidu.com"))
        assertFalse(isAdHost("www.qq.com"))
        assertFalse(isAdHost("example.com"))
        assertFalse(isAdHost(""))
    }
}
