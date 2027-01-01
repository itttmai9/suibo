package app.shipinbofangqi.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 音乐纯逻辑单测：LRC/内嵌歌词解析、队列决策、排序搜索、歌单增删。 */
class MusicLogicTest {

    private fun song(
        id: String,
        title: String = id,
        artist: String = "",
        album: String = "",
        folder: String = "Music",
        durationMs: Long = 0,
        dateAddedSec: Long = 0,
    ) = SongItem(
        id = id, uriString = "content://$id", title = title,
        artist = artist, album = album,
        folderName = folder, folderPath = folder,
        durationMs = durationMs, dateAddedSec = dateAddedSec,
    )

    // ---- 排序 / 搜索 / 分组 ----

    @Test
    fun sortSongs_byTimeNameDuration() {
        val list = listOf(
            song("a", title = "banana", durationMs = 300, dateAddedSec = 10),
            song("b", title = "Apple", durationMs = 100, dateAddedSec = 30),
            song("c", title = "cherry", durationMs = 200, dateAddedSec = 20),
        )
        assertEquals(listOf("b", "c", "a"), sortSongs(list, MusicSortMode.TIME).map { it.id })
        assertEquals(listOf("b", "a", "c"), sortSongs(list, MusicSortMode.NAME).map { it.id })
        assertEquals(listOf("a", "c", "b"), sortSongs(list, MusicSortMode.DURATION).map { it.id })
    }

    @Test
    fun searchSongs_matchesTitleArtistAlbumFolder() {
        val list = listOf(
            song("1", title = "海边晚风", artist = "林小满", album = "夏日信件"),
            song("2", title = "城市夜行", artist = "陈默", album = "霓虹与雨", folder = "Download"),
        )
        assertEquals(listOf("1"), searchSongs(list, "晚风").map { it.id })
        assertEquals(listOf("2"), searchSongs(list, "陈默").map { it.id })
        assertEquals(listOf("1"), searchSongs(list, "夏日").map { it.id })
        assertEquals(listOf("2"), searchSongs(list, "download").map { it.id })
        assertEquals(2, searchSongs(list, "  ").size)
        assertTrue(searchSongs(list, "不存在").isEmpty())
    }

    @Test
    fun groupSongs_albumArtistFolder_unknownFallback() {
        val list = listOf(
            song("1", title = "b", artist = "甲", album = "专辑一"),
            song("2", title = "a", artist = "甲", album = "专辑一"),
            song("3", title = "c", artist = "", album = "", folder = ""),
        )
        val albums = groupSongsByAlbum(list)
        assertEquals(2, albums.size)
        val albumOne = albums.first { it.name == "专辑一" }
        assertEquals(listOf("2", "1"), albumOne.songs.map { it.id }) // 组内按歌名排
        assertTrue(albums.any { it.name == "未知专辑" })
        assertTrue(groupSongsByArtist(list).any { it.name == "未知歌手" })
        assertTrue(groupSongsByFolder(list).any { it.name == "根目录" })
    }

    // ---- 歌单 / 收藏 / 最近 ----

    @Test
    fun playlist_createRenameDelete() {
        var playlists = emptyList<Playlist>()
        playlists = createPlaylist(playlists, "p1", "  开车听 ")
        assertEquals(1, playlists.size)
        assertEquals("开车听", playlists[0].name)
        // 空名字不建、重复 id 不建
        assertEquals(1, createPlaylist(playlists, "p2", "   ").size)
        assertEquals(1, createPlaylist(playlists, "p1", "别的").size)

        playlists = renamePlaylist(playlists, "p1", "夜跑")
        assertEquals("夜跑", playlists[0].name)
        assertEquals("夜跑", renamePlaylist(playlists, "p1", " ").first().name)

        assertTrue(deletePlaylist(playlists, "p1").isEmpty())
    }

    @Test
    fun playlist_addRemoveSong_dedupesAndResolves() {
        var playlists = createPlaylist(emptyList(), "p1", "歌单")
        playlists = addSongToPlaylist(playlists, "p1", "s1")
        playlists = addSongToPlaylist(playlists, "p1", "s2")
        playlists = addSongToPlaylist(playlists, "p1", "s1") // 重复加不重复
        assertEquals(listOf("s1", "s2"), playlists[0].songIds)

        playlists = removeSongFromPlaylist(playlists, "p1", "s1")
        assertEquals(listOf("s2"), playlists[0].songIds)

        val library = listOf(song("s2"), song("s3"))
        assertEquals(
            listOf("s2"),
            resolvePlaylistSongs(playlists[0].copy(songIds = listOf("gone", "s2")), library)
                .map { it.id },
        )
    }

    @Test
    fun favoritesAndRecent() {
        var favorites = emptySet<String>()
        favorites = toggleFavoriteId(favorites, "s1")
        assertTrue("s1" in favorites)
        favorites = toggleFavoriteId(favorites, "s1")
        assertFalse("s1" in favorites)

        var recent = emptyList<String>()
        recent = pushRecentId(recent, "a")
        recent = pushRecentId(recent, "b")
        recent = pushRecentId(recent, "a") // 重播提到最前、不重复
        assertEquals(listOf("a", "b"), recent)
        recent = pushRecentId(recent, "c", cap = 2)
        assertEquals(listOf("c", "a"), recent)
    }

    // ---- 队列决策 ----

    @Test
    fun nextQueueIndex_loopModes() {
        assertEquals(1, nextQueueIndex(0, 3, LoopMode.OFF, shuffle = false))
        assertEquals(-1, nextQueueIndex(2, 3, LoopMode.OFF, shuffle = false))
        assertEquals(0, nextQueueIndex(2, 3, LoopMode.LIST, shuffle = false))
        assertEquals(2, nextQueueIndex(2, 3, LoopMode.SINGLE, shuffle = false))
        assertEquals(-1, nextQueueIndex(0, 0, LoopMode.LIST, shuffle = false))
        assertEquals(-1, nextQueueIndex(0, 1, LoopMode.OFF, shuffle = false))
        assertEquals(0, nextQueueIndex(0, 1, LoopMode.LIST, shuffle = false))
    }

    @Test
    fun nextQueueIndex_shuffleNeverPicksCurrent() {
        for (current in 0 until 5) {
            for (r in listOf(0.0, 0.24, 0.25, 0.5, 0.74, 0.99)) {
                val next = nextQueueIndex(current, 5, LoopMode.OFF, shuffle = true, random01 = r)
                assertTrue("current=$current r=$r next=$next", next in 0 until 5 && next != current)
            }
        }
        // 确定性：current=2, r=0 -> 候选[0,1,3,4]第0个=0；r=0.99 -> 第3个=4
        assertEquals(0, nextQueueIndex(2, 5, LoopMode.OFF, shuffle = true, random01 = 0.0))
        assertEquals(4, nextQueueIndex(2, 5, LoopMode.OFF, shuffle = true, random01 = 0.99))
        // 只有一首时随机退回循环规则
        assertEquals(-1, nextQueueIndex(0, 1, LoopMode.OFF, shuffle = true, random01 = 0.5))
        assertEquals(0, nextQueueIndex(0, 1, LoopMode.SINGLE, shuffle = true, random01 = 0.5))
    }

    @Test
    fun previousQueueIndex_rules() {
        assertEquals(1, previousQueueIndex(2, 3, LoopMode.OFF))
        assertEquals(-1, previousQueueIndex(0, 3, LoopMode.OFF))
        assertEquals(2, previousQueueIndex(0, 3, LoopMode.LIST))
        assertEquals(-1, previousQueueIndex(0, 1, LoopMode.LIST))
        assertEquals(-1, previousQueueIndex(0, 0, LoopMode.LIST))
    }

    // ---- LRC 解析 ----

    @Test
    fun parseLrc_basicAndSorting() {
        val lines = parseLrc(
            """
            [ti:歌名]
            [ar:歌手]
            [00:10.50]第二行
            [00:05.00]第一行
            [01:02.345]第三行
            """.trimIndent()
        )
        assertEquals(3, lines.size)
        assertEquals(5_000L, lines[0].timeMs)
        assertEquals("第一行", lines[0].text)
        assertEquals(10_500L, lines[1].timeMs)
        assertEquals(62_345L, lines[2].timeMs)
        assertTrue(isSyncedLyrics(lines))
    }

    @Test
    fun parseLrc_multipleTimestampsAndOffset() {
        val lines = parseLrc(
            """
            [offset:+1000]
            [00:10.00][00:20.00]副歌
            [00:30.5]尾声
            """.trimIndent()
        )
        // offset +1000 表示提前 1 秒显示
        assertEquals(listOf(9_000L, 19_000L, 29_500L), lines.map { it.timeMs })
        assertEquals("副歌", lines[0].text)
        assertEquals("副歌", lines[1].text)
    }

    @Test
    fun parseLrc_plainTextAndEmpty() {
        val lines = parseLrc("第一句\n第二句\n")
        assertEquals(2, lines.size)
        assertEquals(-1L, lines[0].timeMs)
        assertFalse(isSyncedLyrics(lines))
        assertTrue(parseLrc("").isEmpty())
        assertTrue(parseLrc("   \n  ").isEmpty())
    }

    @Test
    fun currentLyricIndex_boundaries() {
        val lines = parseLrc("[00:05.00]一\n[00:10.00]二\n[00:15.00]三")
        assertEquals(-1, currentLyricIndex(lines, 0))
        assertEquals(-1, currentLyricIndex(lines, 4_999))
        assertEquals(0, currentLyricIndex(lines, 5_000))
        assertEquals(1, currentLyricIndex(lines, 12_000))
        assertEquals(2, currentLyricIndex(lines, 999_000))
    }

    @Test
    fun decodeLyricsBytes_utf8BomAndGbk() {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "歌词".toByteArray(Charsets.UTF_8)
        assertEquals("歌词", decodeLyricsBytes(utf8Bom))

        val gbk = "中文歌词".toByteArray(charset("GBK"))
        assertEquals("中文歌词", decodeLyricsBytes(gbk))
    }

    // ---- 内嵌歌词：ID3 USLT ----

    private fun syncsafe(size: Int): ByteArray = byteArrayOf(
        ((size shr 21) and 0x7F).toByte(),
        ((size shr 14) and 0x7F).toByte(),
        ((size shr 7) and 0x7F).toByte(),
        (size and 0x7F).toByte(),
    )

    private fun bigEndian(size: Int): ByteArray = byteArrayOf(
        ((size shr 24) and 0xFF).toByte(),
        ((size shr 16) and 0xFF).toByte(),
        ((size shr 8) and 0xFF).toByte(),
        (size and 0xFF).toByte(),
    )

    /** 造一个最小 ID3v2.3 文件：一个 TIT2 帧 + 一个 USLT 帧（UTF-8）。 */
    private fun id3v23WithUslt(lyrics: String): ByteArray {
        val titleData = byteArrayOf(3) + "歌名".toByteArray(Charsets.UTF_8)
        val titleFrame = "TIT2".toByteArray(Charsets.US_ASCII) +
            bigEndian(titleData.size) + byteArrayOf(0, 0) + titleData
        val usltData = byteArrayOf(3) + "chi".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0) + lyrics.toByteArray(Charsets.UTF_8)
        val usltFrame = "USLT".toByteArray(Charsets.US_ASCII) +
            bigEndian(usltData.size) + byteArrayOf(0, 0) + usltData
        val body = titleFrame + usltFrame
        return "ID3".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(3, 0, 0) + syncsafe(body.size) + body
    }

    @Test
    fun parseEmbeddedLyrics_id3v23UsltUtf8() {
        val bytes = id3v23WithUslt("[00:01.00]你好\n[00:03.00]世界")
        assertEquals("[00:01.00]你好\n[00:03.00]世界", parseEmbeddedLyrics(bytes))
    }

    @Test
    fun parseEmbeddedLyrics_id3v24UsltUtf16() {
        // v2.4 帧大小是 syncsafe；USLT 编码 1 = UTF-16 带 BOM
        val lyrics = "第一行歌词"
        val usltData = byteArrayOf(1) + "eng".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0, 0) + lyrics.toByteArray(Charsets.UTF_16)
        val usltFrame = "USLT".toByteArray(Charsets.US_ASCII) +
            syncsafe(usltData.size) + byteArrayOf(0, 0) + usltData
        val bytes = "ID3".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(4, 0, 0) + syncsafe(usltFrame.size) + usltFrame
        assertEquals(lyrics, parseEmbeddedLyrics(bytes))
    }

    @Test
    fun parseEmbeddedLyrics_id3NoUsltReturnsNull() {
        val titleData = byteArrayOf(3) + "只有歌名".toByteArray(Charsets.UTF_8)
        val frame = "TIT2".toByteArray(Charsets.US_ASCII) +
            bigEndian(titleData.size) + byteArrayOf(0, 0) + titleData
        val bytes = "ID3".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(3, 0, 0) + syncsafe(frame.size) + frame
        assertNull(parseEmbeddedLyrics(bytes))
        assertNull(parseEmbeddedLyrics(ByteArray(0)))
        assertNull(parseEmbeddedLyrics("not audio at all".toByteArray()))
    }

    // ---- 内嵌歌词：FLAC / OGG Vorbis ----

    private fun littleEndian(size: Int): ByteArray = byteArrayOf(
        (size and 0xFF).toByte(),
        ((size shr 8) and 0xFF).toByte(),
        ((size shr 16) and 0xFF).toByte(),
        ((size shr 24) and 0xFF).toByte(),
    )

    private fun vorbisComment(entries: List<String>): ByteArray {
        val vendor = "test".toByteArray(Charsets.UTF_8)
        var bytes = littleEndian(vendor.size) + vendor + littleEndian(entries.size)
        for (entry in entries) {
            val data = entry.toByteArray(Charsets.UTF_8)
            bytes += littleEndian(data.size) + data
        }
        return bytes
    }

    @Test
    fun parseEmbeddedLyrics_flacVorbisComment() {
        val comment = vorbisComment(listOf("TITLE=歌名", "LYRICS=[00:01.00]flac 歌词"))
        // fLaC + 一个 STREAMINFO 块(type0,34字节) + Vorbis Comment 块(type4, 最后一块)
        val streamInfo = byteArrayOf(0, 0, 0, 34) + ByteArray(34)
        val commentBlock = byteArrayOf(
            (0x80 or 4).toByte(),
            ((comment.size shr 16) and 0xFF).toByte(),
            ((comment.size shr 8) and 0xFF).toByte(),
            (comment.size and 0xFF).toByte(),
        ) + comment
        val bytes = "fLaC".toByteArray(Charsets.US_ASCII) + streamInfo + commentBlock
        assertEquals("[00:01.00]flac 歌词", parseEmbeddedLyrics(bytes))
    }

    @Test
    fun parseEmbeddedLyrics_oggVorbisAndOpus() {
        val comment = vorbisComment(listOf("UNSYNCEDLYRICS=ogg 歌词"))
        val ogg = "OggS".toByteArray(Charsets.US_ASCII) + ByteArray(40) +
            byteArrayOf(3) + "vorbis".toByteArray(Charsets.US_ASCII) + comment
        assertEquals("ogg 歌词", parseEmbeddedLyrics(ogg))

        val opus = "OggS".toByteArray(Charsets.US_ASCII) + ByteArray(40) +
            "OpusTags".toByteArray(Charsets.US_ASCII) +
            vorbisComment(listOf("lyrics=opus 歌词"))
        assertEquals("opus 歌词", parseEmbeddedLyrics(opus))
    }

    // ---- 均衡器小工具 ----

    @Test
    fun eqHelpers_formatAndClamp() {
        assertEquals("60Hz", formatBandFrequency(60_000))
        assertEquals("910Hz", formatBandFrequency(910_000))
        assertEquals("1kHz", formatBandFrequency(1_000_000))
        assertEquals("3.6kHz", formatBandFrequency(3_600_000))
        assertEquals("14kHz", formatBandFrequency(14_000_000))

        assertEquals("0dB", formatEqLevel(0))
        assertEquals("+1.5dB", formatEqLevel(150))
        assertEquals("-3dB", formatEqLevel(-300))

        assertEquals(1500, clampEqLevel(9999, -1500, 1500))
        assertEquals(-1500, clampEqLevel(-9999, -1500, 1500))
        assertEquals(
            listOf(100, 0, 0, 0, 0),
            eqLevelsForPreset(listOf(100), bandCount = 5, minLevel = -1500, maxLevel = 1500),
        )
        assertEquals(
            listOf(1500, -1500),
            eqLevelsForPreset(listOf(9999, -9999, 5), bandCount = 2, minLevel = -1500, maxLevel = 1500),
        )
    }

    @Test
    fun parseCustomSpeed_rangeAndFormat() {
        assertEquals(1.3f, parseCustomSpeed("1.3"))
        assertEquals(1.3f, parseCustomSpeed(" 1.3x "))
        assertEquals(0.5f, parseCustomSpeed("0.5"))
        assertEquals(3.0f, parseCustomSpeed("3"))
        assertEquals(1.25f, parseCustomSpeed("1.254"))
        assertNull(parseCustomSpeed("0.49"))
        assertNull(parseCustomSpeed("3.01"))
        assertNull(parseCustomSpeed("快一点"))
        assertNull(parseCustomSpeed(""))
        assertNull(parseCustomSpeed("1,3"))
    }

    @Test
    fun parseCustomSleepMinutes_range() {
        assertEquals(15, parseCustomSleepMinutes("15"))
        assertEquals(1, parseCustomSleepMinutes(" 1 "))
        assertEquals(600, parseCustomSleepMinutes("600"))
        assertNull(parseCustomSleepMinutes("0"))
        assertNull(parseCustomSleepMinutes("601"))
        assertNull(parseCustomSleepMinutes("1.5"))
        assertNull(parseCustomSleepMinutes("一会"))
        assertNull(parseCustomSleepMinutes(""))
    }

    @Test
    fun vaultItemName_prefersRealFileName() {
        val withPath = song("a", title = "海边晚风")
            .copy(filePath = "/storage/emulated/0/Music/海边晚风.mp3", mimeType = "audio/mpeg")
        assertEquals("海边晚风.mp3", vaultItemName(withPath))
        val noPath = song("b", title = "城市夜行").copy(mimeType = "audio/flac")
        assertEquals("城市夜行.flac", vaultItemName(noPath))
        val unknown = song("c", title = "山外山")
        assertEquals("山外山", vaultItemName(unknown))
    }

    @Test
    fun demoData_isConsistent() {
        val songs = demoSongs()
        assertTrue(songs.size >= 6)
        val ids = songs.map { it.id }.toSet()
        demoPlaylists().forEach { playlist ->
            assertTrue(playlist.songIds.all { it in ids })
        }
        val lines = parseLrc(demoLyricsText())
        assertTrue(isSyncedLyrics(lines))
        assertTrue(lines.size >= 6)
    }

    @Test
    fun mergeSongLists_dedupesAcrossSources() {
        val scanned = song("content://media/1", title = "Limit 70").copy(sizeBytes = 100)
        val downloadDup = song("content://downloads/9", title = "Limit 70").copy(sizeBytes = 100)
        val manual = song("content://doc/2", title = "手动歌")
        val merged = mergeSongLists(listOf(scanned), listOf(downloadDup, manual), listOf(manual))
        assertEquals(listOf("content://media/1", "content://doc/2"), merged.map { it.id })
    }
}
