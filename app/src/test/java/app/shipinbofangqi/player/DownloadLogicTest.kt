package app.shipinbofangqi.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 下载模块纯逻辑单测：清晰度选择、m3u8 解析、查重键、文件名清洗、data 编解码等。 */
class DownloadLogicTest {

    // ---------- 清晰度选择 ----------

    private fun variant(height: Int, bandwidth: Long = height * 1000L) =
        Parsers.Variant("https://cdn.example.com/$height.m3u8", bandwidth, height * 16 / 9, height)

    @Test
    fun pickVariant_highestWhenZero() {
        val variants = listOf(variant(360), variant(1080), variant(720))
        assertEquals(1080, Parsers.pickVariant(variants, 0)?.height)
    }

    @Test
    fun pickVariant_withinCapPicksHighestWithin() {
        val variants = listOf(variant(360), variant(480), variant(720), variant(1080))
        assertEquals(720, Parsers.pickVariant(variants, 720)?.height)
        assertEquals(480, Parsers.pickVariant(variants, 600)?.height)
    }

    @Test
    fun pickVariant_allAboveCapPicksLowest() {
        val variants = listOf(variant(720), variant(1080))
        assertEquals(720, Parsers.pickVariant(variants, 480)?.height)
    }

    @Test
    fun pickVariant_720MissingFallsBackTo1080() {
        // 没有720也没有更低档：选最低的更高档（1080）
        assertEquals(1080, Parsers.pickVariant(listOf(variant(1080), variant(1440)), 720)?.height)
        // 有更低档时优先不超过720的最高档
        assertEquals(480, Parsers.pickVariant(listOf(variant(360), variant(480), variant(1080)), 720)?.height)
    }

    @Test
    fun targetHeightFromQuality_mapsScriptValues() {
        assertEquals(720, Parsers.targetHeightFromQuality("720", 0))
        assertEquals(360, Parsers.targetHeightFromQuality("low", 0))
        assertEquals(0, Parsers.targetHeightFromQuality("highest", 0))
        assertEquals(720, Parsers.targetHeightFromQuality("", 720))
    }

    @Test
    fun pickVariant_emptyAndUnknownHeight() {
        assertNull(Parsers.pickVariant(emptyList(), 0))
        // 高度未知（0）时按带宽选最高的
        val variants = listOf(
            Parsers.Variant("a", 100, 0, 0),
            Parsers.Variant("b", 900, 0, 0),
            Parsers.Variant("c", 500, 0, 0),
        )
        assertEquals("b", Parsers.pickVariant(variants, 0)?.url)
    }

    @Test
    fun totalEta_queuedUnknownSizeUsesAverageNotZero() {
        // 1个下载中(剩100MB,速度10MB/s) + 149个排队大小未知：
        // 不能只算下载中的那个报10秒，要按平均大小估排队的
        val mb = 1024L * 1024
        val items = mutableListOf(longArrayOf(100 * mb, 200 * mb, 0, 10 * mb))
        val progs = mutableListOf(0.5f)
        repeat(149) { items.add(longArrayOf(0, 0, 0, 0)); progs.add(0f) }
        val eta = Parsers.totalEtaSeconds(items, progs)
        assertTrue(eta > 2000)
    }

    @Test
    fun totalEta_noBasisReturnsMinusOne() {
        val items = listOf(longArrayOf(0, 0, 0, 1024))
        assertEquals(-1L, Parsers.totalEtaSeconds(items, listOf(0f)))
        assertEquals(-1L, Parsers.totalEtaSeconds(
            listOf(longArrayOf(10, 100, 0, 0)), listOf(0.1f)))
    }

    // ---------- 重启恢复 ----------

    private fun taskWith(status: TaskStatus) =
        DownloadTask(title = status.name, page = "https://example.com/${status.name}", status = status)

    @Test
    fun resume_queuedAndInterruptedAutoResume() {
        val tasks = TaskStatus.values().map { taskWith(it) }
        val resumable = DownloadResume.resumable(tasks).map { it.status }
        assertEquals(
            listOf(TaskStatus.QUEUED, TaskStatus.PARSING, TaskStatus.DOWNLOADING),
            resumable,
        )
    }

    @Test
    fun resume_manualPausedStaysPaused() {
        // 手动暂停/已完成/失败/取消都不自动接着下，也不算中断
        val tasks = listOf(
            taskWith(TaskStatus.PAUSED), taskWith(TaskStatus.DONE),
            taskWith(TaskStatus.FAILED), taskWith(TaskStatus.CANCELLED),
        )
        assertTrue(DownloadResume.resumable(tasks).isEmpty())
        assertTrue(DownloadResume.interruptedIds(tasks).isEmpty())
        assertFalse(DownloadResume.isResumable(TaskStatus.PAUSED))
    }

    @Test
    fun resume_interruptedIdsOnlyParsingAndDownloading() {
        val queued = taskWith(TaskStatus.QUEUED)
        val parsing = taskWith(TaskStatus.PARSING)
        val downloading = taskWith(TaskStatus.DOWNLOADING)
        val paused = taskWith(TaskStatus.PAUSED)
        assertEquals(
            listOf(parsing.id, downloading.id),
            DownloadResume.interruptedIds(listOf(queued, parsing, downloading, paused)),
        )
        assertTrue(DownloadResume.interruptedIds(emptyList()).isEmpty())
        assertTrue(DownloadResume.resumable(emptyList()).isEmpty())
    }

    // ---------- m3u8 解析 ----------

    @Test
    fun parseMaster_variantsAndRelativeUrls() {
        val text = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            https://cdn.example.com/hi/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
            ../1080/index.m3u8
        """.trimIndent()
        val variants = Parsers.parseMaster(text, "https://cdn.example.com/master.m3u8")
        assertEquals(3, variants.size)
        assertEquals("https://cdn.example.com/low/index.m3u8", variants[0].url)
        assertEquals(800000L, variants[0].bandwidth)
        assertEquals(640, variants[0].width)
        assertEquals(360, variants[0].height)
        assertEquals("https://cdn.example.com/hi/index.m3u8", variants[1].url)
        assertEquals("https://cdn.example.com/1080/index.m3u8", variants[2].url)
    }

    @Test
    fun parseMaster_notMasterReturnsEmpty() {
        val text = "#EXTM3U\n#EXTINF:10,\nseg1.ts\n"
        assertTrue(Parsers.parseMaster(text, "https://x.com/a.m3u8").isEmpty())
    }

    @Test
    fun parseMedia_segmentsSequenceAndInit() {
        val text = """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:42
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:6.0,
            seg-42.m4s
            #EXTINF:6.0,
            seg-43.m4s
            #EXT-X-ENDLIST
        """.trimIndent()
        val playlist = Parsers.parseMedia(text, "https://cdn.example.com/v/index.m3u8")
        assertEquals("https://cdn.example.com/v/init.mp4", playlist.initUrl)
        assertEquals(2, playlist.segments.size)
        assertEquals(42L, playlist.segments[0].sequence)
        assertEquals(43L, playlist.segments[1].sequence)
        assertEquals("https://cdn.example.com/v/seg-42.m4s", playlist.segments[0].url)
        assertNull(playlist.keyUrl)
    }

    @Test
    fun parseMedia_aes128KeyAndIv() {
        val text = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x0000000000000000000000000000002a
            #EXTINF:10,
            seg1.ts
        """.trimIndent()
        val playlist = Parsers.parseMedia(text, "https://cdn.example.com/v/index.m3u8")
        assertEquals("https://cdn.example.com/v/key.bin", playlist.keyUrl)
        assertEquals("0000000000000000000000000000002a", playlist.keyIvHex)
    }

    @Test
    fun parseMedia_unsupportedEncryptionThrows() {
        val text = "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"k\"\n#EXTINF:1,\na.ts\n"
        try {
            Parsers.parseMedia(text, "https://x.com/a.m3u8")
            fail("应该抛不支持加密的异常")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("不支持"))
        }
    }

    @Test
    fun resolveUrl_cases() {
        assertEquals("https://a.com/x.ts", Parsers.resolveUrl("https://b.com/", "https://a.com/x.ts"))
        assertEquals("https://a.com/x.ts", Parsers.resolveUrl("https://b.com/", "//a.com/x.ts"))
        assertEquals(
            "https://b.com/v/x.ts",
            Parsers.resolveUrl("https://b.com/v/index.m3u8", "x.ts"),
        )
        assertEquals("", Parsers.resolveUrl("https://b.com/", "  "))
    }

    // ---------- 网页解析 ----------

    @Test
    fun parseVideoPage_xvideosStyle() {
        val html = """
            <html><head><title>Some Title - XVIDEOS.COM</title></head>
            <body><script>
            html5player.setVideoTitle('My Video');
            html5player.setVideoHLS('https://cdn.example.com/hls.m3u8');
            html5player.setVideoUrlHigh('https://cdn.example.com/high.mp4');
            html5player.setVideoUrlLow('https://cdn.example.com/low.mp4');
            </script></body></html>
        """.trimIndent()
        val info = Parsers.parseVideoPage(html)
        assertEquals("My Video", info.title)
        assertEquals("https://cdn.example.com/hls.m3u8", info.hls)
        assertEquals("https://cdn.example.com/high.mp4", info.high)
        assertEquals("https://cdn.example.com/low.mp4", info.low)
    }

    @Test
    fun parseVideoPage_genericOgVideo() {
        val html = """
            <html><head>
            <title>通用站点视频</title>
            <meta property="og:video" content="https://cdn.example.com/movie.mp4">
            <meta property="og:image" content="https://cdn.example.com/cover.jpg">
            </head></html>
        """.trimIndent()
        val info = Parsers.parseVideoPage(html)
        assertEquals("通用站点视频", info.title)
        assertEquals("https://cdn.example.com/movie.mp4", info.high)
        assertEquals("https://cdn.example.com/cover.jpg", info.thumb)
    }

    @Test
    fun parseVideoPage_noVideoFound() {
        val info = Parsers.parseVideoPage("<html><head><title>空页面</title></head></html>")
        assertEquals("空页面", info.title)
        assertEquals("", info.hls)
        assertEquals("", info.high)
    }

    // ---------- 查重键 ----------

    @Test
    fun dedupeKey_videoTokenWins() {
        assertEquals(
            Parsers.dedupeKey("https://www.xvideos.com/video.abc123/some-title"),
            Parsers.dedupeKey("https://www.xvideos.com/video.abc123/other-title?x=1"),
        )
        assertEquals(
            "v:abc123",
            Parsers.dedupeKey("https://www.xvideos.com/video.abc123/title"),
        )
    }

    @Test
    fun dedupeKey_normalizesPageUrl() {
        assertEquals(
            Parsers.dedupeKey("https://Example.com/Watch/1/?utm=share#top"),
            Parsers.dedupeKey("https://example.com/watch/1"),
        )
    }

    @Test
    fun dedupeKeyFor_directIgnoresSignatureParams() {
        val a = Parsers.dedupeKeyFor("", "https://cdn.example.com/v.mp4?token=aaa&expires=111")
        val b = Parsers.dedupeKeyFor("", "https://cdn.example.com/v.mp4?token=bbb&expires=222")
        assertEquals(a, b)
    }

    @Test
    fun dedupeKeyFor_directKeepsIdParams() {
        // ?id= 不同是不同的文件，不能误判重复
        val a = Parsers.dedupeKeyFor("", "https://example.com/download?id=1")
        val b = Parsers.dedupeKeyFor("", "https://example.com/download?id=2")
        assertFalse(a == b)
        // 参数顺序不同不算不同文件
        val c = Parsers.dedupeKeyFor("", "https://example.com/download?id=1&fmt=mp4")
        val d = Parsers.dedupeKeyFor("", "https://example.com/download?fmt=mp4&id=1")
        assertEquals(c, d)
    }

    @Test
    fun dedupeKeyFor_pageUsedWhenNoDirect() {
        assertEquals(
            Parsers.dedupeKey("https://www.xvideos.com/video.abc123/t"),
            Parsers.dedupeKeyFor("https://www.xvideos.com/video.abc123/t", ""),
        )
    }

    // ---------- 文件名清洗 ----------

    @Test
    fun sanitizeFileName_removesIllegalChars() {
        assertEquals("a_b_c_d_e", Parsers.sanitizeFileName("a/b:c*d?e"))
        assertEquals("标题 副标题", Parsers.sanitizeFileName("  标题   副标题  "))
        assertEquals("video", Parsers.sanitizeFileName("   "))
        assertEquals("video", Parsers.sanitizeFileName("..."))
    }

    @Test
    fun sanitizeFileName_limitsLength() {
        val long = "题".repeat(200)
        assertEquals(100, Parsers.sanitizeFileName(long).length)
        assertEquals(10, Parsers.sanitizeFileName(long, maxLen = 10).length)
    }

    // ---------- data 编解码 ----------

    @Test
    fun data_roundTrip() {
        val json = """[{"title":"中文标题","page":"https://example.com/video.abc/t"}]"""
        val encoded = Parsers.encodeData(json)
        assertFalse(encoded.contains("+"))
        assertFalse(encoded.contains("/"))
        assertFalse(encoded.contains("="))
        assertEquals(json, Parsers.decodeData(encoded))
    }

    @Test
    fun data_decodePaddedAndUnpadded() {
        val json = """{"a":1}"""
        val encoded = Parsers.encodeData(json)
        assertEquals(json, Parsers.decodeData(encoded))
        // 带填充的写法也能解
        val padded = encoded + "=".repeat((4 - encoded.length % 4) % 4)
        assertEquals(json, Parsers.decodeData(padded))
    }

    // ---------- 直链/类型推断 ----------

    @Test
    fun extensionOf_cases() {
        assertEquals("mp4", Parsers.extensionOf("https://cdn.example.com/v/movie.MP4?token=1"))
        assertEquals("flac", Parsers.extensionOf("歌曲.flac"))
        assertEquals("", Parsers.extensionOf("https://example.com"))
        assertEquals("", Parsers.extensionOf("https://example.com/watch"))
        assertEquals("", Parsers.extensionOf(""))
    }

    @Test
    fun isDirectMediaUrl_cases() {
        assertTrue(Parsers.isDirectMediaUrl("https://cdn.example.com/a.mp4"))
        assertTrue(Parsers.isDirectMediaUrl("https://cdn.example.com/a.m3u8?x=1"))
        assertTrue(Parsers.isDirectMediaUrl("https://cdn.example.com/a.mp3"))
        assertTrue(Parsers.isDirectMediaUrl("https://cdn.example.com/a.jpg"))
        assertTrue(Parsers.isDirectMediaUrl("https://cdn.example.com/a.pdf"))
        assertTrue(Parsers.isDirectMediaUrl("https://cdn.example.com/a.zip"))
        assertFalse(Parsers.isDirectMediaUrl("https://example.com/video.abc123/title"))
        assertFalse(Parsers.isDirectMediaUrl("https://example.com/watch.html"))
        assertFalse(Parsers.isDirectMediaUrl("https://example.com/"))
    }

    @Test
    fun inferKind_cases() {
        assertEquals("video", Parsers.inferKind("https://x.com/a.mkv"))
        assertEquals("video", Parsers.inferKind("https://x.com/a.m3u8"))
        assertEquals("audio", Parsers.inferKind("https://x.com/a.flac"))
        assertEquals("image", Parsers.inferKind("https://x.com/a.png"))
        assertEquals("file", Parsers.inferKind("https://x.com/a.zip"))
        assertEquals("audio", Parsers.inferKind("https://x.com/download", "audio/mpeg"))
        assertEquals("image", Parsers.inferKind("https://x.com/download", "", "photo.webp"))
        assertEquals("file", Parsers.inferKind("https://x.com/download"))
    }

    @Test
    fun inferExtension_priority() {
        // 文件名优先
        assertEquals("mkv", Parsers.inferExtension("a.mkv", "https://x.com/b.mp4"))
        // 其次链接
        assertEquals("mp3", Parsers.inferExtension("", "https://x.com/b.mp3?token=1"))
        // 其次 mime
        assertEquals("jpg", Parsers.inferExtension("", "https://x.com/download", "image/jpeg"))
        // m3u8 不是成品扩展名，跳过
        assertEquals("mp4", Parsers.inferExtension("", "https://x.com/a.m3u8", "", "mp4"))
        // 都没有用兜底
        assertEquals("bin", Parsers.inferExtension("", "https://x.com/download"))
    }

    @Test
    fun mimeMapping() {
        assertEquals("video/mp4", Parsers.mimeForExtension("mp4"))
        assertEquals("audio/flac", Parsers.mimeForExtension("flac"))
        assertEquals("application/octet-stream", Parsers.mimeForExtension("unknown"))
        assertEquals("mp4", Parsers.extensionForMime("video/mp4"))
        assertEquals("jpg", Parsers.extensionForMime("image/jpeg"))
        assertEquals("", Parsers.extensionForMime("application/octet-stream"))
        assertEquals("", Parsers.extensionForMime(""))
    }

    @Test
    fun fileNameFromUrl_cases() {
        assertEquals(
            "movie.mp4",
            Parsers.fileNameFromUrl("https://cdn.example.com/v/movie.mp4?token=1"),
        )
        assertEquals(
            "中文 歌曲.mp3",
            Parsers.fileNameFromUrl("https://cdn.example.com/%E4%B8%AD%E6%96%87%20%E6%AD%8C%E6%9B%B2.mp3"),
        )
        assertEquals("", Parsers.fileNameFromUrl("https://example.com"))
        assertEquals("", Parsers.fileNameFromUrl("https://example.com/"))
    }

    @Test
    fun contentDispositionFileName_cases() {
        assertEquals(
            "report.pdf",
            Parsers.contentDispositionFileName("attachment; filename=\"report.pdf\""),
        )
        assertEquals(
            "中文报告.pdf",
            Parsers.contentDispositionFileName(
                "attachment; filename*=UTF-8''%E4%B8%AD%E6%96%87%E6%8A%A5%E5%91%8A.pdf",
            ),
        )
        assertEquals("", Parsers.contentDispositionFileName(null))
        assertEquals("", Parsers.contentDispositionFileName("attachment"))
    }

    @Test
    fun baseNameOf_cases() {
        assertEquals("movie", Parsers.baseNameOf("movie.mp4"))
        assertEquals("my.movie", Parsers.baseNameOf("my.movie.mp4"))
        assertEquals("noext", Parsers.baseNameOf("noext"))
        assertEquals("file", Parsers.baseNameOf("/path/to/file.zip"))
    }

    // ---------- 链接提取 / 进度 ----------

    @Test
    fun extractUrls_fromShareText() {
        val text = "看看这个 https://example.com/video.abc/t 。还有 https://cdn.example.com/a.mp4)"
        val urls = Parsers.extractUrls(text)
        assertEquals(2, urls.size)
        assertEquals("https://example.com/video.abc/t", urls[0])
        assertEquals("https://cdn.example.com/a.mp4", urls[1])
        assertTrue(Parsers.extractUrls("没有链接").isEmpty())
    }

    @Test
    fun formatEta_cases() {
        assertEquals("1 秒", Parsers.formatEta(0))
        assertEquals("45 秒", Parsers.formatEta(45))
        assertEquals("2 分 5 秒", Parsers.formatEta(125))
        assertEquals("1 小时 2 分", Parsers.formatEta(3720))
    }

    @Test
    fun remainingSeconds_cases() {
        // 总大小已知
        assertEquals(50L, Parsers.remainingSeconds(500, 1000, 0.5f, 10))
        // 分片流：用进度反推总量
        assertEquals(50L, Parsers.remainingSeconds(500, 0, 0.5f, 10))
        // 算不出来
        assertEquals(-1L, Parsers.remainingSeconds(500, 1000, 0.5f, 0))
        assertEquals(-1L, Parsers.remainingSeconds(0, 0, 0f, 10))
    }

    @Test
    fun csvCell_escapesQuotes() {
        assertEquals("\"a\"\"b\"", Parsers.csvCell("a\"b"))
        assertEquals("\"普通\"", Parsers.csvCell("普通"))
    }

    @Test
    fun parseDownloadRecordsCsv_cases() {
        val csv = "\uFEFF标题,作者,类型,文件名,大小,完成时间,链接\n" +
            "\"标题,带逗号\",作者甲,视频,a.mp4,10 MB,2027-01-01 00:00," +
            "\"https://example.com/watch?v=1\"\n" +
            "直链标题,,音乐,b.mp3,,,https://cdn.example.com/b.mp3\n" +
            "没链接的,,,,,,\n"
        val (tasks, skipped) = Parsers.parseDownloadRecordsCsv(csv)
        assertEquals(2, tasks.size)
        assertEquals(1, skipped)
        assertEquals("标题,带逗号", tasks[0].title)
        assertEquals("作者甲", tasks[0].author)
        assertEquals("https://example.com/watch?v=1", tasks[0].page)
        assertEquals("audio", tasks[1].kind)
        assertEquals("https://cdn.example.com/b.mp3", tasks[1].directUrl)
        assertTrue(Parsers.parseDownloadRecordsCsv("").first.isEmpty())
    }

    @Test
    fun smoothSpeedAndEtaApprox_cases() {
        assertEquals(100L, Parsers.smoothSpeed(0, 100))
        assertEquals(100L, Parsers.smoothSpeed(100, 0))
        assertEquals(130L, Parsers.smoothSpeed(100, 200))
        assertEquals("45 秒", Parsers.formatEtaApprox(45))
        assertEquals("3 分钟", Parsers.formatEtaApprox(150))
        assertEquals("1 小时 2 分钟", Parsers.formatEtaApprox(3720))
        assertEquals(500L, Parsers.remainingBytes(500, 1000, 0.5f))
        assertEquals(-1L, Parsers.remainingBytes(0, 0, 0f))
    }

    @Test
    fun originOf_cases() {
        assertEquals("https://example.com/", Parsers.originOf("https://example.com/a/b"))
        assertEquals("", Parsers.originOf("not a url"))
    }
}
