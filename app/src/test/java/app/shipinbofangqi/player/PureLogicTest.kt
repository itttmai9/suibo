package app.shipinbofangqi.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PureLogicTest {

    private fun item(
        title: String,
        size: Long = 0,
        date: Long = 0,
        folder: String = "DCIM/Camera",
        duration: Long = 60_000,
    ) = VideoItem(
        id = title, uriString = "content://$title", title = title,
        folderName = folder.substringAfterLast('/'), folderPath = folder,
        durationMs = duration, sizeBytes = size,
        width = 1920, height = 1080, dateAddedSec = date,
    )

    @Test
    fun formatDuration_cases() {
        assertEquals("0:00", formatDuration(0))
        assertEquals("0:05", formatDuration(5_000))
        assertEquals("12:34", formatDuration(754_000))
        assertEquals("1:02:03", formatDuration(3_723_000))
        assertEquals("0:00", formatDuration(-100))
    }

    @Test
    fun formatSize_cases() {
        assertEquals("0 B", formatSize(0))
        assertEquals("512 B", formatSize(512))
        assertEquals("1.0 KB", formatSize(1024))
        assertEquals("1.5 MB", formatSize(1_572_864))
        assertEquals("2.0 GB", formatSize(2_147_483_648))
    }

    @Test
    fun metaLine_noDuplicateTitle() {
        val line = metaLine(item("a.mp4", size = 1_572_864))
        assertEquals("1.5 MB  ·  1920×1080", line)
        assertFalse(line.contains("a.mp4"))
    }

    @Test
    fun sortModes() {
        val list = listOf(
            item("b.mp4", size = 300, date = 10),
            item("a.mp4", size = 100, date = 30),
            item("c.mp4", size = 200, date = 20),
        )
        assertEquals(listOf("a.mp4", "c.mp4", "b.mp4"),
            sortVideos(list, SortMode.TIME).map { it.title })
        assertEquals(listOf("b.mp4", "c.mp4", "a.mp4"),
            sortVideos(list, SortMode.SIZE).map { it.title })
        assertEquals(listOf("a.mp4", "b.mp4", "c.mp4"),
            sortVideos(list, SortMode.NAME).map { it.title })
    }

    @Test
    fun search_matchesTitleAndFolder() {
        val list = listOf(
            item("旅行.mp4", folder = "DCIM/旅行"),
            item("聚会.mp4", folder = "DCIM/Camera"),
        )
        assertEquals(1, searchVideos(list, "旅行").size)
        assertEquals(1, searchVideos(list, "camera").size)
        assertEquals(2, searchVideos(list, "  ").size)
        assertEquals(0, searchVideos(list, "不存在").size)
    }

    @Test
    fun groupByFolder_counts() {
        val list = listOf(
            item("1.mp4", folder = "DCIM/Camera", date = 3),
            item("2.mp4", folder = "DCIM/Camera", date = 2),
            item("3.mp4", folder = "Download", date = 9),
        )
        val groups = groupByFolder(list)
        assertEquals(2, groups.size)
        assertEquals("Download", groups[0].name) // 最新视频所在文件夹排前面
        assertEquals(2, groups[1].videos.size)
    }

    @Test
    fun resumeThreshold() {
        assertFalse(shouldResume(3_000, 600_000))          // 看太少，从头
        assertTrue(shouldResume(60_000, 600_000))          // 中间，续播
        assertFalse(shouldResume(595_000, 600_000))        // 快看完，从头
        assertTrue(shouldResume(60_000, 0))                // 时长未知
        assertEquals(60_000L, resumePosition(60_000, 600_000))
        assertEquals(0L, resumePosition(595_000, 600_000))
        assertTrue(isFinished(595_000, 600_000))
        assertFalse(isFinished(60_000, 600_000))
    }

    @Test
    fun progressFraction_clamped() {
        assertEquals(0f, progressFraction(100, 0))
        assertEquals(0.5f, progressFraction(50, 100))
        assertEquals(1f, progressFraction(200, 100))
    }

    @Test
    fun speedClampAndFormat() {
        assertEquals(0.5f, clampSpeed(0.1f))
        assertEquals(3.0f, clampSpeed(9f))
        assertEquals("1.0x", formatSpeed(1.0f))
        assertEquals("1.25x", formatSpeed(1.25f))
        assertEquals("0.5x", formatSpeed(0.5f))
    }

    @Test
    fun endAction_decisions() {
        assertEquals(EndAction.STAY, endAction(0, 3, LoopMode.SINGLE, true))
        assertEquals(EndAction.NEXT, endAction(0, 3, LoopMode.LIST, false))
        assertEquals(EndAction.WRAP_TO_FIRST, endAction(2, 3, LoopMode.LIST, false))
        assertEquals(EndAction.NEXT, endAction(0, 3, LoopMode.OFF, true))
        assertEquals(EndAction.STOP, endAction(2, 3, LoopMode.OFF, true))
        assertEquals(EndAction.STOP, endAction(0, 3, LoopMode.OFF, false))
        assertEquals(EndAction.STOP, endAction(0, 0, LoopMode.LIST, true))
    }

    @Test
    fun sleepTimerMath() {
        assertEquals(0L, sleepDeadline(0, 1000))
        assertEquals(1000L + 600_000L, sleepDeadline(10, 1000))
        assertEquals(500L, sleepRemainingMs(1500, 1000))
        assertTrue(sleepRemainingMs(1000, 1500) < 0)
    }

    @Test
    fun subtitleMatching() {
        assertEquals("application/x-subrip", subtitleMimeType("a.srt"))
        assertEquals("text/vtt", subtitleMimeType("a.VTT"))
        assertNull(subtitleMimeType("a.mp4"))
        val candidates = listOf("电影.ass", "电影.srt", "别的.srt", "电影.mp4")
        assertEquals("电影.srt", findSameNameSubtitle("电影.mp4", candidates))
        assertEquals("Movie.srt",
            findSameNameSubtitle("movie.mkv", listOf("Movie.srt")))
        assertNull(findSameNameSubtitle("x.mp4", listOf("y.srt")))
    }

    @Test
    fun videoFileDetection() {
        assertTrue(isVideoFile("a.MKV"))
        assertTrue(isVideoFile("a.mp4"))
        assertTrue(isVideoFile("noext", "video/mp4"))
        assertFalse(isVideoFile("a.jpg"))
        assertFalse(isVideoFile("a.srt"))
    }

    @Test
    fun muteDecision() {
        // 默认静音开：不管上次状态，都静音开始
        assertTrue(initialMuted(defaultMute = true, lastMuted = false))
        assertTrue(initialMuted(defaultMute = true, lastMuted = true))
        // 默认静音关：记住上次
        assertTrue(initialMuted(defaultMute = false, lastMuted = true))
        assertFalse(initialMuted(defaultMute = false, lastMuted = false))
    }

    @Test
    fun gestureClassification() {
        assertEquals(DragKind.NONE, dragKind(5f, 5f, 0.2f, 24f))
        assertEquals(DragKind.SEEK, dragKind(80f, 10f, 0.2f, 24f))
        assertEquals(DragKind.BRIGHTNESS, dragKind(10f, -80f, 0.2f, 24f))
        assertEquals(DragKind.VOLUME, dragKind(10f, -80f, 0.8f, 24f))
        assertEquals(-10_000L, doubleTapSeekMs(0.2f, 10))
        assertEquals(15_000L, doubleTapSeekMs(0.8f, 15))
    }

    @Test
    fun seekSpan() {
        assertEquals(120_000L, seekSpanMs(0))
        assertEquals(300_000L, seekSpanMs(300_000))
        assertEquals(600_000L, seekSpanMs(1_800_000))
        assertEquals(1_200_000L, seekSpanMs(7_200_000))
    }

    @Test
    fun orientationByAspectAndMode() {
        assertEquals(ScreenAxis.LANDSCAPE, axisForVideo(1920, 1080))
        assertEquals(ScreenAxis.PORTRAIT, axisForVideo(1080, 1920))
        assertEquals(ScreenAxis.PORTRAIT, axisForVideo(0, 0))
        assertEquals(
            ScreenAxis.PORTRAIT,
            axisForMode(OrientationMode.PORTRAIT, 1920, 1080),
        )
        assertEquals(
            ScreenAxis.LANDSCAPE,
            axisForMode(OrientationMode.LANDSCAPE, 1080, 1920),
        )
        assertEquals(
            ScreenAxis.LANDSCAPE,
            axisForMode(OrientationMode.AUTO, 1920, 1080),
        )
    }

    @Test
    fun orientationByDeviceDegrees() {
        assertEquals(ScreenAxis.PORTRAIT, axisForDeviceDegrees(0))
        assertEquals(ScreenAxis.PORTRAIT, axisForDeviceDegrees(180))
        assertEquals(ScreenAxis.LANDSCAPE, axisForDeviceDegrees(90))
        assertEquals(ScreenAxis.LANDSCAPE, axisForDeviceDegrees(270))
        // 斜着拿不判断，避免抖动
        assertEquals(null, axisForDeviceDegrees(45))
        assertEquals(null, axisForDeviceDegrees(-1))
    }

    @Test
    fun bufferingTimeout() {
        assertFalse(bufferingTimedOut(0L, 100_000L))
        assertFalse(bufferingTimedOut(1_000L, 1_000L + BUFFERING_TIMEOUT_MS - 1))
        assertTrue(bufferingTimedOut(1_000L, 1_000L + BUFFERING_TIMEOUT_MS))
    }

    @Test
    fun customSpeedClamp() {
        assertEquals(0.5f, clampSpeed(0.1f))
        assertEquals(3.0f, clampSpeed(9f))
        assertEquals(1.3f, clampSpeed(1.3f))
    }

    @Test
    fun backAction_layers() {
        // 设置子页 -> 设置列表
        assertEquals(
            BackAction.CLOSE_SETTINGS_GROUP,
            backAction(Tab.SETTINGS, "privacy", false, false, VideoSubTab.ALL),
        )
        // 文件夹详情 -> 文件夹列表（优先于子分类）
        assertEquals(
            BackAction.CLOSE_FOLDER_DETAIL,
            backAction(Tab.VIDEO, null, true, false, VideoSubTab.FOLDERS),
        )
        // 搜索打开 -> 先关搜索
        assertEquals(
            BackAction.CLOSE_SEARCH,
            backAction(Tab.VIDEO, null, false, true, VideoSubTab.ALL),
        )
        // 子分类 -> 全部
        assertEquals(
            BackAction.BACK_TO_ALL_VIDEOS,
            backAction(Tab.VIDEO, null, false, false, VideoSubTab.RECENT),
        )
        assertEquals(
            BackAction.BACK_TO_ALL_VIDEOS,
            backAction(Tab.VIDEO, null, false, false, VideoSubTab.VAULT),
        )
        // 其他主标签 -> 视频页，不直接退出
        assertEquals(
            BackAction.BACK_TO_VIDEO_TAB,
            backAction(Tab.MUSIC, null, false, false, VideoSubTab.ALL),
        )
        assertEquals(
            BackAction.BACK_TO_VIDEO_TAB,
            backAction(Tab.SETTINGS, null, false, false, VideoSubTab.ALL),
        )
        // 最外层（视频全部 / 锁定页）才走再按一次退出
        assertEquals(
            BackAction.CONFIRM_EXIT,
            backAction(Tab.VIDEO, null, false, false, VideoSubTab.ALL),
        )
        assertEquals(
            BackAction.CONFIRM_EXIT,
            backAction(
                Tab.VIDEO, null, true, true, VideoSubTab.FOLDERS,
                videoLocked = true,
            ),
        )
    }

    @Test
    fun doubleBackToExit() {
        assertFalse(shouldExitOnBack(10_000, 0))
        assertTrue(shouldExitOnBack(11_500, 10_000))
        assertTrue(shouldExitOnBack(12_000, 10_000))
        assertFalse(shouldExitOnBack(12_001, 10_000))
    }

    private fun record(
        title: String,
        position: Long,
        duration: Long = 600_000,
        lastPlayedAt: Long,
    ) = ProgressRecord(item(title), position, duration, lastPlayedAt)

    @Test
    fun continueWatching_filterSortLimit() {
        val records = listOf(
            record("a.mp4", position = 60_000, lastPlayedAt = 100),
            record("b.mp4", position = 0, lastPlayedAt = 400),          // 没看过
            record("c.mp4", position = 595_000, lastPlayedAt = 300),    // 看完了
            record("d.mp4", position = 120_000, lastPlayedAt = 200),
            record("e.mp4", position = 30_000, duration = 0, lastPlayedAt = 500),
        )
        // 按最近看的排前面
        assertEquals(
            listOf("e.mp4", "d.mp4", "a.mp4"),
            continueWatchingList(records, emptyMap()).map { it.item.title },
        )
        // 手动移除的（lastPlayedAt 相同）不再出现；重新看过（变了）会再出现
        assertEquals(
            listOf("e.mp4", "a.mp4"),
            continueWatchingList(records, mapOf("d.mp4" to "200"))
                .map { it.item.title },
        )
        assertEquals(
            listOf("e.mp4", "d.mp4", "a.mp4"),
            continueWatchingList(records, mapOf("d.mp4" to "150"))
                .map { it.item.title },
        )
        // 最多 10 个
        val many = (1..15).map {
            record("v$it.mp4", position = 60_000, lastPlayedAt = it.toLong())
        }
        assertEquals(10, continueWatchingList(many, emptyMap()).size)
        assertEquals(
            "v15.mp4",
            continueWatchingList(many, emptyMap()).first().item.title,
        )
        // 隐私空间的不进首页
        val vault = ProgressRecord(
            item("secret.mp4").copy(id = "vault:1", folderPath = "vault"),
            60_000, 600_000, 999,
        )
        assertTrue(continueWatchingList(listOf(vault), emptyMap()).isEmpty())
    }

    @Test
    fun continueWatching_dedupesSameVideo() {
        val local = ProgressRecord(
            item("Same Title.mp4", size = 1000, duration = 600_000),
            60_000, 600_000, 100,
        )
        // 同一视频的在线代理记录：id/地址都不同，标题+时长对上
        val online = ProgressRecord(
            item("Same Title", duration = 601_000).copy(
                id = "sniff:https://example.com/v.m3u8",
                uriString = "http://127.0.0.1:1234/tok/play.m3u8" +
                    "?u=https%3A%2F%2Fexample.com%2Fv.m3u8",
                folderPath = "network",
            ),
            120_000, 601_000, 300,
        )
        // 同名但时长差很多，是另一个视频，不能合并
        val other = ProgressRecord(
            item("Same Title.mp4", duration = 60_000)
                .copy(id = "other", uriString = "content://other"),
            30_000, 60_000, 200,
        )
        val result = continueWatchingList(
            listOf(local, online, other), emptyMap(),
        )
        assertEquals(2, result.size)
        // 留最近看的那条
        assertEquals(300L, result.first().lastPlayedAt)
    }

    @Test
    fun continueRemaining() {
        assertEquals(
            540_000L,
            continueRemainingMs(record("a.mp4", 60_000, 600_000, 1)),
        )
        assertEquals(0L, continueRemainingMs(record("a.mp4", 60_000, 0, 1)))
        assertEquals(
            0L,
            continueRemainingMs(record("a.mp4", 700_000, 600_000, 1)),
        )
    }

    @Test
    fun coverCandidates_avoidOpeningBlackFrame() {
        val times = coverCandidateTimesUs(600_000)
        assertTrue(times.size >= 6)
        assertTrue(times.first() >= 30_000_000L)
        assertTrue(times.all { it in 0..599_500_000L })
        assertEquals(times.distinct(), times)
        assertEquals(
            listOf(1_000_000L, 3_000_000L, 5_000_000L, 8_000_000L),
            coverCandidateTimesUs(0),
        )
    }

    @Test
    fun nearBlackPixels_onlyAlmostPureBlack() {
        val black = IntArray(100) { 0xFF000000.toInt() }
        val darkScene = IntArray(100) { 0xFF101820.toInt() }
        val withSubject = IntArray(100) { 0xFF000000.toInt() }
        repeat(5) { withSubject[it] = 0xFFFFFFFF.toInt() }
        assertTrue(isNearBlackPixels(black))
        assertFalse(isNearBlackPixels(darkScene))
        assertFalse(isNearBlackPixels(withSubject))
        assertFalse(isNearBlackPixels(IntArray(0)))
    }

    @Test
    fun resolveContinueItem_usesCurrentLibraryVideo() {
        val old = item("a.mp4", size = 123).copy(
            id = "old-id",
            uriString = "content://old",
            filePath = "/storage/emulated/0/Download/a.mp4",
            durationMs = 0,
        )
        val current = item("a.mp4", size = 123).copy(
            id = "content://new",
            uriString = "content://new",
            filePath = "/storage/emulated/0/Download/a.mp4",
            durationMs = 600_000,
        )
        val resolved = resolveContinueItem(
            ProgressRecord(old, 60_000, 600_000, 1),
            listOf(current),
        )
        assertEquals("old-id", resolved.id)
        assertEquals("content://new", resolved.uriString)
        assertEquals(600_000L, resolved.durationMs)
    }

    @Test
    fun prefetchRange() {
        assertEquals(0..15, prefetchIndices(5, 9, 100))
        assertEquals(0..6, prefetchIndices(0, 0, 100))
        assertEquals(88..99, prefetchIndices(94, 99, 100))
        assertTrue(prefetchIndices(-1, -1, 100).isEmpty())
        assertTrue(prefetchIndices(0, 5, 0).isEmpty())
    }
}
