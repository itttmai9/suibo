package app.shipinbofangqi.player

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 音乐模块纯逻辑：不依赖 Android，方便单元测试。
 * 歌词文件解析、队列决策、自定义倍速/定时输入校验、
 * 排序搜索、歌单增删都在这里。
 */

data class SongItem(
    val id: String,               // 唯一标识，一般就是 uri 字符串
    val uriString: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val albumId: Long = 0L,
    val folderName: String = "",
    val folderPath: String = "",
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val dateAddedSec: Long = 0L,
    val mimeType: String = "",
    val filePath: String = "",    // 能拿到真实路径时填，用于找同名 .lrc
)

/** 列表行第二行：歌手 · 专辑，缺的就不显示，不重复标题。 */
fun songMetaLine(song: SongItem): String =
    listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString("  ·  ")

enum class MusicSortMode { TIME, NAME, DURATION }

/**
 * 合并多来源歌曲（系统音乐表 + 下载表 + 手动添加 + 当前队列），去重。
 * 同一首歌在不同来源 uri 可能不同，用「标题+大小」再兜一层；
 * 大小未知时只按 uri/id 去重，避免把同名不同歌误合并。
 */
fun mergeSongLists(vararg lists: List<SongItem>): List<SongItem> {
    val seenUri = HashSet<String>()
    val seenTitleSize = HashSet<String>()
    val out = mutableListOf<SongItem>()
    for (list in lists) for (song in list) {
        val uriKey = song.uriString.ifBlank { song.id }
        val titleSizeKey = if (song.sizeBytes > 0) {
            song.title.lowercase() + "|" + song.sizeBytes
        } else null
        if (uriKey in seenUri) continue
        if (titleSizeKey != null && titleSizeKey in seenTitleSize) continue
        seenUri += uriKey
        if (titleSizeKey != null) seenTitleSize += titleSizeKey
        out += song
    }
    return out
}

fun sortSongs(list: List<SongItem>, mode: MusicSortMode): List<SongItem> = when (mode) {
    MusicSortMode.TIME -> list.sortedByDescending { it.dateAddedSec }
    MusicSortMode.NAME -> list.sortedBy { it.title.lowercase() }
    MusicSortMode.DURATION -> list.sortedByDescending { it.durationMs }
}

fun searchSongs(list: List<SongItem>, query: String): List<SongItem> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return list
    return list.filter {
        it.title.lowercase().contains(q) ||
            it.artist.lowercase().contains(q) ||
            it.album.lowercase().contains(q) ||
            it.folderName.lowercase().contains(q)
    }
}

data class SongGroup(
    val key: String,
    val name: String,
    val songs: List<SongItem>,
)

fun groupSongsByAlbum(list: List<SongItem>): List<SongGroup> =
    groupSongs(list, keyOf = { it.album.ifBlank { "未知专辑" } })

fun groupSongsByArtist(list: List<SongItem>): List<SongGroup> =
    groupSongs(list, keyOf = { it.artist.ifBlank { "未知歌手" } })

fun groupSongsByFolder(list: List<SongItem>): List<SongGroup> =
    groupSongs(
        list,
        keyOf = { it.folderPath.ifBlank { it.folderName.ifBlank { "根目录" } } },
        nameOf = { it.folderName.ifBlank { "根目录" } },
    )

private fun groupSongs(
    list: List<SongItem>,
    keyOf: (SongItem) -> String,
    nameOf: (SongItem) -> String = keyOf,
): List<SongGroup> =
    list.groupBy(keyOf)
        .map { (key, songs) ->
            SongGroup(
                key = key,
                name = songs.firstOrNull()?.let(nameOf)?.ifBlank { key } ?: key,
                songs = songs.sortedBy { it.title.lowercase() },
            )
        }
        .sortedBy { it.name.lowercase() }

// ---- 歌单 / 收藏 / 最近（纯数据操作，持久化在 MusicService.kt 的 MusicStore）----

data class Playlist(
    val id: String,
    val name: String,
    val songIds: List<String> = emptyList(),
)

/** 新建歌单：名字去空白，空名字不建；返回新列表（没建成就原样返回）。 */
fun createPlaylist(playlists: List<Playlist>, id: String, name: String): List<Playlist> {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return playlists
    if (playlists.any { it.id == id }) return playlists
    return playlists + Playlist(id = id, name = trimmed)
}

fun renamePlaylist(playlists: List<Playlist>, id: String, newName: String): List<Playlist> {
    val trimmed = newName.trim()
    if (trimmed.isEmpty()) return playlists
    return playlists.map { if (it.id == id) it.copy(name = trimmed) else it }
}

fun deletePlaylist(playlists: List<Playlist>, id: String): List<Playlist> =
    playlists.filterNot { it.id == id }

/** 往歌单加歌：已经在里面就不重复加。 */
fun addSongToPlaylist(playlists: List<Playlist>, playlistId: String, songId: String): List<Playlist> =
    playlists.map { pl ->
        if (pl.id == playlistId && songId !in pl.songIds) {
            pl.copy(songIds = pl.songIds + songId)
        } else pl
    }

fun removeSongFromPlaylist(
    playlists: List<Playlist>,
    playlistId: String,
    songId: String,
): List<Playlist> =
    playlists.map { pl ->
        if (pl.id == playlistId) pl.copy(songIds = pl.songIds.filterNot { it == songId }) else pl
    }

/** 按歌单里的顺序把歌曲找回来，找不到的（文件删了）跳过。 */
fun resolvePlaylistSongs(playlist: Playlist, library: List<SongItem>): List<SongItem> {
    val byId = library.associateBy { it.id }
    return playlist.songIds.mapNotNull { byId[it] }
}

fun toggleFavoriteId(favorites: Set<String>, songId: String): Set<String> =
    if (songId in favorites) favorites - songId else favorites + songId

/** 最近播放：新播的放最前，去重，最多留 cap 首。 */
fun pushRecentId(recent: List<String>, songId: String, cap: Int = 100): List<String> =
    (listOf(songId) + recent.filterNot { it == songId }).take(cap.coerceAtLeast(1))

fun resolveSongsByIds(ids: List<String>, library: List<SongItem>): List<SongItem> {
    val byId = library.associateBy { it.id }
    return ids.mapNotNull { byId[it] }
}

// ---- 队列决策 ----

/**
 * 手动点「下一首」时去哪一首，返回 -1 表示没有下一首（停）。
 * - 随机：从除当前外的歌里按 random01（0..1）挑一首；只有一首时单曲/列表循环回自己，否则停。
 * - 单曲循环：手动下一首也回自己（和播放器 repeat one 的手动行为一致由调用方决定，
 *   这里给语义：返回当前下标）。
 * - 列表循环：到最后回第一首。
 * - 不循环：到最后返回 -1。
 *
 * 注：正常播放时下一首由 ExoPlayer 的 shuffle/repeat 决定；
 * 这个函数用在 demo 假播放和界面判断「有没有下一首」上，规则和播放器保持一致。
 */
fun nextQueueIndex(
    currentIndex: Int,
    queueSize: Int,
    loop: LoopMode,
    shuffle: Boolean,
    random01: Double = Random.nextDouble(),
): Int {
    if (queueSize <= 0) return -1
    val current = currentIndex.coerceIn(0, queueSize - 1)
    if (shuffle && queueSize > 1) {
        // 在 queueSize-1 个候选里挑，再跳过当前下标
        val pick = (random01.coerceIn(0.0, 0.999999) * (queueSize - 1)).toInt()
        return if (pick < current) pick else pick + 1
    }
    return when (loop) {
        LoopMode.SINGLE -> current
        LoopMode.LIST -> if (current < queueSize - 1) current + 1 else 0
        LoopMode.OFF -> if (current < queueSize - 1) current + 1 else -1
    }
}

/**
 * 手动点「上一首」时去哪一首，返回 -1 表示回到当前首开头重播。
 * 随机模式下上一首的历史由播放器维护，这里按顺序规则给（demo 用）。
 */
fun previousQueueIndex(currentIndex: Int, queueSize: Int, loop: LoopMode): Int {
    if (queueSize <= 0) return -1
    val current = currentIndex.coerceIn(0, queueSize - 1)
    if (current > 0) return current - 1
    return if (loop == LoopMode.LIST && queueSize > 1) queueSize - 1 else -1
}

/** 一首歌自然播完后怎么办（和 Logic.kt 的 endAction 规则一致，音乐默认自动下一首）。 */
fun musicEndAction(currentIndex: Int, queueSize: Int, loop: LoopMode): EndAction =
    endAction(currentIndex, queueSize, loop, autoNext = true)

// ---- 歌词：LRC 解析 ----

data class LyricLine(val timeMs: Long, val text: String)

private val LRC_TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
private val LRC_META_TAG = Regex("""\[(ti|ar|al|by|offset|length|re|ve):([^\]]*)]""", RegexOption.IGNORE_CASE)

/**
 * 解析 LRC 文本：
 * - 支持一行多个时间标签 [00:12.34][01:23.45]歌词
 * - 支持 [offset:+500] / [offset:-200] 整体偏移（毫秒，正数表示歌词提前显示，
 *   即实际时间 = 标签时间 - offset，和常见播放器一致）
 * - 元信息标签（ti/ar/al/by 等）忽略
 * - 完全没有时间标签时按纯文本返回，每行 timeMs = -1（无同步歌词）
 * 结果按时间排序；空行歌词保留（间奏），纯空文本返回空列表。
 */
fun parseLrc(text: String): List<LyricLine> {
    if (text.isBlank()) return emptyList()
    var offsetMs = 0L
    val synced = mutableListOf<LyricLine>()
    val plain = mutableListOf<String>()
    for (rawLine in text.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        val meta = LRC_META_TAG.find(line)
        if (meta != null && meta.groupValues[1].equals("offset", ignoreCase = true)) {
            offsetMs = meta.groupValues[2].trim().removePrefix("+").toLongOrNull() ?: 0L
        }
        val times = LRC_TIME_TAG.findAll(line).toList()
        if (times.isEmpty()) {
            // 不是时间行：去掉元信息标签后有文字就当纯文本行
            val cleaned = LRC_META_TAG.replace(line, "").trim()
            if (cleaned.isNotEmpty()) plain += cleaned
            continue
        }
        val lyricText = LRC_TIME_TAG.replace(line, "").trim()
        for (t in times) {
            val min = t.groupValues[1].toLongOrNull() ?: continue
            val sec = t.groupValues[2].toLongOrNull() ?: continue
            val fracRaw = t.groupValues[3]
            val fracMs = when (fracRaw.length) {
                0 -> 0L
                1 -> fracRaw.toLong() * 100
                2 -> fracRaw.toLong() * 10
                else -> fracRaw.take(3).toLong()
            }
            synced += LyricLine(min * 60_000 + sec * 1000 + fracMs, lyricText)
        }
    }
    if (synced.isEmpty()) {
        return plain.map { LyricLine(-1L, it) }
    }
    return synced
        .map { it.copy(timeMs = (it.timeMs - offsetMs).coerceAtLeast(0L)) }
        .sortedBy { it.timeMs }
}

fun isSyncedLyrics(lines: List<LyricLine>): Boolean =
    lines.any { it.timeMs >= 0 }

/** 当前播放位置对应哪一行歌词；还没到第一行返回 -1。 */
fun currentLyricIndex(lines: List<LyricLine>, positionMs: Long): Int {
    var index = -1
    for (i in lines.indices) {
        val t = lines[i].timeMs
        if (t < 0) continue
        if (t <= positionMs) index = i else break
    }
    return index
}

/**
 * 歌词文件字节转文本：先按 UTF-8 严格解，失败退 GBK（很多中文 .lrc 是 GBK）。
 * 去掉 BOM。
 */
fun decodeLyricsBytes(bytes: ByteArray): String {
    val body = if (bytes.size >= 3 &&
        bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
    ) bytes.copyOfRange(3, bytes.size) else bytes
    val utf8 = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(body)).toString()
    }.getOrNull()
    if (utf8 != null) return utf8.trimStart('﻿')
    return runCatching { String(body, Charset.forName("GBK")) }
        .getOrDefault(String(body, Charsets.UTF_8))
        .trimStart('﻿')
}

// ---- 歌词：内嵌（ID3 USLT / Vorbis LYRICS）----

/**
 * 从文件头字节里读内嵌歌词。支持：
 * - MP3 等的 ID3v2.2/2.3/2.4 USLT（v2.2 是 ULT）帧
 * - FLAC 的 Vorbis Comment 里的 LYRICS / UNSYNCEDLYRICS
 * - OGG Vorbis/Opus 的注释头里的 LYRICS / UNSYNCEDLYRICS
 * 读不到返回 null。bytes 只需要文件开头一段（建议给到 16MB 封顶）。
 */
fun parseEmbeddedLyrics(bytes: ByteArray): String? {
    if (bytes.size < 10) return null
    return when {
        bytes.startsWithAscii("ID3") -> parseId3Lyrics(bytes)
        bytes.startsWithAscii("fLaC") -> parseFlacLyrics(bytes)
        bytes.startsWithAscii("OggS") -> parseOggLyrics(bytes)
        else -> parseId3Lyrics(bytes) ?: parseOggLyrics(bytes)
    }
}

private fun ByteArray.startsWithAscii(s: String): Boolean {
    if (size < s.length) return false
    for (i in s.indices) if (this[i] != s[i].code.toByte()) return false
    return true
}

private fun ByteArray.asciiAt(offset: Int, length: Int): String {
    if (offset < 0 || offset + length > size) return ""
    return String(this, offset, length, Charsets.US_ASCII)
}

/** ID3v2 USLT 帧：编码字节 + 语言 3 字节 + 描述（以 0 结尾）+ 正文。 */
fun parseId3Lyrics(bytes: ByteArray): String? {
    if (bytes.size < 10 || !bytes.startsWithAscii("ID3")) return null
    val major = bytes[3].toInt() and 0xFF
    if (major !in 2..4) return null
    // 标签总长：syncsafe 整数（每字节只用低 7 位）
    val tagSize = ((bytes[6].toInt() and 0x7F) shl 21) or
        ((bytes[7].toInt() and 0x7F) shl 14) or
        ((bytes[8].toInt() and 0x7F) shl 7) or
        (bytes[9].toInt() and 0x7F)
    val tagEnd = minOf(bytes.size, 10 + tagSize)
    var pos = 10
    // v2.3/v2.4 扩展头
    val flags = bytes[5].toInt() and 0xFF
    if (major >= 3 && (flags and 0x40) != 0 && pos + 4 <= tagEnd) {
        val extSize = if (major == 4) syncsafeInt(bytes, pos) else bigEndianInt(bytes, pos)
        pos += if (major == 4) extSize else extSize + 4
    }
    while (true) {
        if (major == 2) {
            if (pos + 6 > tagEnd) return null
            val frameId = bytes.asciiAt(pos, 3)
            if (frameId.isBlank() || frameId[0] == '\u0000') return null
            val frameSize = ((bytes[pos + 3].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 4].toInt() and 0xFF) shl 8) or
                (bytes[pos + 5].toInt() and 0xFF)
            val dataStart = pos + 6
            if (frameSize < 0 || dataStart + frameSize > tagEnd) return null
            if (frameId == "ULT") {
                return decodeUsltFrame(bytes, dataStart, frameSize)
            }
            pos = dataStart + frameSize
        } else {
            if (pos + 10 > tagEnd) return null
            val frameId = bytes.asciiAt(pos, 4)
            if (frameId.isBlank() || frameId[0] == '\u0000') return null
            val frameSize = if (major == 4) syncsafeInt(bytes, pos + 4)
            else bigEndianInt(bytes, pos + 4)
            val dataStart = pos + 10
            if (frameSize < 0 || dataStart + frameSize > tagEnd) return null
            if (frameId == "USLT") {
                return decodeUsltFrame(bytes, dataStart, frameSize)
            }
            pos = dataStart + frameSize
        }
    }
}

private fun bigEndianInt(bytes: ByteArray, offset: Int): Int {
    if (offset + 4 > bytes.size) return -1
    return ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)
}

private fun syncsafeInt(bytes: ByteArray, offset: Int): Int {
    if (offset + 4 > bytes.size) return -1
    return ((bytes[offset].toInt() and 0x7F) shl 21) or
        ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
        ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
        (bytes[offset + 3].toInt() and 0x7F)
}

private fun decodeUsltFrame(bytes: ByteArray, start: Int, size: Int): String? {
    if (size < 5 || start + size > bytes.size) return null
    val encoding = bytes[start].toInt() and 0xFF
    // 跳过语言 3 字节，再跳过以 0 结尾的描述
    var pos = start + 4
    val end = start + size
    val doubleByte = encoding == 1 || encoding == 2
    if (doubleByte) {
        while (pos + 1 < end && !(bytes[pos].toInt() == 0 && bytes[pos + 1].toInt() == 0)) pos += 2
        pos += 2
    } else {
        while (pos < end && bytes[pos].toInt() != 0) pos++
        pos += 1
    }
    if (pos >= end) return null
    val textBytes = bytes.copyOfRange(pos, end)
    val text = when (encoding) {
        0 -> decodeLyricsBytes(textBytes) // Latin-1 位置常被塞 GBK，沿用歌词解码兜底
        1 -> runCatching { String(textBytes, Charsets.UTF_16) }.getOrNull()
        2 -> runCatching { String(textBytes, Charset.forName("UTF-16BE")) }.getOrNull()
        3 -> String(textBytes, Charsets.UTF_8)
        else -> decodeLyricsBytes(textBytes)
    }?.trim('\u0000', ' ', '\n', '\r', '\t')
    return text?.ifBlank { null }
}

/** FLAC：跳过元数据块，找到 type=4 的 Vorbis Comment 块。 */
fun parseFlacLyrics(bytes: ByteArray): String? {
    if (!bytes.startsWithAscii("fLaC")) return null
    var pos = 4
    while (pos + 4 <= bytes.size) {
        val header = bytes[pos].toInt() and 0xFF
        val isLast = (header and 0x80) != 0
        val type = header and 0x7F
        val length = ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
            ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
            (bytes[pos + 3].toInt() and 0xFF)
        val dataStart = pos + 4
        if (dataStart + length > bytes.size) {
            // 字节不够（大封面块被截断）时，comment 块若在前面已经处理过了
            return if (type == 4) parseVorbisComment(bytes, dataStart) else null
        }
        if (type == 4) return parseVorbisComment(bytes, dataStart)
        pos = dataStart + length
        if (isLast) return null
    }
    return null
}

/** OGG：找注释头（\x03vorbis 或 OpusTags），后面就是 Vorbis Comment 结构。 */
fun parseOggLyrics(bytes: ByteArray): String? {
    val vorbisHeader = byteArrayOf(3) + "vorbis".toByteArray(Charsets.US_ASCII)
    val idx = indexOfBytes(bytes, vorbisHeader)
    if (idx >= 0) return parseVorbisComment(bytes, idx + vorbisHeader.size)
    val opusTags = "OpusTags".toByteArray(Charsets.US_ASCII)
    val opusIdx = indexOfBytes(bytes, opusTags)
    if (opusIdx >= 0) return parseVorbisComment(bytes, opusIdx + opusTags.size)
    return null
}

private fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
    if (needle.isEmpty() || haystack.size < needle.size) return -1
    outer@ for (i in 0..haystack.size - needle.size) {
        for (j in needle.indices) {
            if (haystack[i + j] != needle[j]) continue@outer
        }
        return i
    }
    return -1
}

private fun littleEndianInt(bytes: ByteArray, offset: Int): Int {
    if (offset < 0 || offset + 4 > bytes.size) return -1
    return (bytes[offset].toInt() and 0xFF) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}

/**
 * Vorbis Comment 结构：vendor 长度+内容、条目数、每条 长度+「KEY=value」。
 * 找 LYRICS / UNSYNCEDLYRICS（不分大小写）。
 */
fun parseVorbisComment(bytes: ByteArray, start: Int): String? {
    var pos = start
    val vendorLen = littleEndianInt(bytes, pos)
    if (vendorLen < 0) return null
    pos += 4 + vendorLen
    val count = littleEndianInt(bytes, pos)
    if (count < 0 || count > 100_000) return null
    pos += 4
    repeat(count) {
        val len = littleEndianInt(bytes, pos)
        if (len < 0) return null
        pos += 4
        if (pos + len > bytes.size) return null
        val entry = String(bytes, pos, len, Charsets.UTF_8)
        pos += len
        val eq = entry.indexOf('=')
        if (eq > 0) {
            val key = entry.substring(0, eq).trim().uppercase()
            if (key == "LYRICS" || key == "UNSYNCEDLYRICS") {
                return entry.substring(eq + 1).trim().ifBlank { null }
            }
        }
    }
    return null
}

// ---- 均衡器小工具 ----

/** 波段中心频率（毫赫兹）转好读文字：60000 -> "60Hz"，1000000 -> "1kHz"。 */
fun formatBandFrequency(milliHz: Int): String {
    if (milliHz <= 0) return ""
    val hz = milliHz / 1000.0
    return if (hz < 1000) {
        "${hz.roundToInt()}Hz"
    } else {
        val khz = hz / 1000.0
        if (khz == khz.roundToInt().toDouble()) "${khz.roundToInt()}kHz"
        else "%.1fkHz".format(khz)
    }
}

/** 均衡器增益（毫贝尔）转 dB 文字：1500 -> "+1.5dB"，0 -> "0dB"。 */
fun formatEqLevel(milliBel: Int): String {
    val db = milliBel / 100.0
    val text = if (db == db.roundToInt().toDouble()) "${db.roundToInt()}"
    else "%.1f".format(db)
    return (if (milliBel > 0) "+$text" else text) + "dB"
}

fun clampEqLevel(level: Int, minLevel: Int, maxLevel: Int): Int =
    level.coerceIn(minOf(minLevel, maxLevel), maxOf(minLevel, maxLevel))

/** 把预设的各波段增益对齐到实际波段数：少了补 0，多了截掉，并钳到允许范围。 */
fun eqLevelsForPreset(
    presetLevels: List<Int>,
    bandCount: Int,
    minLevel: Int,
    maxLevel: Int,
): List<Int> = List(bandCount.coerceAtLeast(0)) { i ->
    clampEqLevel(presetLevels.getOrElse(i) { 0 }, minLevel, maxLevel)
}

// ---- 自定义倍速 / 定时关闭（用户自己填数字）----

const val CUSTOM_SPEED_MIN = 0.5f
const val CUSTOM_SPEED_MAX = 3.0f
const val CUSTOM_SLEEP_MIN_MINUTES = 1
const val CUSTOM_SLEEP_MAX_MINUTES = 600

/**
 * 解析用户自己填的播放速度：只认 0.5 到 3 之间的数字（可以带 x 后缀，如 "1.3x"），
 * 超出范围或不是数字返回 null。结果保留两位小数，避免 1.3000001 这种尾巴。
 */
fun parseCustomSpeed(text: String): Float? {
    val cleaned = text.trim().removeSuffix("x").removeSuffix("X").trim()
    val value = cleaned.toFloatOrNull() ?: return null
    if (value.isNaN() || value.isInfinite()) return null
    if (value < CUSTOM_SPEED_MIN || value > CUSTOM_SPEED_MAX) return null
    return (value * 100).roundToInt() / 100f
}

/** 解析用户自己填的定时关闭分钟数：只认 1 到 600 的整数，其它返回 null。 */
fun parseCustomSleepMinutes(text: String): Int? {
    val value = text.trim().toIntOrNull() ?: return null
    return value.takeIf { it in CUSTOM_SLEEP_MIN_MINUTES..CUSTOM_SLEEP_MAX_MINUTES }
}

/**
 * 移入隐私空间时用的文件名：优先用真实文件名（带后缀，移进去还能正常播）；
 * 拿不到真实路径时用歌名，再按类型补后缀。
 */
fun vaultItemName(song: SongItem): String {
    val fromPath = song.filePath.substringAfterLast('/').trim()
    if (fromPath.isNotEmpty()) return fromPath
    val title = song.title.trim().ifBlank { "未命名歌曲" }
    if ('.' in title) return title
    val ext = when (song.mimeType.lowercase()) {
        "audio/mpeg" -> "mp3"
        "audio/mp4", "audio/x-m4a", "audio/m4a" -> "m4a"
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/ogg" -> "ogg"
        "audio/opus" -> "opus"
        "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
        "audio/aac" -> "aac"
        "audio/amr" -> "amr"
        else -> ""
    }
    return if (ext.isEmpty()) title else "$title.$ext"
}

// ---- 截图检查用假数据 ----

fun demoSongs(): List<SongItem> {
    val base = 1_767_000_000L
    return listOf(
        SongItem(
            id = "demo-song-1", uriString = "demo://song1",
            title = "海边晚风", artist = "林小满", album = "夏日信件",
            folderName = "Music", folderPath = "Music",
            durationMs = 243_000, sizeBytes = 9_800_000, dateAddedSec = base,
        ),
        SongItem(
            id = "demo-song-2", uriString = "demo://song2",
            title = "城市夜行", artist = "陈默", album = "霓虹与雨",
            folderName = "Music", folderPath = "Music",
            durationMs = 218_000, sizeBytes = 8_400_000, dateAddedSec = base - 3600,
        ),
        SongItem(
            id = "demo-song-3", uriString = "demo://song3",
            title = "山外山", artist = "苏青", album = "远行",
            folderName = "Download", folderPath = "Download",
            durationMs = 267_000, sizeBytes = 11_200_000, dateAddedSec = base - 7200,
        ),
        SongItem(
            id = "demo-song-4", uriString = "demo://song4",
            title = "旧磁带", artist = "林小满", album = "夏日信件",
            folderName = "Music", folderPath = "Music",
            durationMs = 195_000, sizeBytes = 7_600_000, dateAddedSec = base - 86400,
        ),
        SongItem(
            id = "demo-song-5", uriString = "demo://song5",
            title = "清晨电车", artist = "何一舟", album = "通勤路上",
            folderName = "Download", folderPath = "Download",
            durationMs = 232_000, sizeBytes = 9_100_000, dateAddedSec = base - 90000,
        ),
        SongItem(
            id = "demo-song-6", uriString = "demo://song6",
            title = "星河滚烫", artist = "苏青", album = "远行",
            folderName = "Music/收藏", folderPath = "Music/收藏",
            durationMs = 281_000, sizeBytes = 12_300_000, dateAddedSec = base - 100000,
        ),
        SongItem(
            id = "demo-song-7", uriString = "demo://song7",
            title = "雨停之后", artist = "陈默", album = "霓虹与雨",
            folderName = "Music/收藏", folderPath = "Music/收藏",
            durationMs = 207_000, sizeBytes = 8_900_000, dateAddedSec = base - 110000,
        ),
        SongItem(
            id = "demo-song-8", uriString = "demo://song8",
            title = "慢慢走", artist = "何一舟", album = "通勤路上",
            folderName = "Music", folderPath = "Music",
            durationMs = 254_000, sizeBytes = 10_500_000, dateAddedSec = base - 120000,
        ),
    )
}

fun demoPlaylists(): List<Playlist> = listOf(
    Playlist("demo-pl-1", "开车听", listOf("demo-song-2", "demo-song-5", "demo-song-8")),
    Playlist("demo-pl-2", "睡前", listOf("demo-song-1", "demo-song-4", "demo-song-7")),
)

fun demoLyricsText(): String = """
    [ti:海边晚风]
    [ar:林小满]
    [00:00.00]海边晚风轻轻吹
    [00:05.20]把烦恼都吹散开
    [00:10.40]你站在礁石上面
    [00:15.60]笑得像个小小孩
    [00:20.80]潮汐一遍一遍来
    [00:26.00]带走昨天的阴霾
    [00:31.20]如果明天还会来
    [00:36.40]我们一起看海
""".trimIndent()
