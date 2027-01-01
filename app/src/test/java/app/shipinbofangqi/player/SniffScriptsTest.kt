package app.shipinbofangqi.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SniffScriptsTest {

    // ---- 嗅探分类 ----

    @Test
    fun classify_byExtension() {
        assertEquals(SniffKind.VIDEO, classifySniffUrl("https://a.com/v/movie.mp4"))
        assertEquals(SniffKind.VIDEO, classifySniffUrl("https://a.com/hls/master.m3u8?token=1"))
        assertEquals(SniffKind.VIDEO, classifySniffUrl("https://a.com/movie.MKV"))
        assertEquals(SniffKind.AUDIO, classifySniffUrl("https://a.com/song.flac"))
        assertEquals(SniffKind.AUDIO, classifySniffUrl("https://a.com/song.mp3?x=1"))
        assertEquals(SniffKind.IMAGE, classifySniffUrl("https://a.com/pic/photo.webp"))
        assertEquals(SniffKind.FILE, classifySniffUrl("https://a.com/file/manual.pdf"))
        assertEquals(SniffKind.FILE, classifySniffUrl("https://a.com/app.apk"))
        assertNull(classifySniffUrl("https://a.com/page.html"))
        assertNull(classifySniffUrl("https://a.com/style.css"))
        assertNull(classifySniffUrl("https://a.com/app.js"))
        assertNull(classifySniffUrl("data:image/png;base64,abcd"))
        assertNull(classifySniffUrl("blob:https://a.com/1234"))
    }

    @Test
    fun classify_byMimeHint() {
        assertEquals(
            SniffKind.VIDEO,
            classifySniffUrl("https://a.com/stream?id=9", "video/mp4"),
        )
        assertEquals(
            SniffKind.VIDEO,
            classifySniffUrl("https://a.com/live", "application/vnd.apple.mpegurl"),
        )
        assertEquals(
            SniffKind.AUDIO,
            classifySniffUrl("https://a.com/listen?id=9", "audio/mpeg; charset=utf-8"),
        )
        assertEquals(
            SniffKind.VIDEO,
            classifySniffUrl("https://rr1---sn.googlevideo.com/videoplayback?id=1"),
        )
    }

    @Test
    fun junk_filtering() {
        assertTrue(isJunkSniffUrl("data:image/png;base64,x", SniffKind.IMAGE))
        assertTrue(isJunkSniffUrl("https://a.com/favicon.ico", SniffKind.IMAGE))
        assertTrue(isJunkSniffUrl("https://a.com/logo.svg", SniffKind.IMAGE))
        assertTrue(isJunkSniffUrl("https://a.com/pixel.gif", SniffKind.IMAGE))
        assertTrue(isJunkSniffUrl("https://a.com/tracking.png", SniffKind.IMAGE))
        assertTrue(isJunkSniffUrl("https://a.com/img.jpg", SniffKind.IMAGE, 1, 1))
        assertTrue(isJunkSniffUrl("https://a.com/img.jpg", SniffKind.IMAGE, 16, 16))
        assertTrue(isJunkSniffUrl("https://a.com/hls/seg-001.ts", SniffKind.VIDEO))
        assertTrue(isJunkSniffUrl("https://a.com/hls/chunk_12.m4s", SniffKind.VIDEO))
        assertFalse(isJunkSniffUrl("https://a.com/photo.jpg", SniffKind.IMAGE, 1280, 720))
        assertFalse(isJunkSniffUrl("https://a.com/movie.mp4", SniffKind.VIDEO))
        assertFalse(isJunkSniffUrl("https://a.com/master.m3u8", SniffKind.VIDEO))
    }

    @Test
    fun makeItem_andMergeDedupe() {
        val a = makeSniffItem("https://A.com/video/movie-1080p.mp4?utm_source=x#t=3")!!
        assertEquals(SniffKind.VIDEO, a.kind)
        assertEquals("1080p", a.qualityHint)
        assertEquals("movie-1080p.mp4", a.fileName)

        // 同一资源不同统计参数/大小写主机 -> 去重成一条
        val b = makeSniffItem("https://a.com/video/movie-1080p.mp4")!!
        val merged = mergeSniffItems(listOf(a), listOf(b))
        assertEquals(1, merged.size)

        // 碎片和非资源不进列表
        val junk = listOf(
            SniffItem("https://a.com/pixel.gif", SniffKind.IMAGE),
            SniffItem("https://a.com/page.html", SniffKind.FILE),
        )
        assertEquals(1, mergeSniffItems(merged, junk).size)

        // 不同清晰度是不同资源
        val c = makeSniffItem("https://a.com/video/movie-720p.mp4")!!
        assertEquals(2, mergeSniffItems(merged, listOf(c)).size)
    }

    @Test
    fun dedupe_keepsRicherInfo() {
        val plain = SniffItem("https://a.com/v.mp4", SniffKind.VIDEO)
        val rich = SniffItem(
            "https://a.com/v.mp4", SniffKind.VIDEO,
            mimeType = "video/mp4", sizeBytes = 1000,
        )
        val result = dedupeSniffItems(listOf(plain, rich))
        assertEquals(1, result.size)
        assertEquals("video/mp4", result[0].mimeType)
        assertEquals(1000L, result[0].sizeBytes)
    }

    @Test
    fun qualityHints() {
        assertEquals("1080p", sniffQualityHint("https://a.com/movie_1080p.mp4"))
        assertEquals("720p", sniffQualityHint("https://a.com/720p/movie.mp4"))
        assertEquals("4K", sniffQualityHint("https://a.com/movie-4k.mp4"))
        assertEquals("1080p", sniffQualityHint("https://a.com/hls-1080p-59cf2.m3u8"))
        assertEquals("360p", sniffQualityHint("https://a.com/hls-360p-60c97.m3u8"))
        assertEquals("分片流", sniffQualityHint("https://a.com/hls/master.m3u8"))
        assertEquals("分片流", sniffQualityHint("https://a.com/dash/manifest.mpd"))
        assertEquals("1080p", sniffQualityHint("https://a.com/1920x1080/movie.mp4"))
        assertEquals("", sniffQualityHint("https://a.com/movie.mp4"))
    }

    @Test
    fun fileNames() {
        assertEquals("movie.mp4", sniffFileName("https://a.com/v/movie.mp4?token=1", SniffKind.VIDEO))
        assertEquals(
            "我的 视频.mp4",
            sniffFileName("https://a.com/%E6%88%91%E7%9A%84%20%E8%A7%86%E9%A2%91.mp4", SniffKind.VIDEO),
        )
        assertEquals("视频.mp4", sniffFileName("https://a.com/stream/", SniffKind.VIDEO))
        assertEquals("a_b_c.mp4", sanitizeSniffFileName("a/b:c.mp4"))
    }

    @Test
    fun adHosts() {
        assertTrue(isAdUrl("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
        assertTrue(isAdUrl("https://ads.example.com/banner.js"))
        assertTrue(isAdUrl("https://www.google-analytics.com/analytics.js"))
        assertFalse(isAdUrl("https://www.example.com/video.mp4"))
        assertFalse(isAdUrl("https://cdn.example.com/movie.mp4"))
        assertFalse(isAdUrl("https://www.xvideos.com/video123"))
    }

    // ---- 地址栏 ----

    @Test
    fun addressResolution() {
        assertEquals(
            "https://www.example.com/path",
            resolveBrowserAddress("www.example.com/path", BrowserSearchEngine.BAIDU),
        )
        assertEquals(
            "https://example.com",
            resolveBrowserAddress("example.com", BrowserSearchEngine.BING),
        )
        assertEquals(
            "http://192.168.1.1:8080/admin",
            resolveBrowserAddress("192.168.1.1:8080/admin", BrowserSearchEngine.BAIDU),
        )
        assertEquals(
            "https://already.com/x",
            resolveBrowserAddress("https://already.com/x", BrowserSearchEngine.BAIDU),
        )
        val search = resolveBrowserAddress("怎么下载视频", BrowserSearchEngine.BAIDU)
        assertTrue(search.startsWith("https://www.baidu.com/s?wd="))
        val search2 = resolveBrowserAddress("hello world", BrowserSearchEngine.GOOGLE)
        assertTrue(search2.startsWith("https://www.google.com/search?q=hello%20world"))
        val search3 = resolveBrowserAddress("单个词", BrowserSearchEngine.BING)
        assertTrue(search3.startsWith("https://www.bing.com/search?q="))
    }

    // ---- videodl 协议 ----

    @Test
    fun videodlData() {
        // [{"title":"t","page":"https://a.com/v"}] 的 base64url
        val json = """[{"title":"t","page":"https://a.com/v"}]"""
        val b64 = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(json.toByteArray(Charsets.UTF_8))
        val data = extractVideodlData("videodl://add?data=$b64")
        assertEquals(b64, data)
        assertEquals(json, decodeVideodlJson(data!!))
        assertNull(extractVideodlData("https://example.com/"))
        assertNull(extractVideodlData("videodl://add"))
        assertEquals(json, decodeVideodlJson(json))
        assertNull(decodeVideodlJson("!!!not-base64!!!"))
    }

    // ---- 脚本元数据 ----

    private val sampleScript = """
        // ==UserScript==
        // @name         XVideos 一键下载
        // @namespace    local.xvideos.downloader
        // @version      3.9.5
        // @description  作者主页批量下载
        // @match        *://*.xvideos.com/*
        // @match        *://xvideos.com/*
        // @exclude      *://*.xvideos.com/login*
        // @run-at       document-idle
        // @grant        GM_download
        // @grant        GM_xmlhttpRequest
        // @grant        unsafeWindow
        // @connect      *
        // ==/UserScript==

        (function () { 'use strict'; })();
    """.trimIndent()

    @Test
    fun parseMeta() {
        val meta = parseUserScriptMeta(sampleScript)!!
        assertEquals("XVideos 一键下载", meta.name)
        assertEquals("local.xvideos.downloader", meta.namespace)
        assertEquals("3.9.5", meta.version)
        assertEquals(2, meta.matches.size)
        assertEquals(1, meta.excludes.size)
        assertEquals("document-idle", meta.runAt)
        assertTrue(meta.grants.contains("GM_download"))
        assertTrue(meta.grants.contains("unsafeWindow"))
    }

    @Test
    fun parseMeta_invalid() {
        assertNull(parseUserScriptMeta("console.log(1)"))
        assertNull(
            parseUserScriptMeta(
                "// ==UserScript==\n// @version 1.0\n// ==/UserScript==\n"
            )
        )
        assertNull(parseUserScriptMeta("// ==UserScript==\n// @name x\n"))
    }

    @Test
    fun parseMeta_localizedName() {
        val code = """
            // ==UserScript==
            // @name:zh-CN 中文名字
            // @name English Name
            // @include *://example.com/*
            // ==/UserScript==
        """.trimIndent()
        val meta = parseUserScriptMeta(code)!!
        // 先出现的（本地化）名字胜出也可以接受，关键是能解析出名字和 include
        assertTrue(meta.name.isNotEmpty())
        assertEquals(1, meta.includes.size)
    }

    // ---- 匹配规则 ----

    @Test
    fun matchPatterns() {
        assertTrue(matchPatternMatches("*://*.xvideos.com/*", "https://www.xvideos.com/video1"))
        assertTrue(matchPatternMatches("*://*.xvideos.com/*", "https://xvideos.com/video1"))
        assertTrue(matchPatternMatches("*://xvideos.com/*", "http://xvideos.com/"))
        assertFalse(matchPatternMatches("*://xvideos.com/*", "https://www.xvideos.com/"))
        assertFalse(matchPatternMatches("*://*.xvideos.com/*", "https://notxvideos.com/"))
        assertFalse(matchPatternMatches("*://*.xvideos.com/*", "https://xvideos.com.evil.com/"))
        assertTrue(matchPatternMatches("https://example.com/foo*", "https://example.com/foobar"))
        assertFalse(matchPatternMatches("https://example.com/foo*", "http://example.com/foobar"))
        assertTrue(matchPatternMatches("*://*/*", "https://anything.com/page"))
        assertTrue(matchPatternMatches("<all_urls>", "https://a.com/"))
        assertFalse(matchPatternMatches("<all_urls>", "file:///sdcard/x"))
        assertTrue(
            matchPatternMatches(
                "*://*.example.com/video/*",
                "https://www.example.com/video/123?x=1",
            )
        )
        assertFalse(
            matchPatternMatches(
                "*://*.example.com/video/*",
                "https://www.example.com/photo/123",
            )
        )
    }

    @Test
    fun includeGlobs() {
        assertTrue(includeGlobMatches("*://example.com/*", "https://example.com/page"))
        assertTrue(includeGlobMatches("https://*.example.com/*", "https://www.example.com/a"))
        assertTrue(includeGlobMatches("*example*", "https://www.example.com/a"))
        assertTrue(includeGlobMatches("/example\\.com\\/video\\d+/", "https://example.com/video42"))
        assertFalse(includeGlobMatches("/example\\.com\\/video\\d+/", "https://example.com/photo"))
        assertFalse(includeGlobMatches("*://other.com/*", "https://example.com/"))
    }

    @Test
    fun scriptMatching() {
        val meta = parseUserScriptMeta(sampleScript)!!
        assertTrue(scriptMatchesUrl(meta, "https://www.xvideos.com/video.abc/title"))
        assertTrue(scriptMatchesUrl(meta, "https://xvideos.com/channels/someone"))
        assertFalse(scriptMatchesUrl(meta, "https://www.xvideos.com/login"))
        assertFalse(scriptMatchesUrl(meta, "https://www.example.com/"))
        assertFalse(scriptMatchesUrl(meta, "about:blank"))

        // 没写 match/include 的脚本所有网页都跑
        val everywhere = UserScriptMeta(name = "全局脚本")
        assertTrue(scriptMatchesUrl(everywhere, "https://anything.com/"))

        // 只写 include 也行
        val includeOnly = UserScriptMeta(
            name = "x",
            includes = listOf("*://example.com/*"),
        )
        assertTrue(scriptMatchesUrl(includeOnly, "https://example.com/page"))
        assertFalse(scriptMatchesUrl(includeOnly, "https://other.com/page"))
    }
}

class SniffFilterTest {
    private val mb = 1024L * 1024L
    private fun item(name: String, kind: SniffKind, sizeMb: Long) = SniffItem(
        url = "https://example.com/$name",
        kind = kind,
        sizeBytes = if (sizeMb < 0) -1L else sizeMb * mb,
        fileName = name,
    )

    @org.junit.Test
    fun sizeRangeBoundaries() {
        val items = listOf(
            item("a.mp4", SniffKind.VIDEO, 9),
            item("b.mp4", SniffKind.VIDEO, 10),
            item("c.mp4", SniffKind.VIDEO, 100),
            item("d.mp4", SniffKind.VIDEO, 500),
        )
        val under = filterSniffItems(items, filter = SniffFilter(maxMbText = "9"))
        org.junit.Assert.assertEquals(listOf("a.mp4"), under.matched.map { it.fileName })
        val mid = filterSniffItems(items, filter = SniffFilter(minMbText = "10", maxMbText = "99"))
        org.junit.Assert.assertEquals(listOf("b.mp4"), mid.matched.map { it.fileName })
        val big = filterSniffItems(items, filter = SniffFilter(minMbText = "500"))
        org.junit.Assert.assertEquals(listOf("d.mp4"), big.matched.map { it.fileName })
    }

    @org.junit.Test
    fun unknownSizeNotHiddenBySizeFilter() {
        val items = listOf(
            item("known.mp4", SniffKind.VIDEO, 50),
            item("mystery.m3u8", SniffKind.VIDEO, -1),
        )
        val out = filterSniffItems(items, filter = SniffFilter(minMbText = "10", maxMbText = "99"))
        org.junit.Assert.assertEquals(listOf("known.mp4"), out.matched.map { it.fileName })
        org.junit.Assert.assertEquals(listOf("mystery.m3u8"), out.unknownSize.map { it.fileName })
        org.junit.Assert.assertEquals(2, out.shown.size)
    }

    @org.junit.Test
    fun customRangeAndInvalidInput() {
        val items = listOf(
            item("small.mp3", SniffKind.AUDIO, 3),
            item("big.mp4", SniffKind.VIDEO, 300),
        )
        val out = filterSniffItems(items, filter = SniffFilter(minMbText = "10", maxMbText = "400"))
        org.junit.Assert.assertEquals(listOf("big.mp4"), out.matched.map { it.fileName })
        // 填错不藏东西
        val bad = filterSniffItems(items, filter = SniffFilter(minMbText = "abc"))
        org.junit.Assert.assertEquals(2, bad.shown.size)
        org.junit.Assert.assertTrue(parseSniffSizeRangeMb("50", "10").error != null)
    }

    @org.junit.Test
    fun typeAndSearchCombineAndCounts() {
        val items = listOf(
            item("cat.mp4", SniffKind.VIDEO, 50),
            item("dog.mp3", SniffKind.AUDIO, 5),
            item("cat.jpg", SniffKind.IMAGE, 2),
        )
        val out = filterSniffItems(items, filter = SniffFilter(kinds = setOf(SniffKind.VIDEO)), query = "cat")
        org.junit.Assert.assertEquals(listOf("cat.mp4"), out.shown.map { it.fileName })
        val counts = sniffTypeCounts(items, query = "cat")
        org.junit.Assert.assertEquals(2, counts[null])
        org.junit.Assert.assertEquals(1, counts[SniffKind.VIDEO])
    }

    @org.junit.Test
    fun searchEngineDefaultTab() {
        org.junit.Assert.assertEquals(
            "https://www.bing.com",
            browserDefaultNewTabUrl(BrowserSearchEngine.BING, incognito = false),
        )
        org.junit.Assert.assertEquals(
            "",
            browserDefaultNewTabUrl(BrowserSearchEngine.BING, incognito = true),
        )
        // R18 开关打开：主页走起始页（搜索引擎入口 + 站点入口）
        org.junit.Assert.assertEquals(
            "",
            browserDefaultNewTabUrl(
                BrowserSearchEngine.BING, incognito = false, r18Sites = true,
            ),
        )
        org.junit.Assert.assertEquals(10, BROWSER_R18_SITES.size)
        org.junit.Assert.assertEquals(
            BROWSER_R18_SITES.size,
            BROWSER_R18_SITES.map { it.url }.distinct().size,
        )
    }

    @org.junit.Test
    fun scriptUpdateKeepsEnabledAndDedupesBuiltin() {
        fun script(id: String, version: String, enabled: Boolean, at: Long, builtin: Boolean = false) =
            StoredScript(
                id = id,
                meta = UserScriptMeta(name = "XVideos 一键下载", namespace = "local.xvideos.downloader", version = version),
                code = "// $version",
                enabled = enabled,
                updatedAt = at,
                builtin = builtin,
            )
        val builtinOff = script("builtin", "3.9.18", enabled = false, at = 1, builtin = true)
        val importedOn = script("user", "3.9.30", enabled = true, at = 2)
        // 有同名导入版时列表只留一条（更新版），内置不单独露
        val shown = visibleScripts(builtinOff, listOf(importedOn))
        assertEquals(1, shown.size)
        assertEquals("3.9.30", shown[0].meta.version)
        assertTrue(shown[0].enabled)
        // 没有导入版时显示内置那条
        assertEquals(1, visibleScripts(builtinOff, emptyList()).size)
        // 历史重复合并：保留最新版，任一开着就开（更新不关开关）
        val merged = dedupeScripts(listOf(importedOn, script("old", "3.9.20", false, 1)))
        assertEquals(1, merged.size)
        assertTrue(merged[0].enabled)
        val merged2 = dedupeScripts(listOf(script("a", "1", true, 1), script("b", "2", false, 2)))
        assertEquals("2", merged2[0].meta.version)
        assertTrue(merged2[0].enabled)
    }
}
