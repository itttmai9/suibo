package app.shipinbofangqi.player

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 封面提速的纯逻辑单测：缓存键/分档/调度去重与优先级/负缓存。 */
class CoverLoadTest {

    @Test
    fun coverWidthBucket_matchesDisplaySizes() {
        // 文件夹 92dp / 列表行 112dp / 继续观看 128dp，密度 2.75 时的像素
        assertEquals(256, coverWidthBucket(253))
        assertEquals(320, coverWidthBucket(308))
        assertEquals(320, coverWidthBucket(352))
        assertEquals(256, coverWidthBucket(100))
        assertEquals(512, coverWidthBucket(500))
        assertEquals(640, coverWidthBucket(900))
    }

    @Test
    fun blurredCoverWidth_isHalfBucket() {
        assertEquals(160, blurredCoverWidth(320))
        assertEquals(128, blurredCoverWidth(256))
        assertEquals(256, blurredCoverWidth(640))
    }

    @Test
    fun coverCacheKey_usesUriSizeModifiedBucketAndBlur() {
        val base = coverCacheKey("content://media/1", 1000, 2000, 320, blurred = false)
        // 同一视频同一档位稳定命中
        assertEquals(base, coverCacheKey("content://media/1", 1000, 2000, 320, blurred = false))
        // 文件被替换（大小或修改时间变）旧封面失效
        assertTrue(base != coverCacheKey("content://media/1", 1001, 2000, 320, blurred = false))
        assertTrue(base != coverCacheKey("content://media/1", 1000, 2001, 320, blurred = false))
        // 档位/模糊分开存
        assertTrue(base != coverCacheKey("content://media/1", 1000, 2000, 512, blurred = false))
        assertTrue(base != coverCacheKey("content://media/1", 1000, 2000, 320, blurred = true))
        assertTrue(base != coverCacheKey("content://media/2", 1000, 2000, 320, blurred = false))
    }

    @Test
    fun scaledFrameSize_preservesAspect() {
        assertEquals(320 to 180, scaledFrameSize(1920, 1080, 320))
        assertEquals(320 to 320, scaledFrameSize(1080, 1080, 320))
        // 竖屏宽度给足、高按比例封顶，抽完再裁 16:9
        val portrait = scaledFrameSize(1080, 1920, 320)
        assertEquals(320, portrait?.first)
        assertTrue((portrait?.second ?: 0) in 181..(320 * 16 / 9))
        assertNull(scaledFrameSize(0, 1080, 320))
        assertNull(scaledFrameSize(1920, 0, 320))
    }

    @Test
    fun mediaStoreVideoId_parsesOnlyMediaVideoUris() {
        assertEquals(
            12345L,
            mediaStoreVideoId("content://media/external/video/media/12345"),
        )
        assertNull(mediaStoreVideoId("content://media/external/images/media/123"))
        assertNull(mediaStoreVideoId("content://com.android.externalstorage.documents/tree/x"))
        assertNull(mediaStoreVideoId("file:///storage/emulated/0/a.mp4"))
        assertNull(mediaStoreVideoId("https://example.com/a.mp4"))
    }

    @Test
    fun prefetchOrder_visibleFirstThenNearest() {
        assertEquals(
            listOf(5, 6, 7, 8, 9, 10, 4, 11, 3, 12, 2, 13, 1, 14, 0, 15),
            prefetchOrderIndices(5, 9, 100),
        )
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), prefetchOrderIndices(0, 0, 100))
        assertTrue(prefetchOrderIndices(-1, -1, 100).isEmpty())
        assertTrue(prefetchOrderIndices(0, 5, 0).isEmpty())
    }

    @Test
    fun gridCoverTargetWidth_matchesCellSize() {
        // 400dp 宽、密度 2.75：两列，格子约 187dp，封面约 175dp -> 481px
        val px = gridCoverTargetWidthPx(400, 2.75f)
        assertTrue(px in 440..512)
        assertEquals(512, gridCoverTargetWidthPx(0, 2.75f))
    }

    @Test
    fun negativeCache_expiresAfterTtl() {
        var now = 1_000L
        val cache = CoverNegativeCache(ttlMs = 60_000L, clock = { now })
        assertFalse(cache.isFailed("a"))
        cache.markFailed("a")
        assertTrue(cache.isFailed("a"))
        now += 59_999L
        assertTrue(cache.isFailed("a"))
        now += 1L
        assertFalse(cache.isFailed("a"))
        cache.markFailed("b")
        cache.clearFailed("b")
        assertFalse(cache.isFailed("b"))
    }

    @Test
    fun gate_sameKeyLoadsOnce() = runBlocking {
        val gate = CoverLoadGate<String>(maxParallel = 2, prefetchCap = 1)
        val calls = AtomicInteger(0)
        val loader: () -> String = {
            calls.incrementAndGet()
            Thread.sleep(50)
            "cover"
        }
        val first = async(Dispatchers.Default) { gate.awaitTask(gate.submit("k", CoverPriority.PREFETCH, loader)) }
        val second = async(Dispatchers.Default) { gate.awaitTask(gate.submit("k", CoverPriority.VISIBLE, loader)) }
        assertEquals("cover", first.await())
        assertEquals("cover", second.await())
        assertEquals(1, calls.get())
    }

    @Test
    fun gate_visibleJumpsAheadOfQueuedPrefetch() = runBlocking {
        val gate = CoverLoadGate<String>(maxParallel = 1, prefetchCap = 1)
        val order = CopyOnWriteArrayList<String>()
        val releaseFirst = CountDownLatch(1)
        val firstStarted = CountDownLatch(1)
        fun task(name: String, priority: CoverPriority, block: Boolean = false) =
            async(Dispatchers.Default) {
                gate.awaitTask(
                    gate.submit(name, priority) {
                        if (block) {
                            firstStarted.countDown()
                            releaseFirst.await(5, TimeUnit.SECONDS)
                        }
                        order += name
                        name
                    },
                )
            }
        val first = task("first", CoverPriority.VISIBLE, block = true)
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS))
        val prefetchA = task("prefetch-a", CoverPriority.PREFETCH)
        val prefetchB = task("prefetch-b", CoverPriority.PREFETCH)
        val visible = task("visible", CoverPriority.VISIBLE)
        // 等三者都排进队列再放行
        Thread.sleep(100)
        releaseFirst.countDown()
        listOf(first, prefetchA, prefetchB, visible).forEach { it.await() }
        assertEquals(listOf("first", "visible", "prefetch-a", "prefetch-b"), order)
    }

    @Test
    fun gate_prefetchCapReservesLanesForVisible() = runBlocking {
        val gate = CoverLoadGate<String>(maxParallel = 2, prefetchCap = 1)
        val release = CountDownLatch(1)
        val prefetchStarted = CountDownLatch(1)
        val secondPrefetchStarted = AtomicInteger(0)
        val visibleDone = CountDownLatch(1)
        val prefetch1 = async(Dispatchers.Default) {
            gate.awaitTask(
                gate.submit("p1", CoverPriority.PREFETCH) {
                    prefetchStarted.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    "p1"
                },
            )
        }
        assertTrue(prefetchStarted.await(5, TimeUnit.SECONDS))
        val prefetch2 = async(Dispatchers.Default) {
            gate.awaitTask(
                gate.submit("p2", CoverPriority.PREFETCH) {
                    secondPrefetchStarted.incrementAndGet()
                    "p2"
                },
            )
        }
        Thread.sleep(100)
        // 预取已占满上限，第二路预取不启动，车道留给可见行
        assertEquals(0, secondPrefetchStarted.get())
        val visible = async(Dispatchers.Default) {
            gate.awaitTask(
                gate.submit("v", CoverPriority.VISIBLE) {
                    visibleDone.countDown()
                    "v"
                },
            )
        }
        assertTrue(visibleDone.await(5, TimeUnit.SECONDS))
        assertEquals("v", visible.await())
        release.countDown()
        assertEquals("p1", prefetch1.await())
        assertEquals("p2", prefetch2.await())
    }

    @Test
    fun gate_cancelQueuedWhenWaiterLeaves() = runBlocking {
        val gate = CoverLoadGate<String>(maxParallel = 1, prefetchCap = 1)
        val release = CountDownLatch(1)
        val firstStarted = CountDownLatch(1)
        val queuedCalls = AtomicInteger(0)
        val first = async(Dispatchers.Default) {
            gate.awaitTask(
                gate.submit("first", CoverPriority.VISIBLE) {
                    firstStarted.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    "first"
                },
            )
        }
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS))
        // 模拟滚出屏幕：提交后等待者离开，排队任务应被取消不执行
        val queued = gate.submit("queued", CoverPriority.PREFETCH) {
            queuedCalls.incrementAndGet()
            "queued"
        }
        gate.releaseWaiter(queued)
        release.countDown()
        assertEquals("first", first.await())
        Thread.sleep(100)
        assertEquals(0, queuedCalls.get())
        // 取消后同 key 可以重新提交
        val retry = async(Dispatchers.Default) {
            gate.awaitTask(
                gate.submit("queued", CoverPriority.VISIBLE) {
                    queuedCalls.incrementAndGet()
                    "queued"
                },
            )
        }
        assertEquals("queued", retry.await())
        assertEquals(1, queuedCalls.get())
    }

    @Test
    fun gate_promotesQueuedPrefetchWhenVisibleJoins() = runBlocking {
        val gate = CoverLoadGate<String>(maxParallel = 1, prefetchCap = 1)
        val order = CopyOnWriteArrayList<String>()
        val release = CountDownLatch(1)
        val firstStarted = CountDownLatch(1)
        val first = async(Dispatchers.Default) {
            gate.awaitTask(
                gate.submit("first", CoverPriority.VISIBLE) {
                    firstStarted.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    order += "first"
                    "first"
                },
            )
        }
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS))
        val prefetchOther = async(Dispatchers.Default) {
            gate.awaitTask(
                gate.submit("other", CoverPriority.PREFETCH) {
                    order += "other"
                    "other"
                },
            )
        }
        val sharedPrefetch = async(Dispatchers.Default) {
            gate.awaitTask(
                gate.submit("shared", CoverPriority.PREFETCH) {
                    order += "shared"
                    "shared"
                },
            )
        }
        Thread.sleep(50)
        // 可见行加入排队中的预取任务：它被提成可见优先级，排到 other 前面
        val sharedVisible = async(Dispatchers.Default) {
            gate.awaitTask(
                gate.submit("shared", CoverPriority.VISIBLE) {
                    order += "shared-again"
                    "shared-again"
                },
            )
        }
        Thread.sleep(50)
        release.countDown()
        listOf(first, prefetchOther, sharedPrefetch, sharedVisible).forEach { it.await() }
        assertEquals(listOf("first", "shared", "other"), order)
    }
}

class BlurStrengthTest {
    @Test
    fun blurTinyWidth_isMiddleStrength() {
        // 多档渲染对比选中间档：18px 太清楚，7px 纯色块，12px 一遍刚好
        assertEquals(12, BLUR_TINY_WIDTH)
        assertEquals(1, BLUR_PASSES)
    }

    @Test
    fun boxBlur_flattensDetail() {
        // 黑白棋盘格三遍邻域平均后应接近均匀灰（纯逻辑验证）
        val w = 7; val h = 4
        var px = IntArray(w * h) { i ->
            if ((i % w + i / w) % 2 == 0) 0xff000000.toInt() else 0xffffffff.toInt()
        }
        repeat(3) { px = boxBlurPixels(px, w, h) }
        val values = px.map { it and 0xff }
        assertTrue(values.max() - values.min() < 40)
    }

    @Test
    fun blurredCacheKey_isV5() {
        assertTrue(
            coverCacheKey("content://media/1", 1, 2, 320, blurred = true)
                .startsWith("cover-v5|"),
        )
    }
}
