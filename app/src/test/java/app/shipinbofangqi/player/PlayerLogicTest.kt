package app.shipinbofangqi.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLogicTest {

    // ---- 解码兜底决策 ----

    @Test
    fun decoderStage_initial() {
        assertEquals(DecoderStage.AUTO, initialDecoderStage(DecoderChoice.AUTO))
        assertEquals(
            DecoderStage.FORCED_HARD, initialDecoderStage(DecoderChoice.HARDWARE)
        )
        assertEquals(
            DecoderStage.FORCED_SOFT, initialDecoderStage(DecoderChoice.SOFTWARE)
        )
    }

    @Test
    fun decoderStage_fallbackOrder_audioFirstThenAll() {
        assertEquals(
            DecoderStage.FFMPEG_AUDIO, nextDecoderStage(DecoderStage.AUTO)
        )
        assertEquals(
            DecoderStage.FFMPEG_ALL, nextDecoderStage(DecoderStage.FFMPEG_AUDIO)
        )
        assertNull(nextDecoderStage(DecoderStage.FFMPEG_ALL))
        // 手动模式不自动切换
        assertNull(nextDecoderStage(DecoderStage.FORCED_HARD))
        assertNull(nextDecoderStage(DecoderStage.FORCED_SOFT))
    }

    @Test
    fun decoderStage_bufferingThreshold() {
        // 本地看门狗收紧到约 2.8 秒
        assertFalse(
            shouldFallbackOnBuffering(DecoderStage.AUTO, 2_799, isNetwork = false)
        )
        assertTrue(
            shouldFallbackOnBuffering(DecoderStage.AUTO, 2_800, isNetwork = false)
        )
        // 网络流给更久
        assertFalse(
            shouldFallbackOnBuffering(DecoderStage.AUTO, 6_000, isNetwork = true)
        )
        assertTrue(
            shouldFallbackOnBuffering(DecoderStage.AUTO, 12_000, isNetwork = true)
        )
        // 已全软解/手动硬解不再切
        assertFalse(
            shouldFallbackOnBuffering(
                DecoderStage.FFMPEG_ALL, 60_000, isNetwork = false
            )
        )
        assertFalse(
            shouldFallbackOnBuffering(
                DecoderStage.FORCED_HARD, 60_000, isNetwork = false
            )
        )
    }

    @Test
    fun decoderStage_nextItemDowngradesAllSoft() {
        assertEquals(
            DecoderStage.FFMPEG_AUDIO, stageForNextItem(DecoderStage.FFMPEG_ALL)
        )
        assertEquals(DecoderStage.AUTO, stageForNextItem(DecoderStage.AUTO))
        assertEquals(
            DecoderStage.FORCED_SOFT, stageForNextItem(DecoderStage.FORCED_SOFT)
        )
    }

    // ---- AB 循环 ----

    @Test
    fun abLoop_basic() {
        var loop = AbLoop()
        assertFalse(loop.active)
        loop = loop.setA(10_000)
        assertFalse(loop.active)
        assertNull(loop.loopBackTarget(20_000))
        loop = loop.setB(20_000)
        assertTrue(loop.active)
        assertNull(loop.loopBackTarget(19_999))
        assertEquals(10_000L, loop.loopBackTarget(20_000))
        assertEquals(10_000L, loop.loopBackTarget(25_000))
    }

    @Test
    fun abLoop_rejectsTooCloseB() {
        val loop = AbLoop().setA(10_000)
        assertFalse(loop.setB(10_300).active)
        assertFalse(loop.setB(9_000).active)
        assertTrue(loop.setB(10_501).active)
        // 没设 A 点不能设 B 点
        assertFalse(AbLoop().setB(5_000).active)
    }

    @Test
    fun abLoop_resettingAClearsInvalidB() {
        val loop = AbLoop().setA(10_000).setB(20_000)
        val moved = loop.setA(30_000)
        assertEquals(30_000L, moved.aMs)
        assertNull(moved.bMs)
        assertFalse(moved.active)
    }

    // ---- 书签 ----

    private fun bookmark(id: String, pos: Long, name: String = "标记") =
        VideoBookmark(id = id, positionMs = pos, name = name, createdAt = pos)

    @Test
    fun bookmarks_addSortedAndDedupe() {
        var list = emptyList<VideoBookmark>()
        list = addBookmark(list, bookmark("b", 30_000))
        list = addBookmark(list, bookmark("a", 10_000))
        assertEquals(listOf("a", "b"), list.map { it.id })
        // 1 秒内重复打标记：替换旧的
        list = addBookmark(list, bookmark("a2", 10_500, "新名字"))
        assertEquals(listOf("a2", "b"), list.map { it.id })
        assertEquals("新名字", list.first().name)
    }

    @Test
    fun bookmarks_removeAndRename() {
        var list = listOf(bookmark("a", 1_000), bookmark("b", 2_000))
        list = renameBookmark(list, "a", "  开头  ")
        assertEquals("开头", list.first().name)
        list = removeBookmark(list, "a")
        assertEquals(listOf("b"), list.map { it.id })
    }

    @Test
    fun bookmarks_encodeDecodeRoundTrip() {
        val list = listOf(
            bookmark("id|1", 12_345, "名字|带竖线\n和换行%"),
            bookmark("id2", 60_000, "普通"),
        )
        val decoded = decodeBookmarks(encodeBookmarks(list))
        assertEquals(list.sortedBy { it.positionMs }, decoded)
        assertEquals(emptyList<VideoBookmark>(), decodeBookmarks(null))
        assertEquals(emptyList<VideoBookmark>(), decodeBookmarks(""))
        assertEquals(emptyList<VideoBookmark>(), decodeBookmarks("坏数据"))
    }

    // ---- 每视频设置 ----

    @Test
    fun perVideo_encodeDecode() {
        val setting = PerVideoSetting(
            brightness = 0.6f, speed = 1.5f, aspect = AspectMode.ZOOM
        )
        assertEquals(setting, decodePerVideoSetting(encodePerVideoSetting(setting)))
        assertEquals(PerVideoSetting(), decodePerVideoSetting(null))
        assertEquals(PerVideoSetting(), decodePerVideoSetting(""))
        // 超范围的值被夹住，坏数据忽略
        val decoded = decodePerVideoSetting("b=5;s=99;a=ZOOM;x=1")
        assertEquals(1f, decoded.brightness)
        assertEquals(3f, decoded.speed)
        assertEquals(AspectMode.ZOOM, decoded.aspect)
    }

    // ---- 延迟 / 音量增强 / 滤镜换算 ----

    @Test
    fun delay_clampAndFormat() {
        assertEquals(5_000, clampAudioDelayMs(99_999))
        assertEquals(-5_000, clampAudioDelayMs(-99_999))
        assertEquals(10_000, clampSubtitleDelayMs(99_999))
        assertEquals("不延迟", formatDelayMs(0, "声音"))
        assertEquals("声音晚 200 毫秒", formatDelayMs(200, "声音"))
        assertEquals("字幕早 500 毫秒", formatDelayMs(-500, "字幕"))
    }

    @Test
    fun volumeBoost_gainAndWarning() {
        assertEquals(1f, gainForBoostPct(100), 0.001f)
        assertEquals(1.5f, gainForBoostPct(150), 0.001f)
        assertEquals(2f, gainForBoostPct(200), 0.001f)
        assertEquals(2f, gainForBoostPct(300), 0.001f)
        assertFalse(boostNeedsWarning(150))
        assertTrue(boostNeedsWarning(151))
        assertEquals(0, boostMillibels(100))
        assertTrue(boostMillibels(200) in 590..610)
    }

    @Test
    fun filter_conversionsAndPresets() {
        assertEquals(0f, brightnessEffectValue(0), 0.001f)
        assertEquals(0.5f, brightnessEffectValue(50), 0.001f)
        assertEquals(-0.5f, brightnessEffectValue(-99), 0.001f)
        assertEquals(0.15f, contrastEffectValue(15), 0.001f)
        assertEquals(35f, saturationEffectValue(35), 0.001f)
        assertEquals(-100f, saturationEffectValue(-999), 0.001f)
        assertEquals("原画", filterPresetName(FilterValues(0, 0, 0)))
        assertEquals("鲜艳", filterPresetName(FilterValues(0, 10, 35)))
        assertNull(filterPresetName(FilterValues(1, 2, 3)))
        assertTrue(FilterValues().isNeutral)
        assertFalse(FilterValues(brightness = 1).isNeutral)
    }

    // ---- 轨道命名 ----

    @Test
    fun trackLabels() {
        assertEquals("杜比 AC3", codecLabel("audio/ac3"))
        assertEquals("杜比 EAC3", codecLabel("audio/eac3"))
        assertEquals("DTS", codecLabel("audio/vnd.dts"))
        assertEquals("中文", languageLabel("zh-CN"))
        assertEquals("英语", languageLabel("eng"))
        assertEquals("", languageLabel("und"))
        assertEquals(
            "音轨 2 · 中文 · 杜比 AC3 · 5.1 声道",
            audioTrackLabel(1, "zh", null, "audio/ac3", 6),
        )
        assertEquals(
            "字幕 1 · 英语 · ASS 字幕",
            subtitleTrackLabel(0, "en", null, "text/x-ssa"),
        )
    }

    // ---- 网络地址 ----

    @Test
    fun networkUrl_normalize() {
        assertEquals(
            "https://example.com/a.mp4",
            normalizeNetworkUrl("example.com/a.mp4"),
        )
        assertEquals(
            "http://192.168.1.5:8080/live.m3u8",
            normalizeNetworkUrl(" http://192.168.1.5:8080/live.m3u8 "),
        )
        assertNull(normalizeNetworkUrl(""))
        assertNull(normalizeNetworkUrl("不是网址"))
        assertNull(normalizeNetworkUrl("ftp://example.com/a.mp4"))
        assertTrue(isHlsUrl("https://example.com/live.m3u8?token=1"))
        assertFalse(isHlsUrl("https://example.com/a.mp4"))
        assertEquals("a b.mp4", networkTitle("https://example.com/a%20b.mp4?x=1"))
    }

    @Test
    fun networkPlayRequest_build() {
        val request = buildNetworkPlayRequest("example.com/live.m3u8")
        assertEquals(1, request.queue.size)
        assertEquals(0, request.index)
        val item = request.queue.first()
        assertEquals("https://example.com/live.m3u8", item.uriString)
        assertEquals("application/x-mpegURL", item.mimeType)
        assertTrue(isNetworkUrl(item.uriString))
    }

    // ---- v1.3.0 秒播决策 ----

    @Test
    fun startDecision_manualBeatsRememberedAndProbe() {
        val hard = decideInitialDecoderStage(
            DecoderChoice.HARDWARE, "FFMPEG_ALL", "audio/ac3"
        )
        assertEquals(DecoderStage.FORCED_HARD, hard.stage)
        assertEquals(DecoderStartSource.MANUAL, hard.source)
        val soft = decideInitialDecoderStage(
            DecoderChoice.SOFTWARE, "AUTO", null
        )
        assertEquals(DecoderStage.FORCED_SOFT, soft.stage)
    }

    @Test
    fun startDecision_rememberedBeatsProbe() {
        val d = decideInitialDecoderStage(
            DecoderChoice.AUTO, "FFMPEG_ALL", "audio/ac3"
        )
        assertEquals(DecoderStage.FFMPEG_ALL, d.stage)
        assertTrue(d.rememberedHit)
        // 记忆是自动（上次自动就播起来了），探测到 AC3 也不改
        val auto = decideInitialDecoderStage(
            DecoderChoice.AUTO, "AUTO", "audio/eac3"
        )
        assertEquals(DecoderStage.AUTO, auto.stage)
        assertEquals(DecoderStartSource.REMEMBERED, auto.source)
    }

    @Test
    fun startDecision_probeHardAudioGoesSoftAudio() {
        for (mime in listOf(
            "audio/ac3", "audio/eac3", "audio/vnd.dts", "AUDIO/AC3"
        )) {
            val d = decideInitialDecoderStage(DecoderChoice.AUTO, null, mime)
            assertEquals(mime, DecoderStage.FFMPEG_AUDIO, d.stage)
            assertEquals(DecoderStartSource.PROBE, d.source)
        }
        // 普通音轨/没探测到/坏记忆：从自动开始
        assertEquals(
            DecoderStage.AUTO,
            decideInitialDecoderStage(
                DecoderChoice.AUTO, null, "audio/mp4a-latm"
            ).stage,
        )
        assertEquals(
            DecoderStartSource.DEFAULT,
            decideInitialDecoderStage(DecoderChoice.AUTO, "坏数据", null).source,
        )
        assertNull(parseRememberedStage("FORCED_HARD"))
        assertNull(parseRememberedStage(null))
    }

    @Test
    fun loadBuffer_localSmallNetworkLarge() {
        val local = loadBufferParams(isNetwork = false)
        assertTrue(local.bufferForPlaybackMs in 300..500)
        assertTrue(local.minBufferMs in 2_000..3_000)
        assertEquals(1_000, local.bufferForPlaybackAfterRebufferMs)
        val network = loadBufferParams(isNetwork = true)
        assertTrue(network.minBufferMs > local.minBufferMs)
        assertTrue(network.bufferForPlaybackMs > local.bufferForPlaybackMs)
    }

    @Test
    fun watchdog_bufferedGrowingDoesNotFallback() {
        // 位置没进展够久，但已缓冲还在涨：不切
        assertFalse(
            watchdogShouldFallback(
                DecoderStage.AUTO,
                msSincePositionProgress = 10_000,
                msSinceBufferedGrowth = 500,
                isNetwork = false,
            )
        )
        // 两样都停了够久：切
        assertTrue(
            watchdogShouldFallback(
                DecoderStage.AUTO,
                msSincePositionProgress = 2_800,
                msSinceBufferedGrowth = 2_800,
                isNetwork = false,
            )
        )
        // 网络给更久；已全软解不切
        assertFalse(
            watchdogShouldFallback(
                DecoderStage.AUTO, 2_800, 2_800, isNetwork = true
            )
        )
        assertFalse(
            watchdogShouldFallback(
                DecoderStage.FFMPEG_ALL, 60_000, 60_000, isNetwork = false
            )
        )
    }

    // ---- v1.3.0 手势 / 方向 / 返回 / 动效 ----

    @Test
    fun gesture_sensitivityScales() {
        assertEquals(0.5f, clampGestureSensitivity(0.1f), 0.001f)
        assertEquals(2f, clampGestureSensitivity(9f), 0.001f)
        assertEquals(1f, clampGestureSensitivity(Float.NaN), 0.001f)
        // 亮度：上滑 200/1000，灵敏度 2 -> 涨 0.4
        assertEquals(
            0.9f, brightnessAfterGesture(0.5f, -200f, 1000, 2f), 0.001f
        )
        assertEquals(
            0.7f, brightnessAfterGesture(0.5f, -200f, 1000, 1f), 0.001f
        )
        // 音量：上滑一半屏，灵敏度 1 -> +半格
        assertEquals(10, volumeAfterGesture(5, -500f, 1000, 10, 1f))
        assertEquals(5, volumeAfterGesture(10, 500f, 1000, 10, 1f))
        // 进度：10 分钟视频整屏 = 全长，滑 1/4 屏灵敏度 2 -> 半长
        assertEquals(
            300_000L,
            seekTargetAfterGesture(0L, 250f, 1000, 600_000L, 2f),
        )
        assertEquals(
            150_000L,
            seekTargetAfterGesture(0L, 250f, 1000, 600_000L, 1f),
        )
    }

    @Test
    fun gesture_longPressSpeedFromSetting() {
        assertEquals(2.5f, longPressSpeedValue(2.5f), 0.001f)
        assertEquals(3f, longPressSpeedValue(9f), 0.001f)
        assertEquals(2f, longPressSpeedValue(0f), 0.001f)
        assertEquals("2.5x 倍速中", longPressSpeedLabel(2.5f))
    }

    @Test
    fun orientationLock_labels() {
        assertEquals("方向自动", orientationLockShortLabel(OrientationMode.AUTO))
        assertEquals(
            "竖屏锁定", orientationLockShortLabel(OrientationMode.PORTRAIT)
        )
        assertEquals(
            "横屏锁定", orientationLockShortLabel(OrientationMode.LANDSCAPE)
        )
    }

    @Test
    fun playerBack_menuThenUnlockHintThenExit() {
        assertEquals(
            PlayerBackAction.CLOSE_MENU,
            playerBackAction(anyMenuOpen = true, true, false),
        )
        assertEquals(
            PlayerBackAction.SHOW_UNLOCK_HINT,
            playerBackAction(anyMenuOpen = false, true, false),
        )
        assertEquals(
            PlayerBackAction.EXIT,
            playerBackAction(anyMenuOpen = false, true, true),
        )
        assertEquals(
            PlayerBackAction.EXIT,
            playerBackAction(anyMenuOpen = false, false, false),
        )
    }

    @Test
    fun animMs_respectsSystemScale() {
        assertEquals(0, scaledAnimMs(260, 0f))
        assertEquals(260, scaledAnimMs(260, 1f))
        assertEquals(130, scaledAnimMs(260, 0.5f))
    }

    @Test
    fun clockBattery_format() {
        assertEquals(
            "21:05 · 电量 80% · 还剩 12:34",
            formatClockBattery(21, 5, 80, 754_000),
        )
        assertEquals("9:05", formatClockBattery(9, 5, -1, 0))
    }

    // ---- 拖进度缩略图条 ----

    @Test
    fun seekStrip_intervalAdaptsToDuration() {
        assertEquals(0L, seekStripIntervalMs(0))
        assertEquals(1_000L, seekStripIntervalMs(60_000)) // 1 分钟：1 秒一张
        assertEquals(4_000L, seekStripIntervalMs(600_000)) // 10 分钟：4 秒
        assertEquals(7_500L, seekStripIntervalMs(1_200_000)) // 20 分钟：7.5 秒
        assertEquals(11_500L, seekStripIntervalMs(1_800_000)) // 30 分钟：11.5 秒
        assertEquals(22_500L, seekStripIntervalMs(3_600_000)) // 1 小时：22.5 秒
        // 网络至少 10 秒一张
        assertEquals(10_000L, seekStripIntervalMs(600_000, network = true))
    }

    @Test
    fun seekStrip_timesCappedAndCoverDuration() {
        val times = seekStripTimesMs(3_600_000, 22_500)
        assertEquals(161, times.size)
        assertEquals(0L, times.first())
        assertTrue(times.last() <= 3_600_000)
        // 超长视频张数封顶，内存有上限
        assertEquals(
            SEEK_STRIP_MAX_FRAMES,
            seekStripTimesMs(10 * 3_600_000L, 1_000).size,
        )
        assertTrue(seekStripTimesMs(0, 1_000).isEmpty())
    }

    @Test
    fun seekStrip_generationOrderCoarseFirst() {
        val order = seekStripGenerationOrder(32)
        assertEquals(32, order.size)
        assertEquals((0 until 32).toSet(), order.toSet())
        // 先铺满全片：前 4 张是 0/8/16/24
        assertEquals(listOf(0, 8, 16, 24), order.take(4))
        assertTrue(seekStripGenerationOrder(0).isEmpty())
    }

    @Test
    fun seekStrip_nearestAvailable() {
        assertEquals(5, seekStripNearestIndex(19_000, 4_000, 100))
        assertEquals(0, seekStripNearestIndex(0, 4_000, 100))
        assertEquals(99, seekStripNearestIndex(999_000, 4_000, 100))
        // 只生成了粗粒度时用附近的
        assertEquals(8, seekStripNearestAvailable(setOf(0, 8, 16), 10, 32))
        assertEquals(8, seekStripNearestAvailable(setOf(0, 8, 16), 6, 32))
        assertEquals(-1, seekStripNearestAvailable(emptySet(), 6, 32))
    }

    // ---- 拖动平滑（手抖） ----

    @Test
    fun scrubSmoother_jitterInsideDeadZoneIgnored() {
        val s = ScrubSmoother()
        assertEquals(0.5f, s.start(0.5f), 0.0001f)
        // ±0.3% 来回抖，时间不动
        assertEquals(0.5f, s.move(0.503f), 0.0001f)
        assertEquals(0.5f, s.move(0.497f), 0.0001f)
        assertEquals(0.5f, s.move(0.502f), 0.0001f)
    }

    @Test
    fun scrubSmoother_clearMoveFollowsWithDeadZoneLag() {
        val s = ScrubSmoother()
        s.start(0.5f)
        // 明显移动 2%：跟到死区边缘
        assertEquals(0.5165f, s.move(0.52f), 0.0001f)
        // 继续同向移动持续跟
        assertEquals(0.5265f, s.move(0.53f), 0.0001f)
    }

    @Test
    fun scrubSmoother_reversalNeedsToExitDeadZone() {
        val s = ScrubSmoother()
        s.start(0.5f)
        s.move(0.52f) // 输出 0.5165
        // 小幅回抖不回头
        assertEquals(0.5165f, s.move(0.514f), 0.0001f)
        assertEquals(0.5165f, s.move(0.518f), 0.0001f)
        // 明显反向才回
        assertEquals(0.5035f, s.move(0.50f), 0.0001f)
    }

    @Test
    fun scrubSmoother_bigJumpSnaps() {
        val s = ScrubSmoother()
        s.start(0.1f)
        assertEquals(0.8f, s.move(0.8f), 0.0001f)
        s.reset()
        // reset 后第一次 move 以落点为基准
        assertEquals(0.3f, s.move(0.3f), 0.0001f)
    }

    @Test
    fun pinchZoom_clampsScale() {
        assertEquals(2f, pinchZoomScale(1f, 2f), 0.0001f)
        assertEquals(4f, pinchZoomScale(2f, 3f), 0.0001f)
        assertEquals(1f, pinchZoomScale(1f, 0.5f), 0.0001f)
        assertEquals(1f, pinchZoomScale(1f, Float.NaN), 0.0001f)
    }

    @Test
    fun clampZoomOffset_keepsEdgesOnScreen() {
        assertEquals(0f, clampZoomOffset(500f, 1f, 1000), 0.0001f)
        assertEquals(500f, clampZoomOffset(900f, 2f, 1000), 0.0001f)
        assertEquals(-500f, clampZoomOffset(-900f, 2f, 1000), 0.0001f)
        assertEquals(120f, clampZoomOffset(120f, 2f, 1000), 0.0001f)
    }

    @Test
    fun doubleTapAction_zoomVsSeek() {
        assertEquals(DoubleTapAction.RESET_ZOOM, doubleTapAction(0.5f, true))
        assertEquals(DoubleTapAction.ZOOM_IN, doubleTapAction(0.5f, false))
        assertEquals(DoubleTapAction.SEEK, doubleTapAction(0.1f, false))
        assertEquals(DoubleTapAction.SEEK, doubleTapAction(0.9f, false))
    }

    @Test
    fun nextOrientationMode_cycles() {
        assertEquals(OrientationMode.PORTRAIT, nextOrientationMode(OrientationMode.AUTO))
        assertEquals(OrientationMode.LANDSCAPE, nextOrientationMode(OrientationMode.PORTRAIT))
        assertEquals(OrientationMode.AUTO, nextOrientationMode(OrientationMode.LANDSCAPE))
    }
}
